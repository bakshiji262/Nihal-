package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.AppThemeMode
import com.example.model.PermissionSnapshot
import com.example.model.UserPreferences
import com.example.ui.theme.LocalSplitSemanticColors

@Composable
fun SettingsScreen(
    preferences: UserPreferences,
    permissions: PermissionSnapshot,
    onAutoEnableChange: (Boolean) -> Unit,
    onRestoreAudioChange: (Boolean) -> Unit,
    onPrivacyGuardChange: (Boolean) -> Unit,
    onConfirmEndCallChange: (Boolean) -> Unit,
    onShowFloatingBarChange: (Boolean) -> Unit,
    onThemeModeChange: (AppThemeMode) -> Unit,
    onRequestBluetoothPermission: () -> Unit,
    onRequestPhoneStatePermission: () -> Unit,
    onRequestAnswerCallsPermission: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRequestDefaultDialerRole: () -> Unit,
    onOpenDefaultAppsSettings: () -> Unit,
    onOpenDialerKeypad: () -> Unit
) {
    val semantic = LocalSplitSemanticColors.current
    val haptics = LocalHapticFeedback.current
    var showDialerExplanationDialog by remember { mutableStateOf(false) }

    if (showDialerExplanationDialog) {
        AlertDialog(
            onDismissRequest = { showDialerExplanationDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Filled.PhoneInTalk,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = {
                Text(
                    text = "Optional Default Dialer Role",
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Android restricts third-party apps from directly switching active cellular call audio routes on some devices (including Vivo Funtouch OS) unless they hold the Default Phone App role.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "If you opt in:\n• SplitAudio's InCallService receives direct Telecom audio endpoint, mute, hold, and hangup control.\n• SplitAudio provides a built-in dialer keypad and incoming call screen.\n• Emergency calls always use the preloaded system dialer.\n• You can revert to your stock dialer anytime in Android Default Apps.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "SplitAudio never records, uploads, or stores conversations.",
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.verified
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDialerExplanationDialog = false
                        onRequestDefaultDialerRole()
                    },
                    modifier = Modifier.testTag("confirm_dialer_role_dialog_button")
                ) {
                    Text("Continue to System Prompt")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDialerExplanationDialog = false }) {
                    Text("Keep Stock Dialer")
                }
            }
        )
    }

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
            item {
                Column {
                    Text(
                        text = "Settings",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Automation, call privacy safeguards & permissions",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Smart Automation Card
            item {
                SettingsGroupCard(title = "Smart Automation & Privacy") {
                    SettingsToggleRow(
                        title = "Auto-Enable Split Audio on Call",
                        subtitle = "Automatically route call audio to Bluetooth when a call begins with a connected headset.",
                        checked = preferences.autoEnableOnCall,
                        testTag = "toggle_auto_enable_split",
                        onCheckedChange = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onAutoEnableChange(it)
                        }
                    )
                    HorizontalDivider(color = semantic.cardBorder.copy(alpha = 0.5f))
                    SettingsToggleRow(
                        title = "Restore Audio on Call End",
                        subtitle = "Clear communication lock and restore previous audio routing automatically when the call finishes.",
                        checked = preferences.restoreAudioOnCallEnd,
                        testTag = "toggle_restore_audio",
                        onCheckedChange = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onRestoreAudioChange(it)
                        }
                    )
                    HorizontalDivider(color = semantic.cardBorder.copy(alpha = 0.5f))
                    SettingsToggleRow(
                        title = "Bluetooth Disconnect Privacy Guard",
                        subtitle = "If earbuds disconnect mid-call, immediately move audio to the earpiece, mute the mic, and show an alert.",
                        checked = preferences.btDisconnectPrivacyGuard,
                        testTag = "toggle_bt_privacy_guard",
                        onCheckedChange = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onPrivacyGuardChange(it)
                        }
                    )
                    HorizontalDivider(color = semantic.cardBorder.copy(alpha = 0.5f))
                    SettingsToggleRow(
                        title = "Floating Call Pill During Calls",
                        subtitle = "Show the compact edge-snapped control pill over other apps and auto-dismiss on hangup.",
                        checked = preferences.showFloatingBarOnCall,
                        testTag = "toggle_floating_bar_auto",
                        onCheckedChange = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onShowFloatingBarChange(it)
                        }
                    )
                    HorizontalDivider(color = semantic.cardBorder.copy(alpha = 0.5f))
                    SettingsToggleRow(
                        title = "Confirm Before Ending Call",
                        subtitle = "Require a second tap within 3 seconds in the floating bar to prevent accidental hang-ups.",
                        checked = preferences.confirmBeforeEndCall,
                        testTag = "toggle_confirm_end_call",
                        onCheckedChange = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onConfirmEndCallChange(it)
                        }
                    )
                }
            }

            // Optional Default Dialer Role Card
            item {
                SettingsGroupCard(title = "Call Control Mode (Optional Default Dialer)") {
                    Text(
                        text = if (permissions.isDefaultDialer) {
                            "SplitAudio is active as your Default Phone App with direct InCallService audio routing, mute, hold, and call termination control."
                        } else {
                            "Currently running in Companion Mode alongside your stock phone app. Opt into the Default Dialer role only if your device requires InCallService for reliable call audio control."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!permissions.isDefaultDialer) {
                            Button(
                                onClick = { showDialerExplanationDialog = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 46.dp)
                                    .testTag("settings_enable_dialer_role_button"),
                                shape = MaterialTheme.shapes.small
                            ) {
                                Text("Enable Full Dialer Mode")
                            }
                        } else {
                            OutlinedButton(
                                onClick = onOpenDefaultAppsSettings,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 46.dp)
                                    .testTag("settings_change_default_apps_button"),
                                shape = MaterialTheme.shapes.small
                            ) {
                                Text("Change Default App")
                            }
                        }

                        OutlinedButton(
                            onClick = onOpenDialerKeypad,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 46.dp)
                                .testTag("settings_open_dialer_keypad_button"),
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, semantic.cardBorder)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Dialpad,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Keypad")
                        }
                    }
                }
            }

            // Permissions Hub Card
            item {
                SettingsGroupCard(title = "Permissions (Requested Only When Needed)") {
                    PermissionActionRow(
                        title = "Bluetooth Access",
                        rationale = "Detects connected earbuds and HFP / A2DP / LE Audio profiles.",
                        granted = permissions.bluetoothConnectGranted,
                        testTag = "perm_bluetooth_button",
                        onGrant = onRequestBluetoothPermission
                    )
                    HorizontalDivider(color = semantic.cardBorder.copy(alpha = 0.5f))
                    PermissionActionRow(
                        title = "Floating Bar Overlay",
                        rationale = "Displays the draggable call control pill over YouTube, games, and other apps.",
                        granted = permissions.overlayGranted,
                        testTag = "perm_overlay_button",
                        onGrant = onRequestOverlayPermission
                    )
                    HorizontalDivider(color = semantic.cardBorder.copy(alpha = 0.5f))
                    PermissionActionRow(
                        title = "Call State Detection",
                        rationale = "Detects call start and end in companion mode to automate split routing and cleanup.",
                        granted = permissions.readPhoneStateGranted,
                        testTag = "perm_phone_state_button",
                        onGrant = onRequestPhoneStatePermission
                    )
                    HorizontalDivider(color = semantic.cardBorder.copy(alpha = 0.5f))
                    PermissionActionRow(
                        title = "Companion End Call",
                        rationale = "Allows ending calls from the floating bar without switching your default dialer.",
                        granted = permissions.answerPhoneCallsGranted,
                        testTag = "perm_answer_calls_button",
                        onGrant = onRequestAnswerCallsPermission
                    )
                    HorizontalDivider(color = semantic.cardBorder.copy(alpha = 0.5f))
                    PermissionActionRow(
                        title = "Notifications",
                        rationale = "Keeps the active routing notification visible during calls (required by Android 13+).",
                        granted = permissions.postNotificationsGranted,
                        testTag = "perm_notifications_button",
                        onGrant = onRequestNotificationPermission
                    )
                }
            }

            // Appearance Card
            item {
                SettingsGroupCard(title = "Appearance") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppThemeMode.entries.forEach { mode ->
                            val selected = preferences.themeMode == mode
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 46.dp)
                                    .testTag("theme_mode_${mode.name.lowercase()}")
                                    .clickable {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onThemeModeChange(mode)
                                    },
                                shape = MaterialTheme.shapes.small,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) MaterialTheme.colorScheme.primary else semantic.cardBorder
                                )
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        text = mode.label,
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

            // Privacy Guarantee Card
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, semantic.verified.copy(alpha = 0.35f))
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = null,
                            tint = semantic.verified,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "100% Local & Private Utility",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "SplitAudio has no Internet permission, no audio recording permission, and never intercepts, stores, or uploads conversations.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun SettingsGroupCard(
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
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun PermissionActionRow(
    title: String,
    rationale: String,
    granted: Boolean,
    testTag: String,
    onGrant: () -> Unit
) {
    val semantic = LocalSplitSemanticColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = rationale,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (granted) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = "Granted",
                    tint = semantic.verified,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Granted",
                    style = MaterialTheme.typography.labelSmall,
                    color = semantic.verified
                )
            }
        } else {
            OutlinedButton(
                onClick = onGrant,
                modifier = Modifier
                    .defaultMinSize(minHeight = 40.dp)
                    .testTag(testTag),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
            ) {
                Text(
                    text = "Grant",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
