package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.MediaLibraryRepository
import com.example.data.RcPreferencesRepository
import com.example.data.TorrentEntry
import com.example.data.TorrentNetwork
import com.example.data.TorrentRepository
import com.example.model.ConnectionState
import com.example.model.DiscoveredDevice
import com.example.model.DroneState
import com.example.model.FullscreenInputMode
import com.example.model.GamepadElementId
import com.example.model.GamepadElementPlacement
import com.example.model.GamepadLayoutStyle
import com.example.model.GamepadState
import com.example.model.MediaCategory
import com.example.model.MediaCenterSection
import com.example.model.MediaItemEntry
import com.example.model.MediaSourceType
import com.example.model.OrientationMode
import com.example.model.PanelElementId
import com.example.model.PowerMode
import com.example.model.PreferredMediaPlayer
import com.example.model.RcSettings
import com.example.model.RcTab
import com.example.model.ReceivedEventLog
import com.example.model.RemoteAction
import com.example.model.RemoteLayoutStyle
import com.example.model.TargetProfile
import com.example.model.TransportType
import com.example.model.defaultPanelPlacements
import com.example.model.defaultPlacementsForStyle
import com.example.model.defaultPortraitPanelPlacements
import com.example.model.defaultPortraitPlacementsForStyle
import com.example.protocol.AtvRemoteProtocol
import com.example.protocol.FCastProtocol
import com.example.protocol.FCastV4FlatBuf
import com.example.protocol.HidDescriptors
import com.example.protocol.I2cpClient
import com.example.protocol.IrProtocol
import com.example.protocol.LgWebOsProtocol
import com.example.protocol.RcWireProtocol
import com.example.protocol.SamsungTizenProtocol
import com.example.security.AppSecurityManager
import com.example.security.KillSwitchGuardService
import com.example.transport.AtvRemoteTransport
import com.example.transport.BitTorrentClient
import com.example.transport.BluetoothHidTransport
import com.example.transport.DialCastTransport
import com.example.transport.DlnaCastTransport
import com.example.transport.FCastMediaServer
import com.example.transport.FCastTransport
import com.example.transport.IrBlasterTransport
import com.example.transport.LanAndWebCompanion
import com.example.transport.LgWebOsTransport
import com.example.transport.MavlinkTransport
import com.example.transport.NfcBridgeTransport
import com.example.transport.OscClientTransport
import com.example.transport.RfbClientTransport
import com.example.transport.SamsungTizenTransport
import com.example.transport.ScreenMirrorService
import com.example.transport.UsbBridgeTransport
import com.example.transport.UsbWireMode
import com.example.transport.WifiAwareTransport
import com.example.transport.WifiDirectTransport
import com.example.ui.theme.AccentPalette
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

class RcViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = RcPreferencesRepository(application)
    private val tvTokenPrefs = application.getSharedPreferences("rc_tv_tokens", Context.MODE_PRIVATE)
    val btHid = BluetoothHidTransport(application)
    val atvRemote = AtvRemoteTransport(viewModelScope)
    val samsungTizen = SamsungTizenTransport { host, token ->
        saveTvToken("tizen_$host", token)
    }
    val lgWebOs = LgWebOsTransport { host, clientKey ->
        saveTvToken("webos_$host", clientKey)
    }
    val lan = LanAndWebCompanion(application, viewModelScope)
    val wifiDirect = WifiDirectTransport(application)
    val wifiAware = WifiAwareTransport(application)
    val fcast = FCastTransport(application, viewModelScope)
    val fcastMediaServer = FCastMediaServer(application, viewModelScope)
    val mediaLibrary = MediaLibraryRepository(application)
    val torrents = TorrentRepository(application)
    val usbBridge = UsbBridgeTransport(application)
    val mavlink = MavlinkTransport(viewModelScope) { usbBridge.sendMavlinkBytes(it) }
    val rfb = RfbClientTransport(viewModelScope)
    val osc = OscClientTransport(viewModelScope)
    val irBlaster = IrBlasterTransport(application)
    val nfc = NfcBridgeTransport(application).apply {
        onPayloadRead = { payload -> handleNfcPayload(payload) }
    }
    val dlna = DlnaCastTransport(application, viewModelScope)
    val dial = DialCastTransport(application, viewModelScope)
    val reticulum = com.example.reticulum.ReticulumManager(application, viewModelScope) { msg ->
        _statusBanner.value = msg
    }

    private fun saveTvToken(key: String, value: String) {
        val cleanKey = key.trim().lowercase(Locale.US).take(140)
        if (cleanKey.isNotEmpty() && value.isNotEmpty()) {
            tvTokenPrefs.edit().putString(cleanKey, value).apply()
        }
    }

    private fun loadTvToken(key: String): String? {
        val cleanKey = key.trim().lowercase(Locale.US).take(140)
        return tvTokenPrefs.getString(cleanKey, null)?.takeIf { it.isNotBlank() }
    }

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (application.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        application.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    val settingsOrNull: StateFlow<RcSettings?> = prefs.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = null,
    )

    val settings: StateFlow<RcSettings> = prefs.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = RcSettings(),
    )

    data class RcNavDestination(
        val tab: RcTab,
        val inputMode: FullscreenInputMode,
    )

    private val _selectedTab = MutableStateFlow(RcTab.REMOTE)
    val selectedTab: StateFlow<RcTab> = _selectedTab.asStateFlow()

    private val navHistory = ArrayDeque<RcNavDestination>()
    private val _canNavigateBack = MutableStateFlow(false)
    val canNavigateBack: StateFlow<Boolean> = _canNavigateBack.asStateFlow()

    private val _mediaSection = MutableStateFlow(MediaCenterSection.HUB)
    val mediaSection: StateFlow<MediaCenterSection> = _mediaSection.asStateFlow()

    private val _showThemeSheet = MutableStateFlow(false)
    val showThemeSheet: StateFlow<Boolean> = _showThemeSheet.asStateFlow()

    private val _showTargetSheet = MutableStateFlow(false)
    val showTargetSheet: StateFlow<Boolean> = _showTargetSheet.asStateFlow()

    private val _showGuideSheet = MutableStateFlow(false)
    val showGuideSheet: StateFlow<Boolean> = _showGuideSheet.asStateFlow()

    private val _showSpecsScreen = MutableStateFlow(false)
    val showSpecsScreen: StateFlow<Boolean> = _showSpecsScreen.asStateFlow()

    private val _gamepadFullscreen = MutableStateFlow(false)
    val gamepadFullscreen: StateFlow<Boolean> = _gamepadFullscreen.asStateFlow()

    private val _orientationMode = MutableStateFlow(OrientationMode.AUTO)
    val orientationMode: StateFlow<OrientationMode> = _orientationMode.asStateFlow()

    fun cycleOrientationMode() {
        hapticTick()
        val next = when (_orientationMode.value) {
            OrientationMode.AUTO -> OrientationMode.LANDSCAPE
            OrientationMode.LANDSCAPE -> OrientationMode.PORTRAIT
            OrientationMode.PORTRAIT -> OrientationMode.AUTO
        }
        _orientationMode.value = next
        _statusBanner.value = "Screen rotation: ${next.label}"
    }

    private val _fullscreenInputMode = MutableStateFlow(FullscreenInputMode.REMOTE)
    val fullscreenInputMode: StateFlow<FullscreenInputMode> = _fullscreenInputMode.asStateFlow()

    private val _gamepadEditMode = MutableStateFlow(false)
    val gamepadEditMode: StateFlow<Boolean> = _gamepadEditMode.asStateFlow()

    private val _gamepadState = MutableStateFlow(GamepadState())
    val gamepadState: StateFlow<GamepadState> = _gamepadState.asStateFlow()

    private val _droneState = MutableStateFlow(DroneState())
    val droneState: StateFlow<DroneState> = _droneState.asStateFlow()

    private val _stickyModifiers = MutableStateFlow(0)
    val stickyModifiers: StateFlow<Int> = _stickyModifiers.asStateFlow()

    private val _txCount = MutableStateFlow(0L)
    val txCount: StateFlow<Long> = _txCount.asStateFlow()

    private val _lastTxLabel = MutableStateFlow("Ready • No packets sent")
    val lastTxLabel: StateFlow<String> = _lastTxLabel.asStateFlow()

    private val _receivedLogs = MutableStateFlow<List<ReceivedEventLog>>(emptyList())
    val receivedLogs: StateFlow<List<ReceivedEventLog>> = _receivedLogs.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _mirrorActive = MutableStateFlow(false)
    val mirrorActive: StateFlow<Boolean> = _mirrorActive.asStateFlow()

    private val _lastCastLabel = MutableStateFlow<String?>(null)
    val lastCastLabel: StateFlow<String?> = _lastCastLabel.asStateFlow()

    val libraryItems: StateFlow<List<MediaItemEntry>> = mediaLibrary.items
    val btTorrents: StateFlow<List<TorrentEntry>> = torrents.btTorrents
    val i2pTorrents: StateFlow<List<TorrentEntry>> = torrents.i2pTorrents

    val pinCredential: StateFlow<Pair<String, String>?> = prefs.pinCredentialFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = null,
    )

    private val _i2pRouterStatus = MutableStateFlow<I2cpClient.RouterProbeResult?>(null)
    val i2pRouterStatus: StateFlow<I2cpClient.RouterProbeResult?> = _i2pRouterStatus.asStateFlow()

    private val _appLocked = MutableStateFlow(false)
    val appLocked: StateFlow<Boolean> = _appLocked.asStateFlow()

    @Volatile
    private var lastBackgroundedAtMs: Long = 0L
    @Volatile
    private var initialLockChecked: Boolean = false

    private val _castQueue = MutableStateFlow<List<MediaItemEntry>>(emptyList())
    val castQueue: StateFlow<List<MediaItemEntry>> = _castQueue.asStateFlow()

    private val _castQueueIndex = MutableStateFlow(-1)
    val castQueueIndex: StateFlow<Int> = _castQueueIndex.asStateFlow()

    @Volatile
    private var activeCastLibraryItemId: String? = null
    @Volatile
    private var lastProgressSavedAtMs = 0L
    @Volatile
    private var lastLoggedReceiverUrl: String? = null

    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val txCounter = AtomicLong(0L)
    private val btTextMutex = Mutex()
    @Volatile
    private var lastTxUiUpdateMs = 0L
    private var logCounter = 0L

    private val tvLinksState = combine(
        atvRemote.status,
        samsungTizen.status,
        lgWebOs.status,
    ) { atv, tizen, webOs -> Triple(atv, tizen, webOs) }

    private val primaryLinkState = combine(
        btHid.status,
        tvLinksState,
        lan.clientConnected,
    ) { bt, tv, wsUp -> Triple(bt, tv, wsUp) }

    private val secondaryLinkState = combine(
        wifiDirect.status,
        wifiAware.status,
        usbBridge.status,
    ) { p2p, nan, usb -> Triple(p2p, nan, usb) }

    private val internetLinkState = combine(
        rfb.status,
        osc.status,
    ) { desktop, oscState -> desktop to oscState }

    val connectionState: StateFlow<ConnectionState> = combine(
        primaryLinkState,
        secondaryLinkState,
        internetLinkState,
    ) { (bt, tv, wsUp), (p2p, nan, usb), (desktop, oscState) ->
        val (atv, tizen, webOs) = tv
        when {
            atv is AtvRemoteTransport.AtvStatus.AwaitingPin ->
                ConnectionState.PairingPinRequired(atv.deviceName, atv.host, atv.error)
            bt is BluetoothHidTransport.HidStatus.Connected ->
                ConnectionState.Connected(TransportType.BLUETOOTH_HID, bt.deviceName, bt.address)
            atv is AtvRemoteTransport.AtvStatus.Connected ->
                ConnectionState.Connected(TransportType.ATV_REMOTE_V2, atv.deviceName, "${atv.host}:6466")
            tizen is SamsungTizenTransport.TizenStatus.Connected ->
                ConnectionState.Connected(TransportType.SAMSUNG_TIZEN, "Samsung TV", "${tizen.host}:${tizen.port}")
            webOs is LgWebOsTransport.WebOsStatus.Connected ->
                ConnectionState.Connected(TransportType.LG_WEBOS, "LG webOS TV", "${webOs.host}:${webOs.port}")
            usb is UsbBridgeTransport.UsbStatus.Connected ->
                ConnectionState.Connected(
                    TransportType.USB_C,
                    usb.deviceName,
                    if (usb.aoaHidActive) "USB Direct" else "${usb.mode.label} • ${usb.baudRate} baud",
                )
            desktop is RfbClientTransport.RfbStatus.Connected ->
                ConnectionState.Connected(
                    TransportType.RFB_VNC,
                    desktop.desktopName,
                    "${desktop.host}:${desktop.port}",
                )
            oscState is OscClientTransport.OscStatus.Active ->
                ConnectionState.Connected(
                    TransportType.OSC_UDP,
                    "Internet Controller",
                    "${oscState.host}:${oscState.port}",
                )
            wsUp ->
                ConnectionState.Connected(TransportType.WIFI_LAN, "Web Companion", lan.activeEndpoint.value)
            p2p is WifiDirectTransport.P2pStatus.Connected ->
                ConnectionState.Connected(
                    TransportType.WIFI_DIRECT,
                    if (p2p.isGroupOwner) "Direct Wi-Fi Host" else "Direct Wi-Fi Peer",
                    p2p.groupOwnerIp,
                )
            nan is WifiAwareTransport.AwareStatus.PeerReady ->
                ConnectionState.Connected(
                    TransportType.WIFI_AWARE,
                    "Nearby Wi-Fi (${nan.peerCount})",
                    RcWireProtocol.WIFI_AWARE_SERVICE_NAME,
                )
            bt is BluetoothHidTransport.HidStatus.Connecting ->
                ConnectionState.Connecting(TransportType.BLUETOOTH_HID, bt.deviceName)
            atv is AtvRemoteTransport.AtvStatus.Connecting ->
                ConnectionState.Connecting(TransportType.ATV_REMOTE_V2, atv.host)
            tizen is SamsungTizenTransport.TizenStatus.Connecting ||
                tizen is SamsungTizenTransport.TizenStatus.AwaitingApproval ->
                ConnectionState.Connecting(
                    TransportType.SAMSUNG_TIZEN,
                    if (tizen is SamsungTizenTransport.TizenStatus.AwaitingApproval) "Approve on ${tizen.host}"
                    else (tizen as SamsungTizenTransport.TizenStatus.Connecting).host,
                )
            webOs is LgWebOsTransport.WebOsStatus.Connecting ||
                webOs is LgWebOsTransport.WebOsStatus.AwaitingApproval ->
                ConnectionState.Connecting(
                    TransportType.LG_WEBOS,
                    if (webOs is LgWebOsTransport.WebOsStatus.AwaitingApproval) "Approve on ${webOs.host}"
                    else (webOs as LgWebOsTransport.WebOsStatus.Connecting).host,
                )
            desktop is RfbClientTransport.RfbStatus.Connecting ->
                ConnectionState.Connecting(TransportType.RFB_VNC, desktop.host)
            usb is UsbBridgeTransport.UsbStatus.Connecting ->
                ConnectionState.Connecting(TransportType.USB_C, usb.label)
            p2p is WifiDirectTransport.P2pStatus.Discovering ->
                ConnectionState.Scanning(TransportType.WIFI_DIRECT, "Scanning nearby Wi-Fi Direct peers…")
            bt is BluetoothHidTransport.HidStatus.Error ->
                ConnectionState.Error(TransportType.BLUETOOTH_HID, bt.message)
            atv is AtvRemoteTransport.AtvStatus.Error ->
                ConnectionState.Error(TransportType.ATV_REMOTE_V2, atv.message)
            tizen is SamsungTizenTransport.TizenStatus.Error ->
                ConnectionState.Error(TransportType.SAMSUNG_TIZEN, tizen.message)
            webOs is LgWebOsTransport.WebOsStatus.Error ->
                ConnectionState.Error(TransportType.LG_WEBOS, webOs.message)
            desktop is RfbClientTransport.RfbStatus.Error ->
                ConnectionState.Error(TransportType.RFB_VNC, desktop.message)
            oscState is OscClientTransport.OscStatus.Error ->
                ConnectionState.Error(TransportType.OSC_UDP, oscState.message)
            usb is UsbBridgeTransport.UsbStatus.Error ->
                ConnectionState.Error(TransportType.USB_C, usb.message)
            p2p is WifiDirectTransport.P2pStatus.Error ->
                ConnectionState.Error(TransportType.WIFI_DIRECT, p2p.message)
            nan is WifiAwareTransport.AwareStatus.Error ->
                ConnectionState.Error(TransportType.WIFI_AWARE, nan.message)
            else -> ConnectionState.Disconnected
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ConnectionState.Disconnected)

    init {
        ScreenMirrorService.onH264Config = { cfg ->
            fcastMediaServer.publishH264Config(cfg)
        }
        ScreenMirrorService.onH264AccessUnit = { annexB, ptsUs, isKeyframe ->
            fcastMediaServer.publishH264AccessUnit(annexB, ptsUs, isKeyframe)
        }
        ScreenMirrorService.onStateChanged = { active ->
            _mirrorActive.value = active
        }
        fcastMediaServer.onMirrorClientConnected = {
            ScreenMirrorService.requestKeyframeNow()
        }
        _mirrorActive.value = ScreenMirrorService.isMirroring
        wifiDirect.onGroupOwnerResolved = { ip ->
            lan.connectWebSocketClient(ip, RcWireProtocol.DEFAULT_PORT)
            viewModelScope.launch { prefs.setLastHost(ip, RcWireProtocol.DEFAULT_PORT) }
        }
        viewModelScope.launch {
            lan.incomingEvents.collect { (source, payload) ->
                appendLog(source, payload)
            }
        }
        viewModelScope.launch {
            wifiAware.incomingMessages.collect { (source, payload) ->
                appendLog(source, payload)
            }
        }
        viewModelScope.launch {
            fcast.senderStatus.collect { st ->
                if (st is FCastTransport.SenderStatus.Error) {
                    _statusBanner.value = st.message
                }
            }
        }
        viewModelScope.launch {
            fcast.senderPlayback.collect { pb ->
                val itemId = activeCastLibraryItemId ?: return@collect
                val now = System.currentTimeMillis()
                if (pb.time > 0.0 && now - lastProgressSavedAtMs >= 4000L) {
                    lastProgressSavedAtMs = now
                    mediaLibrary.updateProgress(itemId, pb.time, pb.duration)
                }
            }
        }
        viewModelScope.launch {
            fcast.receiverMedia.collect { rm ->
                val url = rm.url
                if (rm.active && !url.isNullOrBlank() && url != lastLoggedReceiverUrl) {
                    lastLoggedReceiverUrl = url
                    mediaLibrary.addRemoteUrl(
                        url = url,
                        title = rm.title ?: "",
                        category = MediaCategory.RECEIVED,
                        sourceOrigin = "received",
                    )
                } else if (!rm.active) {
                    lastLoggedReceiverUrl = null
                }
            }
        }
        viewModelScope.launch {
            usbBridge.status.collect { st ->
                val mavlinkViaUsb = st is UsbBridgeTransport.UsbStatus.Connected &&
                    !st.aoaHidActive &&
                    st.mode == UsbWireMode.MAVLINK_V2
                if (mavlinkViaUsb) {
                    mavlink.setUsbConnected(true, st.deviceName)
                } else {
                    mavlink.setUsbConnected(false)
                }
            }
        }
        viewModelScope.launch {
            AppSecurityManager.killEvents.collect { reason ->
                executeEmergencyKillSwitch(reason)
            }
        }
        viewModelScope.launch {
            settingsOrNull.collect { loaded ->
                if (loaded != null && !initialLockChecked) {
                    initialLockChecked = true
                    if (loaded.appLockEnabled) {
                        _appLocked.value = true
                    }
                    if (loaded.killGuardNotification) {
                        KillSwitchGuardService.setGuardActive(getApplication(), true)
                    }
                }
            }
        }
    }

    private fun appendLog(source: String, raw: String) {
        val ts = synchronized(timeFmt) { timeFmt.format(Date()) }
        val entry = ReceivedEventLog(
            id = ++logCounter,
            timestamp = ts,
            source = source,
            summary = RcWireProtocol.summarize(raw),
            rawPayload = raw,
        )
        _receivedLogs.value = (listOf(entry) + _receivedLogs.value).take(40)
    }

    private fun pushNavHistory(destination: RcNavDestination) {
        if (navHistory.lastOrNull() == destination) return
        if (navHistory.size >= 24) navHistory.removeFirst()
        navHistory.addLast(destination)
        _canNavigateBack.value = navHistory.isNotEmpty()
    }

    fun selectTab(tab: RcTab, recordHistory: Boolean = true) {
        val prevTab = _selectedTab.value
        val prevMode = _fullscreenInputMode.value
        val nextMode = when (tab) {
            RcTab.GAMEPAD -> FullscreenInputMode.GAMEPAD
            RcTab.INPUT -> if (prevMode == FullscreenInputMode.REMOTE || prevMode == FullscreenInputMode.GAMEPAD) {
                FullscreenInputMode.TRACKPAD
            } else {
                prevMode
            }
            RcTab.REMOTE -> if (prevMode == FullscreenInputMode.GAMEPAD) {
                FullscreenInputMode.REMOTE
            } else {
                prevMode
            }
            else -> prevMode
        }
        if (tab == prevTab && nextMode == prevMode) return
        if (recordHistory) {
            pushNavHistory(RcNavDestination(prevTab, prevMode))
        }
        _gamepadEditMode.value = false
        _selectedTab.value = tab
        _fullscreenInputMode.value = nextMode
    }

    fun popBackStack(): Boolean {
        val prev = navHistory.removeLastOrNull() ?: run {
            _canNavigateBack.value = false
            return false
        }
        _canNavigateBack.value = navHistory.isNotEmpty()
        _gamepadEditMode.value = false
        _selectedTab.value = prev.tab
        _fullscreenInputMode.value = prev.inputMode
        return true
    }

    fun setShowThemeSheet(show: Boolean) {
        _showThemeSheet.value = show
    }

    fun setShowTargetSheet(show: Boolean) {
        _showTargetSheet.value = show
    }

    fun setShowGuideSheet(show: Boolean) {
        _showGuideSheet.value = show
    }

    fun setShowSpecsScreen(show: Boolean) {
        _showSpecsScreen.value = show
    }

    fun setGamepadFullscreen(enabled: Boolean) {
        _gamepadFullscreen.value = enabled
        if (!enabled) _gamepadEditMode.value = false
    }

    fun openFullscreen(mode: FullscreenInputMode) {
        hapticTick()
        setFullscreenInputMode(mode, recordHistory = true)
        _gamepadFullscreen.value = true
    }

    fun setFullscreenInputMode(mode: FullscreenInputMode, recordHistory: Boolean = true) {
        val prevTab = _selectedTab.value
        val prevMode = _fullscreenInputMode.value
        if (mode == prevMode) {
            _gamepadEditMode.value = false
            return
        }
        hapticTick()
        if (recordHistory) {
            pushNavHistory(RcNavDestination(prevTab, prevMode))
        }
        _fullscreenInputMode.value = mode
        _gamepadEditMode.value = false
    }

    fun setGamepadEditMode(editing: Boolean) {
        hapticTick()
        _gamepadEditMode.value = editing
    }

    fun completeOnboarding() {
        hapticTick(strong = true)
        viewModelScope.launch { prefs.setOnboardingComplete(true) }
    }

    fun updateGamepadPlacement(
        style: GamepadLayoutStyle,
        id: GamepadElementId,
        placement: GamepadElementPlacement,
        portrait: Boolean = false,
    ) {
        val source = if (portrait) settings.value.gamepadPlacementsPortrait else settings.value.gamepadPlacementsByStyle
        val all = source.toMutableMap()
        val fallback = if (portrait) defaultPortraitPlacementsForStyle(style) else defaultPlacementsForStyle(style)
        val currentStyleMap = (all[style] ?: fallback).toMutableMap()
        currentStyleMap[id] = placement.copy(
            xFraction = placement.xFraction.coerceIn(0.06f, 0.94f),
            yFraction = placement.yFraction.coerceIn(0.08f, 0.92f),
            scale = placement.scale.coerceIn(0.70f, 1.45f),
        )
        all[style] = currentStyleMap
        viewModelScope.launch { prefs.setGamepadPlacementsByStyle(all, portrait = portrait) }
    }

    fun resetGamepadPlacements(style: GamepadLayoutStyle, portrait: Boolean = false) {
        hapticTick(strong = true)
        val source = if (portrait) settings.value.gamepadPlacementsPortrait else settings.value.gamepadPlacementsByStyle
        val all = source.toMutableMap()
        all[style] = if (portrait) defaultPortraitPlacementsForStyle(style) else defaultPlacementsForStyle(style)
        viewModelScope.launch { prefs.setGamepadPlacementsByStyle(all, portrait = portrait) }
        val ori = if (portrait) "portrait" else "landscape"
        _statusBanner.value = "${style.label} ($ori) layout reset"
    }

    fun updatePanelPlacement(
        mode: FullscreenInputMode,
        id: PanelElementId,
        placement: GamepadElementPlacement,
        portrait: Boolean = false,
    ) {
        if (mode == FullscreenInputMode.GAMEPAD || mode == FullscreenInputMode.REMOTE_DESKTOP) return
        val source = if (portrait) settings.value.panelPlacementsPortrait else settings.value.panelPlacementsByMode
        val all = source.toMutableMap()
        val fallback = if (portrait) defaultPortraitPanelPlacements(mode) else defaultPanelPlacements(mode)
        val currentMap = (all[mode] ?: fallback).toMutableMap()
        currentMap[id] = placement.copy(
            xFraction = placement.xFraction.coerceIn(0.06f, 0.94f),
            yFraction = placement.yFraction.coerceIn(0.08f, 0.92f),
            scale = placement.scale.coerceIn(0.70f, 1.45f),
        )
        all[mode] = currentMap
        viewModelScope.launch { prefs.setPanelPlacementsByMode(all, portrait = portrait) }
    }

    fun resetPanelPlacements(mode: FullscreenInputMode, portrait: Boolean = false) {
        if (mode == FullscreenInputMode.GAMEPAD || mode == FullscreenInputMode.REMOTE_DESKTOP) return
        hapticTick(strong = true)
        val source = if (portrait) settings.value.panelPlacementsPortrait else settings.value.panelPlacementsByMode
        val all = source.toMutableMap()
        all[mode] = if (portrait) defaultPortraitPanelPlacements(mode) else defaultPanelPlacements(mode)
        viewModelScope.launch { prefs.setPanelPlacementsByMode(all, portrait = portrait) }
        val ori = if (portrait) "portrait" else "landscape"
        _statusBanner.value = "${mode.label} ($ori) layout reset"
    }

    // ==================== Drone (MAVLink v2) ====================

    fun connectDrone(host: String, port: Int) {
        val clean = host.trim()
        if (settings.value.i2pOnlyMode &&
            !AppSecurityManager.isLoopbackOrLanHost(clean) &&
            !AppSecurityManager.isI2pHost(clean)
        ) {
            _statusBanner.value = "Blocked: Public drone UDP host disallowed in I2P-Only Mode"
            return
        }
        val safePort = port.coerceIn(1, 65535)
        viewModelScope.launch { prefs.setLastDroneEndpoint(clean, safePort) }
        mavlink.connectUdp(clean, safePort)
    }

    fun disconnectDrone() {
        mavlink.disconnect()
        _droneState.value = _droneState.value.copy(armed = false)
    }

    fun updateDrone(transform: (DroneState) -> DroneState) {
        val dz = settings.value.stickDeadzone
        val raw = transform(_droneState.value)
        val next = raw.copy(
            throttle = raw.throttle.coerceIn(0f, 1f),
            yaw = applyDeadzone(raw.yaw, dz),
            pitch = applyDeadzone(raw.pitch, dz),
            roll = applyDeadzone(raw.roll, dz),
        )
        _droneState.value = next
        mavlink.sendManualControl(
            pitch = next.pitch,
            roll = next.roll,
            throttle = next.throttle,
            yaw = next.yaw,
        )
        osc.sendDrone(next)
    }

    fun setDroneArmed(arm: Boolean) {
        hapticTick(strong = true)
        val next = _droneState.value.copy(armed = arm)
        _droneState.value = next
        mavlink.setArmed(arm)
        osc.sendDrone(next)
        recordTx(if (arm) "Drone • ARM" else "Drone • DISARM", forceUiUpdate = true)
    }

    fun droneTakeoff() {
        hapticTick(strong = true)
        mavlink.sendTakeoff(5f)
        recordTx("Drone • Takeoff", forceUiUpdate = true)
    }

    fun droneLand() {
        hapticTick(strong = true)
        mavlink.sendLand()
        recordTx("Drone • Land", forceUiUpdate = true)
    }

    fun droneRtl() {
        hapticTick(strong = true)
        mavlink.sendRtl()
        recordTx("Drone • RTL", forceUiUpdate = true)
    }

    fun clearBanner() {
        _statusBanner.value = null
    }

    fun showMessage(message: String) {
        _statusBanner.value = message
    }

    fun applyImportedSettings(next: RcSettings, summary: String) {
        hapticTick(strong = true)
        viewModelScope.launch {
            prefs.applySettingsSnapshot(next)
            _statusBanner.value = summary
        }
    }

    fun setAccentPalette(palette: AccentPalette) {
        hapticTick()
        viewModelScope.launch { prefs.setAccentPalette(palette) }
    }

    fun setThemeMode(mode: ThemeMode) {
        hapticTick()
        viewModelScope.launch { prefs.setThemeMode(mode) }
    }

    fun setTargetProfile(profile: TargetProfile) {
        hapticTick()
        viewModelScope.launch { prefs.setTargetProfile(profile) }
    }

    fun setRemoteLayout(style: RemoteLayoutStyle) {
        hapticTick()
        viewModelScope.launch { prefs.setRemoteLayoutStyle(style) }
    }

    fun setPreferredMediaPlayer(player: PreferredMediaPlayer) {
        hapticTick()
        viewModelScope.launch { prefs.setPreferredMediaPlayer(player) }
    }

    fun setGamepadLayout(style: GamepadLayoutStyle) {
        hapticTick()
        viewModelScope.launch { prefs.setGamepadLayoutStyle(style) }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        viewModelScope.launch { prefs.setHapticsEnabled(enabled) }
    }

    fun setPointerSensitivity(value: Float) {
        viewModelScope.launch { prefs.setPointerSensitivity(value) }
    }

    fun setStickDeadzone(value: Float) {
        viewModelScope.launch { prefs.setStickDeadzone(value) }
    }

    fun setPollingRateHz(hz: Int) {
        viewModelScope.launch { prefs.setPollingRateHz(hz) }
    }

    fun setKeepScreenOn(enabled: Boolean) {
        viewModelScope.launch { prefs.setKeepScreenOn(enabled) }
    }

    // ==================== Security, Kill Switch, App Lock & Battery Saver ====================

    fun triggerEmergencyKillSwitch(reason: String = "In-app panic button") {
        AppSecurityManager.triggerKillSwitch(reason)
    }

    private fun executeEmergencyKillSwitch(reason: String) {
        hapticTick(strong = true)
        disconnectAll()
        fcast.stopReceiver()
        stopScreenMirror(getApplication())
        torrents.pauseAll()
        reticulum.stopRingtoneAndCut("Kill switch: $reason")
        activeCastLibraryItemId = null
        clearReceivedLogs()
        if (settings.value.appLockEnabled) {
            _appLocked.value = true
        }
        _statusBanner.value = "EMERGENCY KILL SWITCH ACTIVATED ($reason)"
    }

    fun setI2pOnlyMode(enabled: Boolean) {
        hapticTick(strong = true)
        viewModelScope.launch {
            prefs.setI2pOnlyMode(enabled)
            if (enabled) {
                // Pause any clearnet BitTorrent entries immediately when locking down to I2P-Only
                torrents.btTorrents.value.filterNot { it.paused }.forEach {
                    torrents.togglePaused(TorrentNetwork.BITTORRENT_CLEARNET, it.id)
                }
                _statusBanner.value = "I2P-Only Mode ON — Clearnet & BitTorrent hard-blocked"
            } else {
                _statusBanner.value = "I2P-Only Mode OFF — Clearnet & BitTorrent allowed"
            }
        }
    }

    fun setBatterySaver(enabled: Boolean) {
        hapticTick()
        viewModelScope.launch {
            prefs.setBatterySaver(enabled)
            reticulum.sharedClient.setPowerMode(if (enabled) PowerMode.BATTERY_SAVER else PowerMode.BALANCED)
            if (enabled && settings.value.pollingRateHz > 30) {
                prefs.setPollingRateHz(30)
            }
            _statusBanner.value = if (enabled) {
                "Battery Saver ON — 30Hz cap & 15fps/1.2Mbps mirror"
            } else {
                "Battery Saver OFF"
            }
        }
    }

    fun setPowerMode(mode: PowerMode) {
        hapticTick()
        viewModelScope.launch {
            prefs.setPowerMode(mode)
            reticulum.sharedClient.setPowerMode(mode)
            if (settings.value.pollingRateHz > mode.pollCapHz) {
                prefs.setPollingRateHz(mode.pollCapHz)
            }
            _statusBanner.value = "Power Mode: ${mode.label}"
        }
    }

    fun setBlockScreenshots(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setBlockScreenshots(enabled)
            _statusBanner.value = if (enabled) "Screenshots & recording blocked" else "Screenshots allowed"
        }
    }

    fun setUiScale(scale: Float) {
        viewModelScope.launch { prefs.setUiScale(scale) }
    }

    fun setTextScale(scale: Float) {
        viewModelScope.launch { prefs.setTextScale(scale) }
    }

    fun setNavTabOrder(order: List<String>) {
        viewModelScope.launch { prefs.setNavTabOrder(order) }
    }

    fun setMediaSectionOrder(order: List<String>) {
        viewModelScope.launch { prefs.setMediaSectionOrder(order) }
    }

    fun setReticulumEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setReticulumEnabled(enabled)
            val s = settings.value
            reticulum.applyConnectionConfig(enabled, s.rnsSharedHost, s.rnsSharedPort, s.powerMode)
            _statusBanner.value = if (enabled) "Reticulum Suite enabled" else "Reticulum Suite disabled"
        }
    }

    fun saveReticulumConnection(host: String, port: Int, propagationAddress: String) {
        viewModelScope.launch {
            val cleanHost = host.trim().ifBlank { "127.0.0.1" }
            val safePort = port.coerceIn(1, 65535)
            val cleanProp = propagationAddress.trim()
            prefs.setReticulumConnection(cleanHost, safePort, cleanProp)
            if (cleanProp.isNotBlank()) {
                reticulum.upsertPropagationNode(null, "Default Propagation", cleanProp, makeActive = true)
            }
            if (settings.value.reticulumEnabled) {
                reticulum.applyConnectionConfig(true, cleanHost, safePort, settings.value.powerMode)
            }
            _statusBanner.value = "Saved Reticulum connection ($cleanHost:$safePort)"
        }
    }

    fun setKillGuardNotification(enabled: Boolean) {
        hapticTick()
        viewModelScope.launch {
            prefs.setKillGuardNotification(enabled)
            KillSwitchGuardService.setGuardActive(getApplication(), enabled)
            _statusBanner.value = if (enabled) "Persistent Kill Guard notification active" else "Kill Guard notification stopped"
        }
    }

    fun setAppLockEnabled(enabled: Boolean) {
        hapticTick(strong = true)
        viewModelScope.launch {
            prefs.setAppLockEnabled(enabled)
            if (!enabled) _appLocked.value = false
        }
    }

    fun setAppLockBiometric(enabled: Boolean) {
        viewModelScope.launch { prefs.setAppLockBiometric(enabled) }
    }

    fun setAppLockTimeoutSec(seconds: Int) {
        viewModelScope.launch { prefs.setAppLockTimeoutSec(seconds) }
    }

    fun saveAppLockPin(pin: String): Result<Unit> = runCatching {
        val (hashHex, saltB64) = AppSecurityManager.hashPin(pin)
        viewModelScope.launch {
            prefs.setAppLockPinCredential(hashHex, saltB64)
            _statusBanner.value = "App Lock PIN updated"
        }
    }

    fun clearAppLockPin() {
        viewModelScope.launch {
            prefs.clearAppLockPin()
            _statusBanner.value = "App Lock PIN cleared"
        }
    }

    fun verifyPin(pin: String): Boolean {
        val cred = pinCredential.value ?: return false
        return AppSecurityManager.verifyPin(pin, cred.first, cred.second)
    }

    fun lockAppNow() {
        hapticTick(strong = true)
        reticulum.stopRingtone()
        reticulum.lockAllIdentities()
        _appLocked.value = true
    }

    fun unlockApp() {
        _appLocked.value = false
        lastBackgroundedAtMs = 0L
    }

    fun onAppBackgrounded() {
        if (settings.value.appLockEnabled) {
            lastBackgroundedAtMs = System.currentTimeMillis()
        }
    }

    fun onAppForegrounded() {
        val s = settings.value
        if (!s.appLockEnabled) return
        val bg = lastBackgroundedAtMs
        if (bg <= 0L) return
        val timeoutSec = s.appLockTimeoutSec
        if (timeoutSec < 0) return // -1 == Never auto-lock
        val elapsedSec = (System.currentTimeMillis() - bg) / 1000L
        if (elapsedSec >= timeoutSec) {
            _appLocked.value = true
        }
    }

    fun setI2pEndpoints(i2cpHost: String, i2cpPort: Int, proxyHost: String, proxyPort: Int) {
        viewModelScope.launch {
            prefs.setI2pEndpoints(i2cpHost, i2cpPort, proxyHost, proxyPort)
            _statusBanner.value = "Saved I2P endpoints ($i2cpHost:$i2cpPort / proxy $proxyHost:$proxyPort)"
        }
    }

    fun probeI2pRouter() {
        val s = settings.value
        viewModelScope.launch {
            _i2pRouterStatus.value = I2cpClient.probeRouter(s.i2cpHost, s.i2cpPort)
        }
    }

    // ==================== Separated BitTorrent & I2P Torrent Engines ====================

    fun addTorrentMagnet(raw: String, network: TorrentNetwork) {
        torrents.addMagnet(raw, network, settings.value.i2pOnlyMode)
            .onSuccess { _statusBanner.value = "Added ${it.name}" }
            .onFailure { _statusBanner.value = it.message ?: "Invalid magnet URI" }
    }

    fun addTorrentFileBytes(bytes: ByteArray, network: TorrentNetwork) {
        torrents.addTorrentBytes(bytes, network, settings.value.i2pOnlyMode)
            .onSuccess { _statusBanner.value = "Imported ${it.name}" }
            .onFailure { _statusBanner.value = it.message ?: "Invalid .torrent file" }
    }

    fun announceTorrent(entry: TorrentEntry) {
        if (entry.network == TorrentNetwork.BITTORRENT_CLEARNET && settings.value.i2pOnlyMode) {
            _statusBanner.value = "Blocked: BitTorrent is disabled in I2P-Only Mode"
            return
        }
        val candidates = entry.trackers.take(3)
        if (candidates.isEmpty()) {
            _statusBanner.value = "No tracker URL present in this torrent"
            return
        }
        val infoHashHex = entry.infoHashV1Hex ?: entry.infoHashV2Hex?.take(40)
        if (infoHashHex == null || infoHashHex.length != 40) {
            _statusBanner.value = "Missing info-hash for tracker announce"
            return
        }
        val peerId = "-RC0100-" + java.util.UUID.randomUUID().toString().replace("-", "").take(12)
        val s = settings.value
        viewModelScope.launch {
            torrents.updateStatus(entry.network, entry.id, "Announcing…")
            var lastError = "Announce failed"
            var succeeded: I2cpClient.TrackerAnnounceResult? = null
            for (tracker in candidates) {
                val res = if (entry.network == TorrentNetwork.I2P_ANONYMOUS) {
                    I2cpClient.announceI2pTrackerViaProxy(
                        trackerUrl = tracker,
                        infoHashHex = infoHashHex,
                        peerId = peerId,
                        proxyHost = s.i2pProxyHost,
                        proxyPort = s.i2pProxyPort,
                    )
                } else if (tracker.trim().startsWith("udp://", ignoreCase = true)) {
                    BitTorrentClient.announceUdpTracker(
                        trackerUrl = tracker,
                        infoHashHex = infoHashHex,
                        peerId20 = peerId.toByteArray(Charsets.US_ASCII).copyOf(20),
                        i2pOnlyMode = s.i2pOnlyMode,
                    )
                } else {
                    I2cpClient.announceClearnetTracker(
                        trackerUrl = tracker,
                        infoHashHex = infoHashHex,
                        peerId = peerId,
                    )
                }
                if (res.ok) {
                    succeeded = res
                    break
                } else {
                    lastError = res.error ?: "Tracker unreachable"
                }
            }
            if (succeeded != null) {
                torrents.updateStatus(
                    network = entry.network,
                    id = entry.id,
                    status = "Announced OK (${succeeded.peers.size} peer addr)",
                    peersCount = succeeded.peers.size.coerceAtLeast(succeeded.incompleteLeechers),
                    seedersCount = succeeded.completeSeeders,
                )
                _statusBanner.value = "Tracker replied: ${succeeded.completeSeeders} seeds / ${succeeded.peers.size} peers"
            } else {
                torrents.updateStatus(entry.network, entry.id, lastError)
                _statusBanner.value = lastError
            }
        }
    }

    fun toggleTorrentPaused(network: TorrentNetwork, id: String) {
        torrents.togglePaused(network, id)
    }

    fun toggleTorrentSequential(network: TorrentNetwork, id: String) {
        torrents.toggleSequential(network, id)
    }

    fun deleteTorrent(network: TorrentNetwork, id: String) {
        torrents.delete(network, id)
    }

    fun sendTorrentToLibrary(entry: TorrentEntry) {
        val cat = if (entry.network == TorrentNetwork.I2P_ANONYMOUS) {
            MediaCategory.TORRENTS_I2P
        } else {
            MediaCategory.TORRENTS_BT
        }
        val item = MediaItemEntry(
            id = "tor_${entry.id}",
            title = entry.name,
            category = cat,
            sourceType = com.example.model.MediaSourceType.REMOTE_URL,
            uriOrUrl = entry.magnetUri,
            mimeType = "application/x-bittorrent",
            artistOrAlbum = if (entry.network == TorrentNetwork.I2P_ANONYMOUS) "I2P Torrent" else "BitTorrent",
            sourceOrigin = if (entry.network == TorrentNetwork.I2P_ANONYMOUS) "i2p" else "bt",
        )
        mediaLibrary.upsertItem(item)
        _statusBanner.value = "Added ${entry.name} to ${cat.label}"
    }

    fun exportTorrentsJson(network: TorrentNetwork): String = torrents.exportJson(network)

    fun importTorrentsJson(raw: String, network: TorrentNetwork) {
        torrents.importJson(raw, network, settings.value.i2pOnlyMode)
            .onSuccess { count -> _statusBanner.value = "Imported $count torrent(s)" }
            .onFailure { _statusBanner.value = it.message ?: "Import failed" }
    }

    fun scanMediaFolder(treeUri: Uri) {
        viewModelScope.launch {
            _statusBanner.value = "Scanning folder…"
            val count = mediaLibrary.scanDocumentTree(treeUri, maxFiles = 250)
            _statusBanner.value = "Scanned & categorized $count media file(s)"
        }
    }

    fun toggleModifier(bit: Int) {
        hapticTick()
        _stickyModifiers.value = _stickyModifiers.value xor bit
    }

    fun clearModifiers() {
        _stickyModifiers.value = 0
    }

    private fun recordTx(label: String, forceUiUpdate: Boolean = false) {
        val count = txCounter.incrementAndGet()
        val now = System.currentTimeMillis()
        if (forceUiUpdate || now - lastTxUiUpdateMs >= 110L) {
            lastTxUiUpdateMs = now
            _txCount.value = count
            _lastTxLabel.value = label
        }
    }

    fun hapticTick(strong: Boolean = false) {
        if (!settings.value.hapticsEnabled) return
        val v = vibrator ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                v.vibrate(
                    VibrationEffect.createPredefined(
                        if (strong) VibrationEffect.EFFECT_CLICK else VibrationEffect.EFFECT_TICK
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(if (strong) 18L else 8L)
            }
        }
    }

    // ==================== FCast v4 Sender / Receiver / Mirror ====================

    fun startFCastDiscovery() {
        fcast.startDiscovery()
    }

    fun fcastMediaServerPort(): Int = fcastMediaServer.activePort()

    fun connectFCast(
        host: String,
        port: Int = FCastProtocol.DEFAULT_PORT,
        name: String = host,
        pinnedFingerprint: String? = null,
    ) {
        val clean = host.trim()
        if (clean.isEmpty()) {
            _statusBanner.value = "Enter an FCast receiver IP address"
            return
        }
        if (settings.value.i2pOnlyMode &&
            !AppSecurityManager.isLoopbackOrLanHost(clean) &&
            !AppSecurityManager.isI2pHost(clean)
        ) {
            _statusBanner.value = "Blocked: Public FCast host disallowed while I2P-Only Mode is ON (LAN/hotspot allowed)."
            return
        }
        viewModelScope.launch {
            prefs.setLastFCastHost(clean)
            fcast.connectSender(clean, port, name, pinnedFingerprint)
        }
    }

    fun connectFCastFromQr(rawUrl: String) {
        val info = FCastV4FlatBuf.parseConnectionUrl(rawUrl)
        if (info == null || info.addresses.isEmpty()) {
            _statusBanner.value = "Invalid FCast QR link (expected fcast://r/...)"
            return
        }
        val host = info.addresses.first()
        val label = info.name.ifBlank { host }
        connectFCast(
            host = host,
            port = info.port,
            name = label,
            pinnedFingerprint = info.fingerprint,
        )
        _statusBanner.value = if (!info.fingerprint.isNullOrBlank()) {
            "Connecting to $label with pinned TLS 1.3 key"
        } else {
            "Connecting to $label ($host:${info.port})"
        }
    }

    suspend fun buildFCastReceiverUrlAsync(): String = withContext(Dispatchers.IO) {
        val ip = lan.localIp.value.takeIf { it.isNotBlank() && it != "0.0.0.0" } ?: "127.0.0.1"
        fcast.buildConnectionUrlAsync(ip, fcast.receiverPort.value)
    }

    fun disconnectFCast() {
        fcast.disconnectSender()
    }

    fun castLocalMediaUri(uri: Uri, fallbackMime: String, titleOverride: String? = null) {
        viewModelScope.launch {
            val ip = lan.localIp.value.takeIf { it.isNotBlank() && it != "0.0.0.0" } ?: "127.0.0.1"
            val (url, media) = withContext(Dispatchers.IO) {
                fcastMediaServer.registerContentUri(uri, ip, fallbackMime)
            }
            val displayTitle = titleOverride ?: media.displayName
            _lastCastLabel.value = displayTitle
            val saved = mediaLibrary.addLocalUri(uri, requestedCategory = null)
            activeCastLibraryItemId = saved.id
            if (fcast.senderStatus.value is FCastTransport.SenderStatus.Connected) {
                fcast.sendPlay(
                    FCastProtocol.PlayRequest(
                        container = media.mimeType,
                        url = url,
                        title = displayTitle,
                    )
                )
                recordTx("FCast • $displayTitle", forceUiUpdate = true)
                _statusBanner.value = "Casting $displayTitle"
            } else {
                _statusBanner.value = "Added to Library — connect an FCast receiver to play"
            }
        }
    }

    fun castStreamUrl(rawUrl: String, title: String? = null) {
        val clean = rawUrl.trim()
        if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
            _statusBanner.value = "Enter a valid http:// or https:// stream URL"
            return
        }
        if (!AppSecurityManager.isRemoteUrlAllowed(clean, settings.value.i2pOnlyMode)) {
            _statusBanner.value = "Blocked: Clearnet URL disallowed while I2P-Only Mode is ON"
            return
        }
        val mime = FCastProtocol.guessMimeType(clean)
        val label = title?.takeIf { it.isNotBlank() } ?: clean.substringAfterLast('/').ifBlank { "Stream" }
        _lastCastLabel.value = label
        val saved = mediaLibrary.addRemoteUrl(url = clean, title = label, sourceOrigin = "url")
        activeCastLibraryItemId = saved?.id
        if (fcast.senderStatus.value is FCastTransport.SenderStatus.Connected) {
            fcast.sendPlay(
                FCastProtocol.PlayRequest(
                    container = mime,
                    url = clean,
                    title = label,
                )
            )
            recordTx("FCast URL • $label")
            _statusBanner.value = "Sending stream to receiver"
        } else {
            _statusBanner.value = "Saved to Library — connect an FCast receiver to cast"
        }
    }

    fun castLibraryItem(
        item: MediaItemEntry,
        queue: List<MediaItemEntry> = emptyList(),
        startSecOverride: Double? = null,
    ) {
        if (queue.isNotEmpty()) {
            _castQueue.value = queue
            _castQueueIndex.value = queue.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
        } else {
            _castQueue.value = listOf(item)
            _castQueueIndex.value = 0
        }
        activeCastLibraryItemId = item.id
        lastProgressSavedAtMs = 0L
        _lastCastLabel.value = item.title
        val resumeSec = (startSecOverride ?: item.positionSec)
            .takeIf { it > 2.0 && (item.durationSec <= 0.0 || it < item.durationSec - 5.0) }

        if (item.sourceType == MediaSourceType.REMOTE_URL &&
            item.uriOrUrl.startsWith("magnet:", ignoreCase = true)
        ) {
            _statusBanner.value = "Torrent magnet entry — use BT / I2P tab to announce or open in daemon"
            return
        }
        if (item.sourceType == MediaSourceType.REMOTE_URL &&
            !AppSecurityManager.isRemoteUrlAllowed(item.uriOrUrl, settings.value.i2pOnlyMode)
        ) {
            _statusBanner.value = "Blocked: Clearnet URL disallowed while I2P-Only Mode is ON"
            return
        }
        if (fcast.senderStatus.value !is FCastTransport.SenderStatus.Connected) {
            _statusBanner.value = "Connect to an FCast receiver first"
            return
        }
        viewModelScope.launch {
            val streamUrl: String
            val container: String
            if (item.sourceType == MediaSourceType.LOCAL_URI) {
                val ip = lan.localIp.value.takeIf { it.isNotBlank() && it != "0.0.0.0" } ?: "127.0.0.1"
                val (servedUrl, media) = withContext(Dispatchers.IO) {
                    fcastMediaServer.registerContentUri(Uri.parse(item.uriOrUrl), ip, item.mimeType)
                }
                streamUrl = servedUrl
                container = media.mimeType
            } else {
                streamUrl = item.uriOrUrl
                container = item.mimeType.ifBlank { FCastProtocol.guessMimeType(item.uriOrUrl) }
            }
            fcast.sendPlay(
                FCastProtocol.PlayRequest(
                    container = container,
                    url = streamUrl,
                    time = resumeSec,
                    title = item.title,
                )
            )
            recordTx("FCast • ${item.title}", forceUiUpdate = true)
            _statusBanner.value = "Casting ${item.title}"
        }
    }

    fun castQueuePrev() {
        val q = _castQueue.value
        val idx = _castQueueIndex.value
        if (q.isEmpty() || idx <= 0) return
        castLibraryItem(q[idx - 1], q, startSecOverride = 0.0)
    }

    fun castQueueNext() {
        val q = _castQueue.value
        val idx = _castQueueIndex.value
        if (q.isEmpty() || idx < 0 || idx >= q.lastIndex) return
        castLibraryItem(q[idx + 1], q, startSecOverride = 0.0)
    }

    fun addLocalLibraryUris(uris: List<Uri>, category: MediaCategory?) {
        viewModelScope.launch {
            uris.forEach { uri ->
                mediaLibrary.addLocalUri(uri, requestedCategory = category)
            }
            _statusBanner.value = "Added ${uris.size} item(s) to Library"
        }
    }

    fun addLibraryUrl(
        url: String,
        title: String,
        category: MediaCategory,
        seriesName: String,
        season: Int,
        episode: Int,
        artist: String,
    ) {
        val added = mediaLibrary.addRemoteUrl(
            url = url,
            title = title,
            category = category,
            seriesName = seriesName,
            seasonNumber = season,
            episodeNumber = episode,
            artistOrAlbum = artist,
            sourceOrigin = "url",
        )
        _statusBanner.value = if (added != null) "Added ${added.title} to Library" else "Invalid URL"
    }

    fun updateLibraryItem(item: MediaItemEntry) {
        mediaLibrary.upsertItem(item)
        _statusBanner.value = "Updated ${item.title}"
    }

    fun toggleLibraryWatched(id: String, watched: Boolean) {
        mediaLibrary.markWatched(id, watched)
    }

    fun deleteLibraryItem(id: String) {
        if (activeCastLibraryItemId == id) activeCastLibraryItemId = null
        mediaLibrary.deleteItem(id)
    }

    fun saveLibraryProgress(id: String, posSec: Double, durSec: Double) {
        mediaLibrary.updateProgress(id, posSec, durSec)
    }

    fun exportLibraryJson(): String = mediaLibrary.exportJson()

    fun importLibraryJson(rawJson: String) {
        mediaLibrary.importJson(rawJson)
            .onSuccess { count -> _statusBanner.value = "Imported $count media item(s)" }
            .onFailure { err -> _statusBanner.value = "Import failed: ${err.message}" }
    }

    fun saveReceivedToLibrary() {
        val rm = fcast.receiverMedia.value
        val url = rm.url ?: return
        mediaLibrary.addRemoteUrl(
            url = url,
            title = rm.title ?: "Received Stream",
            category = MediaCategory.RECEIVED,
            sourceOrigin = "received",
        )
        _statusBanner.value = "Saved ${rm.title ?: "stream"} to Library"
    }

    fun startScreenMirrorBroadcast() {
        val ip = lan.localIp.value.takeIf { it.isNotBlank() && it != "0.0.0.0" } ?: "127.0.0.1"
        fcastMediaServer.resetMirrorStream()
        val tsUrl = fcastMediaServer.getMirrorStreamUrl(ip)
        activeCastLibraryItemId = null
        _mirrorActive.value = true
        _lastCastLabel.value = "Screen Mirror (H.264 Live)"
        if (fcast.senderStatus.value is FCastTransport.SenderStatus.Connected) {
            // Brief grace wait so MediaCodec emits SPS/PPS before Windows GStreamer connects
            viewModelScope.launch {
                delay(450)
                if (!_mirrorActive.value || fcast.senderStatus.value !is FCastTransport.SenderStatus.Connected) {
                    return@launch
                }
                fcast.sendPlay(
                    FCastProtocol.PlayRequest(
                        container = "video/mp2t",
                        url = tsUrl,
                        title = "RC Screen Mirror",
                    )
                )
                recordTx("FCast • Screen Mirror (H.264 TS)", forceUiUpdate = true)
                _statusBanner.value = "Screen mirroring live (H.264 MPEG-TS) to FCast receiver"
            }
        } else {
            _statusBanner.value = "Live H.264 mirror ready at $tsUrl"
        }
    }

    fun stopScreenMirror(context: Context) {
        runCatching {
            val stopIntent = Intent(context, ScreenMirrorService::class.java).apply {
                action = ScreenMirrorService.ACTION_STOP
            }
            context.startService(stopIntent)
        }
        _mirrorActive.value = false
        if (fcast.senderStatus.value is FCastTransport.SenderStatus.Connected &&
            _lastCastLabel.value?.startsWith("Screen Mirror") == true
        ) {
            fcast.sendStop()
        }
        _statusBanner.value = "Screen mirroring stopped"
    }

    fun toggleFCastReceiver(enable: Boolean) {
        hapticTick(strong = true)
        if (enable) {
            fcast.startReceiver(FCastProtocol.DEFAULT_PORT)
            _statusBanner.value = "FCast Receiver advertising on port ${FCastProtocol.DEFAULT_PORT}"
        } else {
            fcast.stopReceiver()
            _statusBanner.value = "FCast Receiver stopped"
        }
    }

    // ==================== Input Dispatch ====================

    fun sendRemoteAction(action: RemoteAction) {
        hapticTick(strong = action == RemoteAction.OK || action == RemoteAction.POWER)
        val mods = _stickyModifiers.value

        if (atvRemote.isConnected) {
            atvRemote.sendKey(action.atvKeyCode, AtvRemoteProtocol.DIR_SHORT)
        }
        if (samsungTizen.isConnected) {
            samsungTizen.sendRemoteAction(action)
        }
        if (lgWebOs.isConnected) {
            lgWebOs.sendRemoteAction(action)
        }

        if (btHid.isConnected || usbBridge.isConnected) {
            if (action.consumerBit >= 0 && mods == 0) {
                val mask = 1 shl action.consumerBit
                val down = HidDescriptors.encodeConsumerReport(mask)
                val up = HidDescriptors.encodeConsumerReport(0)
                if (btHid.isConnected) btHid.sendConsumerReport(mask)
                usbBridge.sendHidReport(HidDescriptors.REPORT_ID_CONSUMER, down)
                viewModelScope.launch {
                    delay(28)
                    if (btHid.isConnected) btHid.sendConsumerReport(0)
                    usbBridge.sendHidReport(HidDescriptors.REPORT_ID_CONSUMER, up)
                }
            } else if (action.keyboardHidUsage != 0.toByte()) {
                val down = HidDescriptors.encodeKeyboardReport(mods, listOf(action.keyboardHidUsage))
                val up = HidDescriptors.encodeKeyboardReport(0, emptyList())
                if (btHid.isConnected) btHid.sendKeyboardReport(mods, listOf(action.keyboardHidUsage))
                usbBridge.sendHidReport(HidDescriptors.REPORT_ID_KEYBOARD, down)
                viewModelScope.launch {
                    delay(28)
                    if (btHid.isConnected) btHid.sendKeyboardReport(0, emptyList())
                    usbBridge.sendHidReport(HidDescriptors.REPORT_ID_KEYBOARD, up)
                }
            }
        }

        val json = RcWireProtocol.encodeRemoteAction(action, "tap", mods)
        lan.sendJson(json)
        wifiAware.sendMessage(json)
        usbBridge.sendJsonLine(json)
        if (action.w3cCode.isNotEmpty()) {
            rfb.sendKeyCombo(action.w3cCode, action.w3cKey, mods)
        }
        osc.sendRemote(action, mods)
        if (irBlaster.enabled.value) {
            irBlaster.sendAction(action)
        }

        recordTx("Remote • ${action.label}")
    }

    fun sendKeyCombo(code: String, key: String, extraModifiers: Int = 0) {
        hapticTick()
        val combinedMods = _stickyModifiers.value or extraModifiers
        val hidUsage = HidDescriptors.w3cCodeToHidUsage(code)
        if ((btHid.isConnected || usbBridge.isConnected) && hidUsage != 0.toByte()) {
            val down = HidDescriptors.encodeKeyboardReport(combinedMods, listOf(hidUsage))
            val up = HidDescriptors.encodeKeyboardReport(0, emptyList())
            if (btHid.isConnected) btHid.sendKeyboardReport(combinedMods, listOf(hidUsage))
            usbBridge.sendHidReport(HidDescriptors.REPORT_ID_KEYBOARD, down)
            viewModelScope.launch {
                delay(24)
                if (btHid.isConnected) btHid.sendKeyboardReport(0, emptyList())
                usbBridge.sendHidReport(HidDescriptors.REPORT_ID_KEYBOARD, up)
            }
        }
        if (lgWebOs.isConnected) {
            when (code) {
                "Backspace" -> lgWebOs.sendBackspace()
                "Enter" -> lgWebOs.sendRemoteAction(RemoteAction.OK)
                "ArrowUp" -> lgWebOs.sendRemoteAction(RemoteAction.UP)
                "ArrowDown" -> lgWebOs.sendRemoteAction(RemoteAction.DOWN)
                "ArrowLeft" -> lgWebOs.sendRemoteAction(RemoteAction.LEFT)
                "ArrowRight" -> lgWebOs.sendRemoteAction(RemoteAction.RIGHT)
                else -> if (combinedMods == 0 && key.length == 1) lgWebOs.sendText(key)
            }
        }
        if (samsungTizen.isConnected && combinedMods == 0) {
            when (code) {
                "Enter" -> samsungTizen.sendRemoteAction(RemoteAction.OK)
                "Escape" -> samsungTizen.sendRemoteAction(RemoteAction.BACK)
                "ArrowUp" -> samsungTizen.sendRemoteAction(RemoteAction.UP)
                "ArrowDown" -> samsungTizen.sendRemoteAction(RemoteAction.DOWN)
                "ArrowLeft" -> samsungTizen.sendRemoteAction(RemoteAction.LEFT)
                "ArrowRight" -> samsungTizen.sendRemoteAction(RemoteAction.RIGHT)
                else -> if (key.length == 1) samsungTizen.sendText(key)
            }
        }
        val downJson = RcWireProtocol.encodeKeyEvent(code, key, down = true, modifiers = combinedMods)
        val upJson = RcWireProtocol.encodeKeyEvent(code, key, down = false, modifiers = combinedMods)
        lan.sendJson(downJson)
        lan.sendJson(upJson)
        wifiAware.sendMessage(downJson)
        wifiAware.sendMessage(upJson)
        usbBridge.sendJsonLine(downJson)
        usbBridge.sendJsonLine(upJson)
        rfb.sendKeyCombo(code, key, combinedMods)
        osc.sendKey(code, key, combinedMods)
        recordTx("Key • $code")
    }

    fun sendTextString(text: String) {
        if (text.isEmpty()) return
        hapticTick(strong = true)
        val json = RcWireProtocol.encodeText(text)
        lan.sendJson(json)
        wifiAware.sendMessage(json)
        usbBridge.sendJsonLine(json)
        rfb.sendText(text)
        osc.sendText(text)
        if (samsungTizen.isConnected) samsungTizen.sendText(text)
        if (lgWebOs.isConnected) lgWebOs.sendText(text)

        if (btHid.isConnected || usbBridge.isConnected) {
            viewModelScope.launch {
                btTextMutex.withLock {
                    for (ch in text) {
                        val mapped = HidDescriptors.charToHidUsage(ch) ?: continue
                        val down = HidDescriptors.encodeKeyboardReport(mapped.first, listOf(mapped.second))
                        val up = HidDescriptors.encodeKeyboardReport(0, emptyList())
                        if (btHid.isConnected) btHid.sendKeyboardReport(mapped.first, listOf(mapped.second))
                        usbBridge.sendHidReport(HidDescriptors.REPORT_ID_KEYBOARD, down)
                        delay(14)
                        if (btHid.isConnected) btHid.sendKeyboardReport(0, emptyList())
                        usbBridge.sendHidReport(HidDescriptors.REPORT_ID_KEYBOARD, up)
                        delay(12)
                    }
                }
            }
        }
        recordTx("Text • \"${text.take(18)}\"")
    }

    fun sendMouseMove(dx: Float, dy: Float) {
        val sens = settings.value.pointerSensitivity
        val sx = (dx * sens).toInt().coerceIn(-127, 127)
        val sy = (dy * sens).toInt().coerceIn(-127, 127)
        if (sx == 0 && sy == 0) return
        if (btHid.isConnected) {
            btHid.sendMouseReport(0, sx, sy, 0)
        }
        if (lgWebOs.isConnected) {
            lgWebOs.sendPointerMove(sx, sy)
        }
        usbBridge.sendHidReport(HidDescriptors.REPORT_ID_MOUSE, HidDescriptors.encodeMouseReport(0, sx, sy, 0))
        val json = RcWireProtocol.encodeMouseMove(sx, sy, 0, 0)
        lan.sendJson(json)
        usbBridge.sendJsonLine(json)
        rfb.sendPointerDelta(sx, sy)
        osc.sendMouseMove(sx, sy)
        recordTx("Mouse • dX=$sx dY=$sy")
    }

    fun sendMouseScroll(wheelY: Int, wheelX: Int = 0) {
        if (wheelY == 0 && wheelX == 0) return
        val wy = wheelY.coerceIn(-127, 127)
        if (btHid.isConnected) {
            btHid.sendMouseReport(0, 0, 0, wy)
        }
        if (lgWebOs.isConnected) {
            lgWebOs.sendPointerScroll(wheelX, wy)
        }
        usbBridge.sendHidReport(HidDescriptors.REPORT_ID_MOUSE, HidDescriptors.encodeMouseReport(0, 0, 0, wy))
        val json = RcWireProtocol.encodeMouseMove(0, 0, wheelX, wheelY)
        lan.sendJson(json)
        usbBridge.sendJsonLine(json)
        rfb.sendScroll(wheelY, wheelX)
        osc.sendMouseScroll(wheelX, wheelY)
        recordTx("Scroll • Y=$wheelY")
    }

    fun sendMouseClick(buttonBit: Int, w3cButton: Int) {
        hapticTick(strong = true)
        if (lgWebOs.isConnected && w3cButton == 0) {
            lgWebOs.sendPointerClick()
        }
        if (btHid.isConnected || usbBridge.isConnected) {
            val downReport = HidDescriptors.encodeMouseReport(buttonBit, 0, 0, 0)
            val upReport = HidDescriptors.encodeMouseReport(0, 0, 0, 0)
            if (btHid.isConnected) btHid.sendMouseReport(buttonBit, 0, 0, 0)
            usbBridge.sendHidReport(HidDescriptors.REPORT_ID_MOUSE, downReport)
            viewModelScope.launch {
                delay(32)
                if (btHid.isConnected) btHid.sendMouseReport(0, 0, 0, 0)
                usbBridge.sendHidReport(HidDescriptors.REPORT_ID_MOUSE, upReport)
            }
        }
        val down = RcWireProtocol.encodeMouseButton(w3cButton, down = true)
        val up = RcWireProtocol.encodeMouseButton(w3cButton, down = false)
        lan.sendJson(down)
        lan.sendJson(up)
        wifiAware.sendMessage(down)
        wifiAware.sendMessage(up)
        usbBridge.sendJsonLine(down)
        usbBridge.sendJsonLine(up)
        rfb.sendPointerClick(w3cButton)
        osc.sendMouseClick(w3cButton)
        recordTx("Click • Btn $w3cButton")
    }

    fun updateGamepad(transform: (GamepadState) -> GamepadState) {
        val prev = _gamepadState.value
        val nextRaw = transform(prev)
        val dz = settings.value.stickDeadzone
        val next = nextRaw.copy(
            leftX = applyDeadzone(nextRaw.leftX, dz),
            leftY = applyDeadzone(nextRaw.leftY, dz),
            rightX = applyDeadzone(nextRaw.rightX, dz),
            rightY = applyDeadzone(nextRaw.rightY, dz),
        )
        if (next == prev) return
        _gamepadState.value = next
        if (next.buttons != prev.buttons && (next.buttons and prev.buttons.inv()) != 0) {
            hapticTick()
        }
        if (btHid.isConnected) {
            btHid.sendGamepadReport(next)
        }
        usbBridge.sendHidReport(HidDescriptors.REPORT_ID_GAMEPAD, HidDescriptors.encodeGamepadReport(next))
        val json = RcWireProtocol.encodeGamepad(next)
        lan.sendJson(json)
        usbBridge.sendJsonLine(json)
        osc.sendGamepad(next)
        recordTx("Gamepad • hat=${next.hat} btn=0x${next.buttons.toString(16)}")
    }

    fun pulseGamepadButton(bit: Int) {
        updateGamepad { it.copy(buttons = it.buttons or bit) }
        viewModelScope.launch {
            delay(45L)
            updateGamepad { it.copy(buttons = it.buttons and bit.inv()) }
        }
    }

    private fun applyDeadzone(v: Float, dz: Float): Float {
        return if (kotlin.math.abs(v) < dz) 0f else v.coerceIn(-1f, 1f)
    }

    // ==================== Connection Helpers ====================

    fun connectDiscoveredDevice(device: DiscoveredDevice) {
        hapticTick(strong = true)
        when (device.transport) {
            TransportType.BLUETOOTH_HID -> btHid.connectTo(device.address)
            TransportType.ATV_REMOTE_V2 -> {
                viewModelScope.launch {
                    prefs.setLastHost(device.address, AtvRemoteProtocol.PORT_REMOTE)
                    atvRemote.startPairing(device.address, device.name)
                }
            }
            TransportType.SAMSUNG_TIZEN -> connectSamsungTizen(device.address, if (device.port > 0) device.port else SamsungTizenProtocol.PORT_SECURE)
            TransportType.LG_WEBOS -> connectLgWebOs(device.address)
            TransportType.WIFI_LAN -> {
                val port = if (device.port > 0) device.port else RcWireProtocol.DEFAULT_PORT
                lan.connectWebSocketClient(device.address, port)
                viewModelScope.launch { prefs.setLastHost(device.address, port) }
            }
            TransportType.WIFI_DIRECT -> wifiDirect.connectPeer(device.address, device.name)
            TransportType.WIFI_AWARE -> wifiAware.selectPeer(device.id)
            TransportType.USB_C -> usbBridge.connectDevice(device.address)
            TransportType.RFB_VNC -> connectRfbDesktop(device.address, if (device.port > 0) device.port else 5900, "")
            TransportType.OSC_UDP -> connectOscEndpoint(device.address, if (device.port > 0) device.port else 9000)
            TransportType.NFC -> _statusBanner.value = "Tap the NFC tag from Connect > NFC Tap Pairing"
            TransportType.IR_BLASTER -> _statusBanner.value = "IR Blaster is ready — point your phone at the TV"
        }
    }

    fun connectSamsungTizen(host: String, port: Int = SamsungTizenProtocol.PORT_SECURE) {
        val clean = host.trim()
        if (clean.isEmpty()) {
            _statusBanner.value = "Enter your Samsung TV IP address"
            return
        }
        if (settings.value.i2pOnlyMode &&
            !AppSecurityManager.isLoopbackOrLanHost(clean) &&
            !AppSecurityManager.isI2pHost(clean)
        ) {
            _statusBanner.value = "Blocked: Public address disallowed in Private-Only Mode"
            return
        }
        viewModelScope.launch { prefs.setLastHost(clean, port.coerceIn(1, 65535)) }
        samsungTizen.connect(clean, token = loadTvToken("tizen_$clean"), port = port)
    }

    fun disconnectSamsungTizen() {
        samsungTizen.disconnect()
    }

    fun connectLgWebOs(host: String) {
        val clean = host.trim()
        if (clean.isEmpty()) {
            _statusBanner.value = "Enter your LG TV IP address"
            return
        }
        if (settings.value.i2pOnlyMode &&
            !AppSecurityManager.isLoopbackOrLanHost(clean) &&
            !AppSecurityManager.isI2pHost(clean)
        ) {
            _statusBanner.value = "Blocked: Public address disallowed in Private-Only Mode"
            return
        }
        viewModelScope.launch { prefs.setLastHost(clean, LgWebOsProtocol.PORT_SECURE) }
        lgWebOs.connect(clean, clientKey = loadTvToken("webos_$clean"))
    }

    fun disconnectLgWebOs() {
        lgWebOs.disconnect()
    }

    fun connectRfbDesktop(host: String, port: Int, password: String) {
        val clean = host.trim()
        if (clean.isEmpty()) {
            _statusBanner.value = "Enter a desktop address or IP"
            return
        }
        if (settings.value.i2pOnlyMode &&
            !AppSecurityManager.isLoopbackOrLanHost(clean) &&
            !AppSecurityManager.isI2pHost(clean)
        ) {
            _statusBanner.value = "Blocked: Public address disallowed in Private-Only Mode"
            return
        }
        rfb.connect(clean, port.coerceIn(1, 65535), password)
    }

    fun disconnectRfbDesktop() {
        rfb.disconnect()
    }

    fun connectOscEndpoint(host: String, port: Int) {
        val clean = host.trim()
        if (clean.isEmpty()) {
            _statusBanner.value = "Enter a receiver address or IP"
            return
        }
        if (settings.value.i2pOnlyMode &&
            !AppSecurityManager.isLoopbackOrLanHost(clean) &&
            !AppSecurityManager.isI2pHost(clean)
        ) {
            _statusBanner.value = "Blocked: Public address disallowed in Private-Only Mode"
            return
        }
        osc.connect(clean, port.coerceIn(1, 65535))
    }

    fun disconnectOscEndpoint() {
        osc.disconnect()
    }

    fun connectManualHost(ip: String, port: Int, asAtv: Boolean) {
        val clean = ip.trim()
        if (clean.isEmpty()) {
            _statusBanner.value = "Enter a valid IP address (e.g. 192.168.1.42)"
            return
        }
        if (settings.value.i2pOnlyMode &&
            !AppSecurityManager.isLoopbackOrLanHost(clean) &&
            !AppSecurityManager.isI2pHost(clean)
        ) {
            _statusBanner.value = "Blocked: Public clearnet host disallowed in I2P-Only Mode"
            return
        }
        val safePort = port.coerceIn(1, 65535)
        viewModelScope.launch {
            prefs.setLastHost(clean, safePort)
            if (asAtv) {
                atvRemote.startPairing(clean, clean)
            } else {
                lan.connectWebSocketClient(clean, safePort)
                lan.setUdpTarget(clean, RcWireProtocol.UDP_PORT)
                _statusBanner.value = "Connecting to ws://$clean:$safePort & UDP ${RcWireProtocol.UDP_PORT}"
            }
        }
    }

    fun submitAtvPin(pin: String) {
        viewModelScope.launch { atvRemote.submitPairingPin(pin) }
    }

    fun startUsbTetheringServer(usbIp: String) {
        lan.startCompanionServer()
        _statusBanner.value = "USB Tether Server ready: http://$usbIp:${RcWireProtocol.DEFAULT_PORT}"
    }

    // ==================== NFC, IR, DLNA, DIAL & File Manager Helpers ====================

    fun handleNfcPayload(raw: String) {
        val clean = raw.trim()
        when {
            clean.startsWith("fcast://", ignoreCase = true) -> {
                connectFCastFromQr(clean)
                openMediaSection(MediaCenterSection.CAST)
            }
            clean.startsWith("rc://connect", ignoreCase = true) -> {
                val uri = runCatching { Uri.parse(clean) }.getOrNull()
                val host = uri?.getQueryParameter("host").orEmpty()
                val port = uri?.getQueryParameter("port")?.toIntOrNull() ?: RcWireProtocol.DEFAULT_PORT
                if (host.isNotBlank()) {
                    connectManualHost(host, port, asAtv = false)
                    selectTab(RcTab.CONNECT)
                } else {
                    _statusBanner.value = "NFC tag missing host address"
                }
            }
            clean.startsWith("magnet:", ignoreCase = true) -> {
                val isI2p = clean.contains(".i2p", ignoreCase = true)
                addTorrentMagnet(clean, if (isI2p) TorrentNetwork.I2P_ANONYMOUS else TorrentNetwork.BITTORRENT_CLEARNET)
                openMediaSection(if (isI2p) MediaCenterSection.TORRENTS_I2P else MediaCenterSection.TORRENTS_BT)
            }
            clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true) -> {
                castStreamUrl(clean, null)
                openMediaSection(MediaCenterSection.CAST)
            }
            else -> _statusBanner.value = "NFC read: ${clean.take(80)}"
        }
    }

    fun sendIrProntoHex(hex: String) {
        irBlaster.sendProntoHex(hex)
            .onSuccess { _statusBanner.value = it }
            .onFailure { _statusBanner.value = it.message ?: "IR transmit failed" }
    }

    fun castUrlViaDlna(rawUrl: String, title: String = "RC Media") {
        val clean = rawUrl.trim()
        if (!AppSecurityManager.isRemoteUrlAllowed(clean, settings.value.i2pOnlyMode)) {
            _statusBanner.value = "Blocked: Public URL disallowed in Private-Only Mode"
            return
        }
        viewModelScope.launch {
            val mime = if (clean.endsWith(".m3u8", true)) "application/vnd.apple.mpegurl" else "video/mp4"
            dlna.castUrl(clean, title, mime)
                .onSuccess { _statusBanner.value = "Casting via DLNA: $title" }
                .onFailure { _statusBanner.value = it.message ?: "DLNA cast failed" }
        }
    }

    fun mirrorViaDlnaHls() {
        val ip = lan.localIp.value.takeIf { it.isNotBlank() && it != "0.0.0.0" } ?: "127.0.0.1"
        val url = fcastMediaServer.getMirrorHlsUrl(ip)
        castUrlViaDlna(url, "RC Screen Mirror (HLS)")
    }

    fun launchDialApp(appName: String) {
        viewModelScope.launch {
            dial.launchApp(appName)
                .onSuccess { _statusBanner.value = "Launched $appName on TV" }
                .onFailure { _statusBanner.value = it.message ?: "DIAL launch failed" }
        }
    }

    fun stopDialApp(appName: String) {
        viewModelScope.launch {
            dial.stopApp(appName)
                .onSuccess { _statusBanner.value = "Stopped $appName" }
                .onFailure { _statusBanner.value = it.message ?: "Stop failed" }
        }
    }

    fun createMediaEntryForFile(file: java.io.File): MediaItemEntry {
        val uri = Uri.fromFile(file)
        val uriStr = uri.toString()
        mediaLibrary.items.value.firstOrNull { it.uriOrUrl == uriStr }?.let { return it }
        val mime = com.example.data.FileManagerRepository.guessMimeType(file.name)
        val cat = when {
            mime.startsWith("audio/") -> MediaCategory.SONGS
            mime.startsWith("image/") -> MediaCategory.PHOTOS
            else -> MediaCategory.VIDEOS
        }
        return MediaItemEntry(
            id = "file_${file.absolutePath.hashCode()}",
            title = file.nameWithoutExtension.ifBlank { file.name },
            category = cat,
            sourceType = MediaSourceType.LOCAL_URI,
            uriOrUrl = uriStr,
            mimeType = mime,
        )
    }

    fun selectMediaSection(section: MediaCenterSection) {
        _mediaSection.value = section
    }

    fun openMediaSection(section: MediaCenterSection) {
        _mediaSection.value = section
        selectTab(RcTab.MEDIA)
    }

    fun castFile(file: java.io.File) {
        val entry = createMediaEntryForFile(file)
        openMediaSection(MediaCenterSection.CAST)
        castLibraryItem(entry, listOf(entry), startSecOverride = null)
    }

    fun addFileToLibrary(file: java.io.File) {
        viewModelScope.launch {
            runCatching {
                mediaLibrary.addLocalUri(Uri.fromFile(file))
            }.onSuccess { entry ->
                _statusBanner.value = "In Library: ${entry.title}"
            }.onFailure {
                _statusBanner.value = "Could not add to Library: ${it.message}"
            }
        }
    }

    fun createMediaEntryForUri(uri: Uri, displayName: String, mimeType: String): MediaItemEntry {
        val uriStr = uri.toString()
        mediaLibrary.items.value.firstOrNull { it.uriOrUrl == uriStr }?.let { return it }
        val cat = when {
            mimeType.startsWith("audio/") -> MediaCategory.SONGS
            mimeType.startsWith("image/") -> MediaCategory.PHOTOS
            else -> MediaCategory.VIDEOS
        }
        return MediaItemEntry(
            id = "uri_${uriStr.hashCode()}",
            title = displayName.substringBeforeLast('.').ifBlank { displayName },
            category = cat,
            sourceType = MediaSourceType.LOCAL_URI,
            uriOrUrl = uriStr,
            mimeType = mimeType,
        )
    }

    fun disconnectAll() {
        btHid.disconnect()
        atvRemote.disconnect()
        samsungTizen.disconnect()
        lgWebOs.disconnect()
        lan.disconnectClient()
        wifiDirect.disconnect()
        wifiAware.stopSessions()
        usbBridge.disconnect()
        mavlink.disconnect()
        fcast.disconnectSender()
        rfb.disconnect()
        osc.disconnect()
        irBlaster.disconnect()
        dlna.disconnect()
        dial.disconnect()
        _statusBanner.value = "Disconnected all active links"
    }

    fun clearReceivedLogs() {
        _receivedLogs.value = emptyList()
    }

    override fun onCleared() {
        super.onCleared()
        ScreenMirrorService.onH264Config = null
        ScreenMirrorService.onH264AccessUnit = null
        ScreenMirrorService.onStateChanged = null
        fcastMediaServer.onMirrorClientConnected = null
        nfc.onPayloadRead = null
        btHid.release()
        atvRemote.disconnect()
        samsungTizen.release()
        lgWebOs.release()
        lan.release()
        wifiDirect.release()
        wifiAware.release()
        usbBridge.release()
        mavlink.release()
        fcast.release()
        fcastMediaServer.release()
        rfb.release()
        osc.release()
        irBlaster.disconnect()
        dlna.disconnect()
        dial.disconnect()
        reticulum.release()
    }
}
