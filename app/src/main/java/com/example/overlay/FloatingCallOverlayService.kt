package com.example.overlay

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.MainActivity
import com.example.R
import com.example.SplitAudioApplication
import com.example.ui.theme.SplitAudioTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private class OverlayLifecycleOwner : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    fun onCreate() {
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    fun onDestroy() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
    }
}

/**
 * Dual-mode Android 14+ compliant foreground service:
 * 1. Standby Monitoring Mode (ACTION_START_MONITORING): stays alive quietly while Split Audio is armed
 *    so Android 12–15 / Vivo Funtouch OS never blocks floating bar creation when a call starts in background.
 * 2. Active Call / Preview Mode: immediately attaches the draggable edge-snapping Compose pill to WindowManager,
 *    and automatically detaches the pill the instant the call ends.
 */
class FloatingCallOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var overlayView: ComposeView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var overlayLifecycleOwner: OverlayLifecycleOwner? = null
    private var snapAnimator: ValueAnimator? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val expandedState = mutableStateOf(false)
    private var isPreviewSession = false
    private var isMonitoringMode = false
    private var observerStarted = false
    private var livePollJob: Job? = null

    private val app: SplitAudioApplication
        get() = application as SplitAudioApplication

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_DISMISS) {
            isPreviewSession = false
            isMonitoringMode = false
            stopSelf()
            return START_NOT_STICKY
        }

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        when (action) {
            ACTION_SHOW_PREVIEW -> {
                isPreviewSession = true
            }
            ACTION_START_MONITORING -> {
                isMonitoringMode = true
            }
            ACTION_SHOW_CALL -> {
                isPreviewSession = false
                isMonitoringMode = app.audioRoutingEngine.routingState.value.isSplitRequested
            }
        }

        startForegroundSafe()
        startStateObserversIfNeeded()
        syncOverlayVisibility()

        return START_STICKY
    }

    override fun onDestroy() {
        livePollJob?.cancel()
        snapAnimator?.cancel()
        serviceScope.cancel()
        detachOverlayWindow()
        super.onDestroy()
    }

    private fun startStateObserversIfNeeded() {
        if (observerStarted) return
        observerStarted = true

        serviceScope.launch {
            app.callCoordinator.callState.collectLatest { state ->
                if (state.isCallOngoing) {
                    isPreviewSession = false
                }
                syncOverlayVisibility()
            }
        }

        serviceScope.launch {
            app.audioRoutingEngine.routingState.collectLatest { routing ->
                isMonitoringMode = routing.isSplitRequested
                syncOverlayVisibility()
            }
        }

        // Lightweight safety poll while service is active so OEM ROMs (Vivo/Funtouch) never miss
        // a cellular or WhatsApp call mode transition while SplitAudio is in the background.
        livePollJob?.cancel()
        livePollJob = serviceScope.launch {
            while (isActive) {
                app.callCoordinator.pollLiveCallStateNow()
                delay(1500L)
            }
        }
    }

    private fun syncOverlayVisibility() {
        val callState = app.callCoordinator.callState.value
        val prefs = app.callCoordinator.preferences.value
        val shouldShowPill = Settings.canDrawOverlays(this) && (
            isPreviewSession ||
                callState.isOverlayPreviewMode ||
                (callState.isCallOngoing && prefs.showFloatingBarOnCall)
            )

        if (shouldShowPill) {
            if (overlayView == null) {
                attachOverlayWindow()
            }
            updateNotification(activeOverlay = true)
        } else {
            if (overlayView != null) {
                detachOverlayWindow()
            }
            if (isMonitoringMode || app.audioRoutingEngine.routingState.value.isSplitRequested) {
                updateNotification(activeOverlay = false)
            } else {
                stopSelf()
            }
        }
    }

    private fun buildNotification(activeOverlay: Boolean): Notification {
        val notificationManager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && notificationManager != null) {
            val channel = NotificationChannel(
                CHANNEL_OVERLAY,
                getString(R.string.notification_channel_overlay_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_overlay_desc)
            }
            notificationManager.createNotificationChannel(channel)
        }

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            201,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_OVERLAY)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val contentText = when {
            isPreviewSession -> "Floating call pill preview active"
            activeOverlay -> getString(R.string.notification_overlay_text)
            else -> "SplitAudio armed — floating pill will appear automatically when a call starts"
        }

        return builder
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(
                if (activeOverlay) getString(R.string.notification_overlay_title) else "SplitAudio Armed"
            )
            .setContentText(contentText)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun startForegroundSafe() {
        val notification = buildNotification(activeOverlay = overlayView != null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(activeOverlay: Boolean) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        runCatching { nm.notify(NOTIFICATION_ID, buildNotification(activeOverlay)) }
    }

    private fun attachOverlayWindow() {
        val wm = windowManager ?: return
        val density = resources.displayMetrics.density
        val initialY = (140 * density).roundToInt()
        val marginPx = (12 * density).roundToInt()

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = marginPx
            y = initialY
        }
        layoutParams = params
        expandedState.value = false

        val lifecycleOwner = OverlayLifecycleOwner().also { it.onCreate() }
        overlayLifecycleOwner = lifecycleOwner

        val composeView = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setViewTreeLifecycleOwner(lifecycleOwner)
            setViewTreeViewModelStoreOwner(lifecycleOwner)
            setViewTreeSavedStateRegistryOwner(lifecycleOwner)

            setContent {
                val callState by app.callCoordinator.callState.collectAsState()
                val routingState by app.audioRoutingEngine.routingState.collectAsState()
                val prefs by app.callCoordinator.preferences.collectAsState()

                SplitAudioTheme(themeMode = prefs.themeMode) {
                    FloatingCallBarContent(
                        callState = callState,
                        routingState = routingState,
                        preferences = prefs,
                        isExpanded = expandedState.value,
                        onToggleExpanded = { expand ->
                            expandedState.value = expand
                            if (!expand) {
                                snapToNearestEdge()
                            } else {
                                clampInsideScreen()
                            }
                        },
                        onDragDelta = { dx, dy ->
                            moveWindowBy(dx.roundToInt(), dy.roundToInt())
                        },
                        onDragFinished = {
                            if (!expandedState.value) {
                                snapToNearestEdge()
                            } else {
                                clampInsideScreen()
                            }
                        },
                        onToggleMute = { app.callCoordinator.toggleMicrophoneMute() },
                        onSelectRoute = { route -> app.callCoordinator.switchCallOutput(route) },
                        onToggleSplit = {
                            if (routingState.isSplitRequested) {
                                app.audioRoutingEngine.disableSplitAudio(prefs.restoreAudioOnCallEnd)
                            } else {
                                app.audioRoutingEngine.enableSplitAudio(isCallActive = callState.isCallOngoing)
                            }
                        },
                        onUnmuteResumeMedia = { app.callCoordinator.unmuteAndResumeMedia() },
                        onEndCall = { app.callCoordinator.endActiveCall() },
                        onDismissPrivacyAlert = { app.callCoordinator.dismissPrivacyAlert() },
                        onClosePreview = {
                            isPreviewSession = false
                            app.callCoordinator.stopOverlayPreview()
                            syncOverlayVisibility()
                        }
                    )
                }
            }
        }

        overlayView = composeView
        runCatching { wm.addView(composeView, params) }
    }

    private fun moveWindowBy(dx: Int, dy: Int) {
        val wm = windowManager ?: return
        val view = overlayView ?: return
        val params = layoutParams ?: return
        snapAnimator?.cancel()

        val displayMetrics = resources.displayMetrics
        val maxY = (displayMetrics.heightPixels - view.height.coerceAtLeast(120)).coerceAtLeast(0)
        params.x += dx
        params.y = (params.y + dy).coerceIn(0, maxY)
        runCatching { wm.updateViewLayout(view, params) }
    }

    private fun clampInsideScreen() {
        val wm = windowManager ?: return
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val density = resources.displayMetrics.density
        val marginPx = (10 * density).roundToInt()
        val screenWidth = resources.displayMetrics.widthPixels
        val viewWidth = view.width.coerceAtLeast((296 * density).roundToInt())
        val maxX = (screenWidth - viewWidth - marginPx).coerceAtLeast(marginPx)
        params.x = params.x.coerceIn(marginPx, maxX)
        runCatching { wm.updateViewLayout(view, params) }
    }

    private fun snapToNearestEdge() {
        val wm = windowManager ?: return
        val view = overlayView ?: return
        val params = layoutParams ?: return

        val density = resources.displayMetrics.density
        val marginPx = (10 * density).roundToInt()
        val screenWidth = resources.displayMetrics.widthPixels
        val viewWidth = view.width.coerceAtLeast((120 * density).roundToInt())
        val centerX = params.x + viewWidth / 2
        val targetX = if (centerX < screenWidth / 2) {
            marginPx
        } else {
            (screenWidth - viewWidth - marginPx).coerceAtLeast(marginPx)
        }

        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofInt(params.x, targetX).apply {
            duration = 260L
            interpolator = DecelerateInterpolator(2.0f)
            addUpdateListener { anim ->
                params.x = anim.animatedValue as Int
                runCatching { wm.updateViewLayout(view, params) }
            }
            start()
        }
    }

    private fun detachOverlayWindow() {
        val wm = windowManager
        val view = overlayView
        if (wm != null && view != null) {
            runCatching { wm.removeView(view) }
        }
        overlayView = null
        overlayLifecycleOwner?.onDestroy()
        overlayLifecycleOwner = null
        layoutParams = null
    }

    companion object {
        const val ACTION_START_MONITORING = "com.example.splitaudio.ACTION_START_MONITORING"
        const val ACTION_SHOW_CALL = "com.example.splitaudio.ACTION_SHOW_CALL"
        const val ACTION_SHOW_PREVIEW = "com.example.splitaudio.ACTION_SHOW_PREVIEW"
        const val ACTION_DISMISS = "com.example.splitaudio.ACTION_DISMISS"
        const val CHANNEL_OVERLAY = "splitaudio_overlay_channel"
        const val NOTIFICATION_ID = 4020
    }
}
