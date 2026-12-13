package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.DiagnosticReport
import com.example.model.FeasibilityTestState
import com.example.model.SplitCompatibilityStatus
import com.example.ui.theme.LocalSplitSemanticColors

@Composable
fun DiagnosticsScreen(
    report: DiagnosticReport,
    feasibilityState: FeasibilityTestState,
    isInActiveCall: Boolean,
    onRunFeasibilityTest: () -> Unit,
    onConfirmFeasibility: (Boolean) -> Unit,
    onResetFeasibility: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onOpenSoundSettings: () -> Unit,
    onRefresh: () -> Unit
) {
    val semantic = LocalSplitSemanticColors.current
    val haptics = LocalHapticFeedback.current

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 920.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "Diagnostics",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "Real-time audio routing telemetry & feasibility check",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onRefresh()
                        },
                        modifier = Modifier.testTag("diagnostics_refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.cd_refresh_diagnostics),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Compatibility Verdict Card
            item {
                val (verdictColor, verdictBg) = when (report.compatibilityStatus) {
                    is SplitCompatibilityStatus.VerifiedSplitActive -> semantic.verified to semantic.verifiedContainer
                    is SplitCompatibilityStatus.ArmedForCall,
                    is SplitCompatibilityStatus.ReadyForSplit -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer
                    is SplitCompatibilityStatus.A2dpMediaConflict,
                    is SplitCompatibilityStatus.PermissionRequired -> semantic.warning to semantic.warningContainer
                    is SplitCompatibilityStatus.OemHalRestricted,
                    is SplitCompatibilityStatus.ApiUnsupported -> semantic.danger to semantic.dangerContainer
                    SplitCompatibilityStatus.NoBluetoothHeadset -> MaterialTheme.colorScheme.onSurfaceVariant to MaterialTheme.colorScheme.surfaceVariant
                }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("diagnostics_verdict_card"),
                    shape = MaterialTheme.shapes.large,
                    color = verdictBg,
                    border = BorderStroke(1.dp, verdictColor.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (report.compatibilityStatus is SplitCompatibilityStatus.VerifiedSplitActive ||
                                    report.compatibilityStatus is SplitCompatibilityStatus.ArmedForCall ||
                                    report.compatibilityStatus is SplitCompatibilityStatus.ReadyForSplit
                                ) {
                                    Icons.Filled.CheckCircle
                                } else {
                                    Icons.Filled.Warning
                                },
                                contentDescription = null,
                                tint = verdictColor,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = report.compatibilityVerdict,
                                style = MaterialTheme.typography.titleMedium,
                                color = verdictColor,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = report.compatibilityExplanation,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // Live Audio-Routing Feasibility Test Card
            item {
                FeasibilityTestCard(
                    state = feasibilityState,
                    isInActiveCall = isInActiveCall,
                    onRunTest = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onRunFeasibilityTest()
                    },
                    onConfirm = { separated ->
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onConfirmFeasibility(separated)
                    },
                    onReset = onResetFeasibility,
                    onOpenBluetoothSettings = onOpenBluetoothSettings,
                    onOpenSoundSettings = onOpenSoundSettings
                )
            }

            // System & OEM Compatibility (including Vivo / Funtouch OS guidance)
            item {
                DiagnosticSectionCard(title = "Device & Android Audio APIs") {
                    DiagnosticRow("Android Version", report.androidVersionLabel)
                    DiagnosticRow("Hardware", "${report.deviceManufacturer} ${report.deviceModel}")
                    DiagnosticStatusRow(
                        label = "setCommunicationDevice (API 31+)",
                        supported = report.supportsSetCommunicationDevice,
                        trueText = "Available",
                        falseText = "Unavailable"
                    )
                    DiagnosticStatusRow(
                        label = "AudioDeviceCallback",
                        supported = report.supportsAudioDeviceCallback,
                        trueText = "Active",
                        falseText = "Unavailable"
                    )
                    DiagnosticStatusRow(
                        label = "AudioPlaybackCallback",
                        supported = report.supportsAudioPlaybackCallback,
                        trueText = "Active",
                        falseText = "API 26+ Needed"
                    )
                    DiagnosticStatusRow(
                        label = "Bluetooth LE Audio API",
                        supported = report.supportsLeAudioApi,
                        trueText = "Supported",
                        falseText = "Android 13+ Needed"
                    )

                    Spacer(modifier = Modifier.height(6.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, semantic.cardBorder)
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = if (report.isVivoOrFuntouch) {
                                        "Vivo / Funtouch OS Guidance"
                                    } else {
                                        "Android 12+ Split Routing Guidance"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = report.oemProfileNote,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Bluetooth Profiles Card
            item {
                DiagnosticSectionCard(title = "Bluetooth Connection & Profiles") {
                    DiagnosticStatusRow(
                        label = "Bluetooth Adapter",
                        supported = report.bluetoothEnabled,
                        trueText = "Enabled",
                        falseText = "Disabled"
                    )
                    DiagnosticRow(
                        "Connected Headset",
                        report.connectedHeadsetName ?: "None"
                    )
                    DiagnosticStatusRow(
                        label = "Phone Calls Profile (HFP)",
                        supported = report.hfpConnected,
                        trueText = "Connected",
                        falseText = "Inactive"
                    )
                    DiagnosticStatusRow(
                        label = "Media Audio Profile (A2DP)",
                        supported = !report.a2dpConnected,
                        trueText = "Inactive (Speaker Free)",
                        falseText = "Active (Claims Media)"
                    )
                    DiagnosticStatusRow(
                        label = "LE Audio Profile",
                        supported = report.leAudioConnected,
                        trueText = "Connected",
                        falseText = "Inactive"
                    )

                    Spacer(modifier = Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = onOpenBluetoothSettings,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 46.dp)
                            .testTag("diagnostics_bt_settings_button"),
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(1.dp, semantic.cardBorder)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Bluetooth,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Open Android Bluetooth Settings")
                    }
                }
            }

            // Available Audio Output Devices
            item {
                DiagnosticSectionCard(
                    title = "Detected Audio Output Devices (${report.outputDevices.size})"
                ) {
                    if (report.outputDevices.isEmpty()) {
                        Text(
                            text = "No output devices reported by AudioManager.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        report.outputDevices.forEachIndexed { idx, device ->
                            if (idx > 0) {
                                HorizontalDivider(color = semantic.cardBorder.copy(alpha = 0.5f))
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = device.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = device.typeLabel,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant
                                ) {
                                    Text(
                                        text = "ID ${device.id}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Call Management Permissions & Audio Focus Restrictions
            item {
                DiagnosticSectionCard(title = "Call Management & Permissions") {
                    val p = report.permissions
                    DiagnosticStatusRow("Bluetooth Connect", p.bluetoothConnectGranted, "Granted", "Missing")
                    DiagnosticStatusRow("Read Phone State", p.readPhoneStateGranted, "Granted", "Missing")
                    DiagnosticStatusRow("Answer / End Calls", p.answerPhoneCallsGranted, "Granted", "Optional")
                    DiagnosticStatusRow("Floating Bar Overlay", p.overlayGranted, "Granted", "Missing")
                    DiagnosticStatusRow("Notifications", p.postNotificationsGranted, "Granted", "Missing")
                    DiagnosticStatusRow(
                        label = "Default Dialer (InCallService)",
                        supported = p.isDefaultDialer,
                        trueText = "Active",
                        falseText = "Companion Mode"
                    )
                }
            }

            item {
                DiagnosticSectionCard(title = "Audio Focus Restrictions") {
                    Text(
                        text = report.audioFocusAnalysis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun FeasibilityTestCard(
    state: FeasibilityTestState,
    isInActiveCall: Boolean,
    onRunTest: () -> Unit,
    onConfirm: (Boolean) -> Unit,
    onReset: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onOpenSoundSettings: () -> Unit
) {
    val semantic = LocalSplitSemanticColors.current

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("feasibility_test_card"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.GraphicEq,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Live Audio-Routing Feasibility Test",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Reads real AudioTrack.routedDevice from Android",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Honest Idle vs Active Call Mode Pill
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isInActiveCall) semantic.verifiedContainer else semantic.warningContainer,
                border = BorderStroke(
                    1.dp,
                    if (isInActiveCall) semantic.verified.copy(alpha = 0.45f) else semantic.warning.copy(alpha = 0.45f)
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (isInActiveCall) semantic.verified else semantic.warning)
                    )
                    Text(
                        text = if (isInActiveCall) {
                            "ACTIVE CALL DETECTED — Running the test now measures real call-time speaker routing."
                        } else {
                            "CURRENTLY IDLE — Idle tests sound fine even on phones that block speaker media during a real call. Start a phone call, then run this test DURING the call."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            when (state) {
                FeasibilityTestState.Idle -> {
                    Button(
                        onClick = onRunTest,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("start_feasibility_test_button"),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Text(
                            if (isInActiveCall) {
                                "Run Test During Active Call"
                            } else {
                                "Run Idle Dual-Stream Test"
                            }
                        )
                    }
                }

                is FeasibilityTestState.RunningSimultaneousTest -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(
                            text = state.stepDescription,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                is FeasibilityTestState.AwaitingUserVerification -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (state.halForcedMediaToBluetooth) {
                            semantic.dangerContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        border = BorderStroke(
                            1.dp,
                            if (state.halForcedMediaToBluetooth) semantic.danger else semantic.cardBorder
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Test Context: ${if (state.inCallModeDuringTest) "ACTIVE CALL" else "IDLE (Not in a real call)"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (state.inCallModeDuringTest) semantic.verified else semantic.warning
                            )
                            Text(
                                text = "Measured Call Track Output: ${state.actualCallRoutedDevice}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Measured Media Track Output: ${state.actualMediaRoutedDevice}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (state.halForcedMediaToBluetooth) {
                                    semantic.danger
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                            state.explicitSpeakerRoutedDevice?.let { explicit ->
                                Text(
                                    text = "Direct Speaker Probe Output: $explicit",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (state.halForcedMediaToBluetooth) {
                                Text(
                                    text = "Hardware Warning: Even with A2DP OFF, Android AudioFlinger routed the Media track to Bluetooth while the call channel was open. This indicates an OS/OEM Audio HAL restriction on simultaneous speaker media.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = semantic.danger
                                )
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Did you hear Tone 1 (440Hz) in your Bluetooth earbuds and Tone 2 (660Hz) clearly on your phone speaker?",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onConfirm(true) },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 46.dp)
                                .testTag("feasibility_confirm_yes_button"),
                            shape = MaterialTheme.shapes.small
                        ) {
                            Text("Yes, Split")
                        }
                        OutlinedButton(
                            onClick = { onConfirm(false) },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 46.dp)
                                .testTag("feasibility_confirm_no_button"),
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, semantic.warning)
                        ) {
                            Text("No Speaker Sound", color = semantic.warning)
                        }
                    }
                }

                is FeasibilityTestState.VerifiedSeparated -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (state.verifiedDuringActiveCall) {
                            semantic.verifiedContainer
                        } else {
                            semantic.warningContainer
                        }
                    ) {
                        Text(
                            text = state.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.verifiedDuringActiveCall) {
                                semantic.verified
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                    OutlinedButton(
                        onClick = onReset,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text(if (state.verifiedDuringActiveCall) "Run Test Again" else "Re-Test During a Call")
                    }
                }

                is FeasibilityTestState.ConflictObserved -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (state.isOemHalLimitation) {
                            semantic.dangerContainer
                        } else {
                            semantic.warningContainer
                        }
                    ) {
                        Text(
                            text = state.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = if (state.isOemHalLimitation) onOpenSoundSettings else onOpenBluetoothSettings,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 44.dp),
                            shape = MaterialTheme.shapes.small
                        ) {
                            Icon(
                                imageVector = Icons.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (state.isOemHalLimitation) "Sound Settings" else "BT Settings")
                        }
                        OutlinedButton(
                            onClick = onReset,
                            modifier = Modifier.defaultMinSize(minHeight = 44.dp),
                            shape = MaterialTheme.shapes.small
                        ) {
                            Text("Retry")
                        }
                    }
                }

                is FeasibilityTestState.Error -> {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.danger
                    )
                    OutlinedButton(onClick = onReset) {
                        Text("Reset Test")
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    val semantic = LocalSplitSemanticColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, semantic.cardBorder)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            content()
        }
    }
}

@Composable
private fun DiagnosticRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun DiagnosticStatusRow(
    label: String,
    supported: Boolean,
    trueText: String,
    falseText: String
) {
    val semantic = LocalSplitSemanticColors.current
    val pillColor = if (supported) semantic.verified else semantic.warning
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(pillColor)
            )
            Text(
                text = if (supported) trueText else falseText,
                style = MaterialTheme.typography.labelSmall,
                color = pillColor
            )
        }
    }
}
