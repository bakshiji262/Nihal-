package com.example.model

enum class AppThemeMode(val label: String) {
    SYSTEM("System"),
    OLED_DARK("OLED Black"),
    CLEAN_LIGHT("Clean White")
}

data class UserPreferences(
    val autoEnableOnCall: Boolean = true,
    val restoreAudioOnCallEnd: Boolean = true,
    val btDisconnectPrivacyGuard: Boolean = true,
    val confirmBeforeEndCall: Boolean = true,
    val showFloatingBarOnCall: Boolean = true,
    val themeMode: AppThemeMode = AppThemeMode.OLED_DARK
)

data class BluetoothDeviceSummary(
    val name: String,
    val addressMasked: String,
    val hasHfpCalls: Boolean,
    val hasA2dpMedia: Boolean,
    val hasLeAudio: Boolean,
    val isConnected: Boolean
)

data class AudioDeviceSummary(
    val id: Int,
    val name: String,
    val type: Int,
    val typeLabel: String,
    val isBluetooth: Boolean,
    val isCommunicationDevice: Boolean,
    val isMediaOutput: Boolean,
    val isBuiltInSpeaker: Boolean,
    val isBuiltInEarpiece: Boolean,
    val isWiredHeadset: Boolean
)

enum class AudioOutputRoute(val label: String) {
    BLUETOOTH("Bluetooth"),
    EARPIECE("Earpiece"),
    SPEAKER("Speaker"),
    WIRED_HEADSET("Wired")
}

sealed interface SplitCompatibilityStatus {
    data class VerifiedSplitActive(
        val bluetoothName: String,
        val mediaSinkName: String
    ) : SplitCompatibilityStatus

    data class ArmedForCall(
        val bluetoothName: String,
        val mediaSinkName: String
    ) : SplitCompatibilityStatus

    data class ReadyForSplit(
        val bluetoothName: String,
        val mediaSinkName: String
    ) : SplitCompatibilityStatus

    data class A2dpMediaConflict(
        val bluetoothName: String,
        val detail: String
    ) : SplitCompatibilityStatus

    data class OemHalRestricted(
        val bluetoothName: String,
        val detail: String
    ) : SplitCompatibilityStatus

    data object NoBluetoothHeadset : SplitCompatibilityStatus

    data class PermissionRequired(
        val missingPermissionLabel: String
    ) : SplitCompatibilityStatus

    data class ApiUnsupported(
        val reason: String
    ) : SplitCompatibilityStatus
}

sealed interface FeasibilityTestState {
    data object Idle : FeasibilityTestState
    data class RunningSimultaneousTest(val stepDescription: String) : FeasibilityTestState
    data class AwaitingUserVerification(
        val actualCallRoutedDevice: String,
        val actualMediaRoutedDevice: String,
        val explicitSpeakerRoutedDevice: String?,
        val halForcedMediaToBluetooth: Boolean,
        val a2dpConflictDetected: Boolean,
        val inCallModeDuringTest: Boolean
    ) : FeasibilityTestState
    data class VerifiedSeparated(
        val summary: String,
        val verifiedDuringActiveCall: Boolean = false
    ) : FeasibilityTestState
    data class ConflictObserved(
        val summary: String,
        val isOemHalLimitation: Boolean = false
    ) : FeasibilityTestState
    data class Error(val message: String) : FeasibilityTestState
}

data class RoutingActionResult(
    val success: Boolean,
    val message: String
)

data class AudioRoutingSnapshot(
    val isSplitRequested: Boolean = false,
    val compatibilityStatus: SplitCompatibilityStatus = SplitCompatibilityStatus.NoBluetoothHeadset,
    val connectedBluetoothDevice: BluetoothDeviceSummary? = null,
    val activeCommunicationDevice: AudioDeviceSummary? = null,
    val activeMediaOutputDevice: AudioDeviceSummary? = null,
    val availableCommunicationDevices: List<AudioDeviceSummary> = emptyList(),
    val allOutputDevices: List<AudioDeviceSummary> = emptyList(),
    val callVolume: Int = 0,
    val callMaxVolume: Int = 7,
    val mediaVolume: Int = 0,
    val mediaMaxVolume: Int = 15,
    val isMediaStreamMuted: Boolean = false,
    val isMicrophoneMuted: Boolean = false,
    val isMediaPlaying: Boolean = false,
    val activeMediaSessionsCount: Int = 0,
    val audioModeLabel: String = "Normal",
    val isInCallAudioMode: Boolean = false,
    val isBluetoothEnabled: Boolean = false,
    val lastMeasuredMediaRoutedLabel: String? = null,
    val oemHalBlockedMediaOnSpeaker: Boolean = false,
    val lastStatusNote: String? = null
)

enum class CallStatus(val label: String) {
    IDLE("No Active Call"),
    RINGING("Incoming Call"),
    DIALING("Dialing"),
    ACTIVE("Active Call"),
    HOLDING("On Hold"),
    DISCONNECTING("Ending Call")
}

enum class CallControlSource(val label: String) {
    NONE("Standby"),
    COMPANION_TELECOM("Companion Telecom API"),
    IN_CALL_SERVICE("Default Dialer (InCallService)")
}

data class CallStateSnapshot(
    val status: CallStatus = CallStatus.IDLE,
    val callerDisplay: String = "",
    val durationSeconds: Long = 0L,
    val controlSource: CallControlSource = CallControlSource.NONE,
    val isInCallServiceBound: Boolean = false,
    val isMuted: Boolean = false,
    val activeRoute: AudioOutputRoute = AudioOutputRoute.EARPIECE,
    val canHold: Boolean = false,
    val privacyAlertActive: Boolean = false,
    val privacyAlertMessage: String? = null,
    val isOverlayPreviewMode: Boolean = false
) {
    val isCallOngoing: Boolean
        get() = status == CallStatus.RINGING ||
            status == CallStatus.DIALING ||
            status == CallStatus.ACTIVE ||
            status == CallStatus.HOLDING
}

data class PermissionSnapshot(
    val bluetoothConnectGranted: Boolean = false,
    val readPhoneStateGranted: Boolean = false,
    val answerPhoneCallsGranted: Boolean = false,
    val callPhoneGranted: Boolean = false,
    val postNotificationsGranted: Boolean = true,
    val overlayGranted: Boolean = false,
    val isDefaultDialer: Boolean = false
)

data class DiagnosticReport(
    val androidVersionLabel: String = "",
    val apiLevel: Int = 0,
    val deviceManufacturer: String = "",
    val deviceModel: String = "",
    val oemProfileNote: String = "",
    val isVivoOrFuntouch: Boolean = false,
    val supportsSetCommunicationDevice: Boolean = false,
    val supportsAudioDeviceCallback: Boolean = true,
    val supportsAudioPlaybackCallback: Boolean = false,
    val supportsLeAudioApi: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val hfpConnected: Boolean = false,
    val a2dpConnected: Boolean = false,
    val leAudioConnected: Boolean = false,
    val connectedHeadsetName: String? = null,
    val audioFocusAnalysis: String = "",
    val compatibilityVerdict: String = "",
    val compatibilityExplanation: String = "",
    val compatibilityStatus: SplitCompatibilityStatus = SplitCompatibilityStatus.NoBluetoothHeadset,
    val outputDevices: List<AudioDeviceSummary> = emptyList(),
    val communicationDevices: List<AudioDeviceSummary> = emptyList(),
    val permissions: PermissionSnapshot = PermissionSnapshot()
)
