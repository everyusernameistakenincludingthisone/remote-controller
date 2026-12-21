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
import com.example.data.RcPreferencesRepository
import com.example.model.ConnectionState
import com.example.model.DiscoveredDevice
import com.example.model.DroneState
import com.example.model.FullscreenInputMode
import com.example.model.GamepadElementId
import com.example.model.GamepadElementPlacement
import com.example.model.GamepadLayoutStyle
import com.example.model.GamepadState
import com.example.model.PanelElementId
import com.example.model.RcSettings
import com.example.model.RcTab
import com.example.model.ReceivedEventLog
import com.example.model.RemoteAction
import com.example.model.RemoteLayoutStyle
import com.example.model.TargetProfile
import com.example.model.TransportType
import com.example.model.defaultPanelPlacements
import com.example.model.defaultPlacementsForStyle
import com.example.protocol.AtvRemoteProtocol
import com.example.protocol.FCastProtocol
import com.example.protocol.FCastV4FlatBuf
import com.example.protocol.HidDescriptors
import com.example.protocol.RcWireProtocol
import com.example.transport.AtvRemoteTransport
import com.example.transport.BluetoothHidTransport
import com.example.transport.FCastMediaServer
import com.example.transport.FCastTransport
import com.example.transport.LanAndWebCompanion
import com.example.transport.MavlinkTransport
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
    val btHid = BluetoothHidTransport(application)
    val atvRemote = AtvRemoteTransport(viewModelScope)
    val lan = LanAndWebCompanion(application, viewModelScope)
    val wifiDirect = WifiDirectTransport(application)
    val wifiAware = WifiAwareTransport(application)
    val fcast = FCastTransport(application, viewModelScope)
    val fcastMediaServer = FCastMediaServer(application, viewModelScope)
    val usbBridge = UsbBridgeTransport(application)
    val mavlink = MavlinkTransport(viewModelScope) { usbBridge.sendMavlinkBytes(it) }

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

    private val _selectedTab = MutableStateFlow(RcTab.REMOTE)
    val selectedTab: StateFlow<RcTab> = _selectedTab.asStateFlow()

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

    private val _fullscreenInputMode = MutableStateFlow(FullscreenInputMode.GAMEPAD)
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

    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val txCounter = AtomicLong(0L)
    private val btTextMutex = Mutex()
    @Volatile
    private var lastTxUiUpdateMs = 0L
    private var logCounter = 0L

    private val primaryLinkState = combine(
        btHid.status,
        atvRemote.status,
        lan.clientConnected,
    ) { bt, atv, wsUp -> Triple(bt, atv, wsUp) }

    private val secondaryLinkState = combine(
        wifiDirect.status,
        wifiAware.status,
        usbBridge.status,
    ) { p2p, nan, usb -> Triple(p2p, nan, usb) }

    val connectionState: StateFlow<ConnectionState> = combine(
        primaryLinkState,
        secondaryLinkState,
    ) { (bt, atv, wsUp), (p2p, nan, usb) ->
        when {
            atv is AtvRemoteTransport.AtvStatus.AwaitingPin ->
                ConnectionState.PairingPinRequired(atv.deviceName, atv.host, atv.error)
            bt is BluetoothHidTransport.HidStatus.Connected ->
                ConnectionState.Connected(TransportType.BLUETOOTH_HID, bt.deviceName, bt.address)
            atv is AtvRemoteTransport.AtvStatus.Connected ->
                ConnectionState.Connected(TransportType.ATV_REMOTE_V2, atv.deviceName, "${atv.host}:6466")
            usb is UsbBridgeTransport.UsbStatus.Connected ->
                ConnectionState.Connected(
                    TransportType.USB_C,
                    usb.deviceName,
                    if (usb.aoaHidActive) "AOA 2.0 HID" else "${usb.mode.label} • ${usb.baudRate} baud",
                )
            wsUp ->
                ConnectionState.Connected(TransportType.WIFI_LAN, "WebSocket Host", lan.activeEndpoint.value)
            p2p is WifiDirectTransport.P2pStatus.Connected ->
                ConnectionState.Connected(
                    TransportType.WIFI_DIRECT,
                    if (p2p.isGroupOwner) "P2P Group Owner" else "Wi-Fi Direct Peer",
                    p2p.groupOwnerIp,
                )
            nan is WifiAwareTransport.AwareStatus.PeerReady ->
                ConnectionState.Connected(
                    TransportType.WIFI_AWARE,
                    "NAN Cluster (${nan.peerCount})",
                    RcWireProtocol.WIFI_AWARE_SERVICE_NAME,
                )
            bt is BluetoothHidTransport.HidStatus.Connecting ->
                ConnectionState.Connecting(TransportType.BLUETOOTH_HID, bt.deviceName)
            atv is AtvRemoteTransport.AtvStatus.Connecting ->
                ConnectionState.Connecting(TransportType.ATV_REMOTE_V2, atv.host)
            usb is UsbBridgeTransport.UsbStatus.Connecting ->
                ConnectionState.Connecting(TransportType.USB_C, usb.label)
            p2p is WifiDirectTransport.P2pStatus.Discovering ->
                ConnectionState.Scanning(TransportType.WIFI_DIRECT, "Scanning nearby Wi-Fi Direct peers…")
            bt is BluetoothHidTransport.HidStatus.Error ->
                ConnectionState.Error(TransportType.BLUETOOTH_HID, bt.message)
            atv is AtvRemoteTransport.AtvStatus.Error ->
                ConnectionState.Error(TransportType.ATV_REMOTE_V2, atv.message)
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
        ScreenMirrorService.onFrameCaptured = { bytes ->
            fcastMediaServer.publishMirrorFrame(bytes)
        }
        ScreenMirrorService.onStateChanged = { active ->
            _mirrorActive.value = active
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
            usbBridge.status.collect { st ->
                val mavlinkViaUsb = st is UsbBridgeTransport.UsbStatus.Connected &&
                    !st.aoaHidActive &&
                    st.mode == UsbWireMode.MAVLINK_V2
                if (mavlinkViaUsb) {
                    mavlink.setUsbConnected(true, (st as UsbBridgeTransport.UsbStatus.Connected).deviceName)
                } else {
                    mavlink.setUsbConnected(false)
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

    fun selectTab(tab: RcTab) {
        _selectedTab.value = tab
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
        _fullscreenInputMode.value = mode
        _gamepadEditMode.value = false
        _gamepadFullscreen.value = true
    }

    fun setFullscreenInputMode(mode: FullscreenInputMode) {
        hapticTick()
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
    ) {
        val all = settings.value.gamepadPlacementsByStyle.toMutableMap()
        val currentStyleMap = (all[style] ?: defaultPlacementsForStyle(style)).toMutableMap()
        currentStyleMap[id] = placement.copy(
            xFraction = placement.xFraction.coerceIn(0.06f, 0.94f),
            yFraction = placement.yFraction.coerceIn(0.08f, 0.92f),
            scale = placement.scale.coerceIn(0.70f, 1.45f),
        )
        all[style] = currentStyleMap
        viewModelScope.launch { prefs.setGamepadPlacementsByStyle(all) }
    }

    fun resetGamepadPlacements(style: GamepadLayoutStyle) {
        hapticTick(strong = true)
        val all = settings.value.gamepadPlacementsByStyle.toMutableMap()
        all[style] = defaultPlacementsForStyle(style)
        viewModelScope.launch { prefs.setGamepadPlacementsByStyle(all) }
        _statusBanner.value = "${style.label} layout reset to default"
    }

    fun updatePanelPlacement(
        mode: FullscreenInputMode,
        id: PanelElementId,
        placement: GamepadElementPlacement,
    ) {
        if (mode == FullscreenInputMode.GAMEPAD) return
        val all = settings.value.panelPlacementsByMode.toMutableMap()
        val currentMap = (all[mode] ?: defaultPanelPlacements(mode)).toMutableMap()
        currentMap[id] = placement.copy(
            xFraction = placement.xFraction.coerceIn(0.06f, 0.94f),
            yFraction = placement.yFraction.coerceIn(0.08f, 0.92f),
            scale = placement.scale.coerceIn(0.70f, 1.45f),
        )
        all[mode] = currentMap
        viewModelScope.launch { prefs.setPanelPlacementsByMode(all) }
    }

    fun resetPanelPlacements(mode: FullscreenInputMode) {
        if (mode == FullscreenInputMode.GAMEPAD) return
        hapticTick(strong = true)
        val all = settings.value.panelPlacementsByMode.toMutableMap()
        all[mode] = defaultPanelPlacements(mode)
        viewModelScope.launch { prefs.setPanelPlacementsByMode(all) }
        _statusBanner.value = "${mode.label} layout reset to default"
    }

    // ==================== Drone (MAVLink v2) ====================

    fun connectDrone(host: String, port: Int) {
        val safePort = port.coerceIn(1, 65535)
        viewModelScope.launch { prefs.setLastDroneEndpoint(host, safePort) }
        mavlink.connectUdp(host, safePort)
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
    }

    fun setDroneArmed(arm: Boolean) {
        hapticTick(strong = true)
        _droneState.value = _droneState.value.copy(armed = arm)
        mavlink.setArmed(arm)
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
        fcast.buildConnectionUrlAsync(ip, FCastProtocol.DEFAULT_PORT)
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
                _statusBanner.value = "Ready at $url — connect an FCast receiver to play"
            }
        }
    }

    fun castStreamUrl(rawUrl: String, title: String? = null) {
        val clean = rawUrl.trim()
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) {
            _statusBanner.value = "Enter a valid http:// or https:// stream URL"
            return
        }
        val mime = FCastProtocol.guessMimeType(clean)
        val label = title?.takeIf { it.isNotBlank() } ?: clean.substringAfterLast('/').ifBlank { "Stream" }
        _lastCastLabel.value = label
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
            _statusBanner.value = "Connect to an FCast receiver first"
        }
    }

    fun startScreenMirrorBroadcast() {
        val ip = lan.localIp.value.takeIf { it.isNotBlank() && it != "0.0.0.0" } ?: "127.0.0.1"
        val mjpgUrl = fcastMediaServer.getMirrorStreamUrl(ip)
        _mirrorActive.value = true
        _lastCastLabel.value = "Screen Mirror (Live)"
        if (fcast.senderStatus.value is FCastTransport.SenderStatus.Connected) {
            fcast.sendPlay(
                FCastProtocol.PlayRequest(
                    container = "image/jpeg",
                    url = mjpgUrl,
                    title = "RC Screen Mirror",
                )
            )
            recordTx("FCast • Screen Mirror")
            _statusBanner.value = "Screen mirroring live to FCast receiver"
        } else {
            _statusBanner.value = "Mirror live at ${fcastMediaServer.getMirrorViewerUrl(ip)}"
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
            _lastCastLabel.value == "Screen Mirror (Live)"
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
        val downJson = RcWireProtocol.encodeKeyEvent(code, key, down = true, modifiers = combinedMods)
        val upJson = RcWireProtocol.encodeKeyEvent(code, key, down = false, modifiers = combinedMods)
        lan.sendJson(downJson)
        lan.sendJson(upJson)
        wifiAware.sendMessage(downJson)
        wifiAware.sendMessage(upJson)
        usbBridge.sendJsonLine(downJson)
        usbBridge.sendJsonLine(upJson)
        recordTx("Key • $code")
    }

    fun sendTextString(text: String) {
        if (text.isEmpty()) return
        hapticTick(strong = true)
        val json = RcWireProtocol.encodeText(text)
        lan.sendJson(json)
        wifiAware.sendMessage(json)
        usbBridge.sendJsonLine(json)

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
        usbBridge.sendHidReport(HidDescriptors.REPORT_ID_MOUSE, HidDescriptors.encodeMouseReport(0, sx, sy, 0))
        val json = RcWireProtocol.encodeMouseMove(sx, sy, 0, 0)
        lan.sendJson(json)
        usbBridge.sendJsonLine(json)
        recordTx("Mouse • dX=$sx dY=$sy")
    }

    fun sendMouseScroll(wheelY: Int, wheelX: Int = 0) {
        if (wheelY == 0 && wheelX == 0) return
        val wy = wheelY.coerceIn(-127, 127)
        if (btHid.isConnected) {
            btHid.sendMouseReport(0, 0, 0, wy)
        }
        usbBridge.sendHidReport(HidDescriptors.REPORT_ID_MOUSE, HidDescriptors.encodeMouseReport(0, 0, 0, wy))
        val json = RcWireProtocol.encodeMouseMove(0, 0, wheelX, wheelY)
        lan.sendJson(json)
        usbBridge.sendJsonLine(json)
        recordTx("Scroll • Y=$wheelY")
    }

    fun sendMouseClick(buttonBit: Int, w3cButton: Int) {
        hapticTick(strong = true)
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
            TransportType.WIFI_LAN -> {
                val port = if (device.port > 0) device.port else RcWireProtocol.DEFAULT_PORT
                lan.connectWebSocketClient(device.address, port)
                viewModelScope.launch { prefs.setLastHost(device.address, port) }
            }
            TransportType.WIFI_DIRECT -> wifiDirect.connectPeer(device.address, device.name)
            TransportType.WIFI_AWARE -> wifiAware.selectPeer(device.id)
            TransportType.USB_C -> usbBridge.connectDevice(device.address)
        }
    }

    fun connectManualHost(ip: String, port: Int, asAtv: Boolean) {
        val clean = ip.trim()
        if (clean.isEmpty()) {
            _statusBanner.value = "Enter a valid IP address (e.g. 192.168.1.42)"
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

    fun disconnectAll() {
        btHid.disconnect()
        atvRemote.disconnect()
        lan.disconnectClient()
        wifiDirect.disconnect()
        wifiAware.stopSessions()
        usbBridge.disconnect()
        mavlink.disconnect()
        fcast.disconnectSender()
        _statusBanner.value = "Disconnected all active links"
    }

    fun clearReceivedLogs() {
        _receivedLogs.value = emptyList()
    }

    override fun onCleared() {
        super.onCleared()
        ScreenMirrorService.onFrameCaptured = null
        ScreenMirrorService.onStateChanged = null
        btHid.release()
        atvRemote.disconnect()
        lan.release()
        wifiDirect.release()
        wifiAware.release()
        usbBridge.release()
        mavlink.release()
        fcast.release()
        fcastMediaServer.release()
    }
}
