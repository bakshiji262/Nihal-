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
import android.os.SystemClock
import android.view.KeyEvent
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
import kotlinx.coroutines.async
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
    private var lastMeasuredMediaRoutedLabel: String? = null
    private var oemHalBlockedMediaOnSpeaker: Boolean = false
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

    fun isInCallOrCommunicationMode(): Boolean {
        val mode = audioManager.mode
        return mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_IN_COMMUNICATION ||
            mode == AudioManager.MODE_RINGTONE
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

        val inCallMode = isInCallOrCommunicationMode()
        val compatibility = evaluateCompatibility(
            btProfile = btProfile,
            btCommDevice = btCommDevice,
            isA2dpActiveForMedia = isA2dpActiveForMedia,
            activeCommSummary = activeCommSummary,
            builtInSpeaker = builtInSpeaker,
            btName = resolvedBtSummary?.name ?: btCommDevice?.name,
            inCallMode = inCallMode
        )

        val callVol = runCatching { audioManager.getStreamVolume(AudioManager.STREAM_VOICE_CALL) }.getOrDefault(0)
        val callMax = runCatching { audioManager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL) }.getOrDefault(7).coerceAtLeast(1)
        val mediaVol = runCatching { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0)
        val mediaMax = runCatching { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(15).coerceAtLeast(1)
        val isMediaMuted = runCatching { audioManager.isStreamMute(AudioManager.STREAM_MUSIC) }.getOrDefault(false) || mediaVol == 0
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
            isMediaStreamMuted = isMediaMuted,
            isMicrophoneMuted = isMuted,
            isMediaPlaying = mediaPlaying,
            activeMediaSessionsCount = activeMediaPlaybackCount,
            audioModeLabel = audioModeToLabel(audioManager.mode),
            isInCallAudioMode = inCallMode,
            isBluetoothEnabled = btProfile.isAdapterEnabled,
            lastMeasuredMediaRoutedLabel = lastMeasuredMediaRoutedLabel,
            oemHalBlockedMediaOnSpeaker = oemHalBlockedMediaOnSpeaker,
            lastStatusNote = statusNote ?: _routingState.value.lastStatusNote
        )
    }

    private fun evaluateCompatibility(
        btProfile: BluetoothProfileState,
        btCommDevice: AudioDeviceSummary?,
        isA2dpActiveForMedia: Boolean,
        activeCommSummary: AudioDeviceSummary?,
        builtInSpeaker: AudioDeviceSummary?,
        btName: String?,
        inCallMode: Boolean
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
                detail = "Media Audio (A2DP) is still enabled on $displayBtName. Open Bluetooth settings -> tap your earbuds -> turn Media audio OFF while keeping Phone calls ON."
            )
        }

        if (oemHalBlockedMediaOnSpeaker) {
            return SplitCompatibilityStatus.OemHalRestricted(
                bluetoothName = displayBtName,
                detail = "Hardware test detected that this device's audio HAL blocks or redirects speaker media while a Bluetooth call channel is open. Some Vivo/Android ROMs restrict simultaneous cellular call + speaker media at the system DSP level."
            )
        }

        val commOnBt = activeCommSummary != null && isBluetoothCommType(activeCommSummary.type)
        return when {
            isSplitRequested && inCallMode && commOnBt -> SplitCompatibilityStatus.VerifiedSplitActive(
                bluetoothName = displayBtName,
                mediaSinkName = mediaSinkName
            )
            isSplitRequested && !inCallMode -> SplitCompatibilityStatus.ArmedForCall(
                bluetoothName = displayBtName,
                mediaSinkName = mediaSinkName
            )
            else -> SplitCompatibilityStatus.ReadyForSplit(
                bluetoothName = displayBtName,
                mediaSinkName = mediaSinkName
            )
        }
    }

    /**
     * Enables Split Audio safely without hijacking BT SCO during MODE_NORMAL.
     *
     * Holding setCommunicationDevice(btSco) outside an active call opens a Bluetooth SCO link
     * which causes Android/Vivo HALs to silence the phone loudspeaker or redirect media into mono SCO.
     * Therefore:
     * - When IDLE (MODE_NORMAL): arm Split Audio and release any stray communication lock so speaker media plays freely.
     * - When IN CALL: ensure call audio is on Bluetooth (without clobbering Telecom if already on BT) and unmute STREAM_MUSIC.
     */
    fun enableSplitAudio(isCallActive: Boolean = isInCallOrCommunicationMode()): RoutingActionResult {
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

        val hasA2dp = bluetoothMonitor.profileState.value.a2dpConnected ||
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }

        // Ensure media stream is unmuted so phone speaker is never left silently muted
        unmuteMediaStreamIfMuted(ensureAudibleLevel = false)

        if (!isCallActive) {
            // CRITICAL: Never hold BT SCO open when no call is active, or Android silences speaker media!
            runCatching { audioManager.clearCommunicationDevice() }
            val msg = if (hasA2dp) {
                "Split Audio armed. Turn OFF Media Audio (A2DP) for ${btComm.productName} in Bluetooth settings so media uses the phone speaker."
            } else {
                "Split Audio armed: phone speaker is active for media now, and calls will route to ${btComm.productName}."
            }
            refreshState(msg)
            return RoutingActionResult(true, msg)
        }

        // During an active call: only call setCommunicationDevice if Telecom isn't already on BT
        val currentComm = runCatching { audioManager.communicationDevice }.getOrNull()
        val alreadyOnBt = currentComm != null && isBluetoothCommType(currentComm.type)
        val applied = if (alreadyOnBt) {
            true
        } else {
            runCatching { audioManager.setCommunicationDevice(btComm) }.getOrDefault(false)
        }

        val msg = when {
            !applied -> "Android declined setCommunicationDevice(). Check Bluetooth connection or enable Full Dialer Mode."
            hasA2dp -> "Call on ${btComm.productName}, but Media Audio (A2DP) is still ON. Disable Media Audio in BT settings for speaker playback."
            else -> "Split Audio active: call on ${btComm.productName}, media stream unmuted for phone speaker. Tap Resume Media if your player paused."
        }
        refreshState(msg)
        return RoutingActionResult(applied, msg)
    }

    /**
     * Explicitly unmutes STREAM_MUSIC, clears any stray BT SCO lock when idle,
     * raises volume if stuck at 0, and dispatches MEDIA_PLAY so players paused
     * by Telecom's transient audio focus resume on the phone speaker.
     */
    fun unmuteAndResumeMedia(): RoutingActionResult {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !isInCallOrCommunicationMode()) {
            // Release any accidental SCO communication lock so speaker media isn't suppressed
            runCatching { audioManager.clearCommunicationDevice() }
        }

        unmuteMediaStreamIfMuted(ensureAudibleLevel = true)

        // Dispatch standard PLAY media key so YouTube/Instagram/Spotify resume after Telecom focus pause
        val now = SystemClock.uptimeMillis()
        runCatching {
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY, 0))
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY, 0))
        }

        val hasA2dp = bluetoothMonitor.profileState.value.a2dpConnected ||
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }

        val msg = when {
            hasA2dp -> "Media unmuted & play sent, but Bluetooth A2DP is still active — turn off Media Audio on earbuds to hear it on the phone speaker."
            isInCallOrCommunicationMode() -> "Media unmuted & Play signal sent for phone speaker. If still silent during a cellular call, run the Live Dual-Stream Test during the call to check if your phone's Audio HAL blocks speaker media in call mode."
            else -> "Media stream unmuted and playback resumed on phone speaker."
        }
        refreshState(msg)
        return RoutingActionResult(true, msg)
    }

    private fun unmuteMediaStreamIfMuted(ensureAudibleLevel: Boolean) {
        runCatching {
            audioManager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                AudioManager.ADJUST_UNMUTE,
                0
            )
            if (ensureAudibleLevel) {
                val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                if (current == 0) {
                    audioManager.setStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        (max * 0.45f).toInt().coerceAtLeast(1),
                        0
                    )
                }
            }
        }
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
            if (hasSavedSnapshot && prevId != null && isInCallOrCommunicationMode()) {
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
        runCatching {
            if (clamped > 0) {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            }
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, clamped, 0)
        }
        refreshState()
    }

    fun setMicrophoneMute(muted: Boolean) {
        runCatching { audioManager.isMicrophoneMute = muted }
        refreshState()
    }

    fun analyzeAudioFocusRestrictions(): String {
        val mode = audioModeToLabel(audioManager.mode)
        val a2dp = bluetoothMonitor.profileState.value.a2dpConnected
        val mediaMuted = runCatching { audioManager.isStreamMute(AudioManager.STREAM_MUSIC) }.getOrDefault(false)
        return buildString {
            append("Audio Mode: $mode. ")
            if (mediaMuted) {
                append("STREAM_MUSIC is currently MUTED by the system. ")
            }
            append("During cellular calls (MODE_IN_CALL), Telecom requests transient audio focus (pausing apps like YouTube/Spotify until resumed) AND many Android/Vivo audio HALs lock DSP output to a single route (routing media into BT SCO or silencing the phone speaker even when A2DP is off). ")
            if (a2dp) {
                append("Bluetooth A2DP is currently ON, so media is routed to your earbuds.")
            } else {
                append("Bluetooth A2DP is OFF. Run the Live Dual-Stream Test during an active call to measure the real hardware AudioTrack.routedDevice.")
            }
        }
    }

    /**
     * Real simultaneous dual-stream hardware test that reads AudioTrack.routedDevice
     * directly from Android's AudioFlinger instead of guessing!
     * Always clears any temporary communication device lock in finally{} so speaker media is never broken afterwards.
     */
    fun runLiveFeasibilityTest() {
        feasibilityJob?.cancel()
        feasibilityJob = engineScope.launch {
            val wasInCall = isInCallOrCommunicationMode()
            var appliedTemporaryBtComm = false
            try {
                refreshState()
                unmuteMediaStreamIfMuted(ensureAudibleLevel = true)

                val allOutputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
                val speakerDevice = allOutputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                val btComm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching { audioManager.availableCommunicationDevices }.getOrDefault(emptyList())
                        .firstOrNull { isBluetoothCommType(it.type) }
                } else {
                    null
                }

                // Only temporarily select BT comm if not already in a real call
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && btComm != null && !wasInCall) {
                    appliedTemporaryBtComm = runCatching {
                        audioManager.setCommunicationDevice(btComm)
                    }.getOrDefault(false)
                    delay(250)
                }

                _feasibilityTestState.value = FeasibilityTestState.RunningSimultaneousTest(
                    if (wasInCall) {
                        "Testing real media speaker routing DURING your active call..."
                    } else {
                        "Playing simultaneous 440Hz Call tone (BT) + 660Hz Media tone (Speaker)..."
                    }
                )

                // Run BOTH streams simultaneously and read the REAL AudioTrack.routedDevice!
                val callDeferred = async {
                    playAndMeasureRoutedDevice(
                        frequencyHz = 440.0,
                        durationMs = 900,
                        usage = AudioAttributes.USAGE_VOICE_COMMUNICATION,
                        contentType = AudioAttributes.CONTENT_TYPE_SPEECH,
                        preferredDevice = btComm
                    )
                }

                // Slight stagger so user clearly hears Tone 1 (low 440Hz) then Tone 2 (high 660Hz) overlapping
                delay(220)

                val defaultMediaDeferred = async {
                    playAndMeasureRoutedDevice(
                        frequencyHz = 660.0,
                        durationMs = 950,
                        usage = AudioAttributes.USAGE_MEDIA,
                        contentType = AudioAttributes.CONTENT_TYPE_MUSIC,
                        preferredDevice = null // Exact routing path used by YouTube, Instagram, music apps
                    )
                }

                val callRouted = callDeferred.await()
                val defaultMediaRouted = defaultMediaDeferred.await()

                // Also probe explicit setPreferredDevice(speaker) if default media didn't hit the speaker
                val explicitSpeakerRouted = if (defaultMediaRouted?.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER && speakerDevice != null) {
                    _feasibilityTestState.value = FeasibilityTestState.RunningSimultaneousTest(
                        "Default media went to ${describeDevice(defaultMediaRouted)}. Probing direct Speaker target..."
                    )
                    delay(120)
                    playAndMeasureRoutedDevice(
                        frequencyHz = 780.0,
                        durationMs = 700,
                        usage = AudioAttributes.USAGE_MEDIA,
                        contentType = AudioAttributes.CONTENT_TYPE_MUSIC,
                        preferredDevice = speakerDevice
                    )
                } else {
                    null
                }

                val a2dpConflict = bluetoothMonitor.profileState.value.a2dpConnected ||
                    allOutputs.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }

                val halForcedMediaToBt = defaultMediaRouted != null &&
                    isBluetoothType(defaultMediaRouted.type) &&
                    !a2dpConflict

                lastMeasuredMediaRoutedLabel = describeDevice(defaultMediaRouted)
                oemHalBlockedMediaOnSpeaker = halForcedMediaToBt

                _feasibilityTestState.value = FeasibilityTestState.AwaitingUserVerification(
                    actualCallRoutedDevice = describeDevice(callRouted),
                    actualMediaRoutedDevice = describeDevice(defaultMediaRouted),
                    explicitSpeakerRoutedDevice = explicitSpeakerRouted?.let { describeDevice(it) },
                    halForcedMediaToBluetooth = halForcedMediaToBt,
                    a2dpConflictDetected = a2dpConflict,
                    inCallModeDuringTest = wasInCall
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _feasibilityTestState.value = FeasibilityTestState.Error(
                    e.message ?: "Unable to run audio hardware test."
                )
            } finally {
                // CRITICAL: Always release temporary BT SCO lock after test if not in a real call!
                if (appliedTemporaryBtComm && !wasInCall && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching { audioManager.clearCommunicationDevice() }
                }
                refreshState()
            }
        }
    }

    fun recordFeasibilityUserResult(heardSeparated: Boolean) {
        val current = _feasibilityTestState.value as? FeasibilityTestState.AwaitingUserVerification
        if (heardSeparated) {
            oemHalBlockedMediaOnSpeaker = false
            _feasibilityTestState.value = FeasibilityTestState.VerifiedSeparated(
                "Hardware split verified: Call tone played in Bluetooth earbuds (${current?.actualCallRoutedDevice ?: "BT"}) while Media tone played on the phone loudspeaker (${current?.actualMediaRoutedDevice ?: "Speaker"})."
            )
        } else {
            val isHalLimit = current != null && !current.a2dpConflictDetected
            oemHalBlockedMediaOnSpeaker = isHalLimit
            _feasibilityTestState.value = FeasibilityTestState.ConflictObserved(
                summary = if (current?.a2dpConflictDetected == true) {
                    "Media Audio (A2DP) is still enabled on your earbuds. Open Bluetooth settings -> earbuds -> turn OFF Media audio, then re-test."
                } else {
                    "OEM Audio HAL Limitation confirmed: Even with A2DP OFF, this phone's audio hardware routed or silenced speaker media (${current?.actualMediaRoutedDevice ?: "Unknown"}) while the Bluetooth call channel was active. On Vivo / Android ROMs without system Separate App Sound, Android's low-level audio mixer does not permit independent loudspeaker media during an active Bluetooth cellular call without OEM/root support."
                },
                isOemHalLimitation = isHalLimit
            )
        }
        refreshState()
    }

    fun resetFeasibilityTest() {
        feasibilityJob?.cancel()
        oemHalBlockedMediaOnSpeaker = false
        _feasibilityTestState.value = FeasibilityTestState.Idle
        refreshState()
    }

    private suspend fun playAndMeasureRoutedDevice(
        frequencyHz: Double,
        durationMs: Int,
        usage: Int,
        contentType: Int,
        preferredDevice: AudioDeviceInfo?
    ): AudioDeviceInfo? = withContext(Dispatchers.Default) {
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
            samples[i] = (sin(angle) * envelope * 14000.0).toInt().toShort()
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

        var observedRoutedDevice: AudioDeviceInfo? = null
        try {
            if (preferredDevice != null) {
                track.preferredDevice = preferredDevice
            }
            track.write(samples, 0, samples.size)
            track.play()
            // Wait briefly for AudioFlinger to finalize hardware routing, then read real routedDevice
            delay(180L)
            observedRoutedDevice = runCatching { track.routedDevice }.getOrNull()
            val remaining = (durationMs.toLong() - 180L + 60L).coerceAtLeast(50L)
            delay(remaining)
            if (observedRoutedDevice == null) {
                observedRoutedDevice = runCatching { track.routedDevice }.getOrNull()
            }
            runCatching { track.stop() }
        } finally {
            runCatching { track.release() }
        }
        observedRoutedDevice
    }

    private fun describeDevice(device: AudioDeviceInfo?): String {
        if (device == null) return "Unknown / Muted"
        val name = device.productName?.toString()?.trim().orEmpty()
        val typeStr = deviceTypeLabel(device.type)
        return when {
            device.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Phone Loudspeaker ($typeStr)"
            device.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Phone Earpiece ($typeStr)"
            name.isNotEmpty() -> "$name ($typeStr)"
            else -> typeStr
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
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth HFP/SCO"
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
