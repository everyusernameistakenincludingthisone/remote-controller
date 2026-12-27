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
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.SettingsRemote
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.VideoLibrary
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
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberDrawerState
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
import com.example.model.MediaCenterSection
import com.example.model.OrientationMode
import com.example.model.RcTab
import com.example.tiles.QuickRemoteTileService
import com.example.ui.components.RcTopHeader
import com.example.ui.components.TargetProfileBottomSheet
import com.example.ui.components.ThemePaletteBottomSheet
import com.example.ui.screens.AppLockOverlay
import com.example.ui.screens.ConnectScreen
import com.example.ui.screens.ConnectionGuideSheet
import com.example.ui.screens.ExtraCastingProtocolsCard
import com.example.ui.screens.FullscreenInputHost
import com.example.ui.screens.GamepadScreen
import com.example.ui.screens.InputScreen
import com.example.ui.screens.IrBlasterCard
import com.example.ui.screens.LocalMediaPlayerDialog
import com.example.ui.screens.MediaCenterScreen
import com.example.ui.screens.NfcBridgeCard
import com.example.ui.screens.RemoteScreen
import com.example.ui.screens.SpecsScreen
import com.example.ui.screens.WelcomeScreen
import com.example.model.MediaItemEntry
import com.example.ui.theme.RcTheme
import com.example.viewmodel.RcViewModel
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.platform.LocalContext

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

            // User-selectable Auto/Landscape/Portrait rotation; immersive system bars on controller canvas
            DisposableEffect(orientationMode, settings.onboardingComplete) {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                requestedOrientation = when (orientationMode) {
                    OrientationMode.AUTO -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
                    OrientationMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    OrientationMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                }
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                onDispose {
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
                    controller.show(WindowInsetsCompat.Type.systemBars())
                }
            }

            DisposableEffect(settings.blockScreenshots) {
                if (settings.blockScreenshots) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
                onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
            }

            RcTheme(
                accentPalette = settings.accentPalette,
                themeMode = settings.themeMode,
                uiScale = settings.uiScale,
                textScale = settings.textScale,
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

    override fun onDestroy() {
        if (isFinishing) {
            viewModel.reticulum.stopRingtone()
        }
        super.onDestroy()
    }

    private fun handleLaunchIntent(intent: Intent?) {
        when (intent?.getStringExtra(QuickRemoteTileService.EXTRA_LAUNCH_TAB)) {
            "remote" -> viewModel.selectTab(RcTab.REMOTE)
            "media" -> viewModel.openMediaSection(MediaCenterSection.HUB)
            "cast" -> viewModel.openMediaSection(MediaCenterSection.CAST)
            "files" -> viewModel.openMediaSection(MediaCenterSection.FILES)
        }
        viewModel.nfc.handleIncomingIntent(intent)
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
    NavEntry(RcTab.MEDIA, R.string.nav_media, Icons.Rounded.VideoLibrary, Icons.Outlined.VideoLibrary),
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
    val canNavigateBack by viewModel.canNavigateBack.collectAsStateWithLifecycle()
    val mediaSection by viewModel.mediaSection.collectAsStateWithLifecycle()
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
    val rfbFrame by viewModel.rfb.frame.collectAsStateWithLifecycle()
    val oscStatus by viewModel.osc.status.collectAsStateWithLifecycle()
    val tizenStatus by viewModel.samsungTizen.status.collectAsStateWithLifecycle()
    val webOsStatus by viewModel.lgWebOs.status.collectAsStateWithLifecycle()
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
    val irStatus by viewModel.irBlaster.status.collectAsStateWithLifecycle()
    val irEnabled by viewModel.irBlaster.enabled.collectAsStateWithLifecycle()
    val irPreset by viewModel.irBlaster.preset.collectAsStateWithLifecycle()
    val irLastSent by viewModel.irBlaster.lastSentLabel.collectAsStateWithLifecycle()
    val nfcStatus by viewModel.nfc.status.collectAsStateWithLifecycle()
    val nfcLastPayload by viewModel.nfc.lastPayload.collectAsStateWithLifecycle()
    val dlnaStatus by viewModel.dlna.status.collectAsStateWithLifecycle()
    val dlnaRenderers by viewModel.dlna.renderers.collectAsStateWithLifecycle()
    val dlnaSelected by viewModel.dlna.selected.collectAsStateWithLifecycle()
    val dialStatus by viewModel.dial.status.collectAsStateWithLifecycle()
    val dialDevices by viewModel.dial.devices.collectAsStateWithLifecycle()
    val dialSelected by viewModel.dial.selected.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val appContext = LocalContext.current
    val uiScope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val reticulumOpen by viewModel.reticulum.reticulumOpen.collectAsStateWithLifecycle()
    val reticulumModule by viewModel.reticulum.activeModule.collectAsStateWithLifecycle()
    val reticulumStore by viewModel.reticulum.store.collectAsStateWithLifecycle()
    val reticulumConnStatus by viewModel.reticulum.sharedClient.status.collectAsStateWithLifecycle()
    val incomingCall by viewModel.reticulum.incomingCall.collectAsStateWithLifecycle()
    var fileManagerPlayerItem by remember { mutableStateOf<MediaItemEntry?>(null) }
    var fileManagerPlayerQueue by remember { mutableStateOf<List<MediaItemEntry>>(emptyList()) }

    val activeIdentity = remember(reticulumStore.identities, reticulumStore.activeIdentityId) {
        reticulumStore.identities.firstOrNull { it.id == reticulumStore.activeIdentityId }
            ?: viewModel.reticulum.activeIdentity
    }

    val orderedNavEntries = remember(settings.navTabOrder) {
        val parsed = settings.navTabOrder.mapNotNull { name ->
            NAV_ENTRIES.firstOrNull { it.tab.name == name }
        }.distinct().toMutableList()
        NAV_ENTRIES.forEach { if (it !in parsed) parsed.add(it) }
        parsed
    }

    if (appLocked && settings.appLockEnabled) {
        LaunchedEffect(Unit) { viewModel.reticulum.stopRingtone() }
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

    BackHandler(enabled = drawerState.isOpen) {
        uiScope.launch { drawerState.close() }
    }

    // Back / swipe-back hierarchy: Edit -> Player -> Specs -> Sheets -> Real back stack (previous screen/mode)
    BackHandler(enabled = gamepadEditMode) {
        viewModel.setGamepadEditMode(false)
    }
    BackHandler(enabled = !gamepadEditMode && fileManagerPlayerItem != null) {
        fileManagerPlayerItem = null
    }
    BackHandler(enabled = !gamepadEditMode && fileManagerPlayerItem == null && showSpecsScreen) {
        viewModel.setShowSpecsScreen(false)
    }
    BackHandler(
        enabled = !gamepadEditMode && fileManagerPlayerItem == null && !showSpecsScreen &&
            (showGuideSheet || showTargetSheet || showThemeSheet),
    ) {
        viewModel.setShowGuideSheet(false)
        viewModel.setShowTargetSheet(false)
        viewModel.setShowThemeSheet(false)
    }
    BackHandler(
        enabled = !gamepadEditMode && fileManagerPlayerItem == null && !showSpecsScreen &&
            !showGuideSheet && !showTargetSheet && !showThemeSheet &&
            canNavigateBack,
    ) {
        viewModel.popBackStack()
    }

    val openDrawerAction: (() -> Unit)? = if (settings.reticulumEnabled) {
        { uiScope.launch { drawerState.open() } }
    } else null

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = settings.reticulumEnabled && drawerState.isOpen,
        drawerContent = {
            if (settings.reticulumEnabled) {
                com.example.reticulum.ui.ReticulumDrawerSheet(
                    activeIdentity = activeIdentity,
                    activeModule = reticulumModule,
                    reticulumOpen = reticulumOpen,
                    connectionStatus = reticulumConnStatus,
                    onSelectModule = { mod ->
                        uiScope.launch { drawerState.close() }
                        if (mod == com.example.reticulum.data.ReticulumModule.SETTINGS) {
                            viewModel.reticulum.closeSuite()
                            viewModel.setShowSpecsScreen(true)
                        } else {
                            viewModel.setShowSpecsScreen(false)
                            viewModel.reticulum.openModule(mod)
                        }
                    },
                    onCloseSuite = {
                        uiScope.launch { drawerState.close() }
                        viewModel.reticulum.closeSuite()
                    },
                )
            }
        },
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            when {
        !settings.onboardingComplete -> {
            WelcomeScreen(
                currentPalette = settings.accentPalette,
                onSelectPalette = viewModel::setAccentPalette,
                onGetStarted = viewModel::completeOnboarding,
                onOpenGuide = { viewModel.setShowGuideSheet(true) },
            )
        }

        reticulumOpen && settings.reticulumEnabled && !showSpecsScreen -> {
            com.example.reticulum.ui.ReticulumSuiteShell(
                manager = viewModel.reticulum,
                onOpenDrawer = { uiScope.launch { drawerState.open() } },
                onBackToRc = { viewModel.reticulum.closeSuite() },
                onOpenSettings = { viewModel.setShowSpecsScreen(true) },
                onMessage = viewModel::showMessage,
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
                        onBlockScreenshotsChange = viewModel::setBlockScreenshots,
                        onPowerModeChange = viewModel::setPowerMode,
                        onUiScaleChange = viewModel::setUiScale,
                        onTextScaleChange = viewModel::setTextScale,
                        onNavTabOrderChange = viewModel::setNavTabOrder,
                        onMediaSectionOrderChange = viewModel::setMediaSectionOrder,
                        onReticulumEnabledChange = viewModel::setReticulumEnabled,
                        onSaveReticulumConnection = viewModel::saveReticulumConnection,
                        onTestRingtone = { viewModel.reticulum.testRingtone() },
                    )
                }
            }
        }

        else -> {
            val isControllerTab = selectedTab == RcTab.REMOTE ||
                selectedTab == RcTab.GAMEPAD ||
                selectedTab == RcTab.INPUT

            if (isControllerTab) {
                // Main controller UI IS the pure #000000 customizable canvas in BOTH Portrait and Landscape
                Scaffold(
                    containerColor = Color.Black,
                    contentWindowInsets = WindowInsets.safeDrawing,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black)
                            .padding(innerPadding),
                    ) {
                        FullscreenInputHost(
                            mode = fullscreenInputMode,
                            targetProfile = settings.targetProfile,
                            remoteLayoutStyle = settings.remoteLayoutStyle,
                            gamepadLayoutStyle = settings.gamepadLayoutStyle,
                            gamepadState = gamepadState,
                            gamepadPlacementsByStyle = settings.gamepadPlacementsByStyle,
                            panelPlacementsByMode = settings.panelPlacementsByMode,
                            gamepadPlacementsPortrait = settings.gamepadPlacementsPortrait,
                            panelPlacementsPortrait = settings.panelPlacementsPortrait,
                            droneState = droneState,
                            stickyModifiers = stickyMods,
                            editMode = gamepadEditMode,
                            onSelectMode = { nextMode ->
                                viewModel.setFullscreenInputMode(nextMode)
                            },
                            onRemoteLayoutChange = viewModel::setRemoteLayout,
                            onGamepadLayoutChange = viewModel::setGamepadLayout,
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
                            onSendText = viewModel::sendTextString,
                            onUpdateGamepad = viewModel::updateGamepad,
                            onPulseGamepadButton = viewModel::pulseGamepadButton,
                            onUpdateDrone = viewModel::updateDrone,
                            onSetDroneArmed = viewModel::setDroneArmed,
                            onDroneTakeoff = viewModel::droneTakeoff,
                            onDroneLand = viewModel::droneLand,
                            onDroneRtl = viewModel::droneRtl,
                            rfbStatus = rfbStatus,
                            rfbFrame = rfbFrame,
                            defaultRfbHost = settings.lastHostIp,
                            onRfbViewerActiveChange = viewModel.rfb::setViewerActive,
                            onConnectRfb = viewModel::connectRfbDesktop,
                            onDisconnectRfb = viewModel::disconnectRfbDesktop,
                            onRequestRfbRefresh = viewModel.rfb::requestFullRefresh,
                            onRfbPointerAbsolute = { x, y -> viewModel.rfb.sendPointerAbsolute(x, y) },
                            onRfbPointerClick = viewModel.rfb::sendPointerClick,
                            onOpenConnect = { viewModel.selectTab(RcTab.CONNECT) },
                            onCycleOrientation = viewModel::cycleOrientationMode,
                            orientationLabel = orientationMode.label,
                            showExitButton = false,
                            drawerHeader = { onDismiss ->
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    RcTopHeader(
                                        targetProfile = settings.targetProfile,
                                        connectionState = connectionState,
                                        onTargetClick = {
                                            onDismiss()
                                            viewModel.setShowTargetSheet(true)
                                        },
                                        onStatusClick = {
                                            onDismiss()
                                            viewModel.selectTab(RcTab.CONNECT)
                                        },
                                        onGuideClick = {
                                            onDismiss()
                                            viewModel.setShowGuideSheet(true)
                                        },
                                        onSpecsClick = {
                                            onDismiss()
                                            viewModel.setShowSpecsScreen(true)
                                        },
                                        onThemeClick = {
                                            onDismiss()
                                            viewModel.setShowThemeSheet(true)
                                        },
                                        onKillSwitchClick = {
                                            onDismiss()
                                            viewModel.triggerEmergencyKillSwitch("Header panic button")
                                        },
                                        onRotateClick = {
                                            onDismiss()
                                            viewModel.cycleOrientationMode()
                                        },
                                        onMenuClick = openDrawerAction?.let { open ->
                                            {
                                                onDismiss()
                                                open()
                                            }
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
                                        listOf(
                                            Triple(RcTab.MEDIA, R.string.nav_media, Icons.Rounded.VideoLibrary),
                                            Triple(RcTab.CONNECT, R.string.nav_connect, Icons.Rounded.Wifi),
                                        ).forEach { (tab, labelRes, icon) ->
                                            Surface(
                                                onClick = {
                                                    onDismiss()
                                                    viewModel.selectTab(tab)
                                                },
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                contentColor = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.height(48.dp).testTag("nav_${tab.route}"),
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 14.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    Icon(icon, stringResource(labelRes), Modifier.size(18.dp))
                                                    Text(stringResource(labelRes), style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                                }
                                            }
                                        }
                                    }
                                }
                            },
                        )
                    }
                }
            } else {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val useRail = maxWidth >= 600.dp

                    Scaffold(
                        containerColor = Color.Black,
                        contentWindowInsets = WindowInsets.safeDrawing,
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                        bottomBar = {
                            if (!useRail) {
                                NavigationBar(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                ) {
                                    orderedNavEntries.forEach { entry ->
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
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding),
                        ) {
                            if (useRail) {
                                NavigationRail(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier.fillMaxHeight().windowInsetsPadding(WindowInsets(0.dp)),
                                ) {
                                    orderedNavEntries.forEach { entry ->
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
                                    onMenuClick = openDrawerAction,
                                )

                                Box(modifier = Modifier.weight(1f)) {
                                    AnimatedContent(
                                        targetState = selectedTab,
                                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                                        label = "rcSecondaryTabContent",
                                    ) { tab ->
                                        when (tab) {
                                            RcTab.MEDIA -> MediaCenterScreen(
                                                section = mediaSection,
                                                onSelectSection = viewModel::selectMediaSection,
                                                libraryItems = libraryItems,
                                                onPlayMediaFile = { file ->
                                                    val entry = viewModel.createMediaEntryForFile(file)
                                                    fileManagerPlayerQueue = listOf(entry)
                                                    fileManagerPlayerItem = entry
                                                },
                                                onPlayMediaUri = { uri, name, mime ->
                                                    val entry = viewModel.createMediaEntryForUri(uri, name, mime)
                                                    fileManagerPlayerQueue = listOf(entry)
                                                    fileManagerPlayerItem = entry
                                                },
                                                onCastFile = viewModel::castFile,
                                                onAddFileToLibrary = viewModel::addFileToLibrary,
                                                onAddLocalLibraryUris = viewModel::addLocalLibraryUris,
                                                onScanMediaFolder = viewModel::scanMediaFolder,
                                                onAddLibraryUrl = viewModel::addLibraryUrl,
                                                onPlayLibraryItem = { item, queue ->
                                                    fileManagerPlayerQueue = queue
                                                    fileManagerPlayerItem = item
                                                },
                                                onCastLibraryItem = { item, queue ->
                                                    viewModel.selectMediaSection(MediaCenterSection.CAST)
                                                    viewModel.castLibraryItem(item, queue, null)
                                                },
                                                onUpdateLibraryItem = viewModel::updateLibraryItem,
                                                onToggleLibraryWatched = viewModel::toggleLibraryWatched,
                                                onDeleteLibraryItem = viewModel::deleteLibraryItem,
                                                onExportLibraryJson = viewModel::exportLibraryJson,
                                                onImportLibraryJson = viewModel::importLibraryJson,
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
                                                castQueue = castQueue,
                                                castQueueIndex = castQueueIndex,
                                                onStartDiscovery = viewModel::startFCastDiscovery,
                                                onConnectReceiver = viewModel::connectFCast,
                                                onConnectFromQr = viewModel::connectFCastFromQr,
                                                onDisconnectSender = viewModel::disconnectFCast,
                                                onCastLocalUri = viewModel::castLocalMediaUri,
                                                onCastUrl = viewModel::castStreamUrl,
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
                                                extraCastingSlot = {
                                                    val hlsHost = localIp.takeIf { it.isNotBlank() && it != "0.0.0.0" } ?: "127.0.0.1"
                                                    val hlsUrl = "http://$hlsHost:${viewModel.fcastMediaServerPort()}/mirror.m3u8"
                                                    ExtraCastingProtocolsCard(
                                                        hlsMirrorUrl = hlsUrl,
                                                        dlnaStatus = dlnaStatus,
                                                        dlnaRenderers = dlnaRenderers,
                                                        dlnaSelected = dlnaSelected,
                                                        dialStatus = dialStatus,
                                                        dialDevices = dialDevices,
                                                        dialSelected = dialSelected,
                                                        onScanDlna = viewModel.dlna::discover,
                                                        onSelectDlna = viewModel.dlna::selectRenderer,
                                                        onDlnaCastUrl = viewModel::castUrlViaDlna,
                                                        onDlnaPlay = {
                                                            uiScope.launch {
                                                                viewModel.dlna.play().onFailure { viewModel.showMessage(it.message ?: "DLNA play failed") }
                                                            }
                                                        },
                                                        onDlnaPause = {
                                                            uiScope.launch {
                                                                viewModel.dlna.pause().onFailure { viewModel.showMessage(it.message ?: "DLNA pause failed") }
                                                            }
                                                        },
                                                        onDlnaStop = {
                                                            uiScope.launch {
                                                                viewModel.dlna.stop().onFailure { viewModel.showMessage(it.message ?: "DLNA stop failed") }
                                                            }
                                                        },
                                                        onDlnaMirrorHls = viewModel::mirrorViaDlnaHls,
                                                        onDisconnectDlna = {
                                                            viewModel.dlna.disconnect()
                                                            viewModel.showMessage("DLNA disconnected")
                                                        },
                                                        onScanDial = viewModel.dial::discover,
                                                        onSelectDial = viewModel.dial::selectDevice,
                                                        onLaunchDialApp = viewModel::launchDialApp,
                                                        onStopDialApp = viewModel::stopDialApp,
                                                        onDisconnectDial = {
                                                            viewModel.dial.disconnect()
                                                            viewModel.showMessage("DIAL disconnected")
                                                        },
                                                        onCopyHlsUrl = {
                                                            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                            cm?.setPrimaryClip(ClipData.newPlainText("RC HLS URL", hlsUrl))
                                                            viewModel.showMessage("Copied HLS URL")
                                                        },
                                                    )
                                                },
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
                                                mediaSectionOrder = settings.mediaSectionOrder,
                                            )

                                            else -> ConnectScreen(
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
                                                tizenStatus = tizenStatus,
                                                webOsStatus = webOsStatus,
                                                onConnectRfb = viewModel::connectRfbDesktop,
                                                onDisconnectRfb = viewModel::disconnectRfbDesktop,
                                                onConnectOsc = viewModel::connectOscEndpoint,
                                                onDisconnectOsc = viewModel::disconnectOscEndpoint,
                                                onConnectSamsungTizen = viewModel::connectSamsungTizen,
                                                onDisconnectSamsungTizen = viewModel::disconnectSamsungTizen,
                                                onConnectLgWebOs = viewModel::connectLgWebOs,
                                                onDisconnectLgWebOs = viewModel::disconnectLgWebOs,
                                                extraBridgeCards = {
                                                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                                        IrBlasterCard(
                                                            status = irStatus,
                                                            enabled = irEnabled,
                                                            preset = irPreset,
                                                            lastSentLabel = irLastSent,
                                                            onToggleEnabled = viewModel.irBlaster::setEnabled,
                                                            onSelectPreset = viewModel.irBlaster::setPreset,
                                                            onTestAction = viewModel::sendRemoteAction,
                                                            onSendProntoHex = viewModel::sendIrProntoHex,
                                                        )
                                                        NfcBridgeCard(
                                                            status = nfcStatus,
                                                            lastPayload = nfcLastPayload,
                                                            localIp = localIp,
                                                            nfc = viewModel.nfc,
                                                            onMessage = viewModel::showMessage,
                                                        )
                                                    }
                                                },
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

            incomingCall?.let { offer ->
                com.example.reticulum.ui.IncomingCallBanner(
                    offer = offer,
                    onAnswer = {
                        viewModel.reticulum.answerIncomingCall()
                        viewModel.setShowSpecsScreen(false)
                        viewModel.reticulum.openModule(com.example.reticulum.data.ReticulumModule.CHAT)
                    },
                    onDecline = { viewModel.reticulum.declineIncomingCall() },
                    onOpenChat = {
                        viewModel.setShowSpecsScreen(false)
                        viewModel.reticulum.openModule(com.example.reticulum.data.ReticulumModule.CHAT)
                    },
                    modifier = Modifier.align(Alignment.TopCenter),
                )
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

    fileManagerPlayerItem?.let { item ->
        val idx = fileManagerPlayerQueue.indexOfFirst { it.id == item.id }
        val hasPrev = idx > 0
        val hasNext = idx >= 0 && idx < fileManagerPlayerQueue.lastIndex
        LocalMediaPlayerDialog(
            item = item,
            canCast = fcastSenderStatus is com.example.transport.FCastTransport.SenderStatus.Connected,
            hasPrev = hasPrev,
            hasNext = hasNext,
            preferredPlayer = settings.preferredMediaPlayer,
            i2pOnlyMode = settings.i2pOnlyMode,
            onPrev = {
                if (hasPrev) fileManagerPlayerItem = fileManagerPlayerQueue[idx - 1]
            },
            onNext = {
                if (hasNext) fileManagerPlayerItem = fileManagerPlayerQueue[idx + 1]
            },
            onCastItem = { media, startSec ->
                val queueToSend = fileManagerPlayerQueue.ifEmpty { listOf(media) }
                fileManagerPlayerItem = null
                viewModel.openMediaSection(MediaCenterSection.CAST)
                viewModel.castLibraryItem(media, queueToSend, startSec)
            },
            onSaveProgress = viewModel::saveLibraryProgress,
            onMessage = viewModel::showMessage,
            onDismiss = { fileManagerPlayerItem = null },
        )
    }
}
