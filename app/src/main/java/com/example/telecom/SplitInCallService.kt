package com.example.telecom

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.InCallService
import android.telecom.VideoProfile
import com.example.R
import com.example.SplitAudioApplication
import com.example.model.AudioOutputRoute
import com.example.model.CallStatus

class SplitInCallService : InCallService(), InCallActionBridge {

    private var activeCall: Call? = null
    private var availableEndpoints: List<CallEndpoint> = emptyList()

    private val coordinator: CallSessionCoordinator
        get() = (application as SplitAudioApplication).callCoordinator

    private val callCallback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            pushCallState(call)
            if (state == Call.STATE_DISCONNECTED) {
                cancelIncomingCallNotification()
            }
        }

        override fun onDetailsChanged(call: Call, details: Call.Details) {
            pushCallState(call)
        }
    }

    override fun onCreate() {
        super.onCreate()
        coordinator.attachInCallService(this)
    }

    override fun onDestroy() {
        activeCall?.unregisterCallback(callCallback)
        activeCall = null
        cancelIncomingCallNotification()
        coordinator.detachInCallService()
        super.onDestroy()
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        activeCall?.unregisterCallback(callCallback)
        activeCall = call
        call.registerCallback(callCallback)
        pushCallState(call)

        val state = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            call.details.state
        } else {
            @Suppress("DEPRECATION")
            call.state
        }

        if (state == Call.STATE_RINGING) {
            postIncomingCallNotification(extractCallerLabel(call))
        }
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        if (call == activeCall) {
            call.unregisterCallback(callCallback)
            activeCall = null
            cancelIncomingCallNotification()
            coordinator.updateFromInCallService(
                status = CallStatus.IDLE,
                callerDisplay = "",
                canHold = false
            )
        }
    }

    @Deprecated("Deprecated in API 34, handled alongside CallEndpoint callbacks")
    override fun onCallAudioStateChanged(audioState: CallAudioState?) {
        super.onCallAudioStateChanged(audioState)
        if (audioState != null) {
            coordinator.updateCallAudioStateFromInCall(audioState)
        }
    }

    override fun onAvailableCallEndpointsChanged(availableEndpoints: MutableList<CallEndpoint>) {
        super.onAvailableCallEndpointsChanged(availableEndpoints)
        this.availableEndpoints = availableEndpoints.toList()
    }

    // --- InCallActionBridge ---

    override fun setCallMuted(muted: Boolean) {
        runCatching { setMuted(muted) }
    }

    override fun setCallAudioRoute(route: AudioOutputRoute): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && availableEndpoints.isNotEmpty()) {
            val targetType = when (route) {
                AudioOutputRoute.BLUETOOTH -> CallEndpoint.TYPE_BLUETOOTH
                AudioOutputRoute.SPEAKER -> CallEndpoint.TYPE_SPEAKER
                AudioOutputRoute.WIRED_HEADSET -> CallEndpoint.TYPE_WIRED_HEADSET
                AudioOutputRoute.EARPIECE -> CallEndpoint.TYPE_EARPIECE
            }
            val endpoint = availableEndpoints.firstOrNull { it.endpointType == targetType }
            if (endpoint != null) {
                runCatching {
                    requestCallEndpointChange(endpoint, mainExecutor) { }
                }
                return true
            }
        }

        val legacyRoute = when (route) {
            AudioOutputRoute.BLUETOOTH -> CallAudioState.ROUTE_BLUETOOTH
            AudioOutputRoute.SPEAKER -> CallAudioState.ROUTE_SPEAKER
            AudioOutputRoute.WIRED_HEADSET -> CallAudioState.ROUTE_WIRED_HEADSET
            AudioOutputRoute.EARPIECE -> CallAudioState.ROUTE_EARPIECE
        }
        return runCatching {
            @Suppress("DEPRECATION")
            setAudioRoute(legacyRoute)
            true
        }.getOrDefault(false)
    }

    override fun disconnectActiveCall(): Boolean {
        val call = activeCall ?: return false
        return runCatching {
            call.disconnect()
            true
        }.getOrDefault(false)
    }

    override fun answerRingingCall(): Boolean {
        val call = activeCall ?: return false
        cancelIncomingCallNotification()
        return runCatching {
            call.answer(VideoProfile.STATE_AUDIO_ONLY)
            true
        }.getOrDefault(false)
    }

    override fun rejectRingingCall(): Boolean {
        val call = activeCall ?: return false
        cancelIncomingCallNotification()
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                call.reject(Call.REJECT_REASON_DECLINED)
            } else {
                @Suppress("DEPRECATION")
                call.reject(false, null)
            }
            true
        }.getOrDefault(false)
    }

    override fun toggleHold(): Boolean {
        val call = activeCall ?: return false
        val state = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            call.details.state
        } else {
            @Suppress("DEPRECATION")
            call.state
        }
        return runCatching {
            if (state == Call.STATE_HOLDING) call.unhold() else call.hold()
            true
        }.getOrDefault(false)
    }

    private fun pushCallState(call: Call) {
        val rawState = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            call.details.state
        } else {
            @Suppress("DEPRECATION")
            call.state
        }
        val mapped = when (rawState) {
            Call.STATE_RINGING -> CallStatus.RINGING
            Call.STATE_DIALING, Call.STATE_CONNECTING -> CallStatus.DIALING
            Call.STATE_ACTIVE -> CallStatus.ACTIVE
            Call.STATE_HOLDING -> CallStatus.HOLDING
            Call.STATE_DISCONNECTING -> CallStatus.DISCONNECTING
            else -> CallStatus.IDLE
        }
        val canHold = (call.details.callCapabilities and Call.Details.CAPABILITY_HOLD) != 0
        coordinator.updateFromInCallService(
            status = mapped,
            callerDisplay = extractCallerLabel(call),
            canHold = canHold
        )
    }

    private fun extractCallerLabel(call: Call): String {
        val displayName = call.details?.callerDisplayName?.takeIf { it.isNotBlank() }
        val handle = call.details?.handle?.schemeSpecificPart?.takeIf { it.isNotBlank() }
        return displayName ?: handle ?: "Cellular Call"
    }

    private fun postIncomingCallNotification(caller: String) {
        val notificationManager = getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_INCOMING_CALL,
                getString(R.string.notification_channel_incoming_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = getString(R.string.notification_channel_incoming_desc)
                val ringtoneUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                setSound(
                    ringtoneUri,
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
            }
            notificationManager.createNotificationChannel(channel)
        }

        val fullScreenIntent = Intent(this, IncomingCallActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION
        }
        val fullScreenPendingIntent = PendingIntent.getActivity(
            this,
            101,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_INCOMING_CALL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val notification = builder
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Incoming Call")
            .setContentText(caller)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_CALL)
            .setContentIntent(fullScreenPendingIntent)
            .setFullScreenIntent(fullScreenPendingIntent, true)
            .build()

        runCatching {
            notificationManager.notify(NOTIFICATION_ID_INCOMING, notification)
        }
    }

    private fun cancelIncomingCallNotification() {
        val notificationManager = getSystemService(NotificationManager::class.java) ?: return
        notificationManager.cancel(NOTIFICATION_ID_INCOMING)
    }

    companion object {
        const val CHANNEL_INCOMING_CALL = "splitaudio_incoming_calls"
        const val NOTIFICATION_ID_INCOMING = 4021
    }
}
