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

    private val _audioModeFlow = MutableStateFlow(audioManager.mode)
    val audioModeFlow: StateFlow<Int> = _audioModeFlow.asStateFlow()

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

    private val modeChangedListener: Any? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AudioManager.OnModeChangedListener { mode ->
                _audioModeFlow.value = mode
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
            val commListener = communicationDeviceListener
            if (commListener is AudioManager.OnCommunicationDeviceChangedListener) {
                runCatching {
                    audioManager.addOnCommunicationDeviceChangedListener(mainExecutor, commListener)
                }
            }
            val modeListener = modeChangedListener
            if (modeListener is AudioManager.OnModeChangedListener) {
                runCatching {
                    audioManager.addOnModeChangedListener(mainExecutor, modeListener)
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
            val commListener = communicationDeviceListener
            if (commListener is AudioManager.OnCommunicationDeviceChangedListener) {
                runCatching {
                    audioManager.removeOnCommunicationDeviceChangedListener(commListener)
                }
            }
            val modeListener = modeChangedListener
            if (modeListener is AudioManager.OnModeChangedListener) {
                runCatching {
                    audioManager.removeOnModeChangedListener(modeListener)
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

    fun pollAudioModeNow(): Int {
        val mode = audioManager.mode
        if (_audioModeFlow.value != mode) {
            _audioModeFlow.value = mode
            refreshState()
        }
        return mode
    }

    fun isInCallOrCommunicationMode(): Boolean {
        val mode = audioManager.mode
        return mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_IN_COMMUNICATION ||
            mode == AudioManager.MODE_RINGTONE
    }

    fun refreshState(statusNote: String? = null) {
        val currentMode = audioManager.mode
        if (_audioModeFlow.value != currentMode) {
            _audioModeFlow.value = currentMode
        }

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
            ?: inferFallbackCommunicationDevice(commSummaries, btProfile)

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
            audioModeLabel = audioModeToLabel(currentMode),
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
                detail = "Hardware test during active call confirmed that this device's Audio HAL blocks or redirects speaker media while a cellular call is active. Check Vivo Sound & Vibration -> Multi-app sound / Separate app sound if available."
            )
        }

        val commOnBt = (activeCommSummary != null && isBluetoothCommType(activeCommSummary.type)) ||
            (inCallMode && btProfile.hfpConnected)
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
     * Enables/arms Split Audio safely without clobbering cellular Telecom SCO or hijacking speaker media.
     * - When IDLE (MODE_NORMAL): arms Split Audio and clears any stray communication device lock.
     * - When IN CALL: unmutes STREAM_MUSIC; avoids calling setCommunicationDevice(btSco) redundantly
     *   during cellular MODE_IN_CALL when Telecom already routes voice to BT HFP (preventing a
     *   conflicting SCO session that silences speaker media on Qualcomm/MediaTek/Vivo HALs).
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

        unmuteMediaStreamIfMuted(ensureAudibleLevel = false)

        if (!isCallActive) {
            runCatching { audioManager.clearCommunicationDevice() }
            val msg = if (hasA2dp) {
                "Split Audio armed & call monitor active. Turn OFF Media Audio (A2DP) on ${btComm.productName} so media plays on the phone speaker."
            } else {
                "Split Audio armed & call monitor active. Floating pill will appear automatically when a call starts."
            }
            refreshState(msg)
            return RoutingActionResult(true, msg)
        }

        // During an active call: if cellular Telecom already has BT HFP connected and commDevice
        // isn't stuck on Speaker/Earpiece, DO NOT force a second SCO session via AudioManager!
        val currentComm = runCatching { audioManager.communicationDevice }.getOrNull()
        val stuckOnPhoneHardware = currentComm != null &&
            (currentComm.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                currentComm.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
        val isCellularMode = audioManager.mode == AudioManager.MODE_IN_CALL

        val applied = if (isCellularMode && !stuckOnPhoneHardware) {
            true
        } else if (currentComm != null && isBluetoothCommType(currentComm.type)) {
            true
        } else {
            runCatching { audioManager.setCommunicationDevice(btComm) }.getOrDefault(false)
        }

        val msg = when {
            !applied -> "System declined setCommunicationDevice(). Enable Full Dialer Mode in Settings for direct Telecom routing."
            hasA2dp -> "Call on ${btComm.productName}, but Media Audio (A2DP) is ON. Disable Media Audio in BT settings for speaker media."
            else -> "Split Audio active on ${btComm.productName}. Tap Unmute & Resume if your video/music app paused."
        }
        refreshState(msg)
        return RoutingActionResult(applied, msg)
    }

    /**
     * Unmutes STREAM_MUSIC, clears stray SCO lock if idle, raises volume if 0,
     * sends MEDIA_PLAY to resume paused apps, and probes real speaker routing if in a call.
     */
    fun unmuteAndResumeMedia(): RoutingActionResult {
        val inCall = isInCallOrCommunicationMode()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !inCall) {
            runCatching { audioManager.clearCommunicationDevice() }
        }

        unmuteMediaStreamIfMuted(ensureAudibleLevel = true)

        val now = SystemClock.uptimeMillis()
        runCatching {
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY, 0))
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY, 0))
        }

        val hasA2dp = bluetoothMonitor.profileState.value.a2dpConnected ||
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }

        if (inCall && !hasA2dp) {
            // Probe actual real hardware routing right now during the active call!
            engineScope.launch {
                val routed = playAndMeasureRoutedDevice(
                    frequencyHz = 660.0,
                    durationMs = 260,
                    usage = AudioAttributes.USAGE_MEDIA,
                    contentType = AudioAttributes.CONTENT_TYPE_MUSIC,
                    preferredDevice = null
                )
                val routedLabel = describeDevice(routed)
                lastMeasuredMediaRoutedLabel = routedLabel
                if (routed != null && routed.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                    oemHalBlockedMediaOnSpeaker = false
                    refreshState("Speaker media IS active ($routedLabel). Play signal sent to your media app.")
                } else {
                    oemHalBlockedMediaOnSpeaker = true
                    refreshState("Hardware Blocked in Call: Android routed media to $routedLabel during MODE_IN_CALL. Your phone's Audio HAL restricts loudspeaker media during cellular calls.")
                }
            }
        }

        val msg = when {
            hasA2dp -> "Media unmuted, but Bluetooth A2DP is still ON — disable Media Audio on earbuds to use the phone speaker."
            inCall -> "Unmuted media & sent Play. Measuring live speaker routing during your call..."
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
                        (max * 0.5f).toInt().coerceAtLeast(1),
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
            append("Why test tones can work while idle but fail during real calls: In MODE_NORMAL (idle), Android lets speaker media play freely. Once a real cellular call starts (MODE_IN_CALL), Telecom takes audio focus AND many Android/Vivo Audio HALs lock the audio DSP to the Bluetooth call route, silencing or redirecting speaker media even with A2DP OFF. ")
            if (a2dp) {
                append("Bluetooth A2DP is currently ON, so media goes to your earbuds.")
            } else {
                append("Bluetooth A2DP is OFF. Run the Simultaneous Dual-Stream Test DURING an active call to measure the true hardware AudioTrack.routedDevice.")
            }
        }
    }

    /**
     * Real simultaneous dual-stream hardware test that measures AudioTrack.routedDevice directly.
     * Clearly reports whether the test ran in IDLE (MODE_NORMAL) or DURING A REAL CALL (MODE_IN_CALL).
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

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && btComm != null && !wasInCall) {
                    appliedTemporaryBtComm = runCatching {
                        audioManager.setCommunicationDevice(btComm)
                    }.getOrDefault(false)
                    delay(250)
                }

                _feasibilityTestState.value = FeasibilityTestState.RunningSimultaneousTest(
                    if (wasInCall) {
                        "ACTIVE CALL TEST: Playing real media tone on speaker during MODE_IN_CALL..."
                    } else {
                        "IDLE TEST: Playing 440Hz Call tone (BT) + 660Hz Media tone (Speaker)..."
                    }
                )

                val callDeferred = async {
                    playAndMeasureRoutedDevice(
                        frequencyHz = 440.0,
                        durationMs = 850,
                        usage = AudioAttributes.USAGE_VOICE_COMMUNICATION,
                        contentType = AudioAttributes.CONTENT_TYPE_SPEECH,
                        preferredDevice = btComm
                    )
                }

                delay(220)

                val defaultMediaDeferred = async {
                    playAndMeasureRoutedDevice(
                        frequencyHz = 660.0,
                        durationMs = 950,
                        usage = AudioAttributes.USAGE_MEDIA,
                        contentType = AudioAttributes.CONTENT_TYPE_MUSIC,
                        preferredDevice = null
                    )
                }

                val callRouted = callDeferred.await()
                val defaultMediaRouted = defaultMediaDeferred.await()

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
                if (wasInCall) {
                    oemHalBlockedMediaOnSpeaker = halForcedMediaToBt ||
                        (defaultMediaRouted?.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER && !a2dpConflict)
                }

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
                if (appliedTemporaryBtComm && !wasInCall && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching { audioManager.clearCommunicationDevice() }
                }
                refreshState()
            }
        }
    }

    fun recordFeasibilityUserResult(heardSeparated: Boolean) {
        val current = _feasibilityTestState.value as? FeasibilityTestState.AwaitingUserVerification
        val duringCall = current?.inCallModeDuringTest == true
        if (heardSeparated) {
            if (duringCall) {
                oemHalBlockedMediaOnSpeaker = false
                _feasibilityTestState.value = FeasibilityTestState.VerifiedSeparated(
                    summary = "Verified DURING active call! Call routed to ${current?.actualCallRoutedDevice ?: "Bluetooth"} while media played on ${current?.actualMediaRoutedDevice ?: "Phone Speaker"}. If YouTube/Instagram pauses when a call starts, tap Unmute & Resume in the floating bar.",
                    verifiedDuringActiveCall = true
                )
            } else {
                _feasibilityTestState.value = FeasibilityTestState.VerifiedSeparated(
                    summary = "Idle test passed (${current?.actualMediaRoutedDevice ?: "Phone Speaker"}), NOT yet tested in a live call. Start a phone call and re-run this test DURING the call — some Vivo/Android phones allow speaker media while idle but block it once MODE_IN_CALL begins.",
                    verifiedDuringActiveCall = false
                )
            }
        } else {
            val isHalLimit = current != null && !current.a2dpConflictDetected
            oemHalBlockedMediaOnSpeaker = isHalLimit
            _feasibilityTestState.value = FeasibilityTestState.ConflictObserved(
                summary = if (current?.a2dpConflictDetected == true) {
                    "Media Audio (A2DP) is still ON for your earbuds. Open Bluetooth settings -> earbuds -> turn OFF Media audio, then re-test."
                } else {
                    "Hardware / OEM Audio HAL Restriction Confirmed: Even with Bluetooth Media Audio (A2DP) OFF, this phone's audio DSP did not output speaker media during the call (${current?.actualMediaRoutedDevice ?: "silenced/BT"}). On Vivo Funtouch OS / Android phones without an OS-level Separate App Sound / Multi-app Audio feature, Android's low-level AudioPolicyManager prevents third-party apps from forcing speaker media during an active cellular call without root."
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
            delay(150L)
            observedRoutedDevice = runCatching { track.routedDevice }.getOrNull()
            val remaining = (durationMs.toLong() - 150L + 50L).coerceAtLeast(50L)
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

    private fun inferFallbackCommunicationDevice(
        commDevices: List<AudioDeviceSummary>,
        btProfile: BluetoothProfileState
    ): AudioDeviceSummary? {
        @Suppress("DEPRECATION")
        return when {
            audioManager.isSpeakerphoneOn -> commDevices.firstOrNull { it.isBuiltInSpeaker }
            audioManager.isBluetoothScoOn || btProfile.hfpConnected -> commDevices.firstOrNull { it.isBluetooth }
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
