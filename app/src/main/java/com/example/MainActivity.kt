package com.example

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.SettingsRemote
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.FullscreenInputMode
import com.example.model.OrientationMode
import com.example.model.RcTab
import com.example.tiles.QuickRemoteTileService
import com.example.ui.components.RcTopHeader
import com.example.ui.components.TargetProfileBottomSheet
import com.example.ui.components.ThemePaletteBottomSheet
import com.example.ui.screens.AppLockOverlay
import com.example.ui.screens.CastScreen
import com.example.ui.screens.ConnectScreen
import com.example.ui.screens.ConnectionGuideSheet
import com.example.ui.screens.FullscreenInputHost
import com.example.ui.screens.GamepadScreen
import com.example.ui.screens.InputScreen
import com.example.ui.screens.RemoteScreen
import com.example.ui.screens.SpecsScreen
import com.example.ui.screens.WelcomeScreen
import com.example.ui.theme.RcTheme
import com.example.viewmodel.RcViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: RcViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleLaunchIntent(intent)
        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val gamepadFullscreen by viewModel.gamepadFullscreen.collectAsStateWithLifecycle()
            val orientationMode by viewModel.orientationMode.collectAsStateWithLifecycle()

            DisposableEffect(settings.keepScreenOn) {
                if (settings.keepScreenOn) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            }

            // Fullscreen landscape editor or user-selectable Auto/Landscape/Portrait rotation
            DisposableEffect(gamepadFullscreen, orientationMode) {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                if (gamepadFullscreen) {
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    controller.systemBarsBehavior =
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    controller.hide(WindowInsetsCompat.Type.systemBars())
                } else {
                    requestedOrientation = when (orientationMode) {
                        OrientationMode.AUTO -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
                        OrientationMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        OrientationMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                    }
                    controller.show(WindowInsetsCompat.Type.systemBars())
                }
                onDispose {
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
                    controller.show(WindowInsetsCompat.Type.systemBars())
                }
            }

            RcTheme(
                accentPalette = settings.accentPalette,
                themeMode = settings.themeMode,
            ) {
                RcAppShell(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        viewModel.onAppForegrounded()
    }

    override fun onStop() {
        super.onStop()
        viewModel.onAppBackgrounded()
    }

    private fun handleLaunchIntent(intent: Intent?) {
        when (intent?.getStringExtra(QuickRemoteTileService.EXTRA_LAUNCH_TAB)) {
            "remote" -> viewModel.selectTab(RcTab.REMOTE)
            "cast" -> viewModel.selectTab(RcTab.CAST)
        }
    }
}

private data class NavEntry(
    val tab: RcTab,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

private val NAV_ENTRIES = listOf(
    NavEntry(RcTab.REMOTE, R.string.nav_remote, Icons.Rounded.SettingsRemote, Icons.Outlined.SettingsRemote),
    NavEntry(RcTab.GAMEPAD, R.string.nav_gamepad, Icons.Rounded.SportsEsports, Icons.Outlined.SportsEsports),
    NavEntry(RcTab.INPUT, R.string.nav_input, Icons.Rounded.Keyboard, Icons.Outlined.Keyboard),
    NavEntry(RcTab.CAST, R.string.nav_cast, Icons.Rounded.Cast, Icons.Outlined.Cast),
    NavEntry(RcTab.CONNECT, R.string.nav_connect, Icons.Rounded.Wifi, Icons.Outlined.Wifi),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RcAppShell(viewModel: RcViewModel) {
    val loadedSettings by viewModel.settingsOrNull.collectAsStateWithLifecycle()
    val settings = loadedSettings ?: run {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black))
        return
    }
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val connectionState by viewModel.connectionState.collectAsStateWithLifecycle()
    val showThemeSheet by viewModel.showThemeSheet.collectAsStateWithLifecycle()
    val showTargetSheet by viewModel.showTargetSheet.collectAsStateWithLifecycle()
    val showGuideSheet by viewModel.showGuideSheet.collectAsStateWithLifecycle()
    val showSpecsScreen by viewModel.showSpecsScreen.collectAsStateWithLifecycle()
    val gamepadFullscreen by viewModel.gamepadFullscreen.collectAsStateWithLifecycle()
    val fullscreenInputMode by viewModel.fullscreenInputMode.collectAsStateWithLifecycle()
    val gamepadEditMode by viewModel.gamepadEditMode.collectAsStateWithLifecycle()
    val gamepadState by viewModel.gamepadState.collectAsStateWithLifecycle()
    val droneState by viewModel.droneState.collectAsStateWithLifecycle()
    val stickyMods by viewModel.stickyModifiers.collectAsStateWithLifecycle()
    val txCount by viewModel.txCount.collectAsStateWithLifecycle()
    val lastTxLabel by viewModel.lastTxLabel.collectAsStateWithLifecycle()
    val receivedLogs by viewModel.receivedLogs.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()

    val btStatus by viewModel.btHid.status.collectAsStateWithLifecycle()
    val btBonded by viewModel.btHid.bondedDevices.collectAsStateWithLifecycle()
    val atvStatus by viewModel.atvRemote.status.collectAsStateWithLifecycle()
    val localIp by viewModel.lan.localIp.collectAsStateWithLifecycle()
    val serverRunning by viewModel.lan.serverRunning.collectAsStateWithLifecycle()
    val webClients by viewModel.lan.connectedWebClients.collectAsStateWithLifecycle()
    val mdnsDevices by viewModel.lan.discoveredDevices.collectAsStateWithLifecycle()
    val p2pStatus by viewModel.wifiDirect.status.collectAsStateWithLifecycle()
    val p2pPeers by viewModel.wifiDirect.peers.collectAsStateWithLifecycle()
    val awareStatus by viewModel.wifiAware.status.collectAsStateWithLifecycle()
    val awarePeers by viewModel.wifiAware.peers.collectAsStateWithLifecycle()
    val usbStatus by viewModel.usbBridge.status.collectAsStateWithLifecycle()
    val usbWireMode by viewModel.usbBridge.wireMode.collectAsStateWithLifecycle()
    val usbDevices by viewModel.usbBridge.attachedDevices.collectAsStateWithLifecycle()
    val usbTetheringIp by viewModel.usbBridge.tetheringIp.collectAsStateWithLifecycle()
    val mavlinkStatus by viewModel.mavlink.status.collectAsStateWithLifecycle()
    val rfbStatus by viewModel.rfb.status.collectAsStateWithLifecycle()
    val oscStatus by viewModel.osc.status.collectAsStateWithLifecycle()
    val orientationMode by viewModel.orientationMode.collectAsStateWithLifecycle()

    val fcastSenderStatus by viewModel.fcast.senderStatus.collectAsStateWithLifecycle()
    val fcastReceivers by viewModel.fcast.discoveredReceivers.collectAsStateWithLifecycle()
    val fcastPlayback by viewModel.fcast.senderPlayback.collectAsStateWithLifecycle()
    val fcastVolume by viewModel.fcast.senderVolume.collectAsStateWithLifecycle()
    val fcastError by viewModel.fcast.senderError.collectAsStateWithLifecycle()
    val fcastReceiverRunning by viewModel.fcast.receiverRunning.collectAsStateWithLifecycle()
    val fcastReceiverPort by viewModel.fcast.receiverPort.collectAsStateWithLifecycle()
    val fcastReceiverError by viewModel.fcast.receiverError.collectAsStateWithLifecycle()
    val fcastClientCount by viewModel.fcast.receiverClientCount.collectAsStateWithLifecycle()
    val fcastReceiverMedia by viewModel.fcast.receiverMedia.collectAsStateWithLifecycle()
    val mirrorActive by viewModel.mirrorActive.collectAsStateWithLifecycle()
    val lastCastLabel by viewModel.lastCastLabel.collectAsStateWithLifecycle()
    val libraryItems by viewModel.libraryItems.collectAsStateWithLifecycle()
    val btTorrents by viewModel.btTorrents.collectAsStateWithLifecycle()
    val i2pTorrents by viewModel.i2pTorrents.collectAsStateWithLifecycle()
    val i2pRouterStatus by viewModel.i2pRouterStatus.collectAsStateWithLifecycle()
    val appLocked by viewModel.appLocked.collectAsStateWithLifecycle()
    val pinCredential by viewModel.pinCredential.collectAsStateWithLifecycle()
    val castQueue by viewModel.castQueue.collectAsStateWithLifecycle()
    val castQueueIndex by viewModel.castQueueIndex.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }

    if (appLocked && settings.appLockEnabled) {
        AppLockOverlay(
            biometricEnabled = settings.appLockBiometric,
            hasPinConfigured = pinCredential != null,
            onVerifyPin = viewModel::verifyPin,
            onUnlocked = viewModel::unlockApp,
        )
        return
    }

    LaunchedEffect(statusBanner) {
        val msg = statusBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearBanner()
    }

    // Back handler exits fullscreen gamepad first, then Specs, then returns to Remote tab
    BackHandler(enabled = gamepadFullscreen) {
        viewModel.setGamepadFullscreen(false)
    }
    BackHandler(enabled = !gamepadFullscreen && showSpecsScreen) {
        viewModel.setShowSpecsScreen(false)
    }
    BackHandler(enabled = !gamepadFullscreen && !showSpecsScreen && selectedTab != RcTab.REMOTE) {
        viewModel.selectTab(RcTab.REMOTE)
    }

    when {
        gamepadFullscreen -> {
            FullscreenInputHost(
                mode = fullscreenInputMode,
                targetProfile = settings.targetProfile,
                remoteLayoutStyle = settings.remoteLayoutStyle,
                gamepadLayoutStyle = settings.gamepadLayoutStyle,
                gamepadState = gamepadState,
                gamepadPlacementsByStyle = settings.gamepadPlacementsByStyle,
                panelPlacementsByMode = settings.panelPlacementsByMode,
                droneState = droneState,
                stickyModifiers = stickyMods,
                editMode = gamepadEditMode,
                onSelectMode = viewModel::setFullscreenInputMode,
                onRemoteLayoutChange = viewModel::setRemoteLayout,
                onToggleEditMode = viewModel::setGamepadEditMode,
                onUpdateGamepadPlacement = viewModel::updateGamepadPlacement,
                onResetGamepadPlacements = viewModel::resetGamepadPlacements,
                onUpdatePanelPlacement = viewModel::updatePanelPlacement,
                onResetPanelPlacements = viewModel::resetPanelPlacements,
                onRemoteAction = viewModel::sendRemoteAction,
                onBrowserShortcut = viewModel::sendKeyCombo,
                onMouseMove = viewModel::sendMouseMove,
                onMouseScroll = viewModel::sendMouseScroll,
                onMouseClick = viewModel::sendMouseClick,
                onToggleModifier = viewModel::toggleModifier,
                onClearModifiers = viewModel::clearModifiers,
                onKeyCombo = viewModel::sendKeyCombo,
                onUpdateGamepad = viewModel::updateGamepad,
                onPulseGamepadButton = viewModel::pulseGamepadButton,
                onUpdateDrone = viewModel::updateDrone,
                onSetDroneArmed = viewModel::setDroneArmed,
                onDroneTakeoff = viewModel::droneTakeoff,
                onDroneLand = viewModel::droneLand,
                onDroneRtl = viewModel::droneRtl,
                onExitFullscreen = { viewModel.setGamepadFullscreen(false) },
            )
        }

        !settings.onboardingComplete -> {
            WelcomeScreen(
                currentPalette = settings.accentPalette,
                onSelectPalette = viewModel::setAccentPalette,
                onGetStarted = viewModel::completeOnboarding,
                onOpenGuide = { viewModel.setShowGuideSheet(true) },
            )
        }

        showSpecsScreen -> {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = {
                    TopAppBar(
                        title = { Text("Settings & Specs") },
                        navigationIcon = {
                            IconButton(
                                onClick = { viewModel.setShowSpecsScreen(false) },
                                modifier = Modifier.testTag("specs_back_button"),
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background,
                        ),
                    )
                },
            ) { innerPadding ->
                Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                    SpecsScreen(
                        settings = settings,
                        txCount = txCount,
                        onSelectPalette = viewModel::setAccentPalette,
                        onSelectThemeMode = viewModel::setThemeMode,
                        onSelectPreferredPlayer = viewModel::setPreferredMediaPlayer,
                        onHapticsChange = viewModel::setHapticsEnabled,
                        onKeepScreenOnChange = viewModel::setKeepScreenOn,
                        onSensitivityChange = viewModel::setPointerSensitivity,
                        onDeadzoneChange = viewModel::setStickDeadzone,
                        onPollingRateChange = viewModel::setPollingRateHz,
                        onImportSettings = viewModel::applyImportedSettings,
                        onMessage = viewModel::showMessage,
                        onOpenGuide = { viewModel.setShowGuideSheet(true) },
                        hasPinConfigured = pinCredential != null,
                        onI2pOnlyModeChange = viewModel::setI2pOnlyMode,
                        onBatterySaverChange = viewModel::setBatterySaver,
                        onKillGuardNotificationChange = viewModel::setKillGuardNotification,
                        onAppLockEnabledChange = viewModel::setAppLockEnabled,
                        onAppLockBiometricChange = viewModel::setAppLockBiometric,
                        onAppLockTimeoutChange = viewModel::setAppLockTimeoutSec,
                        onSavePin = viewModel::saveAppLockPin,
                        onClearPin = viewModel::clearAppLockPin,
                        onLockNow = viewModel::lockAppNow,
                        onTriggerKillSwitch = { viewModel.triggerEmergencyKillSwitch("Settings kill button") },
                        onSaveI2pEndpoints = viewModel::setI2pEndpoints,
                    )
                }
            }
        }

        else -> {
            val isControllerTab = selectedTab == RcTab.REMOTE ||
                selectedTab == RcTab.GAMEPAD ||
                selectedTab == RcTab.INPUT
            var chromeDrawerOpen by remember { mutableStateOf(false) }

            LaunchedEffect(selectedTab) {
                chromeDrawerOpen = false
            }

            LaunchedEffect(chromeDrawerOpen, isControllerTab) {
                if (chromeDrawerOpen && isControllerTab) {
                    delay(4500L)
                    chromeDrawerOpen = false
                }
            }

            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val useRail = maxWidth >= 600.dp

                Scaffold(
                    containerColor = Color.Black,
                    contentWindowInsets = WindowInsets.safeDrawing,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    bottomBar = {
                        if (!useRail && !isControllerTab) {
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                NAV_ENTRIES.forEach { entry ->
                                    val selected = selectedTab == entry.tab
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { viewModel.selectTab(entry.tab) },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) entry.selectedIcon else entry.unselectedIcon,
                                                contentDescription = stringResource(entry.labelRes),
                                            )
                                        },
                                        label = { Text(stringResource(entry.labelRes), maxLines = 1) },
                                        modifier = Modifier.testTag("nav_${entry.tab.route}"),
                                    )
                                }
                            }
                        }
                    },
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
                        Row(modifier = Modifier.fillMaxSize()) {
                            if (useRail && !isControllerTab) {
                                NavigationRail(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier.fillMaxHeight().windowInsetsPadding(WindowInsets(0.dp)),
                                ) {
                                    NAV_ENTRIES.forEach { entry ->
                                        val selected = selectedTab == entry.tab
                                        NavigationRailItem(
                                            selected = selected,
                                            onClick = { viewModel.selectTab(entry.tab) },
                                            icon = {
                                                Icon(
                                                    imageVector = if (selected) entry.selectedIcon else entry.unselectedIcon,
                                                    contentDescription = stringResource(entry.labelRes),
                                                )
                                            },
                                            label = { Text(stringResource(entry.labelRes), maxLines = 1) },
                                            modifier = Modifier.testTag("rail_${entry.tab.route}"),
                                        )
                                    }
                                }
                            }

                            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                if (!isControllerTab) {
                                    RcTopHeader(
                                        targetProfile = settings.targetProfile,
                                        connectionState = connectionState,
                                        onTargetClick = { viewModel.setShowTargetSheet(true) },
                                        onStatusClick = { viewModel.selectTab(RcTab.CONNECT) },
                                        onGuideClick = { viewModel.setShowGuideSheet(true) },
                                        onSpecsClick = { viewModel.setShowSpecsScreen(true) },
                                        onThemeClick = { viewModel.setShowThemeSheet(true) },
                                        onKillSwitchClick = { viewModel.triggerEmergencyKillSwitch("Header panic button") },
                                        onRotateClick = viewModel::cycleOrientationMode,
                                    )
                                }

                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(top = if (isControllerTab) 18.dp else 0.dp),
                                ) {
                                    AnimatedContent(
                                        targetState = selectedTab,
                                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                                        label = "rcTabContent",
                                    ) { tab ->
                                        when (tab) {
                                            RcTab.REMOTE -> RemoteScreen(
                                                layoutStyle = settings.remoteLayoutStyle,
                                                targetProfile = settings.targetProfile,
                                                lastTxLabel = lastTxLabel,
                                                onLayoutChange = viewModel::setRemoteLayout,
                                                onAction = viewModel::sendRemoteAction,
                                                onBrowserShortcut = viewModel::sendKeyCombo,
                                                onMouseScroll = viewModel::sendMouseScroll,
                                            )

                                            RcTab.GAMEPAD -> GamepadScreen(
                                                state = gamepadState,
                                                layoutStyle = settings.gamepadLayoutStyle,
                                                onLayoutChange = viewModel::setGamepadLayout,
                                                onUpdateGamepad = viewModel::updateGamepad,
                                                onPulseButton = viewModel::pulseGamepadButton,
                                                droneState = droneState,
                                                mavlinkStatus = mavlinkStatus,
                                                droneHost = settings.lastDroneHost,
                                                dronePort = settings.lastDronePort,
                                                onConnectDrone = viewModel::connectDrone,
                                                onDisconnectDrone = viewModel::disconnectDrone,
                                                onUpdateDrone = viewModel::updateDrone,
                                                onSetDroneArmed = viewModel::setDroneArmed,
                                                onDroneTakeoff = viewModel::droneTakeoff,
                                                onDroneLand = viewModel::droneLand,
                                                onDroneRtl = viewModel::droneRtl,
                                            )

                                            RcTab.INPUT -> InputScreen(
                                                targetProfile = settings.targetProfile,
                                                stickyModifiers = stickyMods,
                                                sensitivity = settings.pointerSensitivity,
                                                onSensitivityChange = viewModel::setPointerSensitivity,
                                                onToggleModifier = viewModel::toggleModifier,
                                                onClearModifiers = viewModel::clearModifiers,
                                                onMouseMove = viewModel::sendMouseMove,
                                                onMouseScroll = viewModel::sendMouseScroll,
                                                onMouseClick = viewModel::sendMouseClick,
                                                onKeyCombo = viewModel::sendKeyCombo,
                                                onSendText = viewModel::sendTextString,
                                            )

                                            RcTab.CAST -> CastScreen(
                                                localIp = localIp,
                                                lastFCastHost = settings.lastFCastHost,
                                                lastCastLabel = lastCastLabel,
                                                preferredMediaPlayer = settings.preferredMediaPlayer,
                                                onSelectPreferredPlayer = viewModel::setPreferredMediaPlayer,
                                                senderStatus = fcastSenderStatus,
                                                discoveredReceivers = fcastReceivers,
                                                senderPlayback = fcastPlayback,
                                                senderVolume = fcastVolume,
                                                senderError = fcastError,
                                                mirrorActive = mirrorActive,
                                                mirrorViewerUrl = "http://${localIp.takeIf { it.isNotBlank() && it != "0.0.0.0" } ?: "127.0.0.1"}:${viewModel.fcastMediaServerPort()}/mirror.ts",
                                                receiverRunning = fcastReceiverRunning,
                                                receiverPort = fcastReceiverPort,
                                                receiverError = fcastReceiverError,
                                                receiverClientCount = fcastClientCount,
                                                receiverMedia = fcastReceiverMedia,
                                                receiverQrUrlProvider = viewModel::buildFCastReceiverUrlAsync,
                                                libraryItems = libraryItems,
                                                castQueue = castQueue,
                                                castQueueIndex = castQueueIndex,
                                                onStartDiscovery = viewModel::startFCastDiscovery,
                                                onConnectReceiver = viewModel::connectFCast,
                                                onConnectFromQr = viewModel::connectFCastFromQr,
                                                onDisconnectSender = viewModel::disconnectFCast,
                                                onCastLocalUri = viewModel::castLocalMediaUri,
                                                onCastUrl = viewModel::castStreamUrl,
                                                onCastLibraryItem = viewModel::castLibraryItem,
                                                onCastQueuePrev = viewModel::castQueuePrev,
                                                onCastQueueNext = viewModel::castQueueNext,
                                                onSendPlayPause = { isPlaying ->
                                                    if (isPlaying) viewModel.fcast.sendPause() else viewModel.fcast.sendResume()
                                                },
                                                onSendStop = viewModel.fcast::sendStop,
                                                onSendSeek = viewModel.fcast::sendSeek,
                                                onSendVolume = viewModel.fcast::sendSetVolume,
                                                onSendSpeed = viewModel.fcast::sendSetSpeed,
                                                onMirrorStarted = viewModel::startScreenMirrorBroadcast,
                                                onMirrorStop = viewModel::stopScreenMirror,
                                                onToggleReceiver = viewModel::toggleFCastReceiver,
                                                onReceiverBroadcastState = viewModel.fcast::broadcastPlaybackUpdate,
                                                onReceiverSeekConsumed = viewModel.fcast::clearReceiverSeek,
                                                onSaveReceivedToLibrary = viewModel::saveReceivedToLibrary,
                                                onAddLocalLibraryUris = viewModel::addLocalLibraryUris,
                                                onScanMediaFolder = viewModel::scanMediaFolder,
                                                onAddLibraryUrl = viewModel::addLibraryUrl,
                                                onUpdateLibraryItem = viewModel::updateLibraryItem,
                                                onToggleLibraryWatched = viewModel::toggleLibraryWatched,
                                                onDeleteLibraryItem = viewModel::deleteLibraryItem,
                                                onSaveLibraryProgress = viewModel::saveLibraryProgress,
                                                onExportLibraryJson = viewModel::exportLibraryJson,
                                                onImportLibraryJson = viewModel::importLibraryJson,
                                                i2pOnlyMode = settings.i2pOnlyMode,
                                                batterySaver = settings.batterySaver,
                                                i2cpHost = settings.i2cpHost,
                                                i2cpPort = settings.i2cpPort,
                                                i2pProxyHost = settings.i2pProxyHost,
                                                i2pProxyPort = settings.i2pProxyPort,
                                                i2pRouterStatus = i2pRouterStatus,
                                                btTorrents = btTorrents,
                                                i2pTorrents = i2pTorrents,
                                                onProbeI2pRouter = viewModel::probeI2pRouter,
                                                onAddTorrentMagnet = viewModel::addTorrentMagnet,
                                                onAddTorrentBytes = viewModel::addTorrentFileBytes,
                                                onAnnounceTorrent = viewModel::announceTorrent,
                                                onToggleTorrentPaused = viewModel::toggleTorrentPaused,
                                                onToggleTorrentSequential = viewModel::toggleTorrentSequential,
                                                onSendTorrentToLibrary = viewModel::sendTorrentToLibrary,
                                                onDeleteTorrent = viewModel::deleteTorrent,
                                                onExportTorrentsJson = viewModel::exportTorrentsJson,
                                                onImportTorrentsJson = viewModel::importTorrentsJson,
                                                onMessage = viewModel::showMessage,
                                            )

                                            RcTab.CONNECT -> ConnectScreen(
                                                connectionState = connectionState,
                                                btStatus = btStatus,
                                                btBondedDevices = btBonded,
                                                atvStatus = atvStatus,
                                                localIp = localIp,
                                                serverRunning = serverRunning,
                                                webClientsCount = webClients,
                                                mdnsDevices = mdnsDevices,
                                                p2pStatus = p2pStatus,
                                                p2pPeers = p2pPeers,
                                                awareStatus = awareStatus,
                                                awarePeers = awarePeers,
                                                awareSupported = viewModel.wifiAware.isSupported,
                                                lastHostIp = settings.lastHostIp,
                                                lastHostPort = settings.lastHostPort,
                                                receivedLogs = receivedLogs,
                                                onRegisterBtHid = viewModel.btHid::registerHidApp,
                                                onRefreshBt = viewModel.btHid::refreshBondedDevices,
                                                onStartMdnsScan = viewModel.lan::startMdnsDiscovery,
                                                onToggleCompanionServer = { enable ->
                                                    if (enable) viewModel.lan.startCompanionServer()
                                                    else viewModel.lan.stopCompanionServer()
                                                },
                                                onConnectManualHost = viewModel::connectManualHost,
                                                onConnectDevice = viewModel::connectDiscoveredDevice,
                                                onSubmitAtvPin = viewModel::submitAtvPin,
                                                onStartP2pScan = viewModel.wifiDirect::discoverPeers,
                                                onAwarePublish = viewModel.wifiAware::startPublish,
                                                onAwareSubscribe = viewModel.wifiAware::startSubscribe,
                                                onAwareStop = viewModel.wifiAware::stopSessions,
                                                onDisconnectAll = viewModel::disconnectAll,
                                                onClearLogs = viewModel::clearReceivedLogs,
                                                usbStatus = usbStatus,
                                                usbWireMode = usbWireMode,
                                                usbDevices = usbDevices,
                                                usbTetheringIp = usbTetheringIp,
                                                onSelectUsbWireMode = viewModel.usbBridge::setWireMode,
                                                onRefreshUsb = viewModel.usbBridge::refreshDevices,
                                                onConnectUsb = viewModel.usbBridge::connectDevice,
                                                onDisconnectUsb = viewModel.usbBridge::disconnect,
                                                onStartUsbTetherServer = viewModel::startUsbTetheringServer,
                                                rfbStatus = rfbStatus,
                                                oscStatus = oscStatus,
                                                onConnectRfb = viewModel::connectRfbDesktop,
                                                onDisconnectRfb = viewModel::disconnectRfbDesktop,
                                                onConnectOsc = viewModel::connectOscEndpoint,
                                                onDisconnectOsc = viewModel::disconnectOscEndpoint,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Auto-hidden edge handle for empty AMOLED controller canvas (portrait + landscape)
                        if (isControllerTab) {
                            if (!chromeDrawerOpen) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .fillMaxWidth(0.44f)
                                        .height(48.dp)
                                        .pointerInput(Unit) {
                                            detectVerticalDragGestures { _, dragAmount ->
                                                if (dragAmount > 10f) chromeDrawerOpen = true
                                            }
                                        }
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = { chromeDrawerOpen = true },
                                        )
                                        .testTag("controller_menu_handle"),
                                    contentAlignment = Alignment.TopCenter,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .padding(top = 6.dp)
                                            .width(46.dp)
                                            .height(4.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)),
                                    )
                                }
                            }

                            AnimatedVisibility(
                                visible = chromeDrawerOpen,
                                enter = slideInVertically { -it } + fadeIn(),
                                exit = slideOutVertically { -it } + fadeOut(),
                                modifier = Modifier.align(Alignment.TopCenter),
                            ) {
                                Surface(
                                    color = Color(0xF0080808),
                                    shape = RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .pointerInput(Unit) {
                                            detectVerticalDragGestures { _, dragAmount ->
                                                if (dragAmount < -10f) chromeDrawerOpen = false
                                            }
                                        },
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        RcTopHeader(
                                            targetProfile = settings.targetProfile,
                                            connectionState = connectionState,
                                            onTargetClick = {
                                                chromeDrawerOpen = false
                                                viewModel.setShowTargetSheet(true)
                                            },
                                            onStatusClick = {
                                                chromeDrawerOpen = false
                                                viewModel.selectTab(RcTab.CONNECT)
                                            },
                                            onGuideClick = {
                                                chromeDrawerOpen = false
                                                viewModel.setShowGuideSheet(true)
                                            },
                                            onSpecsClick = {
                                                chromeDrawerOpen = false
                                                viewModel.setShowSpecsScreen(true)
                                            },
                                            onThemeClick = {
                                                chromeDrawerOpen = false
                                                viewModel.setShowThemeSheet(true)
                                            },
                                            onKillSwitchClick = {
                                                chromeDrawerOpen = false
                                                viewModel.triggerEmergencyKillSwitch("Header panic button")
                                            },
                                            onRotateClick = {
                                                chromeDrawerOpen = false
                                                viewModel.cycleOrientationMode()
                                            },
                                        )
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState())
                                                .padding(horizontal = 10.dp),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            NAV_ENTRIES.forEach { entry ->
                                                val selected = selectedTab == entry.tab
                                                Surface(
                                                    onClick = {
                                                        chromeDrawerOpen = false
                                                        viewModel.selectTab(entry.tab)
                                                    },
                                                    shape = CircleShape,
                                                    color = if (selected) MaterialTheme.colorScheme.primary
                                                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                                                    contentColor = if (selected) MaterialTheme.colorScheme.onPrimary
                                                    else MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.height(48.dp).testTag("nav_${entry.tab.route}"),
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 12.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                                    ) {
                                                        Icon(
                                                            imageVector = if (selected) entry.selectedIcon else entry.unselectedIcon,
                                                            contentDescription = stringResource(entry.labelRes),
                                                            modifier = Modifier.size(18.dp),
                                                        )
                                                        Text(
                                                            text = stringResource(entry.labelRes),
                                                            style = MaterialTheme.typography.labelMedium,
                                                            maxLines = 1,
                                                        )
                                                    }
                                                }
                                            }
                                            val layoutMode = when (selectedTab) {
                                                RcTab.GAMEPAD -> FullscreenInputMode.GAMEPAD
                                                RcTab.INPUT -> FullscreenInputMode.TRACKPAD
                                                else -> FullscreenInputMode.REMOTE
                                            }
                                            Surface(
                                                onClick = {
                                                    chromeDrawerOpen = false
                                                    viewModel.openFullscreen(layoutMode)
                                                },
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.primaryContainer,
                                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.height(48.dp).testTag("open_layout_editor_button"),
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 12.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                                ) {
                                                    Icon(Icons.Rounded.OpenWith, "Customize layout", Modifier.size(18.dp))
                                                    Text("Customize", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                                }
                                            }
                                            Surface(
                                                onClick = {
                                                    chromeDrawerOpen = false
                                                    viewModel.cycleOrientationMode()
                                                },
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                contentColor = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.height(48.dp).testTag("drawer_rotate_button"),
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 12.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                                ) {
                                                    Icon(Icons.Rounded.ScreenRotation, "Rotate screen", Modifier.size(18.dp))
                                                    Text(orientationMode.label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                                }
                                            }
                                        }
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.CenterHorizontally)
                                                .width(44.dp)
                                                .height(4.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.outlineVariant),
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

    if (showThemeSheet) {
        ThemePaletteBottomSheet(
            currentPalette = settings.accentPalette,
            currentMode = settings.themeMode,
            onSelectPalette = viewModel::setAccentPalette,
            onSelectMode = viewModel::setThemeMode,
            onDismiss = { viewModel.setShowThemeSheet(false) },
        )
    }

    if (showTargetSheet) {
        TargetProfileBottomSheet(
            current = settings.targetProfile,
            onSelect = viewModel::setTargetProfile,
            onDismiss = { viewModel.setShowTargetSheet(false) },
        )
    }

    if (showGuideSheet) {
        ConnectionGuideSheet(
            onDismiss = { viewModel.setShowGuideSheet(false) },
        )
    }
}
