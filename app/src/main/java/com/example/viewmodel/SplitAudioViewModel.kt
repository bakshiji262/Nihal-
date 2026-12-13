package com.example.viewmodel

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.SplitAudioApplication
import com.example.model.AppThemeMode
import com.example.model.AudioOutputRoute
import com.example.model.AudioRoutingSnapshot
import com.example.model.CallStateSnapshot
import com.example.model.DiagnosticReport
import com.example.model.FeasibilityTestState
import com.example.model.PermissionSnapshot
import com.example.model.SplitCompatibilityStatus
import com.example.model.UserPreferences
import com.example.telecom.PermissionChecker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SplitAudioViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as SplitAudioApplication
    private val audioEngine = app.audioRoutingEngine
    private val callCoordinator = app.callCoordinator
    private val settingsRepo = app.settingsRepository

    val routingState: StateFlow<AudioRoutingSnapshot> = audioEngine.routingState
    val callState: StateFlow<CallStateSnapshot> = callCoordinator.callState
    val feasibilityTestState: StateFlow<FeasibilityTestState> = audioEngine.feasibilityTestState

    val preferences: StateFlow<UserPreferences> = settingsRepo.preferencesFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = UserPreferences()
    )

    private val _permissions = MutableStateFlow(PermissionChecker.snapshot(application))
    val permissions: StateFlow<PermissionSnapshot> = _permissions.asStateFlow()

    private val _statusBannerMessage = MutableStateFlow<String?>(null)
    val statusBannerMessage: StateFlow<String?> = _statusBannerMessage.asStateFlow()

    val diagnosticReport: StateFlow<DiagnosticReport> = combine(
        routingState,
        audioEngine.bluetoothMonitor.profileState,
        permissions
    ) { routing, btProfile, perms ->
        buildDiagnosticReport(routing, btProfile.hfpConnected, btProfile.a2dpConnected, btProfile.leAudioConnected, perms)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = buildDiagnosticReport(
            routingState.value,
            audioEngine.bluetoothMonitor.profileState.value.hfpConnected,
            audioEngine.bluetoothMonitor.profileState.value.a2dpConnected,
            audioEngine.bluetoothMonitor.profileState.value.leAudioConnected,
            _permissions.value
        )
    )

    fun refreshAll() {
        _permissions.value = PermissionChecker.snapshot(app)
        audioEngine.bluetoothMonitor.refresh()
        audioEngine.refreshState()
        callCoordinator.refreshCompanionMonitor()
        if (routingState.value.isSplitRequested && preferences.value.showFloatingBarOnCall) {
            callCoordinator.ensureMonitoringServiceRunning()
        }
    }

    fun clearStatusMessage() {
        _statusBannerMessage.value = null
    }

    fun toggleSplitAudio(enable: Boolean) {
        val result = if (enable) {
            val res = audioEngine.enableSplitAudio(
                isCallActive = callState.value.isCallOngoing || audioEngine.isInCallOrCommunicationMode()
            )
            if (res.success && preferences.value.showFloatingBarOnCall) {
                callCoordinator.ensureMonitoringServiceRunning()
            }
            res
        } else {
            val res = audioEngine.disableSplitAudio(restorePrevious = preferences.value.restoreAudioOnCallEnd)
            callCoordinator.stopMonitoringServiceIfNotInCall()
            res
        }
        if (result.message.isNotBlank()) {
            _statusBannerMessage.value = result.message
        }
    }

    fun unmuteAndResumeMedia() {
        val result = callCoordinator.unmuteAndResumeMedia()
        if (result.message.isNotBlank()) {
            _statusBannerMessage.value = result.message
        }
    }

    fun setCallVolume(volume: Int) {
        audioEngine.setCallVolume(volume)
    }

    fun setMediaVolume(volume: Int) {
        audioEngine.setMediaVolume(volume)
    }

    fun toggleMicrophoneMute() {
        val result = callCoordinator.toggleMicrophoneMute()
        if (!result.success) {
            _statusBannerMessage.value = result.message
        }
    }

    fun selectCallOutput(route: AudioOutputRoute) {
        val result = callCoordinator.switchCallOutput(route)
        _statusBannerMessage.value = result.message
    }

    fun endActiveCall() {
        val result = callCoordinator.endActiveCall()
        _statusBannerMessage.value = result.message
    }

    fun dismissPrivacyAlert() {
        callCoordinator.dismissPrivacyAlert()
    }

    fun startOverlayPreview() {
        val result = callCoordinator.startOverlayPreview()
        _statusBannerMessage.value = result.message
    }

    fun stopOverlayPreview() {
        callCoordinator.stopOverlayPreview()
    }

    fun runFeasibilityTest() {
        audioEngine.runLiveFeasibilityTest()
    }

    fun recordFeasibilityResult(heardSeparated: Boolean) {
        audioEngine.recordFeasibilityUserResult(heardSeparated)
    }

    fun resetFeasibilityTest() {
        audioEngine.resetFeasibilityTest()
    }

    // --- Settings Persistence ---

    fun setAutoEnableOnCall(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setAutoEnableOnCall(enabled) }
    }

    fun setRestoreAudioOnCallEnd(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setRestoreAudioOnCallEnd(enabled) }
    }

    fun setBtDisconnectPrivacyGuard(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setBtDisconnectPrivacyGuard(enabled) }
    }

    fun setConfirmBeforeEndCall(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setConfirmBeforeEndCall(enabled) }
    }

    fun setShowFloatingBarOnCall(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setShowFloatingBarOnCall(enabled) }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch { settingsRepo.setThemeMode(mode) }
    }

    private fun buildDiagnosticReport(
        routing: AudioRoutingSnapshot,
        hfpConnected: Boolean,
        a2dpConnected: Boolean,
        leAudioConnected: Boolean,
        perms: PermissionSnapshot
    ): DiagnosticReport {
        val manufacturer = Build.MANUFACTURER.orEmpty()
        val model = Build.MODEL.orEmpty()
        val display = Build.DISPLAY.orEmpty()
        val isVivo = manufacturer.equals("vivo", ignoreCase = true) ||
            manufacturer.equals("iqoo", ignoreCase = true) ||
            display.contains("funtouch", ignoreCase = true) ||
            display.contains("originos", ignoreCase = true)

        val oemNote = if (isVivo) {
            "Vivo / Funtouch OS detected. For reliable dual audio, open Bluetooth settings -> tap the gear icon next to your earbuds -> keep 'Phone calls' ON and switch 'Media audio' OFF. Also allow SplitAudio in Background Power Consumption & Floating Window permissions."
        } else {
            "Standard Android ${Build.VERSION.RELEASE} ($manufacturer). Android routes media to Bluetooth A2DP whenever active. To keep media on the phone speaker while calls stay on earbuds, disable 'Media audio' inside your headset's Bluetooth device settings."
        }

        val (verdict, explanation) = when (val status = routing.compatibilityStatus) {
            is SplitCompatibilityStatus.VerifiedSplitActive -> {
                "Split Active (In Call)" to
                    "Call audio is on ${status.bluetoothName} while A2DP is off for ${status.mediaSinkName}. Run the Live Dual-Stream Test during your call to confirm whether your phone's Audio HAL permits simultaneous speaker output."
            }
            is SplitCompatibilityStatus.ArmedForCall -> {
                "Armed — Speaker Active for Media" to
                    "Phone speaker (${status.mediaSinkName}) is free for media now (BT SCO not held while idle). Calls will route to ${status.bluetoothName}."
            }
            is SplitCompatibilityStatus.ReadyForSplit -> {
                "Compatible — Ready to Arm" to
                    "${status.bluetoothName} is connected for Phone Calls without claiming A2DP Media Audio. Media outputs to ${status.mediaSinkName}."
            }
            is SplitCompatibilityStatus.A2dpMediaConflict -> {
                "Partial — A2DP Media Conflict" to status.detail
            }
            is SplitCompatibilityStatus.OemHalRestricted -> {
                "Restricted — OEM Audio HAL Limitation" to status.detail
            }
            is SplitCompatibilityStatus.NoBluetoothHeadset -> {
                "Waiting for Bluetooth Headset" to
                    "Connect Bluetooth earbuds or a headset supporting Hands-Free (HFP) or LE Audio to verify dual-stream routing."
            }
            is SplitCompatibilityStatus.PermissionRequired -> {
                "Permission Required" to
                    "Grant ${status.missingPermissionLabel} permission so SplitAudio can inspect real Bluetooth audio profiles."
            }
            is SplitCompatibilityStatus.ApiUnsupported -> {
                "OS Version Restricted" to status.reason
            }
        }

        return DiagnosticReport(
            androidVersionLabel = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            apiLevel = Build.VERSION.SDK_INT,
            deviceManufacturer = manufacturer.ifBlank { "Unknown" },
            deviceModel = model.ifBlank { "Unknown" },
            oemProfileNote = oemNote,
            isVivoOrFuntouch = isVivo,
            supportsSetCommunicationDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
            supportsAudioDeviceCallback = true,
            supportsAudioPlaybackCallback = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O,
            supportsLeAudioApi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
            bluetoothEnabled = routing.isBluetoothEnabled,
            hfpConnected = hfpConnected,
            a2dpConnected = a2dpConnected,
            leAudioConnected = leAudioConnected,
            connectedHeadsetName = routing.connectedBluetoothDevice?.name,
            audioFocusAnalysis = audioEngine.analyzeAudioFocusRestrictions(),
            compatibilityVerdict = verdict,
            compatibilityExplanation = explanation,
            compatibilityStatus = routing.compatibilityStatus,
            outputDevices = routing.allOutputDevices,
            communicationDevices = routing.availableCommunicationDevices,
            permissions = perms
        )
    }
}
