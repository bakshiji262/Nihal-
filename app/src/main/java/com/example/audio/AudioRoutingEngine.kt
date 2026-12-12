package com.example.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.example.model.AudioDeviceSummary
import com.example.model.AudioOutputRoute
import com.example.model.AudioRoutingSnapshot
import com.example.model.FeasibilityTestState
import com.example.model.RoutingActionResult
import com.example.model.SplitCompatibilityStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executor
import kotlin.math.PI
import kotlin.math.sin

class AudioRoutingEngine(
    private val context: Context,
    val bluetoothMonitor: BluetoothProfileMonitor
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { command -> mainHandler.post(command) }
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _routingState = MutableStateFlow(AudioRoutingSnapshot())
    val routingState: StateFlow<AudioRoutingSnapshot> = _routingState.asStateFlow()

    private val _feasibilityTestState = MutableStateFlow<FeasibilityTestState>(FeasibilityTestState.Idle)
    val feasibilityTestState: StateFlow<FeasibilityTestState> = _feasibilityTestState.asStateFlow()

    private val _bluetoothAudioRemovedEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val bluetoothAudioRemovedEvents: SharedFlow<String> = _bluetoothAudioRemovedEvents.asSharedFlow()

    private var isSplitRequested: Boolean = false
    private var previousCommunicationDeviceId: Int? = null
    private var previousWasSpeakerphoneOn: Boolean = false
    private var hasSavedSnapshot: Boolean = false
    private var activeMediaPlaybackCount: Int = 0
    private var started = false
    private var feasibilityJob: Job? = null

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            bluetoothMonitor.refresh()
            refreshState()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            val removedBt = removedDevices.firstOrNull { isBluetoothCommType(it.type) }
            if (removedBt != null) {
                val label = removedBt.productName?.toString()?.takeIf { it.isNotBlank() }
                    ?: "Bluetooth headset"
                _bluetoothAudioRemovedEvents.tryEmit(label)
            }
            bluetoothMonitor.refresh()
            refreshState()
        }
    }

    private val communicationDeviceListener: Any? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AudioManager.OnCommunicationDeviceChangedListener {
                refreshState()
            }
        } else {
            null
        }

    private val playbackCallback: Any? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            object : AudioManager.AudioPlaybackCallback() {
                override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
                    val mediaConfigs = configs.orEmpty().filter { cfg ->
                        val usage = cfg.audioAttributes.usage
                        usage == AudioAttributes.USAGE_MEDIA ||
                            usage == AudioAttributes.USAGE_GAME ||
                            usage == AudioAttributes.USAGE_UNKNOWN
                    }
                    activeMediaPlaybackCount = mediaConfigs.size
                    refreshState()
                }
            }
        } else {
            null
        }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            refreshState()
        }
    }

    fun start() {
        if (started) {
            refreshState()
            return
        }
        started = true
        bluetoothMonitor.start()

        audioManager.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val listener = communicationDeviceListener
            if (listener is AudioManager.OnCommunicationDeviceChangedListener) {
                runCatching {
                    audioManager.addOnCommunicationDeviceChangedListener(mainExecutor, listener)
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val callback = playbackCallback
            if (callback is AudioManager.AudioPlaybackCallback) {
                runCatching {
                    audioManager.registerAudioPlaybackCallback(callback, mainHandler)
                }
            }
        }

        val volumeFilter = IntentFilter().apply {
            addAction("android.media.VOLUME_CHANGED_ACTION")
            addAction(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)
            addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        }
        ContextCompat.registerReceiver(
            context,
            volumeReceiver,
            volumeFilter,
            ContextCompat.RECEIVER_EXPORTED
        )

        engineScope.launch {
            bluetoothMonitor.profileState.collectLatest {
                refreshState()
            }
        }

        refreshState()
    }

    fun stop() {
        if (!started) return
        started = false
        feasibilityJob?.cancel()
        runCatching { audioManager.unregisterAudioDeviceCallback(audioDeviceCallback) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val listener = communicationDeviceListener
            if (listener is AudioManager.OnCommunicationDeviceChangedListener) {
                runCatching {
                    audioManager.removeOnCommunicationDeviceChangedListener(listener)
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val callback = playbackCallback
            if (callback is AudioManager.AudioPlaybackCallback) {
                runCatching { audioManager.unregisterAudioPlaybackCallback(callback) }
            }
        }
        runCatching { context.unregisterReceiver(volumeReceiver) }
        bluetoothMonitor.stop()
    }

    fun refreshState(statusNote: String? = null) {
        val btProfile = bluetoothMonitor.profileState.value
        val outputDeviceInfos = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        val commDeviceInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { audioManager.availableCommunicationDevices }.getOrDefault(emptyList())
        } else {
            outputDeviceInfos.filter { isCommunicationCapable(it.type) }
        }

        val activeCommInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { audioManager.communicationDevice }.getOrNull()
        } else {
            null
        }

        val outputSummaries = outputDeviceInfos.map { it.toSummary(isCommList = false) }
            .distinctBy { it.id }
        val commSummaries = commDeviceInfos.map { it.toSummary(isCommList = true) }
            .distinctBy { it.id }

        val activeCommSummary = activeCommInfo?.toSummary(isCommList = true)
            ?: inferFallbackCommunicationDevice(commSummaries)

        val btCommDevice = commSummaries.firstOrNull { isBluetoothCommType(it.type) }
        val btA2dpAudioDevice = outputSummaries.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
        val btLeAudioDevice = outputSummaries.firstOrNull {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }
        val builtInSpeaker = outputSummaries.firstOrNull { it.isBuiltInSpeaker }
        val wiredHeadset = outputSummaries.firstOrNull { it.isWiredHeadset }

        val isA2dpActiveForMedia = btA2dpAudioDevice != null || btProfile.a2dpConnected
        val activeMediaSummary = when {
            isA2dpActiveForMedia && btA2dpAudioDevice != null -> btA2dpAudioDevice
            btLeAudioDevice != null && btProfile.leAudioConnected && btProfile.a2dpConnected -> btLeAudioDevice
            wiredHeadset != null -> wiredHeadset
            builtInSpeaker != null -> builtInSpeaker
            else -> outputSummaries.firstOrNull()
        }

        val resolvedBtSummary = btProfile.activeDevice ?: btCommDevice?.let {
            com.example.model.BluetoothDeviceSummary(
                name = it.name,
                addressMasked = "Audio Endpoint #${it.id}",
                hasHfpCalls = it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                hasA2dpMedia = btA2dpAudioDevice != null,
                hasLeAudio = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET,
                isConnected = true
            )
        }

        val compatibility = evaluateCompatibility(
            btProfile = btProfile,
            btCommDevice = btCommDevice,
            isA2dpActiveForMedia = isA2dpActiveForMedia,
            activeCommSummary = activeCommSummary,
            builtInSpeaker = builtInSpeaker,
            btName = resolvedBtSummary?.name ?: btCommDevice?.name
        )

        val callVol = runCatching { audioManager.getStreamVolume(AudioManager.STREAM_VOICE_CALL) }.getOrDefault(0)
        val callMax = runCatching { audioManager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL) }.getOrDefault(7).coerceAtLeast(1)
        val mediaVol = runCatching { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0)
        val mediaMax = runCatching { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(15).coerceAtLeast(1)
        val isMuted = runCatching { audioManager.isMicrophoneMute }.getOrDefault(false)
        val mediaPlaying = runCatching { audioManager.isMusicActive }.getOrDefault(false) || activeMediaPlaybackCount > 0

        _routingState.value = AudioRoutingSnapshot(
            isSplitRequested = isSplitRequested,
            compatibilityStatus = compatibility,
            connectedBluetoothDevice = resolvedBtSummary,
            activeCommunicationDevice = activeCommSummary,
            activeMediaOutputDevice = activeMediaSummary,
            availableCommunicationDevices = commSummaries,
            allOutputDevices = outputSummaries,
            callVolume = callVol,
            callMaxVolume = callMax,
            mediaVolume = mediaVol,
            mediaMaxVolume = mediaMax,
            isMicrophoneMuted = isMuted,
            isMediaPlaying = mediaPlaying,
            activeMediaSessionsCount = activeMediaPlaybackCount,
            audioModeLabel = audioModeToLabel(audioManager.mode),
            isBluetoothEnabled = btProfile.isAdapterEnabled,
            lastStatusNote = statusNote ?: _routingState.value.lastStatusNote
        )
    }

    private fun evaluateCompatibility(
        btProfile: BluetoothProfileState,
        btCommDevice: AudioDeviceSummary?,
        isA2dpActiveForMedia: Boolean,
        activeCommSummary: AudioDeviceSummary?,
        builtInSpeaker: AudioDeviceSummary?,
        btName: String?
    ): SplitCompatibilityStatus {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return SplitCompatibilityStatus.ApiUnsupported(
                reason = "Android 12 (API 31) or newer is required for AudioManager.setCommunicationDevice()."
            )
        }
        if (!btProfile.hasConnectPermission) {
            return SplitCompatibilityStatus.PermissionRequired("Bluetooth Connect")
        }
        if (btCommDevice == null && !btProfile.hfpConnected && !btProfile.leAudioConnected) {
            return SplitCompatibilityStatus.NoBluetoothHeadset
        }
        val displayBtName = btName ?: "Bluetooth Headset"
        val mediaSinkName = builtInSpeaker?.name ?: "Phone Speaker"

        if (isA2dpActiveForMedia) {
            return SplitCompatibilityStatus.A2dpMediaConflict(
                bluetoothName = displayBtName,
                detail = "Media Audio (A2DP) is still assigned to $displayBtName. Disable Media Audio for this headset in Bluetooth settings so media plays on the phone speaker while calls stay on Bluetooth."
            )
        }

        val commLockedToBt = activeCommSummary != null && isBluetoothCommType(activeCommSummary.type)
        return if (isSplitRequested && commLockedToBt) {
            SplitCompatibilityStatus.VerifiedSplitActive(
                bluetoothName = displayBtName,
                mediaSinkName = mediaSinkName
            )
        } else {
            SplitCompatibilityStatus.ReadyForSplit(
                bluetoothName = displayBtName,
                mediaSinkName = mediaSinkName
            )
        }
    }

    fun enableSplitAudio(): RoutingActionResult {
        bluetoothMonitor.refresh()
        refreshState()

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            isSplitRequested = false
            refreshState("Requires Android 12+ for communication device routing.")
            return RoutingActionResult(false, "Requires Android 12 (API 31) or newer.")
        }

        if (!bluetoothMonitor.hasBluetoothConnectPermission()) {
            isSplitRequested = false
            refreshState("Grant Bluetooth Connect permission to route call audio.")
            return RoutingActionResult(false, "Bluetooth Connect permission required.")
        }

        val commDevices = runCatching { audioManager.availableCommunicationDevices }.getOrDefault(emptyList())
        val btComm = commDevices.firstOrNull { isBluetoothCommType(it.type) }
        if (btComm == null) {
            isSplitRequested = false
            refreshState("Connect a Bluetooth headset with Phone Calls (HFP/LE) enabled.")
            return RoutingActionResult(false, "No Bluetooth call headset detected.")
        }

        snapshotPreviousAudioIfNeeded()
        isSplitRequested = true

        val applied = runCatching { audioManager.setCommunicationDevice(btComm) }.getOrDefault(false)
        refreshState(
            if (applied) {
                val hasA2dp = bluetoothMonitor.profileState.value.a2dpConnected ||
                    audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                        .any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
                if (hasA2dp) {
                    "Call routed to ${btComm.productName}. Disable Media Audio (A2DP) in Bluetooth settings to send media to the phone speaker."
                } else {
                    "Split Audio active: calls on ${btComm.productName}, media on phone speaker."
                }
            } else {
                "Android declined setCommunicationDevice(). Check Bluetooth headset connection or OEM audio restrictions."
            }
        )
        return RoutingActionResult(
            success = applied,
            message = _routingState.value.lastStatusNote ?: ""
        )
    }

    fun disableSplitAudio(restorePrevious: Boolean): RoutingActionResult {
        isSplitRequested = false
        if (restorePrevious) {
            restorePreviousRouting()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { audioManager.clearCommunicationDevice() }
        }
        refreshState("Split Audio disabled.")
        return RoutingActionResult(true, "Split Audio disabled.")
    }

    fun routeCommunicationTo(route: AudioOutputRoute): RoutingActionResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            @Suppress("DEPRECATION")
            when (route) {
                AudioOutputRoute.SPEAKER -> audioManager.isSpeakerphoneOn = true
                AudioOutputRoute.EARPIECE -> audioManager.isSpeakerphoneOn = false
                else -> {}
            }
            refreshState("Switched call route to ${route.label}.")
            return RoutingActionResult(true, "Switched to ${route.label}")
        }

        val commDevices = runCatching { audioManager.availableCommunicationDevices }.getOrDefault(emptyList())
        val target = when (route) {
            AudioOutputRoute.BLUETOOTH -> commDevices.firstOrNull { isBluetoothCommType(it.type) }
            AudioOutputRoute.EARPIECE -> commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
            AudioOutputRoute.SPEAKER -> commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            AudioOutputRoute.WIRED_HEADSET -> commDevices.firstOrNull { isWiredType(it.type) }
        }

        if (target == null) {
            val msg = "${route.label} endpoint is not currently available."
            refreshState(msg)
            return RoutingActionResult(false, msg)
        }

        val applied = runCatching { audioManager.setCommunicationDevice(target) }.getOrDefault(false)
        if (route != AudioOutputRoute.BLUETOOTH) {
            isSplitRequested = false
        }
        val msg = if (applied) {
            "Call output routed to ${route.label}."
        } else {
            "System refused routing to ${route.label}."
        }
        refreshState(msg)
        return RoutingActionResult(applied, msg)
    }

    fun forcePrivacyEarpieceAndMute(): RoutingActionResult {
        isSplitRequested = false
        var routedToEarpiece = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val commDevices = runCatching { audioManager.availableCommunicationDevices }.getOrDefault(emptyList())
            val earpiece = commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
            if (earpiece != null) {
                routedToEarpiece = runCatching { audioManager.setCommunicationDevice(earpiece) }.getOrDefault(false)
            } else {
                runCatching { audioManager.clearCommunicationDevice() }
            }
        } else {
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = false
            routedToEarpiece = true
        }
        runCatching { audioManager.isMicrophoneMute = true }
        val note = if (routedToEarpiece) {
            "Privacy Guard: Bluetooth lost. Call moved to earpiece and microphone muted."
        } else {
            "Privacy Guard: Bluetooth lost. Microphone muted and communication routing cleared."
        }
        refreshState(note)
        return RoutingActionResult(true, note)
    }

    fun snapshotPreviousAudioIfNeeded() {
        if (hasSavedSnapshot) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            previousCommunicationDeviceId = runCatching { audioManager.communicationDevice?.id }.getOrNull()
        }
        @Suppress("DEPRECATION")
        previousWasSpeakerphoneOn = runCatching { audioManager.isSpeakerphoneOn }.getOrDefault(false)
        hasSavedSnapshot = true
    }

    fun restorePreviousRouting() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val prevId = previousCommunicationDeviceId
            if (hasSavedSnapshot && prevId != null) {
                val match = runCatching {
                    audioManager.availableCommunicationDevices.firstOrNull { it.id == prevId }
                }.getOrNull()
                if (match != null) {
                    runCatching { audioManager.setCommunicationDevice(match) }
                } else {
                    runCatching { audioManager.clearCommunicationDevice() }
                }
            } else {
                runCatching { audioManager.clearCommunicationDevice() }
            }
        } else if (hasSavedSnapshot) {
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = previousWasSpeakerphoneOn
        }
        hasSavedSnapshot = false
        previousCommunicationDeviceId = null
        refreshState()
    }

    fun setCallVolume(volume: Int) {
        val max = runCatching { audioManager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL) }.getOrDefault(7)
        val clamped = volume.coerceIn(0, max)
        runCatching { audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, clamped, 0) }
        refreshState()
    }

    fun setMediaVolume(volume: Int) {
        val max = runCatching { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(15)
        val clamped = volume.coerceIn(0, max)
        runCatching { audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, clamped, 0) }
        refreshState()
    }

    fun setMicrophoneMute(muted: Boolean) {
        runCatching { audioManager.isMicrophoneMute = muted }
        refreshState()
    }

    fun analyzeAudioFocusRestrictions(): String {
        val mode = audioModeToLabel(audioManager.mode)
        val a2dp = bluetoothMonitor.profileState.value.a2dpConnected
        return buildString {
            append("Current Audio Mode: $mode. ")
            append("During cellular calls, Android enforces AUDIOFOCUS_GAIN_TRANSIENT for Telecom, which may pause or duck some media players (such as YouTube) until playback is resumed manually. ")
            if (a2dp) {
                append("A2DP Media Audio is currently active on Bluetooth, so Android routes media streams to the headset rather than the phone speaker.")
            } else {
                append("Bluetooth A2DP is inactive, allowing media apps that support background playback to output directly to the phone loudspeaker.")
            }
        }
    }

    fun runLiveFeasibilityTest() {
        feasibilityJob?.cancel()
        feasibilityJob = engineScope.launch {
            try {
                refreshState()
                val snapshot = _routingState.value
                val btComm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching { audioManager.availableCommunicationDevices }.getOrDefault(emptyList())
                        .firstOrNull { isBluetoothCommType(it.type) }
                } else {
                    null
                }

                val targetCommLabel = btComm?.productName?.toString()?.takeIf { it.isNotBlank() }
                    ?: snapshot.activeCommunicationDevice?.name
                    ?: "Default Call Output"

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && btComm != null) {
                    runCatching { audioManager.setCommunicationDevice(btComm) }
                }

                _feasibilityTestState.value = FeasibilityTestState.PlayingCallTone(targetCommLabel)
                playSineTone(
                    frequencyHz = 440.0,
                    durationMs = 550,
                    usage = AudioAttributes.USAGE_VOICE_COMMUNICATION,
                    contentType = AudioAttributes.CONTENT_TYPE_SPEECH
                )

                delay(280)
                refreshState()

                val observedComm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching { audioManager.communicationDevice }
                        .getOrNull()
                        ?.let { "${it.productName} (${deviceTypeLabel(it.type)})" }
                        ?: targetCommLabel
                } else {
                    targetCommLabel
                }

                val observedMedia = _routingState.value.activeMediaOutputDevice?.let {
                    "${it.name} (${it.typeLabel})"
                } ?: "Phone Speaker"

                _feasibilityTestState.value = FeasibilityTestState.PlayingMediaTone(observedMedia)
                playSineTone(
                    frequencyHz = 660.0,
                    durationMs = 600,
                    usage = AudioAttributes.USAGE_MEDIA,
                    contentType = AudioAttributes.CONTENT_TYPE_MUSIC
                )

                val a2dpConflict = bluetoothMonitor.profileState.value.a2dpConnected ||
                    audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                        .any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }

                _feasibilityTestState.value = FeasibilityTestState.AwaitingUserVerification(
                    observedCommDevice = observedComm,
                    observedMediaSink = observedMedia,
                    a2dpConflictDetected = a2dpConflict
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _feasibilityTestState.value = FeasibilityTestState.Error(
                    e.message ?: "Unable to run audio hardware test."
                )
            }
        }
    }

    fun recordFeasibilityUserResult(heardSeparated: Boolean) {
        _feasibilityTestState.value = if (heardSeparated) {
            FeasibilityTestState.VerifiedSeparated(
                "Hardware split confirmed: Call tone played in Bluetooth earbuds while Media tone played on the phone loudspeaker."
            )
        } else {
            FeasibilityTestState.ConflictObserved(
                "Both streams played on the same output. Open Bluetooth device settings and disable Media Audio (A2DP) on your earbuds while keeping Phone Calls enabled."
            )
        }
    }

    fun resetFeasibilityTest() {
        feasibilityJob?.cancel()
        _feasibilityTestState.value = FeasibilityTestState.Idle
    }

    private suspend fun playSineTone(
        frequencyHz: Double,
        durationMs: Int,
        usage: Int,
        contentType: Int
    ) = withContext(Dispatchers.Default) {
        val sampleRate = 24000
        val numSamples = (sampleRate * durationMs) / 1000
        val samples = ShortArray(numSamples)
        val fadeSamples = (sampleRate * 0.04).toInt().coerceAtLeast(1)

        for (i in 0 until numSamples) {
            val envelope = when {
                i < fadeSamples -> i.toDouble() / fadeSamples
                i > numSamples - fadeSamples -> (numSamples - i).toDouble() / fadeSamples
                else -> 1.0
            }
            val angle = 2.0 * PI * i * frequencyHz / sampleRate
            samples[i] = (sin(angle) * envelope * 11000.0).toInt().toShort()
        }

        val attributes = AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(contentType)
            .build()

        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(samples.size * 2)

        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()

        try {
            track.write(samples, 0, samples.size)
            track.play()
            delay(durationMs.toLong() + 80L)
            runCatching { track.stop() }
        } finally {
            runCatching { track.release() }
        }
    }

    private fun inferFallbackCommunicationDevice(commDevices: List<AudioDeviceSummary>): AudioDeviceSummary? {
        @Suppress("DEPRECATION")
        return when {
            audioManager.isSpeakerphoneOn -> commDevices.firstOrNull { it.isBuiltInSpeaker }
            audioManager.isBluetoothScoOn -> commDevices.firstOrNull { it.isBluetooth }
            else -> commDevices.firstOrNull { it.isBuiltInEarpiece } ?: commDevices.firstOrNull()
        }
    }

    private fun AudioDeviceInfo.toSummary(isCommList: Boolean): AudioDeviceSummary {
        val rawName = productName?.toString()?.trim().orEmpty()
        val label = deviceTypeLabel(type)
        val displayName = when {
            type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Phone Loudspeaker"
            type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Phone Earpiece"
            rawName.isNotEmpty() -> rawName
            else -> label
        }
        return AudioDeviceSummary(
            id = id,
            name = displayName,
            type = type,
            typeLabel = label,
            isBluetooth = isBluetoothType(type),
            isCommunicationDevice = isCommList || isCommunicationCapable(type),
            isMediaOutput = isMediaSinkType(type),
            isBuiltInSpeaker = type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            isBuiltInEarpiece = type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
            isWiredHeadset = isWiredType(type)
        )
    }

    companion object {
        fun isBluetoothCommType(type: Int): Boolean {
            return type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }

        fun isBluetoothType(type: Int): Boolean {
            return type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
        }

        fun isWiredType(type: Int): Boolean {
            return type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                type == AudioDeviceInfo.TYPE_USB_DEVICE
        }

        fun isCommunicationCapable(type: Int): Boolean {
            return isBluetoothCommType(type) ||
                type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE ||
                type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                isWiredType(type)
        }

        fun isMediaSinkType(type: Int): Boolean {
            return type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                isWiredType(type) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
        }

        fun deviceTypeLabel(type: Int): String = when (type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth HFP (Calls)"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth A2DP (Media)"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Built-in Speaker"
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Built-in Earpiece"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired Headset"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired Headphones"
            AudioDeviceInfo.TYPE_USB_HEADSET -> "USB Headset"
            AudioDeviceInfo.TYPE_USB_DEVICE -> "USB Audio"
            else -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    when (type) {
                        AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE Audio"
                        AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Bluetooth LE Speaker"
                        else -> "Audio Output ($type)"
                    }
                } else {
                    "Audio Output ($type)"
                }
            }
        }

        fun audioModeToLabel(mode: Int): String = when (mode) {
            AudioManager.MODE_NORMAL -> "Normal"
            AudioManager.MODE_RINGTONE -> "Ringtone"
            AudioManager.MODE_IN_CALL -> "In Cellular Call"
            AudioManager.MODE_IN_COMMUNICATION -> "In VoIP / Communication"
            else -> "Mode ($mode)"
        }
    }
}
