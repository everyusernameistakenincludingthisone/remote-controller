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
import com.example.model.GamepadElementId
import com.example.model.GamepadElementPlacement
import com.example.model.GamepadLayoutStyle
import com.example.model.GamepadState
import com.example.model.RcSettings
import com.example.model.RcTab
import com.example.model.ReceivedEventLog
import com.example.model.RemoteAction
import com.example.model.RemoteLayoutStyle
import com.example.model.TargetProfile
import com.example.model.TransportType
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
import com.example.transport.ScreenMirrorService
import com.example.transport.WifiAwareTransport
import com.example.transport.WifiDirectTransport
import com.example.ui.theme.AccentPalette
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RcViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = RcPreferencesRepository(application)
    val btHid = BluetoothHidTransport(application)
    val atvRemote = AtvRemoteTransport(viewModelScope)
    val lan = LanAndWebCompanion(application, viewModelScope)
    val wifiDirect = WifiDirectTransport(application)
    val wifiAware = WifiAwareTransport(application)
    val fcast = FCastTransport(application, viewModelScope)
    val fcastMediaServer = FCastMediaServer(application, viewModelScope)

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (application.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        application.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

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

    private val _gamepadEditMode = MutableStateFlow(false)
    val gamepadEditMode: StateFlow<Boolean> = _gamepadEditMode.asStateFlow()

    private val _gamepadState = MutableStateFlow(GamepadState())
    val gamepadState: StateFlow<GamepadState> = _gamepadState.asStateFlow()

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
    private var logCounter = 0L

    val connectionState: StateFlow<ConnectionState> = combine(
        btHid.status,
        atvRemote.status,
        lan.clientConnected,
        wifiDirect.status,
        wifiAware.status,
    ) { bt, atv, wsUp, p2p, nan ->
        when {
            atv is AtvRemoteTransport.AtvStatus.AwaitingPin ->
                ConnectionState.PairingPinRequired(atv.deviceName, atv.host, atv.error)
            bt is BluetoothHidTransport.HidStatus.Connected ->
                ConnectionState.Connected(TransportType.BLUETOOTH_HID, bt.deviceName, bt.address)
            atv is AtvRemoteTransport.AtvStatus.Connected ->
                ConnectionState.Connected(TransportType.ATV_REMOTE_V2, atv.deviceName, "${atv.host}:6466")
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
            p2p is WifiDirectTransport.P2pStatus.Discovering ->
                ConnectionState.Scanning(TransportType.WIFI_DIRECT, "Scanning nearby Wi-Fi Direct peers…")
            bt is BluetoothHidTransport.HidStatus.Error ->
                ConnectionState.Error(TransportType.BLUETOOTH_HID, bt.message)
            atv is AtvRemoteTransport.AtvStatus.Error ->
                ConnectionState.Error(TransportType.ATV_REMOTE_V2, atv.message)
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
    }

    private fun appendLog(source: String, raw: String) {
        val entry = ReceivedEventLog(
            id = ++logCounter,
            timestamp = timeFmt.format(Date()),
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

    private fun recordTx(label: String) {
        _txCount.value += 1
        _lastTxLabel.value = label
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

    fun buildFCastReceiverUrl(): String {
        val ip = lan.localIp.value.takeIf { it.isNotBlank() && it != "0.0.0.0" } ?: "127.0.0.1"
        return fcast.buildConnectionUrl(ip, FCastProtocol.DEFAULT_PORT)
    }

    fun disconnectFCast() {
        fcast.disconnectSender()
    }

    fun castLocalMediaUri(uri: Uri, fallbackMime: String, titleOverride: String? = null) {
        val ip = lan.localIp.value.takeIf { it.isNotBlank() && it != "0.0.0.0" } ?: "127.0.0.1"
        val (url, media) = fcastMediaServer.registerContentUri(uri, ip, fallbackMime)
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
            recordTx("FCast • $displayTitle")
            _statusBanner.value = "Casting $displayTitle"
        } else {
            _statusBanner.value = "Ready at $url — connect an FCast receiver to play"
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

        if (btHid.isConnected) {
            if (action.consumerBit >= 0 && mods == 0) {
                val mask = 1 shl action.consumerBit
                btHid.sendConsumerReport(mask)
                viewModelScope.launch {
                    delay(28)
                    btHid.sendConsumerReport(0)
                }
            } else if (action.keyboardHidUsage != 0.toByte()) {
                btHid.sendKeyboardReport(mods, listOf(action.keyboardHidUsage))
                viewModelScope.launch {
                    delay(28)
                    btHid.sendKeyboardReport(0, emptyList())
                }
            }
        }

        val json = RcWireProtocol.encodeRemoteAction(action, "tap", mods)
        lan.sendJson(json)
        wifiAware.sendMessage(json)

        recordTx("Remote • ${action.label}")
    }

    fun sendKeyCombo(code: String, key: String, extraModifiers: Int = 0) {
        hapticTick()
        val combinedMods = _stickyModifiers.value or extraModifiers
        val hidUsage = HidDescriptors.w3cCodeToHidUsage(code)
        if (btHid.isConnected && hidUsage != 0.toByte()) {
            btHid.sendKeyboardReport(combinedMods, listOf(hidUsage))
            viewModelScope.launch {
                delay(24)
                btHid.sendKeyboardReport(0, emptyList())
            }
        }
        val downJson = RcWireProtocol.encodeKeyEvent(code, key, down = true, modifiers = combinedMods)
        val upJson = RcWireProtocol.encodeKeyEvent(code, key, down = false, modifiers = combinedMods)
        lan.sendJson(downJson)
        lan.sendJson(upJson)
        wifiAware.sendMessage(downJson)
        recordTx("Key • $code")
    }

    fun sendTextString(text: String) {
        if (text.isEmpty()) return
        hapticTick(strong = true)
        val json = RcWireProtocol.encodeText(text)
        lan.sendJson(json)
        wifiAware.sendMessage(json)

        if (btHid.isConnected) {
            viewModelScope.launch {
                for (ch in text) {
                    val mapped = HidDescriptors.charToHidUsage(ch) ?: continue
                    btHid.sendKeyboardReport(mapped.first, listOf(mapped.second))
                    delay(14)
                    btHid.sendKeyboardReport(0, emptyList())
                    delay(12)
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
        val json = RcWireProtocol.encodeMouseMove(sx, sy, 0, 0)
        lan.sendJson(json)
        recordTx("Mouse • dX=$sx dY=$sy")
    }

    fun sendMouseScroll(wheelY: Int, wheelX: Int = 0) {
        if (wheelY == 0 && wheelX == 0) return
        if (btHid.isConnected) {
            btHid.sendMouseReport(0, 0, 0, wheelY.coerceIn(-127, 127))
        }
        val json = RcWireProtocol.encodeMouseMove(0, 0, wheelX, wheelY)
        lan.sendJson(json)
        recordTx("Scroll • Y=$wheelY")
    }

    fun sendMouseClick(buttonBit: Int, w3cButton: Int) {
        hapticTick(strong = true)
        if (btHid.isConnected) {
            btHid.sendMouseReport(buttonBit, 0, 0, 0)
            viewModelScope.launch {
                delay(32)
                btHid.sendMouseReport(0, 0, 0, 0)
            }
        }
        val down = RcWireProtocol.encodeMouseButton(w3cButton, down = true)
        val up = RcWireProtocol.encodeMouseButton(w3cButton, down = false)
        lan.sendJson(down)
        lan.sendJson(up)
        wifiAware.sendMessage(down)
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
        val json = RcWireProtocol.encodeGamepad(next)
        lan.sendJson(json)
        recordTx("Gamepad • hat=${next.hat} btn=0x${next.buttons.toString(16)}")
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
        }
    }

    fun connectManualHost(ip: String, port: Int, asAtv: Boolean) {
        val clean = ip.trim()
        if (clean.isEmpty()) {
            _statusBanner.value = "Enter a valid IP address (e.g. 192.168.1.42)"
            return
        }
        viewModelScope.launch {
            prefs.setLastHost(clean, port)
            if (asAtv) {
                atvRemote.startPairing(clean, clean)
            } else {
                lan.connectWebSocketClient(clean, port)
                lan.setUdpTarget(clean, RcWireProtocol.UDP_PORT)
                _statusBanner.value = "Connecting to ws://$clean:$port & UDP ${RcWireProtocol.UDP_PORT}"
            }
        }
    }

    fun submitAtvPin(pin: String) {
        viewModelScope.launch { atvRemote.submitPairingPin(pin) }
    }

    fun disconnectAll() {
        btHid.disconnect()
        atvRemote.disconnect()
        lan.disconnectClient()
        wifiDirect.disconnect()
        wifiAware.stopSessions()
        fcast.disconnectSender()
        _statusBanner.value = "Disconnected all active links"
    }

    fun clearReceivedLogs() {
        _receivedLogs.value = emptyList()
    }

    override fun onCleared() {
        super.onCleared()
        ScreenMirrorService.onFrameCaptured = null
        btHid.release()
        atvRemote.disconnect()
        lan.release()
        wifiDirect.release()
        wifiAware.release()
        fcast.release()
        fcastMediaServer.release()
    }
}
