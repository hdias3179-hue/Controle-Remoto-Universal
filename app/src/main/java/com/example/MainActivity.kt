package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.i18n.AppStringsProvider
import com.example.ui.components.AmbientVioletBackground
import com.example.ui.components.FloatingPurpleBottomNav
import com.example.ui.components.PairingDialog
import com.example.ui.screens.ChannelScreen
import com.example.ui.screens.DiscoveryScreen
import com.example.ui.screens.MyTvsScreen
import com.example.ui.screens.RemoteScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.UniversalRemoteTheme
import com.example.viewmodel.RemoteViewModel

object Routes {
    const val REMOTE = "remote"
    const val CHANNEL = "channel"
    const val CAST = "cast"
    const val SETTINGS = "settings"
    const val DISCOVERY = "discovery"
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            UniversalRemoteApp()
        }
    }
}

@Composable
fun UniversalRemoteApp(
    remoteViewModel: RemoteViewModel = viewModel(),
) {
    val uiState by remoteViewModel.uiState.collectAsStateWithLifecycle()
    val savedTvs by remoteViewModel.savedTvs.collectAsStateWithLifecycle()
    val settings by remoteViewModel.settings.collectAsStateWithLifecycle()
    val strings = remember(settings.language) { AppStringsProvider.get(settings.language) }

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: Routes.REMOTE
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.feedbackBanner) {
        val msg = uiState.feedbackBanner
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            remoteViewModel.clearBanner()
        }
    }

    UniversalRemoteTheme(themeMode = settings.themeMode) {
        AmbientVioletBackground {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val useNavigationRail = maxWidth >= 600.dp

                val navRoutes = listOf(Routes.REMOTE, Routes.CHANNEL, Routes.CAST, Routes.SETTINGS)
                val navLabels = listOf(strings.navHome, strings.navRemote, strings.navMyTvs, strings.navSettings)
                val navIcons = listOf(
                    Icons.Rounded.Edit,
                    Icons.Rounded.Sensors,
                    Icons.Rounded.Cast,
                    Icons.Rounded.Settings,
                )
                val selectedNavIndex = navRoutes.indexOf(currentRoute).coerceAtLeast(0)

                val navigateToTab: (Int) -> Unit = { idx ->
                    remoteViewModel.triggerButtonFeedback()
                    val route = navRoutes[idx]
                    navController.navigate(route) {
                        popUpTo(Routes.REMOTE) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                }

                Scaffold(
                    containerColor = Color.Transparent,
                    contentColor = MaterialTheme.colorScheme.onBackground,
                    contentWindowInsets = WindowInsets.statusBars,
                    snackbarHost = {
                        SnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.padding(bottom = 84.dp),
                        )
                    },
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
                        Row(modifier = Modifier.fillMaxSize()) {
                            if (useNavigationRail && currentRoute != Routes.DISCOVERY) {
                                NavigationRail(
                                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                                ) {
                                    navRoutes.forEachIndexed { idx, route ->
                                        NavigationRailItem(
                                            selected = currentRoute == route,
                                            onClick = { navigateToTab(idx) },
                                            icon = { Icon(navIcons[idx], contentDescription = navLabels[idx]) },
                                            label = { Text(navLabels[idx]) },
                                            modifier = Modifier.testTag("rail_$route"),
                                        )
                                    }
                                }
                            }

                            NavHost(
                                navController = navController,
                                startDestination = Routes.REMOTE,
                                modifier = Modifier.weight(1f),
                            ) {
                                composable(Routes.REMOTE) {
                                    RemoteScreen(
                                        uiState = uiState,
                                        strings = strings,
                                        onCommand = remoteViewModel::sendRemoteCommand,
                                        onSendText = remoteViewModel::sendKeyboardText,
                                        onLaunchApp = remoteViewModel::launchTvApp,
                                        onButtonFeedback = remoteViewModel::triggerButtonFeedback,
                                        onOpenCast = { navigateToTab(2) },
                                        onOpenChannelTab = { navigateToTab(1) },
                                        onStartSleepTimer = remoteViewModel::startSleepTimer,
                                        onCancelSleepTimer = remoteViewModel::cancelSleepTimer,
                                        onRunRoutine = remoteViewModel::runRoutine,
                                        onShowMessage = remoteViewModel::showBanner,
                                    )
                                }

                                composable(Routes.CHANNEL) {
                                    ChannelScreen(
                                        uiState = uiState,
                                        strings = strings,
                                        onCommand = remoteViewModel::sendRemoteCommand,
                                        onLaunchApp = remoteViewModel::launchTvApp,
                                        onRefreshApps = remoteViewModel::refreshTvApps,
                                        onToggleIrMode = remoteViewModel::toggleIrMode,
                                        onSelectIrBrand = remoteViewModel::selectIrBrand,
                                        onOpenCast = { navigateToTab(2) },
                                        onStartSleepTimer = remoteViewModel::startSleepTimer,
                                        onCancelSleepTimer = remoteViewModel::cancelSleepTimer,
                                        onRunRoutine = remoteViewModel::runRoutine,
                                        onAddCustomRoutine = remoteViewModel::addCustomRoutine,
                                        onDeleteCustomRoutine = remoteViewModel::deleteCustomRoutine,
                                    )
                                }

                                composable(Routes.CAST) {
                                    MyTvsScreen(
                                        uiState = uiState,
                                        savedTvs = savedTvs,
                                        strings = strings,
                                        onAddTv = {
                                            remoteViewModel.triggerButtonFeedback()
                                            navController.navigate(Routes.DISCOVERY)
                                        },
                                        onConnect = { tv ->
                                            remoteViewModel.triggerButtonFeedback()
                                            remoteViewModel.connectToSavedTv(tv) {
                                                navigateToTab(0)
                                            }
                                        },
                                        onDisconnect = remoteViewModel::disconnectActiveTv,
                                        onRename = remoteViewModel::renameTv,
                                        onSetPrimary = remoteViewModel::setPrimaryTv,
                                        onDelete = remoteViewModel::deleteTv,
                                        onCheckConnection = remoteViewModel::checkTvConnection,
                                    )
                                }

                                composable(Routes.DISCOVERY) {
                                    DiscoveryScreen(
                                        uiState = uiState,
                                        strings = strings,
                                        onStartDiscovery = { remoteViewModel.startDiscovery() },
                                        onConnectDiscovered = { discovered ->
                                            remoteViewModel.triggerButtonFeedback()
                                            remoteViewModel.connectDiscoveredTv(discovered) {
                                                navController.navigate(Routes.REMOTE) {
                                                    popUpTo(Routes.REMOTE) { inclusive = true }
                                                }
                                            }
                                        },
                                        onManualAdd = { ip, name, brand, mac ->
                                            remoteViewModel.triggerButtonFeedback()
                                            remoteViewModel.addAndConnectManualTv(ip, name, brand, mac) {
                                                navController.navigate(Routes.REMOTE) {
                                                    popUpTo(Routes.REMOTE) { inclusive = true }
                                                }
                                            }
                                        },
                                        onBack = {
                                            remoteViewModel.triggerButtonFeedback()
                                            remoteViewModel.stopDiscovery()
                                            navController.popBackStack()
                                        },
                                    )
                                }

                                composable(Routes.SETTINGS) {
                                    SettingsScreen(
                                        settings = settings,
                                        logs = uiState.logs,
                                        strings = strings,
                                        onSetTheme = remoteViewModel::setThemeMode,
                                        onSetHaptic = remoteViewModel::setHapticEnabled,
                                        onSetSound = remoteViewModel::setSoundEnabled,
                                        onSetAutoReconnect = remoteViewModel::setAutoReconnect,
                                        onSetLanguage = remoteViewModel::setLanguage,
                                        onOpenMyTvs = { navigateToTab(2) },
                                        onSetNotificationRemote = remoteViewModel::setNotificationRemoteEnabled,
                                        onPinWidget = { remoteViewModel.requestPinHomeWidget(strings.pinWidgetManualHint) },
                                        onNotificationDenied = { remoteViewModel.showBanner(strings.notificationPermissionDenied) },
                                    )
                                }
                            }
                        }

                        if (!useNavigationRail && currentRoute != Routes.DISCOVERY) {
                            FloatingPurpleBottomNav(
                                selectedIndex = selectedNavIndex,
                                labels = navLabels,
                                icons = navIcons,
                                routes = navRoutes,
                                onSelect = navigateToTab,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }

                uiState.pairingDialog?.let { pairing ->
                    PairingDialog(
                        state = pairing,
                        strings = strings,
                        onSubmitCode = { code ->
                            remoteViewModel.submitPairingCode(code) {
                                navController.navigate(Routes.REMOTE) {
                                    popUpTo(Routes.REMOTE) { inclusive = true }
                                }
                            }
                        },
                        onDismiss = remoteViewModel::dismissPairingDialog,
                    )
                }
            }
        }
    }
}
