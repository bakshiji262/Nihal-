package com.example

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.model.AppThemeMode
import com.example.telecom.DialerActivity
import com.example.telecom.PermissionChecker
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.DiagnosticsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.SplitAudioTheme
import com.example.viewmodel.SplitAudioViewModel

private const val ROUTE_DASHBOARD = "dashboard"
private const val ROUTE_DIAGNOSTICS = "diagnostics"
private const val ROUTE_SETTINGS = "settings"

private data class NavDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

class MainActivity : ComponentActivity() {

    private val viewModel: SplitAudioViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val preferences by viewModel.preferences.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val useDarkBars = when (preferences.themeMode) {
                AppThemeMode.SYSTEM -> systemDark
                AppThemeMode.OLED_DARK -> true
                AppThemeMode.CLEAN_LIGHT -> false
            }

            DisposableEffect(useDarkBars) {
                enableEdgeToEdge(
                    statusBarStyle = if (useDarkBars) {
                        SystemBarStyle.dark(Color.Transparent.toArgb())
                    } else {
                        SystemBarStyle.light(Color.Transparent.toArgb(), Color.Transparent.toArgb())
                    },
                    navigationBarStyle = if (useDarkBars) {
                        SystemBarStyle.dark(Color.Transparent.toArgb())
                    } else {
                        SystemBarStyle.light(Color.Transparent.toArgb(), Color.Transparent.toArgb())
                    }
                )
                onDispose {}
            }

            SplitAudioTheme(themeMode = preferences.themeMode) {
                SplitAudioRoot(viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun SplitAudioRoot(viewModel: SplitAudioViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val routingState by viewModel.routingState.collectAsStateWithLifecycle()
    val callState by viewModel.callState.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val diagnosticReport by viewModel.diagnosticReport.collectAsStateWithLifecycle()
    val feasibilityState by viewModel.feasibilityTestState.collectAsStateWithLifecycle()
    val bannerMessage by viewModel.statusBannerMessage.collectAsStateWithLifecycle()

    // Refresh real hardware and permission state whenever returning to the app
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshAll()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(bannerMessage) {
        val msg = bannerMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    val singlePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshAll()
    }

    val dialerRoleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshAll()
    }

    val requestBluetoothPermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            singlePermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            viewModel.refreshAll()
        }
    }

    val requestPhoneStatePermission: () -> Unit = {
        singlePermissionLauncher.launch(Manifest.permission.READ_PHONE_STATE)
    }

    val requestAnswerCallsPermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            singlePermissionLauncher.launch(Manifest.permission.ANSWER_PHONE_CALLS)
        } else {
            viewModel.refreshAll()
        }
    }

    val requestNotificationPermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            singlePermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.refreshAll()
        }
    }

    val requestOverlayPermission: () -> Unit = {
        runCatching { context.startActivity(PermissionChecker.createOverlaySettingsIntent(context)) }
    }

    val openBluetoothSettings: () -> Unit = {
        runCatching { context.startActivity(PermissionChecker.createBluetoothSettingsIntent()) }
    }

    val openVolumePanel: () -> Unit = {
        runCatching { context.startActivity(PermissionChecker.createSystemVolumePanelIntent()) }
    }

    val openSoundSettings: () -> Unit = {
        runCatching { context.startActivity(PermissionChecker.createSoundSettingsIntent()) }
    }

    val requestDefaultDialerRole: () -> Unit = {
        val intent = PermissionChecker.createDefaultDialerRoleIntent(context)
        if (intent != null) {
            runCatching { dialerRoleLauncher.launch(intent) }
        } else {
            runCatching { context.startActivity(PermissionChecker.createDefaultAppsSettingsIntent()) }
        }
    }

    val openDefaultAppsSettings: () -> Unit = {
        runCatching { context.startActivity(PermissionChecker.createDefaultAppsSettingsIntent()) }
    }

    val openDialerKeypad: () -> Unit = {
        runCatching {
            context.startActivity(Intent(context, DialerActivity::class.java))
        }
    }

    val destinations = remember {
        listOf(
            NavDestination(
                route = ROUTE_DASHBOARD,
                labelRes = R.string.nav_dashboard,
                selectedIcon = Icons.Filled.GraphicEq,
                unselectedIcon = Icons.Outlined.GraphicEq,
                testTag = "nav_dashboard_tab"
            ),
            NavDestination(
                route = ROUTE_DIAGNOSTICS,
                labelRes = R.string.nav_diagnostics,
                selectedIcon = Icons.Filled.HealthAndSafety,
                unselectedIcon = Icons.Outlined.HealthAndSafety,
                testTag = "nav_diagnostics_tab"
            ),
            NavDestination(
                route = ROUTE_SETTINGS,
                labelRes = R.string.nav_settings,
                selectedIcon = Icons.Filled.Settings,
                unselectedIcon = Icons.Outlined.Settings,
                testTag = "nav_settings_tab"
            )
        )
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: ROUTE_DASHBOARD

    val navigateToTab: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        destinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateToTab(dest.route) },
                                modifier = Modifier.testTag(dest.testTag),
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(dest.labelRes),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        destinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateToTab(dest.route) },
                                modifier = Modifier.testTag(dest.testTag),
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(dest.labelRes),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    NavHost(
                        navController = navController,
                        startDestination = ROUTE_DASHBOARD
                    ) {
                        composable(ROUTE_DASHBOARD) {
                            DashboardScreen(
                                routingState = routingState,
                                callState = callState,
                                permissions = permissions,
                                onToggleSplitAudio = viewModel::toggleSplitAudio,
                                onCallVolumeChange = viewModel::setCallVolume,
                                onMediaVolumeChange = viewModel::setMediaVolume,
                                onToggleMicMute = viewModel::toggleMicrophoneMute,
                                onSelectCallOutput = viewModel::selectCallOutput,
                                onEndCall = viewModel::endActiveCall,
                                onDismissPrivacyAlert = viewModel::dismissPrivacyAlert,
                                onRequestBluetoothPermission = requestBluetoothPermission,
                                onOpenBluetoothSettings = openBluetoothSettings,
                                onOpenVolumePanel = openVolumePanel,
                                onUnmuteResumeMedia = viewModel::unmuteAndResumeMedia,
                                onOpenDiagnosticsTest = {
                                    navigateToTab(ROUTE_DIAGNOSTICS)
                                },
                                onPreviewFloatingBar = {
                                    if (permissions.overlayGranted) {
                                        viewModel.startOverlayPreview()
                                    } else {
                                        requestOverlayPermission()
                                    }
                                },
                                onRefresh = viewModel::refreshAll
                            )
                        }

                        composable(ROUTE_DIAGNOSTICS) {
                            DiagnosticsScreen(
                                report = diagnosticReport,
                                feasibilityState = feasibilityState,
                                isInActiveCall = callState.isCallOngoing || routingState.isInCallAudioMode,
                                onRunFeasibilityTest = viewModel::runFeasibilityTest,
                                onConfirmFeasibility = viewModel::recordFeasibilityResult,
                                onResetFeasibility = viewModel::resetFeasibilityTest,
                                onOpenBluetoothSettings = openBluetoothSettings,
                                onOpenSoundSettings = openSoundSettings,
                                onRefresh = viewModel::refreshAll
                            )
                        }

                        composable(ROUTE_SETTINGS) {
                            SettingsScreen(
                                preferences = preferences,
                                permissions = permissions,
                                onAutoEnableChange = viewModel::setAutoEnableOnCall,
                                onRestoreAudioChange = viewModel::setRestoreAudioOnCallEnd,
                                onPrivacyGuardChange = viewModel::setBtDisconnectPrivacyGuard,
                                onConfirmEndCallChange = viewModel::setConfirmBeforeEndCall,
                                onShowFloatingBarChange = viewModel::setShowFloatingBarOnCall,
                                onThemeModeChange = viewModel::setThemeMode,
                                onRequestBluetoothPermission = requestBluetoothPermission,
                                onRequestPhoneStatePermission = requestPhoneStatePermission,
                                onRequestAnswerCallsPermission = requestAnswerCallsPermission,
                                onRequestOverlayPermission = requestOverlayPermission,
                                onRequestNotificationPermission = requestNotificationPermission,
                                onRequestDefaultDialerRole = requestDefaultDialerRole,
                                onOpenDefaultAppsSettings = openDefaultAppsSettings,
                                onOpenDialerKeypad = openDialerKeypad
                            )
                        }
                    }
                }
            }
        }
    }
}
