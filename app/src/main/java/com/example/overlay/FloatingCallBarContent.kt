package com.example.overlay

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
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
import com.example.model.SplitCompatibilityStatus
import com.example.model.UserPreferences
import com.example.telecom.CallSessionCoordinator
import com.example.ui.theme.LocalSplitSemanticColors
import kotlinx.coroutines.delay

@Composable
fun FloatingCallBarContent(
    callState: CallStateSnapshot,
    routingState: AudioRoutingSnapshot,
    preferences: UserPreferences,
    isExpanded: Boolean,
    onToggleExpanded: (Boolean) -> Unit,
    onDragDelta: (Float, Float) -> Unit,
    onDragFinished: () -> Unit,
    onToggleMute: () -> Unit,
    onSelectRoute: (AudioOutputRoute) -> Unit,
    onToggleSplit: () -> Unit,
    onUnmuteResumeMedia: () -> Unit,
    onEndCall: () -> Unit,
    onDismissPrivacyAlert: () -> Unit,
    onClosePreview: () -> Unit
) {
    val semantic = LocalSplitSemanticColors.current
    val haptics = LocalHapticFeedback.current
    var showRoutePicker by remember { mutableStateOf(false) }
    var awaitingEndConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(awaitingEndConfirm) {
        if (awaitingEndConfirm) {
            delay(3000L)
            awaitingEndConfirm = false
        }
    }

    LaunchedEffect(callState.privacyAlertActive) {
        if (callState.privacyAlertActive && !isExpanded) {
            onToggleExpanded(true)
        }
    }

    val statusDotColor = when {
        callState.privacyAlertActive ||
            routingState.compatibilityStatus is SplitCompatibilityStatus.OemHalRestricted -> semantic.danger
        routingState.compatibilityStatus is SplitCompatibilityStatus.VerifiedSplitActive -> semantic.verified
        routingState.compatibilityStatus is SplitCompatibilityStatus.A2dpMediaConflict -> semantic.warning
        else -> MaterialTheme.colorScheme.primary
    }

    val splitBadgeLabel = when (routingState.compatibilityStatus) {
        is SplitCompatibilityStatus.VerifiedSplitActive -> "SPLIT ON"
        is SplitCompatibilityStatus.ArmedForCall -> "ARMED"
        is SplitCompatibilityStatus.A2dpMediaConflict -> "A2DP MIX"
        is SplitCompatibilityStatus.OemHalRestricted -> "HAL LIMIT"
        is SplitCompatibilityStatus.ReadyForSplit -> "READY"
        else -> "SINGLE"
    }

    val durationText = if (callState.isOverlayPreviewMode && !callState.isCallOngoing) {
        "PREVIEW"
    } else {
        CallSessionCoordinator.formatDuration(callState.durationSeconds)
    }

    val dragModifier = Modifier.pointerInput(Unit) {
        detectDragGestures(
            onDragEnd = { onDragFinished() },
            onDragCancel = { onDragFinished() }
        ) { change, dragAmount ->
            change.consume()
            onDragDelta(dragAmount.x, dragAmount.y)
        }
    }

    AnimatedContent(
        targetState = isExpanded,
        transitionSpec = {
            (fadeIn(spring(stiffness = Spring.StiffnessMedium)) +
                scaleIn(
                    initialScale = 0.92f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )) togetherWith
                (fadeOut(spring(stiffness = Spring.StiffnessHigh)) + scaleOut(targetScale = 0.92f))
        },
        label = "floating_bar_expand"
    ) { expanded ->
        if (!expanded) {
            // Compact edge-snapped floating pill
            Surface(
                modifier = dragModifier
                    .testTag("floating_call_pill")
                    .defaultMinSize(minHeight = 48.dp)
                    .clickable {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onToggleExpanded(true)
                    },
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                border = BorderStroke(1.dp, statusDotColor.copy(alpha = 0.6f)),
                shadowElevation = 8.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(statusDotColor)
                    )
                    Text(
                        text = durationText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Icon(
                        imageVector = if (routingState.connectedBluetoothDevice != null) {
                            Icons.Filled.Bluetooth
                        } else {
                            Icons.Filled.BluetoothDisabled
                        },
                        contentDescription = stringResource(R.string.cd_bluetooth_status),
                        modifier = Modifier.size(16.dp),
                        tint = if (routingState.connectedBluetoothDevice != null) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    if (callState.isMuted) {
                        Icon(
                            imageVector = Icons.Filled.MicOff,
                            contentDescription = stringResource(R.string.microphone_muted),
                            modifier = Modifier.size(15.dp),
                            tint = semantic.danger
                        )
                    }
                }
            }
        } else {
            // Expanded floating call control bar
            Surface(
                modifier = dragModifier
                    .testTag("floating_call_bar_expanded")
                    .widthIn(min = 296.dp, max = 332.dp),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (callState.privacyAlertActive) {
                        semantic.danger
                    } else {
                        semantic.cardBorder
                    }
                ),
                shadowElevation = 14.dp
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Header: Status dot + Duration + Split pill + Collapse
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(statusDotColor)
                            )
                            Column {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = durationText,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = statusDotColor.copy(alpha = 0.16f)
                                    ) {
                                        Text(
                                            text = splitBadgeLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = statusDotColor,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = routingState.connectedBluetoothDevice?.name
                                        ?: callState.activeRoute.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (callState.isOverlayPreviewMode && !callState.isCallOngoing) {
                                IconButton(
                                    onClick = onClosePreview,
                                    modifier = Modifier
                                        .size(40.dp)
                                        .testTag("floating_close_preview_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Close preview",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    showRoutePicker = false
                                    onToggleExpanded(false)
                                },
                                modifier = Modifier
                                    .size(40.dp)
                                    .testTag("floating_collapse_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.UnfoldLess,
                                    contentDescription = stringResource(R.string.cd_collapse_bar),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    // Unexpected Bluetooth Disconnect Privacy Alert
                    AnimatedVisibility(visible = callState.privacyAlertActive) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = semantic.dangerContainer,
                            border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.5f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Warning,
                                    contentDescription = null,
                                    tint = semantic.danger,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.floating_privacy_alert_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = semantic.danger
                                    )
                                    Text(
                                        text = callState.privacyAlertMessage
                                            ?: stringResource(R.string.floating_privacy_alert_body),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                IconButton(
                                    onClick = onDismissPrivacyAlert,
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Dismiss warning",
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    // Primary Control Row: Mute | Output Selector | Split Toggle | End Call
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FloatingActionTile(
                            modifier = Modifier
                                .weight(1f)
                                .testTag("floating_mute_button"),
                            icon = if (callState.isMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                            label = if (callState.isMuted) "Muted" else "Mute",
                            highlighted = callState.isMuted,
                            highlightColor = semantic.danger,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onToggleMute()
                            }
                        )

                        FloatingActionTile(
                            modifier = Modifier
                                .weight(1f)
                                .testTag("floating_output_button"),
                            icon = when (callState.activeRoute) {
                                AudioOutputRoute.BLUETOOTH -> Icons.Filled.Bluetooth
                                AudioOutputRoute.SPEAKER -> Icons.Filled.VolumeUp
                                AudioOutputRoute.WIRED_HEADSET -> Icons.Filled.Headphones
                                AudioOutputRoute.EARPIECE -> Icons.Filled.PhoneInTalk
                            },
                            label = callState.activeRoute.label,
                            highlighted = showRoutePicker,
                            highlightColor = MaterialTheme.colorScheme.primary,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                showRoutePicker = !showRoutePicker
                            }
                        )

                        FloatingActionTile(
                            modifier = Modifier
                                .weight(1f)
                                .testTag("floating_resume_media_button"),
                            icon = Icons.Filled.PlayArrow,
                            label = "Media",
                            highlighted = routingState.isMediaStreamMuted,
                            highlightColor = semantic.warning,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onUnmuteResumeMedia()
                            }
                        )

                        // End Call with optional two-step confirmation
                        Surface(
                            modifier = Modifier
                                .weight(1.15f)
                                .defaultMinSize(minHeight = 52.dp)
                                .testTag("floating_end_call_button")
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    if (preferences.confirmBeforeEndCall &&
                                        callState.isCallOngoing &&
                                        !awaitingEndConfirm
                                    ) {
                                        awaitingEndConfirm = true
                                    } else {
                                        awaitingEndConfirm = false
                                        onEndCall()
                                    }
                                },
                            shape = RoundedCornerShape(14.dp),
                            color = if (awaitingEndConfirm) {
                                semantic.danger
                            } else {
                                semantic.dangerContainer
                            },
                            border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.6f))
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 7.dp, horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.CallEnd,
                                    contentDescription = stringResource(R.string.cd_end_call),
                                    modifier = Modifier.size(18.dp),
                                    tint = if (awaitingEndConfirm) Color.White else semantic.danger
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = when {
                                        awaitingEndConfirm -> "Confirm"
                                        callState.isOverlayPreviewMode && !callState.isCallOngoing -> "Close"
                                        else -> "End"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (awaitingEndConfirm) Color.White else semantic.danger,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    // Audio Output Selector Drawer
                    AnimatedVisibility(visible = showRoutePicker) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                AudioOutputRoute.BLUETOOTH,
                                AudioOutputRoute.EARPIECE,
                                AudioOutputRoute.SPEAKER
                            ).forEach { route ->
                                val selected = callState.activeRoute == route
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 40.dp)
                                        .clickable {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            onSelectRoute(route)
                                            showRoutePicker = false
                                        },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            semantic.cardBorder
                                        }
                                    )
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp)
                                    ) {
                                        Text(
                                            text = route.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingActionTile(
    modifier: Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    highlighted: Boolean,
    highlightColor: Color,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = 52.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (highlighted) {
            highlightColor.copy(alpha = 0.16f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        border = BorderStroke(
            1.dp,
            if (highlighted) highlightColor.copy(alpha = 0.6f) else LocalSplitSemanticColors.current.cardBorder
        )
    ) {
        Column(
            modifier = Modifier.padding(vertical = 7.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(18.dp),
                tint = if (highlighted) highlightColor else MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (highlighted) highlightColor else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
