package com.example.telecom

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.telecom.CallAudioState
import android.telecom.TelecomManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.example.audio.AudioRoutingEngine
import com.example.data.SettingsRepository
import com.example.model.AudioOutputRoute
import com.example.model.CallControlSource
import com.example.model.CallStateSnapshot
import com.example.model.CallStatus
import com.example.model.RoutingActionResult
import com.example.model.UserPreferences
import com.example.overlay.FloatingCallOverlayService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.Executor

interface InCallActionBridge {
    fun setCallMuted(muted: Boolean)
    fun setCallAudioRoute(route: AudioOutputRoute): Boolean
    fun disconnectActiveCall(): Boolean
    fun answerRingingCall(): Boolean
    fun rejectRingingCall(): Boolean
    fun toggleHold(): Boolean
}

class CallSessionCoordinator(
    private val context: Context,
    private val audioEngine: AudioRoutingEngine,
    private val settingsRepository: SettingsRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { command -> mainHandler.post(command) }
    private val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
    private val telephonyManager = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager

    private val _callState = MutableStateFlow(CallStateSnapshot())
    val callState: StateFlow<CallStateSnapshot> = _callState.asStateFlow()

    private val _preferences = MutableStateFlow(UserPreferences())
    val preferences: StateFlow<UserPreferences> = _preferences.asStateFlow()

    private var inCallBridge: InCallActionBridge? = null
    private var telephonyCallback: Any? = null
    private var phoneStateReceiverRegistered = false
    private var durationTickerJob: Job? = null
    private var callStartElapsedRealtime: Long = 0L
    private var autoEnabledForCurrentCall: Boolean = false
    private var lastTelephonyState: Int = TelephonyManager.CALL_STATE_IDLE
    private var started = false

    private val phoneStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == TelephonyManager.ACTION_PHONE_STATE_CHANGED) {
                val stateStr = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
                val mapped = when (stateStr) {
                    TelephonyManager.EXTRA_STATE_RINGING -> TelephonyManager.CALL_STATE_RINGING
                    TelephonyManager.EXTRA_STATE_OFFHOOK -> TelephonyManager.CALL_STATE_OFFHOOK
                    else -> TelephonyManager.CALL_STATE_IDLE
                }
                onCompanionCallStateChanged(mapped)
            }
        }
    }

    fun start() {
        if (started) return
        started = true

        scope.launch {
            settingsRepository.preferencesFlow.collectLatest { prefs ->
                _preferences.value = prefs
            }
        }

        scope.launch {
            audioEngine.bluetoothMonitor.unexpectedDisconnectEvents.collectLatest { deviceName ->
                handleUnexpectedBluetoothDisconnect(deviceName)
            }
        }

        scope.launch {
            audioEngine.bluetoothAudioRemovedEvents.collectLatest { deviceName ->
                handleUnexpectedBluetoothDisconnect(deviceName)
            }
        }

        // Observe live Android AudioManager mode changes (detects BOTH cellular MODE_IN_CALL
        // and WhatsApp/VoIP MODE_IN_COMMUNICATION even without READ_PHONE_STATE!)
        scope.launch {
            audioEngine.audioModeFlow.collectLatest { mode ->
                reconcileAudioModeForLiveCall(mode)
            }
        }

        scope.launch {
            audioEngine.routingState.collectLatest { routing ->
                val inferredRoute = when {
                    routing.activeCommunicationDevice?.isBluetooth == true -> AudioOutputRoute.BLUETOOTH
                    routing.activeCommunicationDevice?.isBuiltInSpeaker == true -> AudioOutputRoute.SPEAKER
                    routing.activeCommunicationDevice?.isWiredHeadset == true -> AudioOutputRoute.WIRED_HEADSET
                    else -> AudioOutputRoute.EARPIECE
                }
                if (inCallBridge == null) {
                    _callState.update { state ->
                        state.copy(
                            isMuted = routing.isMicrophoneMuted,
                            activeRoute = inferredRoute
                        )
                    }
                }
            }
        }

        registerCompanionTelephonyMonitor()
    }

    fun stop() {
        if (!started) return
        started = false
        stopDurationTicker()
        unregisterCompanionTelephonyMonitor()
    }

    fun refreshCompanionMonitor() {
        unregisterCompanionTelephonyMonitor()
        registerCompanionTelephonyMonitor()
        pollLiveCallStateNow()
    }

    fun onExternalPhoneStateBroadcast(telephonyState: Int) {
        onCompanionCallStateChanged(telephonyState)
    }

    /**
     * Starts the lightweight foreground monitoring service while SplitAudio is in the foreground
     * so Vivo Funtouch OS / Android 12–15 cannot kill the process or block floating overlay
     * attachment when a live call starts while using another app.
     */
    fun ensureMonitoringServiceRunning() {
        if (!Settings.canDrawOverlays(context)) return
        val intent = Intent(context, FloatingCallOverlayService::class.java).apply {
            action = if (_callState.value.isCallOngoing) {
                FloatingCallOverlayService.ACTION_SHOW_CALL
            } else {
                FloatingCallOverlayService.ACTION_START_MONITORING
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    fun stopMonitoringServiceIfNotInCall() {
        if (!_callState.value.isCallOngoing && !_callState.value.isOverlayPreviewMode) {
            stopOverlayService()
        }
    }

    @SuppressLint("MissingPermission")
    private fun registerCompanionTelephonyMonitor() {
        val hasReadPhone = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        val tm = telephonyManager ?: return
        if (!hasReadPhone) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (telephonyCallback == null) {
                val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) {
                        onCompanionCallStateChanged(state)
                    }
                }
                runCatching {
                    tm.registerTelephonyCallback(mainExecutor, cb)
                    telephonyCallback = cb
                }
            }
        } else if (!phoneStateReceiverRegistered) {
            val filter = IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
            ContextCompat.registerReceiver(
                context,
                phoneStateReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            phoneStateReceiverRegistered = true
        }
        pollLiveCallStateNow()
    }

    private fun unregisterCompanionTelephonyMonitor() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && telephonyCallback is TelephonyCallback) {
            runCatching {
                telephonyManager?.unregisterTelephonyCallback(telephonyCallback as TelephonyCallback)
            }
            telephonyCallback = null
        }
        if (phoneStateReceiverRegistered) {
            runCatching { context.unregisterReceiver(phoneStateReceiver) }
            phoneStateReceiverRegistered = false
        }
    }

    @SuppressLint("MissingPermission")
    fun pollLiveCallStateNow() {
        if (inCallBridge != null) return
        val mode = audioEngine.pollAudioModeNow()
        val hasReadPhone = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED

        val telecomInCall = if (hasReadPhone) {
            runCatching { telecomManager?.isInCall == true }.getOrDefault(false)
        } else {
            false
        }

        if (telecomInCall) {
            if (!_callState.value.isCallOngoing) {
                onCompanionCallStateChanged(TelephonyManager.CALL_STATE_OFFHOOK)
            }
        } else {
            reconcileAudioModeForLiveCall(mode)
        }
    }

    private fun reconcileAudioModeForLiveCall(mode: Int) {
        if (inCallBridge != null) return

        val modeStatus = when (mode) {
            AudioManager.MODE_RINGTONE -> CallStatus.RINGING
            AudioManager.MODE_IN_CALL -> CallStatus.ACTIVE
            AudioManager.MODE_IN_COMMUNICATION -> CallStatus.ACTIVE
            else -> CallStatus.IDLE
        }

        if (modeStatus != CallStatus.IDLE) {
            val previousOngoing = _callState.value.isCallOngoing
            val label = when (mode) {
                AudioManager.MODE_IN_COMMUNICATION -> "VoIP / App Call"
                AudioManager.MODE_RINGTONE -> "Incoming Call"
                else -> "Active Cellular Call"
            }
            if (_callState.value.status != modeStatus || !previousOngoing) {
                _callState.update { current ->
                    current.copy(
                        status = modeStatus,
                        callerDisplay = label,
                        controlSource = CallControlSource.COMPANION_TELECOM,
                        isOverlayPreviewMode = false
                    )
                }
                handleCallTransition(previousOngoing = previousOngoing, newStatus = modeStatus)
            }
        } else if (lastTelephonyState == TelephonyManager.CALL_STATE_IDLE && _callState.value.isCallOngoing) {
            // Audio mode returned to NORMAL and telephony is IDLE -> call ended
            _callState.update { current ->
                current.copy(
                    status = CallStatus.IDLE,
                    callerDisplay = "",
                    controlSource = CallControlSource.NONE,
                    privacyAlertActive = false,
                    privacyAlertMessage = null
                )
            }
            handleCallTransition(previousOngoing = true, newStatus = CallStatus.IDLE)
        }
    }

    private fun onCompanionCallStateChanged(telephonyState: Int) {
        lastTelephonyState = telephonyState
        if (inCallBridge != null) return

        val newStatus = when (telephonyState) {
            TelephonyManager.CALL_STATE_RINGING -> CallStatus.RINGING
            TelephonyManager.CALL_STATE_OFFHOOK -> CallStatus.ACTIVE
            else -> {
                // Only drop to IDLE if audio mode isn't still in VoIP/call
                if (audioEngine.isInCallOrCommunicationMode()) CallStatus.ACTIVE else CallStatus.IDLE
            }
        }

        val previousOngoing = _callState.value.isCallOngoing
        _callState.update { current ->
            current.copy(
                status = newStatus,
                callerDisplay = if (newStatus == CallStatus.IDLE) "" else "Active Cellular Call",
                controlSource = if (newStatus == CallStatus.IDLE) {
                    CallControlSource.NONE
                } else {
                    CallControlSource.COMPANION_TELECOM
                },
                privacyAlertActive = if (newStatus == CallStatus.IDLE) false else current.privacyAlertActive,
                privacyAlertMessage = if (newStatus == CallStatus.IDLE) null else current.privacyAlertMessage,
                isOverlayPreviewMode = if (newStatus != CallStatus.IDLE) false else current.isOverlayPreviewMode
            )
        }

        handleCallTransition(previousOngoing = previousOngoing, newStatus = newStatus)
    }

    // --- Opt-In InCallService Integration ---

    fun attachInCallService(bridge: InCallActionBridge) {
        inCallBridge = bridge
        _callState.update { it.copy(isInCallServiceBound = true) }
    }

    fun detachInCallService() {
        inCallBridge = null
        val wasOngoing = _callState.value.isCallOngoing
        _callState.update {
            it.copy(
                isInCallServiceBound = false,
                status = CallStatus.IDLE,
                callerDisplay = "",
                controlSource = CallControlSource.NONE,
                privacyAlertActive = false,
                privacyAlertMessage = null
            )
        }
        if (wasOngoing) {
            handleCallTransition(previousOngoing = true, newStatus = CallStatus.IDLE)
        }
    }

    fun updateFromInCallService(
        status: CallStatus,
        callerDisplay: String,
        canHold: Boolean
    ) {
        val previousOngoing = _callState.value.isCallOngoing
        _callState.update { current ->
            current.copy(
                status = status,
                callerDisplay = callerDisplay,
                controlSource = if (status == CallStatus.IDLE) {
                    CallControlSource.NONE
                } else {
                    CallControlSource.IN_CALL_SERVICE
                },
                isInCallServiceBound = true,
                canHold = canHold,
                privacyAlertActive = if (status == CallStatus.IDLE) false else current.privacyAlertActive,
                privacyAlertMessage = if (status == CallStatus.IDLE) null else current.privacyAlertMessage,
                isOverlayPreviewMode = if (status != CallStatus.IDLE) false else current.isOverlayPreviewMode
            )
        }
        handleCallTransition(previousOngoing = previousOngoing, newStatus = status)
    }

    @Suppress("DEPRECATION")
    fun updateCallAudioStateFromInCall(audioState: CallAudioState) {
        val route = when (audioState.route) {
            CallAudioState.ROUTE_BLUETOOTH -> AudioOutputRoute.BLUETOOTH
            CallAudioState.ROUTE_SPEAKER -> AudioOutputRoute.SPEAKER
            CallAudioState.ROUTE_WIRED_HEADSET -> AudioOutputRoute.WIRED_HEADSET
            else -> AudioOutputRoute.EARPIECE
        }
        _callState.update {
            it.copy(
                isMuted = audioState.isMuted,
                activeRoute = route
            )
        }
        audioEngine.refreshState()
    }

    // --- Call Lifecycle Automation ---

    private fun handleCallTransition(previousOngoing: Boolean, newStatus: CallStatus) {
        when {
            newStatus == CallStatus.ACTIVE -> {
                startDurationTickerIfNeeded()
                if (!previousOngoing || !autoEnabledForCurrentCall) {
                    applyAutoSplitOnCallStart()
                }
                startOverlayIfAllowed(previewMode = false)
            }
            newStatus == CallStatus.RINGING || newStatus == CallStatus.DIALING -> {
                startOverlayIfAllowed(previewMode = false)
            }
            newStatus == CallStatus.IDLE && previousOngoing -> {
                stopDurationTicker()
                autoEnabledForCurrentCall = false
                if (_preferences.value.restoreAudioOnCallEnd) {
                    audioEngine.restorePreviousRouting()
                } else {
                    audioEngine.refreshState()
                }
                // Keep lightweight standby monitoring if user still has Split Audio armed; otherwise stop
                if (!audioEngine.routingState.value.isSplitRequested) {
                    stopOverlayService()
                }
            }
        }
    }

    private fun applyAutoSplitOnCallStart() {
        val armedByUser = audioEngine.routingState.value.isSplitRequested
        if (!_preferences.value.autoEnableOnCall && !armedByUser) return
        val btAvailable = audioEngine.routingState.value.availableCommunicationDevices
            .any { AudioRoutingEngine.isBluetoothCommType(it.type) }
        if (btAvailable) {
            val result = audioEngine.enableSplitAudio(isCallActive = true)
            if (result.success) {
                autoEnabledForCurrentCall = true
                inCallBridge?.setCallAudioRoute(AudioOutputRoute.BLUETOOTH)
            }
        }
    }

    private fun handleUnexpectedBluetoothDisconnect(deviceName: String) {
        if (!_callState.value.isCallOngoing) return
        if (!_preferences.value.btDisconnectPrivacyGuard) return

        inCallBridge?.setCallAudioRoute(AudioOutputRoute.EARPIECE)
        inCallBridge?.setCallMuted(true)
        audioEngine.forcePrivacyEarpieceAndMute()

        _callState.update {
            it.copy(
                isMuted = true,
                activeRoute = AudioOutputRoute.EARPIECE,
                privacyAlertActive = true,
                privacyAlertMessage = "$deviceName disconnected. Call moved to earpiece & mic muted."
            )
        }
        startOverlayIfAllowed(previewMode = false)
    }

    fun dismissPrivacyAlert() {
        _callState.update {
            it.copy(privacyAlertActive = false, privacyAlertMessage = null)
        }
    }

    // --- Call Actions ---

    fun toggleMicrophoneMute(): RoutingActionResult {
        val nextMuted = !_callState.value.isMuted
        inCallBridge?.setCallMuted(nextMuted)
        audioEngine.setMicrophoneMute(nextMuted)
        _callState.update { it.copy(isMuted = nextMuted) }
        return RoutingActionResult(
            success = true,
            message = if (nextMuted) "Microphone muted." else "Microphone unmuted."
        )
    }

    fun unmuteAndResumeMedia(): RoutingActionResult {
        return audioEngine.unmuteAndResumeMedia()
    }

    fun switchCallOutput(route: AudioOutputRoute): RoutingActionResult {
        val bridgeSuccess = inCallBridge?.setCallAudioRoute(route) ?: false
        val engineResult = audioEngine.routeCommunicationTo(route)
        if (bridgeSuccess || engineResult.success) {
            _callState.update {
                it.copy(
                    activeRoute = route,
                    privacyAlertActive = false,
                    privacyAlertMessage = null
                )
            }
            return RoutingActionResult(true, "Call audio routed to ${route.label}.")
        }
        return engineResult
    }

    @SuppressLint("MissingPermission")
    fun endActiveCall(): RoutingActionResult {
        val bridge = inCallBridge
        if (bridge != null) {
            val ended = bridge.disconnectActiveCall()
            return RoutingActionResult(
                ended,
                if (ended) "Call ended." else "No active call to end."
            )
        }

        if (_callState.value.isOverlayPreviewMode) {
            stopOverlayPreview()
            return RoutingActionResult(true, "Closed floating bar preview.")
        }

        val hasAnswerPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ANSWER_PHONE_CALLS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            false
        }

        if (!hasAnswerPerm) {
            return RoutingActionResult(
                false,
                "Grant Answer Phone Calls permission (or enable Default Dialer mode) to end calls from SplitAudio."
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            @Suppress("DEPRECATION")
            val ended = runCatching { telecomManager?.endCall() == true }.getOrDefault(false)
            return RoutingActionResult(
                ended,
                if (ended) "Call ended." else "Android restricted ending this call. Enable Default Dialer mode in Settings for full Telecom control."
            )
        }

        return RoutingActionResult(false, "Ending calls requires Android 9+ or Default Dialer mode.")
    }

    fun answerIncomingCall(): Boolean = inCallBridge?.answerRingingCall() == true

    fun rejectIncomingCall(): Boolean = inCallBridge?.rejectRingingCall() == true

    fun toggleHold(): Boolean = inCallBridge?.toggleHold() == true

    // --- Floating Overlay Lifecycle ---

    fun startOverlayPreview(): RoutingActionResult {
        if (!Settings.canDrawOverlays(context)) {
            return RoutingActionResult(
                false,
                "Overlay permission is required to show the floating call bar."
            )
        }
        if (!_callState.value.isCallOngoing) {
            _callState.update { it.copy(isOverlayPreviewMode = true) }
        }
        startOverlayIfAllowed(previewMode = !_callState.value.isCallOngoing)
        return RoutingActionResult(true, "Floating call pill opened.")
    }

    fun stopOverlayPreview() {
        _callState.update { it.copy(isOverlayPreviewMode = false) }
        if (!_callState.value.isCallOngoing && !audioEngine.routingState.value.isSplitRequested) {
            stopOverlayService()
        }
    }

    private fun startOverlayIfAllowed(previewMode: Boolean) {
        if (!Settings.canDrawOverlays(context)) return
        if (!previewMode && !_preferences.value.showFloatingBarOnCall) return

        val intent = Intent(context, FloatingCallOverlayService::class.java).apply {
            action = if (previewMode) {
                FloatingCallOverlayService.ACTION_SHOW_PREVIEW
            } else {
                FloatingCallOverlayService.ACTION_SHOW_CALL
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    private fun stopOverlayService() {
        val intent = Intent(context, FloatingCallOverlayService::class.java).apply {
            action = FloatingCallOverlayService.ACTION_DISMISS
        }
        runCatching { context.stopService(intent) }
    }

    private fun startDurationTickerIfNeeded() {
        if (durationTickerJob?.isActive == true) return
        callStartElapsedRealtime = SystemClock.elapsedRealtime()
        durationTickerJob = scope.launch {
            while (isActive) {
                val elapsedSec = ((SystemClock.elapsedRealtime() - callStartElapsedRealtime) / 1000L)
                    .coerceAtLeast(0L)
                _callState.update { it.copy(durationSeconds = elapsedSec) }
                delay(1000L)
            }
        }
    }

    private fun stopDurationTicker() {
        durationTickerJob?.cancel()
        durationTickerJob = null
        callStartElapsedRealtime = 0L
        _callState.update { it.copy(durationSeconds = 0L) }
    }

    companion object {
        fun formatDuration(seconds: Long): String {
            val hrs = seconds / 3600
            val mins = (seconds % 3600) / 60
            val secs = seconds % 60
            return if (hrs > 0) {
                String.format("%02d:%02d:%02d", hrs, mins, secs)
            } else {
                String.format("%02d:%02d", mins, secs)
            }
        }
    }
}
