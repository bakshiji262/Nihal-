package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SpeakerPhone
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AudioOutputRoute
import com.example.model.AudioRoutingSnapshot
import com.example.model.CallStateSnapshot
import com.example.model.PermissionSnapshot
import com.example.model.SplitCompatibilityStatus
import com.example.telecom.CallSessionCoordinator
import com.example.ui.theme.LocalSplitSemanticColors
import kotlin.math.roundToInt

@Composable
fun DashboardScreen(
    routingState: AudioRoutingSnapshot,
    callState: CallStateSnapshot,
    permissions: PermissionSnapshot,
    onToggleSplitAudio: (Boolean) -> Unit,
    onCallVolumeChange: (Int) -> Unit,
    onMediaVolumeChange: (Int) -> Unit,
    onToggleMicMute: () -> Unit,
    onSelectCallOutput: (AudioOutputRoute) -> Unit,
    onEndCall: () -> Unit,
    onDismissPrivacyAlert: () -> Unit,
    onRequestBluetoothPermission: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onOpenVolumePanel: () -> Unit,
    onUnmuteResumeMedia: () -> Unit,
    onOpenDiagnosticsTest: () -> Unit,
    onPreviewFloatingBar: () -> Unit,
    onRefresh: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val semantic = LocalSplitSemanticColors.current

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        val isWideLayout = maxWidth >= 680.dp

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 920.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Minimal Header
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = if (callState.isCallOngoing) {
                                "${callState.status.label} • ${callState.controlSource.label}"
                            } else {
                                stringResource(R.string.app_tagline)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onRefresh()
                        },
                        modifier = Modifier.testTag("dashboard_refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.cd_refresh_diagnostics),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Mid-Call Bluetooth Disconnect Privacy Alert
            item {
                AnimatedVisibility(visible = callState.privacyAlertActive) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dashboard_privacy_alert"),
                        shape = MaterialTheme.shapes.large,
                        color = semantic.dangerContainer,
                        border = BorderStroke(1.dp, semantic.danger)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Warning,
                                    contentDescription = null,
                                    tint = semantic.danger
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.floating_privacy_alert_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = semantic.danger
                                    )
                                    Text(
                                        text = callState.privacyAlertMessage
                                            ?: stringResource(R.string.floating_privacy_alert_body),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = onToggleMicMute,
                                    border = BorderStroke(1.dp, semantic.danger)
                                ) {
                                    Text(
                                        text = if (callState.isMuted) "Unmute Mic" else "Mute Mic",
                                        color = semantic.danger
                                    )
                                }
                                OutlinedButton(
                                    onClick = onDismissPrivacyAlert,
                                    border = BorderStroke(1.dp, semantic.cardBorder)
                                ) {
                                    Text("Dismiss")
                                }
                            }
                        }
                    }
                }
            }

            // Master Enable Split Audio Card & Real-Time Compatibility Status
            item {
                MasterSplitControlCard(
                    routingState = routingState,
                    onToggleSplitAudio = { enabled ->
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onToggleSplitAudio(enabled)
                    },
                    onRequestBluetoothPermission = onRequestBluetoothPermission,
                    onOpenBluetoothSettings = onOpenBluetoothSettings,
                    onOpenDiagnosticsTest = onOpenDiagnosticsTest
                )
            }

            // Independent Call Audio & Media Audio Cards (Side-by-side on wide screens, stacked on phones)
            item {
                if (isWideLayout) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            CallAudioCard(
                                routingState = routingState,
                                callState = callState,
                                onCallVolumeChange = onCallVolumeChange,
                                onToggleMicMute = onToggleMicMute,
                                onSelectCallOutput = onSelectCallOutput,
                                onEndCall = onEndCall
                            )
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            MediaAudioCard(
                                routingState = routingState,
                                onMediaVolumeChange = onMediaVolumeChange,
                                onUnmuteResumeMedia = onUnmuteResumeMedia,
                                onOpenVolumePanel = onOpenVolumePanel,
                                onOpenBluetoothSettings = onOpenBluetoothSettings,
                                onOpenDiagnosticsTest = onOpenDiagnosticsTest
                            )
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        CallAudioCard(
                            routingState = routingState,
                            callState = callState,
                            onCallVolumeChange = onCallVolumeChange,
                            onToggleMicMute = onToggleMicMute,
                            onSelectCallOutput = onSelectCallOutput,
                            onEndCall = onEndCall
                        )
                        MediaAudioCard(
                            routingState = routingState,
                            onMediaVolumeChange = onMediaVolumeChange,
                            onUnmuteResumeMedia = onUnmuteResumeMedia,
                            onOpenVolumePanel = onOpenVolumePanel,
                            onOpenBluetoothSettings = onOpenBluetoothSettings,
                            onOpenDiagnosticsTest = onOpenDiagnosticsTest
                        )
                    }
                }
            }

            // Quick Actions Row: Live Split Test + Floating Bar Preview / Permission
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onOpenDiagnosticsTest()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("dashboard_run_test_button"),
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, semantic.cardBorder)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.GraphicEq,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.run_feasibility_test_action),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onPreviewFloatingBar()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("dashboard_floating_bar_button"),
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, semantic.cardBorder)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PictureInPictureAlt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = if (permissions.overlayGranted) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                semantic.warning
                            }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (permissions.overlayGranted) "Floating Pill" else "Enable Overlay",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun MasterSplitControlCard(
    routingState: AudioRoutingSnapshot,
    onToggleSplitAudio: (Boolean) -> Unit,
    onRequestBluetoothPermission: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onOpenDiagnosticsTest: () -> Unit
) {
    val semantic = LocalSplitSemanticColors.current
    val status = routingState.compatibilityStatus

    val (badgeText, badgeColor, badgeBg, detailText) = when (status) {
        is SplitCompatibilityStatus.VerifiedSplitActive -> Quad(
            "SPLIT ACTIVE (IN CALL)",
            semantic.verified,
            semantic.verifiedContainer,
            "Call on ${status.bluetoothName} • Media stream targeting ${status.mediaSinkName}. If speaker is quiet, tap Unmute & Resume below or run the Live Test during your call."
        )
        is SplitCompatibilityStatus.ArmedForCall -> Quad(
            "ARMED • SPEAKER FREE",
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.primaryContainer,
            "Phone speaker (${status.mediaSinkName}) is unlocked for media right now. When a call starts, call audio will route to ${status.bluetoothName}."
        )
        is SplitCompatibilityStatus.ReadyForSplit -> Quad(
            "COMPATIBLE • READY",
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.primaryContainer,
            "${status.bluetoothName} has HFP Calls without A2DP Media conflict. Toggle on to arm split audio."
        )
        is SplitCompatibilityStatus.A2dpMediaConflict -> Quad(
            "A2DP MEDIA CONFLICT",
            semantic.warning,
            semantic.warningContainer,
            status.detail
        )
        is SplitCompatibilityStatus.OemHalRestricted -> Quad(
            "OEM AUDIO HAL RESTRICTED",
            semantic.danger,
            semantic.dangerContainer,
            status.detail
        )
        is SplitCompatibilityStatus.NoBluetoothHeadset -> Quad(
            "NO BLUETOOTH HEADSET",
            MaterialTheme.colorScheme.onSurfaceVariant,
            MaterialTheme.colorScheme.surfaceVariant,
            "Connect Bluetooth earbuds with Phone Calls (HFP/LE Audio) to enable dual audio routing."
        )
        is SplitCompatibilityStatus.PermissionRequired -> Quad(
            "PERMISSION NEEDED",
            semantic.warning,
            semantic.warningContainer,
            "Grant ${status.missingPermissionLabel} permission so SplitAudio can detect real Bluetooth endpoints."
        )
        is SplitCompatibilityStatus.ApiUnsupported -> Quad(
            "ANDROID 12+ REQUIRED",
            semantic.danger,
            semantic.dangerContainer,
            status.reason
        )
    }

    val switchEnabled = status is SplitCompatibilityStatus.VerifiedSplitActive ||
        status is SplitCompatibilityStatus.ArmedForCall ||
        status is SplitCompatibilityStatus.ReadyForSplit ||
        status is SplitCompatibilityStatus.A2dpMediaConflict ||
        status is SplitCompatibilityStatus.OemHalRestricted

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("master_split_audio_card"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (status is SplitCompatibilityStatus.VerifiedSplitActive) {
                semantic.verified.copy(alpha = 0.55f)
            } else {
                semantic.cardBorder
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.enable_split_audio),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.split_audio_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = routingState.isSplitRequested,
                    onCheckedChange = onToggleSplitAudio,
                    enabled = switchEnabled,
                    modifier = Modifier.testTag("enable_split_audio_switch"),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                        uncheckedBorderColor = semantic.cardBorder
                    )
                )
            }

            // Honest Real-Time Compatibility Pill + Detail
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = badgeBg,
                border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.35f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(badgeColor)
                        )
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelMedium,
                            color = badgeColor,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = detailText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    // Contextual real remediation CTA
                    when (status) {
                        is SplitCompatibilityStatus.PermissionRequired -> {
                            Spacer(modifier = Modifier.height(2.dp))
                            Button(
                                onClick = onRequestBluetoothPermission,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 44.dp)
                                    .testTag("grant_bt_permission_button"),
                                shape = MaterialTheme.shapes.small
                            ) {
                                Text("Grant Bluetooth Access")
                            }
                        }
                        is SplitCompatibilityStatus.A2dpMediaConflict -> {
                            Spacer(modifier = Modifier.height(2.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = onOpenBluetoothSettings,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 44.dp)
                                        .testTag("open_bt_settings_conflict_button"),
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.OpenInNew,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("BT Media Toggle", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = onOpenDiagnosticsTest,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 44.dp)
                                        .testTag("conflict_run_test_button"),
                                    shape = MaterialTheme.shapes.small,
                                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.5f))
                                ) {
                                    Text("Test Audio", color = badgeColor)
                                }
                            }
                        }
                        else -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun CallAudioCard(
    routingState: AudioRoutingSnapshot,
    callState: CallStateSnapshot,
    onCallVolumeChange: (Int) -> Unit,
    onToggleMicMute: () -> Unit,
    onSelectCallOutput: (AudioOutputRoute) -> Unit,
    onEndCall: () -> Unit
) {
    val semantic = LocalSplitSemanticColors.current
    val haptics = LocalHapticFeedback.current
    val btDevice = routingState.connectedBluetoothDevice
    val callPercent = ((routingState.callVolume.toFloat() / routingState.callMaxVolume.coerceAtLeast(1)) * 100)
        .roundToInt()

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("call_audio_card"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, semantic.cardBorder)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Card Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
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
                                imageVector = if (btDevice != null) Icons.Filled.Bluetooth else Icons.Filled.PhoneInTalk,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column {
                        Text(
                            text = stringResource(R.string.call_audio_card_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = btDevice?.name ?: "No Bluetooth Headset",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (btDevice != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Active Call Duration Pill
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (callState.isCallOngoing) {
                        semantic.verifiedContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (callState.isCallOngoing) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(semantic.verified)
                            )
                        }
                        Text(
                            text = if (callState.isCallOngoing) {
                                CallSessionCoordinator.formatDuration(callState.durationSeconds)
                            } else {
                                "IDLE"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (callState.isCallOngoing) {
                                semantic.verified
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }

            // Current Communication Output & Route Selector
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Communication Output",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = routingState.activeCommunicationDevice?.name
                            ?: callState.activeRoute.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        AudioOutputRoute.BLUETOOTH to Icons.Filled.Bluetooth,
                        AudioOutputRoute.EARPIECE to Icons.Filled.PhoneInTalk,
                        AudioOutputRoute.SPEAKER to Icons.Filled.VolumeUp
                    ).forEach { (route, icon) ->
                        val isActive = callState.activeRoute == route
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 44.dp)
                                .testTag("call_route_${route.name.lowercase()}")
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onSelectCallOutput(route)
                                },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isActive) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            border = BorderStroke(
                                1.dp,
                                if (isActive) MaterialTheme.colorScheme.primary else semantic.cardBorder
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    tint = if (isActive) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = route.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isActive) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = semantic.cardBorder.copy(alpha = 0.6f))

            // Independent Call Volume Slider
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.call_volume_label),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "$callPercent% (${routingState.callVolume}/${routingState.callMaxVolume})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = routingState.callVolume.toFloat(),
                    onValueChange = { onCallVolumeChange(it.roundToInt()) },
                    valueRange = 0f..routingState.callMaxVolume.toFloat(),
                    steps = (routingState.callMaxVolume - 1).coerceAtLeast(0),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("call_volume_slider"),
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary
                    )
                )
            }

            // Microphone Status & Active Call Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("dashboard_mic_toggle_button")
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onToggleMicMute()
                        },
                    shape = MaterialTheme.shapes.medium,
                    color = if (callState.isMuted) {
                        semantic.dangerContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    border = BorderStroke(
                        1.dp,
                        if (callState.isMuted) semantic.danger.copy(alpha = 0.6f) else semantic.cardBorder
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = if (callState.isMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                            contentDescription = stringResource(R.string.cd_mic_toggle),
                            modifier = Modifier.size(18.dp),
                            tint = if (callState.isMuted) semantic.danger else MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (callState.isMuted) {
                                stringResource(R.string.microphone_muted)
                            } else {
                                stringResource(R.string.microphone_live)
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = if (callState.isMuted) semantic.danger else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                if (callState.isCallOngoing) {
                    Button(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onEndCall()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("dashboard_end_call_button"),
                        shape = MaterialTheme.shapes.medium,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = semantic.danger,
                            contentColor = Color.White
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CallEnd,
                            contentDescription = stringResource(R.string.cd_end_call),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("End")
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaAudioCard(
    routingState: AudioRoutingSnapshot,
    onMediaVolumeChange: (Int) -> Unit,
    onUnmuteResumeMedia: () -> Unit,
    onOpenVolumePanel: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onOpenDiagnosticsTest: () -> Unit
) {
    val semantic = LocalSplitSemanticColors.current
    val haptics = LocalHapticFeedback.current
    val mediaDevice = routingState.activeMediaOutputDevice
    val isSpeakerActive = mediaDevice?.isBuiltInSpeaker == true && !routingState.oemHalBlockedMediaOnSpeaker
    val isA2dpConflict = routingState.compatibilityStatus is SplitCompatibilityStatus.A2dpMediaConflict
    val mediaPercent = ((routingState.mediaVolume.toFloat() / routingState.mediaMaxVolume.coerceAtLeast(1)) * 100)
        .roundToInt()

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("media_audio_card"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, semantic.cardBorder)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Card Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSpeakerActive) {
                            semantic.verifiedContainer
                        } else if (isA2dpConflict) {
                            semantic.warningContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = when {
                                    isSpeakerActive -> Icons.Filled.SpeakerPhone
                                    mediaDevice?.isBluetooth == true -> Icons.Filled.Headphones
                                    else -> Icons.Filled.VolumeUp
                                },
                                contentDescription = stringResource(R.string.cd_speaker_output),
                                tint = when {
                                    isSpeakerActive -> semantic.verified
                                    isA2dpConflict -> semantic.warning
                                    else -> MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column {
                        Text(
                            text = stringResource(R.string.media_audio_card_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = mediaDevice?.name ?: "Phone Loudspeaker",
                            style = MaterialTheme.typography.bodySmall,
                            color = when {
                                isSpeakerActive -> semantic.verified
                                isA2dpConflict -> semantic.warning
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Live Media Playback Indicator
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (routingState.isMediaPlaying) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = if (routingState.isMediaPlaying) Icons.Filled.PlayArrow else Icons.Filled.GraphicEq,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = if (routingState.isMediaPlaying) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                        Text(
                            text = if (routingState.isMediaPlaying) "PLAYING" else "STANDBY",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (routingState.isMediaPlaying) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }

            // Phone Speaker Selection & Verification Row
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(
                    1.dp,
                    if (isSpeakerActive) semantic.verified.copy(alpha = 0.45f) else semantic.cardBorder
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isSpeakerActive) {
                                "Phone Loudspeaker Active"
                            } else if (isA2dpConflict) {
                                "Bluetooth A2DP Capturing Media"
                            } else {
                                "Output: ${mediaDevice?.typeLabel ?: "Speaker"}"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (isSpeakerActive) {
                                "YouTube, Instagram, music & games play on speaker"
                            } else {
                                "Disable Media Audio on earbuds in BT settings"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    if (isSpeakerActive) {
                        Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = "Speaker selected",
                            tint = semantic.verified,
                            modifier = Modifier.size(22.dp)
                        )
                    } else {
                        OutlinedButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onOpenBluetoothSettings()
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 40.dp)
                                .testTag("media_select_speaker_button"),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                        ) {
                            Text(
                                text = "Route Speaker",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = semantic.cardBorder.copy(alpha = 0.6f))

            // Independent Media Volume Slider
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (routingState.isMediaStreamMuted) {
                            "${stringResource(R.string.media_volume_label)} (MUTED)"
                        } else {
                            stringResource(R.string.media_volume_label)
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = if (routingState.isMediaStreamMuted) {
                            semantic.warning
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                    Text(
                        text = "$mediaPercent% (${routingState.mediaVolume}/${routingState.mediaMaxVolume})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = routingState.mediaVolume.toFloat(),
                    onValueChange = { onMediaVolumeChange(it.roundToInt()) },
                    valueRange = 0f..routingState.mediaMaxVolume.toFloat(),
                    steps = (routingState.mediaMaxVolume - 1).coerceAtLeast(0),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("media_volume_slider"),
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary
                    )
                )
            }

            // Real Speaker Media Recovery Actions: Unmute & Resume + System Output Panel
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onUnmuteResumeMedia()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 44.dp)
                        .testTag("media_unmute_resume_button"),
                    shape = MaterialTheme.shapes.small,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "Unmute & Resume",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onOpenVolumePanel()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 44.dp)
                        .testTag("media_output_panel_button"),
                    shape = MaterialTheme.shapes.small,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    border = BorderStroke(1.dp, semantic.cardBorder)
                ) {
                    Text(
                        text = "Output Panel",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }

            // Stream & Playback Footer
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = routingState.lastMeasuredMediaRoutedLabel?.let { "Measured: $it" }
                        ?: if (routingState.activeMediaSessionsCount > 0) {
                            "${routingState.activeMediaSessionsCount} active media stream(s)"
                        } else {
                            "Audio Mode: ${routingState.audioModeLabel}"
                        },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Verify Output →",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onOpenDiagnosticsTest() }
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
        }
    }
}

private data class Quad<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D
)
