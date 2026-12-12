package com.example.telecom

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.SplitAudioApplication
import com.example.model.AudioOutputRoute
import com.example.model.CallStatus
import com.example.ui.theme.LocalSplitSemanticColors
import com.example.ui.theme.SplitAudioTheme

class IncomingCallActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        val app = application as SplitAudioApplication

        setContent {
            val prefs by app.callCoordinator.preferences.collectAsState()
            val callState by app.callCoordinator.callState.collectAsState()
            val routingState by app.audioRoutingEngine.routingState.collectAsState()

            LaunchedEffect(callState.status) {
                if (callState.status == CallStatus.IDLE) {
                    finish()
                }
            }

            SplitAudioTheme(themeMode = prefs.themeMode) {
                val semantic = LocalSplitSemanticColors.current
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(top = 48.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = callState.status.label.uppercase(),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(20.dp))
                        Text(
                            text = callState.callerDisplay.ifBlank { "Cellular Call" },
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (callState.status == CallStatus.ACTIVE) {
                                CallSessionCoordinator.formatDuration(callState.durationSeconds)
                            } else {
                                routingState.connectedBluetoothDevice?.name ?: callState.activeRoute.label
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (callState.status == CallStatus.RINGING) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 36.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            Surface(
                                modifier = Modifier
                                    .size(72.dp)
                                    .clickable { app.callCoordinator.rejectIncomingCall() },
                                shape = CircleShape,
                                color = semantic.danger
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Filled.CallEnd,
                                        contentDescription = "Decline call",
                                        tint = Color.White,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                            }
                            Surface(
                                modifier = Modifier
                                    .size(72.dp)
                                    .clickable { app.callCoordinator.answerIncomingCall() },
                                shape = CircleShape,
                                color = semantic.verified
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Filled.Call,
                                        contentDescription = "Answer call",
                                        tint = Color.White,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                            }
                        }
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(24.dp),
                            modifier = Modifier.padding(bottom = 28.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly
                            ) {
                                val controls = listOf(
                                    Triple(
                                        if (callState.isMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                                        if (callState.isMuted) "Muted" else "Mute",
                                        { app.callCoordinator.toggleMicrophoneMute(); Unit }
                                    ),
                                    Triple(
                                        Icons.Filled.Bluetooth,
                                        "Bluetooth",
                                        { app.callCoordinator.switchCallOutput(AudioOutputRoute.BLUETOOTH); Unit }
                                    ),
                                    Triple(
                                        Icons.Filled.PhoneInTalk,
                                        "Earpiece",
                                        { app.callCoordinator.switchCallOutput(AudioOutputRoute.EARPIECE); Unit }
                                    ),
                                    Triple(
                                        if (callState.canHold) Icons.Filled.Pause else Icons.Filled.VolumeUp,
                                        if (callState.canHold) "Hold" else "Speaker",
                                        {
                                            if (callState.canHold) {
                                                app.callCoordinator.toggleHold()
                                            } else {
                                                app.callCoordinator.switchCallOutput(AudioOutputRoute.SPEAKER)
                                            }
                                            Unit
                                        }
                                    )
                                )
                                controls.forEach { (icon, label, action) ->
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Surface(
                                            modifier = Modifier
                                                .size(56.dp)
                                                .clickable(onClick = action),
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.surface,
                                            border = BorderStroke(1.dp, semantic.cardBorder)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = icon,
                                                    contentDescription = label,
                                                    tint = MaterialTheme.colorScheme.onSurface
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            Surface(
                                modifier = Modifier
                                    .size(72.dp)
                                    .clickable { app.callCoordinator.endActiveCall() },
                                shape = CircleShape,
                                color = semantic.danger
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Filled.CallEnd,
                                        contentDescription = "End Call",
                                        tint = Color.White,
                                        modifier = Modifier.size(30.dp)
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
