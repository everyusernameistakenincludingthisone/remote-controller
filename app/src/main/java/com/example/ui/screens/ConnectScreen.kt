package com.example.ui.screens

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.ConnectionState
import com.example.model.DiscoveredDevice
import com.example.model.ReceivedEventLog
import com.example.protocol.OscProtocol
import com.example.protocol.RcWireProtocol
import com.example.protocol.RfbProtocol
import com.example.protocol.SamsungTizenProtocol
import com.example.transport.AtvRemoteTransport
import com.example.transport.BluetoothHidTransport
import com.example.transport.LgWebOsTransport
import com.example.transport.OscClientTransport
import com.example.transport.RfbClientTransport
import com.example.transport.SamsungTizenTransport
import com.example.transport.UsbBridgeTransport
import com.example.transport.UsbWireMode
import com.example.transport.WifiAwareTransport
import com.example.transport.WifiDirectTransport
import com.example.util.QrDisplayDialog

@Composable
fun ConnectScreen(
    connectionState: ConnectionState,
    btStatus: BluetoothHidTransport.HidStatus,
    btBondedDevices: List<DiscoveredDevice>,
    atvStatus: AtvRemoteTransport.AtvStatus,
    localIp: String,
    serverRunning: Boolean,
    webClientsCount: Int,
    mdnsDevices: List<DiscoveredDevice>,
    p2pStatus: WifiDirectTransport.P2pStatus,
    p2pPeers: List<DiscoveredDevice>,
    awareStatus: WifiAwareTransport.AwareStatus,
    awarePeers: List<DiscoveredDevice>,
    awareSupported: Boolean,
    lastHostIp: String,
    lastHostPort: Int,
    receivedLogs: List<ReceivedEventLog>,
    onRegisterBtHid: () -> Unit,
    onRefreshBt: () -> Unit,
    onStartMdnsScan: () -> Unit,
    onToggleCompanionServer: (Boolean) -> Unit,
    onConnectManualHost: (String, Int, Boolean) -> Unit,
    onConnectDevice: (DiscoveredDevice) -> Unit,
    onSubmitAtvPin: (String) -> Unit,
    onStartP2pScan: () -> Unit,
    onAwarePublish: () -> Unit,
    onAwareSubscribe: () -> Unit,
    onAwareStop: () -> Unit,
    onDisconnectAll: () -> Unit,
    onClearLogs: () -> Unit,
    usbStatus: UsbBridgeTransport.UsbStatus = UsbBridgeTransport.UsbStatus.Idle,
    usbWireMode: UsbWireMode = UsbWireMode.AOA_HID,
    usbDevices: List<DiscoveredDevice> = emptyList(),
    usbTetheringIp: String? = null,
    onSelectUsbWireMode: (UsbWireMode) -> Unit = {},
    onRefreshUsb: () -> Unit = {},
    onConnectUsb: (String, Int) -> Unit = { _, _ -> },
    onDisconnectUsb: () -> Unit = {},
    onStartUsbTetherServer: (String) -> Unit = {},
    rfbStatus: RfbClientTransport.RfbStatus = RfbClientTransport.RfbStatus.Idle,
    oscStatus: OscClientTransport.OscStatus = OscClientTransport.OscStatus.Idle,
    tizenStatus: SamsungTizenTransport.TizenStatus = SamsungTizenTransport.TizenStatus.Idle,
    webOsStatus: LgWebOsTransport.WebOsStatus = LgWebOsTransport.WebOsStatus.Idle,
    onConnectRfb: (String, Int, String) -> Unit = { _, _, _ -> },
    onDisconnectRfb: () -> Unit = {},
    onConnectOsc: (String, Int) -> Unit = { _, _ -> },
    onDisconnectOsc: () -> Unit = {},
    onConnectSamsungTizen: (String, Int) -> Unit = { _, _ -> },
    onDisconnectSamsungTizen: () -> Unit = {},
    onConnectLgWebOs: (String) -> Unit = {},
    onDisconnectLgWebOs: () -> Unit = {},
    extraBridgeCards: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val clipboard = remember(context) { context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager }
    var usbBaudRate by remember { mutableIntStateOf(115200) }
    var hostIp by remember(lastHostIp) { mutableStateOf(lastHostIp) }
    var hostPort by remember(lastHostPort) { mutableStateOf(lastHostPort.toString()) }
    var tizenHost by remember(lastHostIp) { mutableStateOf(lastHostIp) }
    var tizenPort by remember { mutableStateOf(SamsungTizenProtocol.PORT_SECURE.toString()) }
    var webOsHost by remember(lastHostIp) { mutableStateOf(lastHostIp) }
    var rfbHost by remember(lastHostIp) { mutableStateOf(lastHostIp) }
    var rfbPort by remember { mutableStateOf(RfbProtocol.DEFAULT_PORT.toString()) }
    var rfbPassword by remember { mutableStateOf("") }
    var oscHost by remember(lastHostIp) { mutableStateOf(lastHostIp) }
    var oscPort by remember { mutableStateOf(OscProtocol.DEFAULT_PORT.toString()) }
    val pairingKey = (atvStatus as? AtvRemoteTransport.AtvStatus.AwaitingPin)?.host
    var pinInput by remember(pairingKey) { mutableStateOf("") }
    var showCompanionQr by remember { mutableStateOf(false) }
    var pendingWifiAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pendingBtAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val btPermissionsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val action = pendingBtAction
        pendingBtAction = null
        if (results.values.any { it }) {
            action?.invoke()
        }
    }

    val wifiPermissionsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val action = pendingWifiAction
        pendingWifiAction = null
        if (results.values.all { it }) {
            action?.invoke()
        }
    }

    fun requestBtAndRun(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val needed = arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_ADVERTISE,
            ).filter {
                ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
            }.toTypedArray()
            if (needed.isEmpty()) {
                action()
            } else {
                pendingBtAction = action
                btPermissionsLauncher.launch(needed)
            }
        } else {
            action()
        }
    }

    fun requestBtAndRegister() = requestBtAndRun {
        onRegisterBtHid()
        onRefreshBt()
    }

    fun requestWifiPermissionsAndRun(action: () -> Unit) {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }.toTypedArray()
        if (missing.isEmpty()) {
            action()
        } else {
            pendingWifiAction = action
            wifiPermissionsLauncher.launch(missing)
        }
    }

    // Android TV Remote Protocol v2 PIN Pairing Dialog
    if (atvStatus is AtvRemoteTransport.AtvStatus.AwaitingPin) {
        AlertDialog(
            onDismissRequest = onDisconnectAll,
            title = { Text("Enter TV Pairing PIN") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Enter the 6-character code displayed on ${atvStatus.deviceName} (${atvStatus.host}).",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { pinInput = it.uppercase().take(6) },
                        label = { Text("6-Char Hex PIN") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("atv_pin_input"),
                    )
                    atvStatus.error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { onSubmitAtvPin(pinInput) },
                    enabled = pinInput.length == 6,
                    modifier = Modifier.testTag("atv_pin_submit"),
                ) {
                    Text("Pair TV")
                }
            },
            dismissButton = {
                TextButton(onClick = onDisconnectAll) { Text("Cancel") }
            },
        )
    }

    if (showCompanionQr) {
        QrDisplayDialog(
            title = "Browser Companion QR",
            subtitle = "Scan with any browser, TV, or Android device on the same Wi-Fi/hotspot.",
            content = "http://$localIp:${RcWireProtocol.DEFAULT_PORT}",
            onDismiss = { showCompanionQr = false },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(
            modifier = Modifier.widthIn(max = 880.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Active Connection Summary Banner
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = if (connectionState is ConnectionState.Connected)
                    MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = when (connectionState) {
                                is ConnectionState.Connected -> "Connected • ${connectionState.transport.displayName}"
                                is ConnectionState.Connecting -> "Connecting to ${connectionState.deviceName}…"
                                is ConnectionState.Scanning -> connectionState.detail
                                is ConnectionState.PairingPinRequired -> "Waiting for 6-char TV PIN…"
                                is ConnectionState.Error -> "${connectionState.transport.badge} Notice"
                                ConnectionState.Disconnected -> "Not connected"
                            },
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = when (connectionState) {
                                is ConnectionState.Connected -> "${connectionState.deviceName} (${connectionState.endpoint})"
                                is ConnectionState.Error -> connectionState.message
                                else -> "Pick a connection method below"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (connectionState is ConnectionState.Connected)
                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (connectionState !is ConnectionState.Disconnected) {
                        IconButton(
                            onClick = onDisconnectAll,
                            modifier = Modifier.testTag("disconnect_all_button"),
                        ) {
                            Icon(Icons.Rounded.LinkOff, stringResource(R.string.cd_disconnect))
                        }
                    }
                }
            }

            // 1. Bluetooth HID Device Card (HIDP 1.1.1)
            TransportCard(
                icon = Icons.Rounded.Bluetooth,
                title = "Bluetooth Controller",
                subtitle = "Keyboard, mouse, remote & gamepad",
                statusText = when (btStatus) {
                    BluetoothHidTransport.HidStatus.Unsupported -> "Requires Android 9+ with Bluetooth"
                    BluetoothHidTransport.HidStatus.Disabled -> "Turn on Bluetooth in system settings"
                    BluetoothHidTransport.HidStatus.Idle -> "Ready to enable wireless controller"
                    BluetoothHidTransport.HidStatus.Registering -> "Starting wireless controller…"
                    is BluetoothHidTransport.HidStatus.Registered ->
                        "Ready • Tap a paired device below (Windows: click Connect on PC if dropped)"
                    is BluetoothHidTransport.HidStatus.Connecting -> "Connecting to ${btStatus.deviceName}…"
                    is BluetoothHidTransport.HidStatus.Connected -> "Connected to ${btStatus.deviceName}"
                    is BluetoothHidTransport.HidStatus.Error -> btStatus.message
                },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { requestBtAndRegister() },
                        modifier = Modifier.weight(1f).testTag("bt_register_button"),
                    ) {
                        Icon(Icons.Rounded.BluetoothSearching, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Enable")
                    }
                    OutlinedButton(
                        onClick = {
                            requestBtAndRun {
                                runCatching {
                                    val intent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                                        .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
                                    context.startActivity(intent)
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Discoverable")
                    }
                }
                if (btBondedDevices.isNotEmpty()) {
                    btBondedDevices.forEach { dev ->
                        DeviceRow(device = dev, onClick = { onConnectDevice(dev) })
                    }
                } else {
                    Text(
                        text = "Pair in Bluetooth settings first, then tap Enable.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 2. Wi-Fi / Hotspot / Embedded Browser Companion & Android TV v2 Card
            TransportCard(
                icon = Icons.Rounded.Wifi,
                title = "Wi-Fi & Hotspot",
                subtitle = "TV control & browser companion",
                statusText = "This device IP: $localIp",
            ) {
                // Embedded Browser Companion & Receiver Server Toggle
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Browser Companion & Receiver Server",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = if (serverRunning)
                                    "Open http://$localIp:${RcWireProtocol.DEFAULT_PORT} ($webClientsCount connected)"
                                else "Share a web remote on your local network",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (serverRunning) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (serverRunning) {
                            IconButton(
                                onClick = { showCompanionQr = true },
                                modifier = Modifier.testTag("companion_qr_button"),
                            ) {
                                Icon(Icons.Rounded.QrCode2, "Show companion QR", Modifier.size(20.dp))
                            }
                            IconButton(
                                onClick = {
                                    clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("RC Web URL", "http://$localIp:${RcWireProtocol.DEFAULT_PORT}"))
                                },
                            ) {
                                Icon(Icons.Rounded.ContentCopy, stringResource(R.string.cd_copy), Modifier.size(18.dp))
                            }
                        }
                        Switch(
                            checked = serverRunning,
                            onCheckedChange = onToggleCompanionServer,
                            modifier = Modifier.testTag("companion_server_switch"),
                        )
                    }
                }

                // Manual Host Connection (TV or Desktop Receiver)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = hostIp,
                        onValueChange = { hostIp = it },
                        label = { Text("Host IP") },
                        placeholder = { Text("192.168.1.42") },
                        singleLine = true,
                        modifier = Modifier.weight(1.6f).testTag("host_ip_input"),
                    )
                    OutlinedTextField(
                        value = hostPort,
                        onValueChange = { hostPort = it.filter(Char::isDigit).take(5) },
                        label = { Text("Port") },
                        singleLine = true,
                        modifier = Modifier.weight(0.8f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onConnectManualHost(hostIp, 6466, true) },
                        modifier = Modifier.weight(1f).testTag("pair_atv_button"),
                    ) {
                        Icon(Icons.Rounded.Tv, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Pair TV")
                    }
                    FilledTonalButton(
                        onClick = { onConnectManualHost(hostIp, hostPort.toIntOrNull() ?: 8765, false) },
                        modifier = Modifier.weight(1f).testTag("connect_ws_button"),
                    ) {
                        Icon(Icons.Rounded.Router, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Connect")
                    }
                }

                OutlinedButton(
                    onClick = onStartMdnsScan,
                    modifier = Modifier.fillMaxWidth().testTag("mdns_scan_button"),
                ) {
                    Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Scan Network")
                }

                mdnsDevices.forEach { dev ->
                    DeviceRow(device = dev, onClick = { onConnectDevice(dev) })
                }
            }

            // 2b. Samsung Tizen Smart TV Card
            TransportCard(
                icon = Icons.Rounded.Tv,
                title = "Samsung Tizen TV",
                subtitle = "Direct Wi-Fi remote control for Samsung Smart TVs",
                statusText = when (tizenStatus) {
                    SamsungTizenTransport.TizenStatus.Idle -> "Ready — enter TV IP and tap Allow on the TV"
                    is SamsungTizenTransport.TizenStatus.Connecting -> "Connecting to ${tizenStatus.host}…"
                    is SamsungTizenTransport.TizenStatus.AwaitingApproval -> "Tap Allow on your Samsung TV (${tizenStatus.host})"
                    is SamsungTizenTransport.TizenStatus.Connected -> "Connected • ${tizenStatus.host}:${tizenStatus.port}"
                    is SamsungTizenTransport.TizenStatus.Error -> tizenStatus.message
                },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = tizenHost,
                        onValueChange = { tizenHost = it },
                        label = { Text("Samsung TV IP") },
                        placeholder = { Text("192.168.1.50") },
                        singleLine = true,
                        modifier = Modifier.weight(1.6f).testTag("tizen_host_input"),
                    )
                    OutlinedTextField(
                        value = tizenPort,
                        onValueChange = { tizenPort = it.filter(Char::isDigit).take(5) },
                        label = { Text("Port") },
                        singleLine = true,
                        modifier = Modifier.weight(0.8f),
                    )
                }
                if (tizenStatus is SamsungTizenTransport.TizenStatus.Connected ||
                    tizenStatus is SamsungTizenTransport.TizenStatus.AwaitingApproval
                ) {
                    OutlinedButton(
                        onClick = onDisconnectSamsungTizen,
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("tizen_disconnect_button"),
                    ) {
                        Icon(Icons.Rounded.LinkOff, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Disconnect Samsung TV")
                    }
                } else {
                    Button(
                        onClick = {
                            onConnectSamsungTizen(
                                tizenHost,
                                tizenPort.toIntOrNull() ?: SamsungTizenProtocol.PORT_SECURE,
                            )
                        },
                        enabled = tizenStatus !is SamsungTizenTransport.TizenStatus.Connecting,
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("tizen_connect_button"),
                    ) {
                        Icon(Icons.Rounded.Tv, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Connect Samsung TV")
                    }
                }
            }

            // 2c. LG webOS Smart TV Card
            TransportCard(
                icon = Icons.Rounded.Tv,
                title = "LG webOS TV",
                subtitle = "Direct Wi-Fi remote, pointer & typing for LG Smart TVs",
                statusText = when (webOsStatus) {
                    LgWebOsTransport.WebOsStatus.Idle -> "Ready — enter TV IP and approve on the TV"
                    is LgWebOsTransport.WebOsStatus.Connecting -> "Connecting to ${webOsStatus.host}…"
                    is LgWebOsTransport.WebOsStatus.AwaitingApproval -> "Accept the pairing prompt on your LG TV (${webOsStatus.host})"
                    is LgWebOsTransport.WebOsStatus.Connected ->
                        "Connected • ${webOsStatus.host}:${webOsStatus.port}" + if (webOsStatus.pointerReady) " • Pointer ready" else ""
                    is LgWebOsTransport.WebOsStatus.Error -> webOsStatus.message
                },
            ) {
                OutlinedTextField(
                    value = webOsHost,
                    onValueChange = { webOsHost = it },
                    label = { Text("LG TV IP") },
                    placeholder = { Text("192.168.1.51") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("webos_host_input"),
                )
                if (webOsStatus is LgWebOsTransport.WebOsStatus.Connected ||
                    webOsStatus is LgWebOsTransport.WebOsStatus.AwaitingApproval
                ) {
                    OutlinedButton(
                        onClick = onDisconnectLgWebOs,
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("webos_disconnect_button"),
                    ) {
                        Icon(Icons.Rounded.LinkOff, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Disconnect LG TV")
                    }
                } else {
                    Button(
                        onClick = { onConnectLgWebOs(webOsHost) },
                        enabled = webOsStatus !is LgWebOsTransport.WebOsStatus.Connecting,
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("webos_connect_button"),
                    ) {
                        Icon(Icons.Rounded.Tv, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Connect LG TV")
                    }
                }
            }

            // 3. Wi-Fi Direct (P2P) Card
            TransportCard(
                icon = Icons.Rounded.WifiTethering,
                title = "Wi-Fi Direct",
                subtitle = "Direct device link, no router",
                statusText = when (p2pStatus) {
                    WifiDirectTransport.P2pStatus.Unsupported -> "Hardware does not expose Wi-Fi Direct"
                    WifiDirectTransport.P2pStatus.Idle -> "Ready to find nearby devices"
                    WifiDirectTransport.P2pStatus.Discovering -> "Scanning nearby Wi-Fi Direct devices…"
                    is WifiDirectTransport.P2pStatus.Connecting -> "Connecting to ${p2pStatus.peerName}…"
                    is WifiDirectTransport.P2pStatus.Connected -> "Group Owner IP: ${p2pStatus.groupOwnerIp}"
                    is WifiDirectTransport.P2pStatus.Error -> p2pStatus.message
                },
            ) {
                FilledTonalButton(
                    onClick = { requestWifiPermissionsAndRun(onStartP2pScan) },
                    modifier = Modifier.fillMaxWidth().testTag("p2p_scan_button"),
                ) {
                    Icon(Icons.Rounded.WifiTethering, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Discover Wi-Fi Direct Peers")
                }
                p2pPeers.forEach { dev ->
                    DeviceRow(device = dev, onClick = { onConnectDevice(dev) })
                }
            }

            // 4. Wi-Fi Aware (NAN) Card
            TransportCard(
                icon = Icons.Rounded.Radar,
                title = "Wi-Fi Aware",
                subtitle = "Low-power nearby link",
                statusText = when {
                    !awareSupported -> "This phone does not support Wi-Fi Aware"
                    awareStatus is WifiAwareTransport.AwareStatus.Unavailable -> "Wi-Fi Aware currently unavailable (turn on Wi-Fi)"
                    awareStatus is WifiAwareTransport.AwareStatus.Attaching -> "Joining nearby group…"
                    awareStatus is WifiAwareTransport.AwareStatus.Publishing -> "Publishing ${awareStatus.serviceName}"
                    awareStatus is WifiAwareTransport.AwareStatus.Subscribing -> "Listening for ${awareStatus.serviceName}"
                    awareStatus is WifiAwareTransport.AwareStatus.PeerReady -> "Ready • ${awareStatus.peerCount} device(s)"
                    awareStatus is WifiAwareTransport.AwareStatus.Error -> awareStatus.message
                    else -> "Ready to publish or listen"
                },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = { requestWifiPermissionsAndRun(onAwarePublish) },
                        enabled = awareSupported,
                        modifier = Modifier.weight(1f).testTag("aware_publish_button"),
                    ) {
                        Text("Publish")
                    }
                    FilledTonalButton(
                        onClick = { requestWifiPermissionsAndRun(onAwareSubscribe) },
                        enabled = awareSupported,
                        modifier = Modifier.weight(1f).testTag("aware_subscribe_button"),
                    ) {
                        Text("Subscribe")
                    }
                    OutlinedButton(
                        onClick = onAwareStop,
                        enabled = awareSupported,
                    ) {
                        Text("Stop")
                    }
                }
                awarePeers.forEach { dev ->
                    DeviceRow(device = dev, onClick = { onConnectDevice(dev) })
                }
            }

            // 5. USB Type-C (AOA 2.0 HID Host, CDC-ACM Serial & USB Tethering) Card
            TransportCard(
                icon = Icons.Rounded.Usb,
                title = "USB Type-C",
                subtitle = "Cable link for phones, TVs, drones & accessories",
                statusText = when (usbStatus) {
                    UsbBridgeTransport.UsbStatus.Unsupported -> "USB Host not supported on this device"
                    is UsbBridgeTransport.UsbStatus.Connecting -> usbStatus.label
                    is UsbBridgeTransport.UsbStatus.Connected -> {
                        if (usbStatus.aoaHidActive) "Connected • ${usbStatus.deviceName} (Wired Accessory)"
                        else "Connected • ${usbStatus.deviceName} (${usbStatus.mode.label} • ${usbStatus.baudRate} baud)"
                    }
                    is UsbBridgeTransport.UsbStatus.Error -> usbStatus.message
                    UsbBridgeTransport.UsbStatus.Idle -> {
                        val tether = usbTetheringIp?.let { " • Tether IP: $it" } ?: ""
                        "${usbDevices.size} USB device(s) attached$tether"
                    }
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    UsbWireMode.entries.forEach { mode ->
                        FilterChip(
                            selected = usbWireMode == mode,
                            onClick = { onSelectUsbWireMode(mode) },
                            label = { Text(mode.label) },
                            modifier = Modifier.testTag("usb_mode_${mode.name.lowercase()}"),
                        )
                    }
                }
                Text(
                    text = usbWireMode.shortHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (usbWireMode != UsbWireMode.AOA_HID) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        listOf(57600, 115200, 921600).forEach { baud ->
                            FilterChip(
                                selected = usbBaudRate == baud,
                                onClick = { usbBaudRate = baud },
                                label = { Text(if (baud == 921600) "921k" else "${baud / 1000}k") },
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = onRefreshUsb,
                        modifier = Modifier.weight(1f).testTag("usb_refresh_button"),
                    ) {
                        Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Refresh USB")
                    }
                    if (usbStatus is UsbBridgeTransport.UsbStatus.Connected) {
                        OutlinedButton(
                            onClick = onDisconnectUsb,
                            modifier = Modifier.weight(1f).testTag("usb_disconnect_button"),
                        ) {
                            Icon(Icons.Rounded.LinkOff, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Detach")
                        }
                    } else {
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent("android.settings.TETHER_SETTINGS"))
                                }.onFailure {
                                    runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS)) }
                                }
                            },
                            modifier = Modifier.weight(1f).testTag("usb_tether_settings_button"),
                        ) {
                            Text("USB Tether")
                        }
                    }
                }
                usbTetheringIp?.let { ip ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "USB Tethering active: $ip",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = "http://$ip:${RcWireProtocol.DEFAULT_PORT}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = {
                                    clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("RC Web URL", "http://$ip:${RcWireProtocol.DEFAULT_PORT}"))
                                },
                            ) {
                                Icon(Icons.Rounded.ContentCopy, stringResource(R.string.cd_copy), Modifier.size(18.dp))
                            }
                            FilledTonalButton(
                                onClick = { onStartUsbTetherServer(ip) },
                                modifier = Modifier.testTag("usb_start_server_button"),
                            ) {
                                Text("Start")
                            }
                        }
                    }
                }
                usbDevices.forEach { dev ->
                    DeviceRow(device = dev, onClick = { onConnectUsb(dev.address, usbBaudRate) })
                }
                Text(
                    text = "Tip: see the Setup Guide for which cable mode matches your device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 6. Remote Desktop Input Card (works over Wi-Fi, VPN, or Internet)
            TransportCard(
                icon = Icons.Rounded.DesktopWindows,
                title = "Remote Desktop",
                subtitle = "Control Windows, Mac, Linux, Android or browser over network or Internet",
                statusText = when (rfbStatus) {
                    RfbClientTransport.RfbStatus.Idle -> "Ready — enter desktop address and optional password"
                    is RfbClientTransport.RfbStatus.Connecting -> "Connecting to ${rfbStatus.host}:${rfbStatus.port}…"
                    is RfbClientTransport.RfbStatus.Connected ->
                        "Connected • ${rfbStatus.desktopName} (${rfbStatus.width}×${rfbStatus.height})"
                    is RfbClientTransport.RfbStatus.Error -> rfbStatus.message
                },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = rfbHost,
                        onValueChange = { rfbHost = it },
                        label = { Text("Desktop Address") },
                        placeholder = { Text("192.168.1.42 or host") },
                        singleLine = true,
                        modifier = Modifier.weight(1.6f).testTag("rfb_host_input"),
                    )
                    OutlinedTextField(
                        value = rfbPort,
                        onValueChange = { rfbPort = it.filter(Char::isDigit).take(5) },
                        label = { Text("Port") },
                        singleLine = true,
                        modifier = Modifier.weight(0.8f).testTag("rfb_port_input"),
                    )
                }
                OutlinedTextField(
                    value = rfbPassword,
                    onValueChange = { rfbPassword = it },
                    label = { Text("Desktop Password (optional)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("rfb_password_input"),
                )
                if (rfbStatus is RfbClientTransport.RfbStatus.Connected) {
                    OutlinedButton(
                        onClick = {
                            rfbPassword = ""
                            onDisconnectRfb()
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("rfb_disconnect_button"),
                    ) {
                        Icon(Icons.Rounded.LinkOff, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Disconnect Desktop")
                    }
                } else {
                    Button(
                        onClick = {
                            val pwd = rfbPassword
                            onConnectRfb(rfbHost, rfbPort.toIntOrNull() ?: RfbProtocol.DEFAULT_PORT, pwd)
                        },
                        enabled = rfbStatus !is RfbClientTransport.RfbStatus.Connecting,
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("rfb_connect_button"),
                    ) {
                        Icon(Icons.Rounded.DesktopWindows, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Connect Desktop")
                    }
                }
                Text(
                    text = "Password is never saved. See the Setup Guide for connecting over the Internet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 7. Internet Controller Card (all inputs over local network, VPN, or Internet)
            TransportCard(
                icon = Icons.Rounded.Public,
                title = "Internet Controller",
                subtitle = "Stream remote, mouse, keyboard, gamepad & drone inputs to any address",
                statusText = when (oscStatus) {
                    OscClientTransport.OscStatus.Idle -> "Ready — enter receiver address and port"
                    is OscClientTransport.OscStatus.Connecting -> "Resolving ${oscStatus.host}…"
                    is OscClientTransport.OscStatus.Active -> "Active • Sending to ${oscStatus.host}:${oscStatus.port}"
                    is OscClientTransport.OscStatus.Error -> oscStatus.message
                },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = oscHost,
                        onValueChange = { oscHost = it },
                        label = { Text("Receiver Address") },
                        placeholder = { Text("IP or domain") },
                        singleLine = true,
                        modifier = Modifier.weight(1.6f).testTag("osc_host_input"),
                    )
                    OutlinedTextField(
                        value = oscPort,
                        onValueChange = { oscPort = it.filter(Char::isDigit).take(5) },
                        label = { Text("Port") },
                        singleLine = true,
                        modifier = Modifier.weight(0.8f).testTag("osc_port_input"),
                    )
                }
                if (oscStatus is OscClientTransport.OscStatus.Active ||
                    oscStatus is OscClientTransport.OscStatus.Connecting
                ) {
                    OutlinedButton(
                        onClick = onDisconnectOsc,
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("osc_disconnect_button"),
                    ) {
                        Icon(Icons.Rounded.LinkOff, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Stop Sending")
                    }
                } else {
                    FilledTonalButton(
                        onClick = { onConnectOsc(oscHost, oscPort.toIntOrNull() ?: OscProtocol.DEFAULT_PORT) },
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("osc_connect_button"),
                    ) {
                        Icon(Icons.Rounded.Public, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Start Sending")
                    }
                }
            }

            extraBridgeCards()

            // 8. Android-to-Android Receiver Event Console
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.PhoneAndroid, null, tint = MaterialTheme.colorScheme.primary)
                            Text("Receiver Console (Android → Android)", style = MaterialTheme.typography.titleSmall)
                        }
                        if (receivedLogs.isNotEmpty()) {
                            IconButton(onClick = onClearLogs) {
                                Icon(Icons.Rounded.DeleteSweep, "Clear logs", Modifier.size(18.dp))
                            }
                        }
                    }
                    if (receivedLogs.isEmpty()) {
                        Text(
                            text = "No packets yet. Enable Companion Server or Aware Publish to inspect.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        receivedLogs.take(8).forEach { log ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                    Text(
                                        text = "${log.timestamp} • ${log.source}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        text = log.summary,
                                        style = MaterialTheme.typography.bodySmall,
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

@Composable
private fun TransportCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    statusText: String,
    content: @Composable () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(9.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            content()
        }
    }
}

@Composable
private fun DeviceRow(device: DiscoveredDevice, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(device.name, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "${device.address} • ${device.subtitle}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = "Connect",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
