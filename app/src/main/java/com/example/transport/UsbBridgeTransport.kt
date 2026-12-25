package com.example.transport

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import com.example.model.DiscoveredDevice
import com.example.model.TransportType
import com.example.protocol.HidDescriptors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * USB Type-C wire mode selector so different protocols never collide on the same cable.
 */
enum class UsbWireMode(val label: String, val shortHint: String) {
    AOA_HID("Wired Phone / TV", "Direct cable control for Android phones, tablets, and TVs"),
    HID_BINARY("Adapter Dongle", "Wired input adapter (ESP32, Pico, Arduino)"),
    RC_V1_JSON("Computer Serial", "Text commands for a computer or Raspberry Pi serial listener"),
    MAVLINK_V2("Drone Radio", "Flight link for drone telemetry radios and controllers"),
}

/**
 * USB Type-C Host, AOA 2.0 HID, CDC-ACM Serial & Tethering Bridge (`android.hardware.usb.UsbManager`).
 *
 * NOTE (Android OS Security Spec): Unrooted Android apps cannot expose the phone itself as a native
 * USB HID peripheral/gamepad to a PC/console (ConfigFS `/dev/hidg*` requires root/system privilege).
 * This bridge implements EVERY unrooted standard USB-C path:
 * 1. **AOA 2.0 HID Host (requests 51–57)**: Android Host → Android phone/tablet/TV composite HID.
 * 2. **USB CDC-ACM Serial**: streams framed HID binary, `rc.v1` JSON lines, or MAVLink v2 frames.
 * 3. **USB Tethering IPv4 (`usb0`/`rndis0`/`ncm0`)**: zero-Wi-Fi IP link to Windows/Linux/macOS/TV.
 */
class UsbBridgeTransport(private val context: Context) {
    private val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "rc-usb-io").apply { isDaemon = true }
    }
    private val released = AtomicBoolean(false)

    companion object {
        private const val ACTION_USB_PERMISSION = "com.aistudio.rc.unirem.USB_PERMISSION"

        // Google Android Open Accessory (AOA 2.0) USB IDs & control requests (EP0)
        const val GOOGLE_VID = 0x18D1
        val AOA_PIDS = setOf(0x2D00, 0x2D01, 0x2D02, 0x2D03, 0x2D04, 0x2D05)
        const val AOA_GET_PROTOCOL = 51
        const val AOA_SEND_STRING = 52
        const val AOA_START = 53
        const val AOA_REGISTER_HID = 54
        const val AOA_UNREGISTER_HID = 55
        const val AOA_SET_HID_REPORT_DESC = 56
        const val AOA_SEND_HID_EVENT = 57
        private const val AOA_HID_ID = 1

        // Compact framed HID serial header: [0xAA, 0x55, reportId, len, payload..., xor]
        const val HID_FRAME_SYNC_0: Byte = 0xAA.toByte()
        const val HID_FRAME_SYNC_1: Byte = 0x55.toByte()

        internal fun isAoaAccessory(vendorId: Int, productId: Int): Boolean {
            return vendorId == GOOGLE_VID && productId in AOA_PIDS
        }

        internal fun encodeHidSerialFrame(reportId: Int, payload: ByteArray): ByteArray {
            val len = payload.size.coerceAtMost(255)
            val frame = ByteArray(4 + len + 1)
            frame[0] = HID_FRAME_SYNC_0
            frame[1] = HID_FRAME_SYNC_1
            frame[2] = (reportId and 0xFF).toByte()
            frame[3] = (len and 0xFF).toByte()
            System.arraycopy(payload, 0, frame, 4, len)
            var xor = (reportId and 0xFF) xor (len and 0xFF)
            for (i in 0 until len) {
                xor = xor xor (payload[i].toInt() and 0xFF)
            }
            frame[4 + len] = (xor and 0xFF).toByte()
            return frame
        }
    }

    sealed interface UsbStatus {
        data object Unsupported : UsbStatus
        data object Idle : UsbStatus
        data class Connecting(val label: String) : UsbStatus
        data class Connected(
            val deviceName: String,
            val baudRate: Int,
            val mode: UsbWireMode = UsbWireMode.HID_BINARY,
            val aoaHidActive: Boolean = false,
        ) : UsbStatus
        data class Error(val message: String) : UsbStatus
    }

    private val _status = MutableStateFlow<UsbStatus>(
        if (usbManager == null) UsbStatus.Unsupported else UsbStatus.Idle
    )
    val status: StateFlow<UsbStatus> = _status.asStateFlow()

    private val _wireMode = MutableStateFlow(UsbWireMode.AOA_HID)
    val wireMode: StateFlow<UsbWireMode> = _wireMode.asStateFlow()

    private val _attachedDevices = MutableStateFlow<List<DiscoveredDevice>>(emptyList())
    val attachedDevices: StateFlow<List<DiscoveredDevice>> = _attachedDevices.asStateFlow()

    private val _tetheringIp = MutableStateFlow<String?>(null)
    val tetheringIp: StateFlow<String?> = _tetheringIp.asStateFlow()

    @Volatile
    private var connection: UsbDeviceConnection? = null
    @Volatile
    private var activeInterface: UsbInterface? = null
    @Volatile
    private var outEndpoint: UsbEndpoint? = null
    @Volatile
    private var activeBaudRate: Int = 115200
    @Volatile
    private var aoaHidRegistered: Boolean = false
    @Volatile
    private var awaitingAoaReenum: Boolean = false

    private var receiverRegistered = false
    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (released.get()) return
            when (intent?.action) {
                ACTION_USB_PERMISSION -> {
                    val device = getUsbDeviceExtra(intent) ?: return
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (granted) {
                        openDeviceAsync(device, activeBaudRate)
                    } else {
                        awaitingAoaReenum = false
                        _status.value = UsbStatus.Error("USB permission denied for ${device.deviceName}")
                    }
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    if (!awaitingAoaReenum) {
                        disconnect()
                    }
                    refreshDevices()
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    refreshDevices()
                    val device = getUsbDeviceExtra(intent)
                    if (awaitingAoaReenum && device != null && isAoaAccessory(device.vendorId, device.productId)) {
                        awaitingAoaReenum = false
                        connectDevice(device.deviceName, activeBaudRate)
                    }
                }
            }
        }
    }

    init {
        registerReceiverSafe()
        refreshDevices()
    }

    fun setWireMode(mode: UsbWireMode) {
        _wireMode.value = mode
        val current = _status.value
        if (current is UsbStatus.Connected && !current.aoaHidActive) {
            _status.value = current.copy(mode = mode)
        }
    }

    private fun registerReceiverSafe() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(usbReceiver, filter)
            }
            receiverRegistered = true
        }
    }

    @Suppress("DEPRECATION")
    private fun getUsbDeviceExtra(intent: Intent): UsbDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }
    }

    fun refreshDevices() {
        _tetheringIp.value = detectUsbTetheringIpv4()
        val mgr = usbManager ?: run {
            _status.value = UsbStatus.Unsupported
            _attachedDevices.value = emptyList()
            return
        }
        val list = runCatching { mgr.deviceList.values.toList() }.getOrDefault(emptyList())
        _attachedDevices.value = list.map { dev ->
            val label = dev.productName?.takeIf { it.isNotBlank() } ?: dev.deviceName
            val vid = dev.vendorId.toString(16).uppercase().padStart(4, '0')
            val pid = dev.productId.toString(16).uppercase().padStart(4, '0')
            val tag = if (isAoaAccessory(dev.vendorId, dev.productId)) " • AOA 2.0" else ""
            DiscoveredDevice(
                id = "usb_${dev.deviceId}",
                name = label,
                address = dev.deviceName,
                transport = TransportType.USB_C,
                subtitle = "VID:$vid PID:$pid • ${dev.interfaceCount} iface$tag",
            )
        }
    }

    fun connectDevice(deviceAddress: String, baudRate: Int = 115200) {
        val mgr = usbManager ?: run {
            _status.value = UsbStatus.Unsupported
            return
        }
        activeBaudRate = baudRate
        val dev = mgr.deviceList.values.firstOrNull { it.deviceName == deviceAddress } ?: run {
            _status.value = UsbStatus.Error("USB device no longer attached")
            refreshDevices()
            return
        }
        if (mgr.hasPermission(dev)) {
            openDeviceAsync(dev, baudRate)
        } else {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE
            } else {
                0
            }
            val pi = PendingIntent.getBroadcast(
                context,
                0,
                Intent(ACTION_USB_PERMISSION).setPackage(context.packageName),
                flags,
            )
            runCatching { mgr.requestPermission(dev, pi) }
                .onFailure { _status.value = UsbStatus.Error("Failed to request USB permission: ${it.message}") }
        }
    }

    private fun openDeviceAsync(dev: UsbDevice, baudRate: Int) {
        if (released.get()) return
        val label = dev.productName?.takeIf { it.isNotBlank() } ?: dev.deviceName
        _status.value = UsbStatus.Connecting(label)
        runCatching {
            ioExecutor.execute {
                runCatching { openDeviceInternal(dev, label, baudRate) }
                    .onFailure { err ->
                        _status.value = UsbStatus.Error("USB open error: ${err.message ?: "Unknown"}")
                    }
            }
        }
    }

    private fun openDeviceInternal(dev: UsbDevice, label: String, baudRate: Int) {
        val mgr = usbManager ?: return
        closeConnectionOnly()

        val conn = mgr.openDevice(dev) ?: run {
            _status.value = UsbStatus.Error("Could not open USB device")
            return
        }

        // Path 1: Already in Google AOA 2.0 mode -> register composite HID descriptor (requests 54 & 56)
        if (isAoaAccessory(dev.vendorId, dev.productId)) {
            if (registerAoaHidDescriptor(conn)) {
                connection = conn
                aoaHidRegistered = true
                _wireMode.value = UsbWireMode.AOA_HID
                _status.value = UsbStatus.Connected(label, 0, UsbWireMode.AOA_HID, aoaHidActive = true)
                return
            } else {
                conn.close()
                _status.value = UsbStatus.Error("Target rejected AOA 2.0 HID descriptor registration.")
                return
            }
        }

        // Path 2: User chose AOA 2.0 HID -> probe peer for AOA 2.0 support & switch mode
        if (_wireMode.value == UsbWireMode.AOA_HID && trySwitchPeerToAoa2(conn)) {
            awaitingAoaReenum = true
            conn.close()
            _status.value = UsbStatus.Connecting("Switching $label to AOA 2.0 HID…")
            return
        }

        // Path 3: Standard USB CDC-ACM / Vendor bulk-OUT serial endpoint
        val (iface, bulkOut) = findBulkOutEndpoint(dev) ?: run {
            conn.close()
            _status.value = UsbStatus.Error(
                if (_wireMode.value == UsbWireMode.AOA_HID)
                    "$label does not support AOA 2.0 HID or CDC-ACM serial. For PC/console use Bluetooth HID or USB Tethering."
                else
                    "No USB CDC/bulk-OUT endpoint found on $label"
            )
            return
        }
        if (!conn.claimInterface(iface, true)) {
            conn.close()
            _status.value = UsbStatus.Error("Could not claim USB interface")
            return
        }
        // Standard USB CDC-ACM SET_LINE_CODING (0x20) 8N1 + SET_CONTROL_LINE_STATE (0x22) DTR=1, RTS=1
        val lineCoding = byteArrayOf(
            (baudRate and 0xFF).toByte(),
            ((baudRate ushr 8) and 0xFF).toByte(),
            ((baudRate ushr 16) and 0xFF).toByte(),
            ((baudRate ushr 24) and 0xFF).toByte(),
            0x00,
            0x00,
            0x08,
        )
        runCatching {
            conn.controlTransfer(0x21, 0x20, 0, iface.id, lineCoding, lineCoding.size, 250)
            conn.controlTransfer(0x21, 0x22, 0x03, iface.id, null, 0, 250)
        }
        connection = conn
        activeInterface = iface
        outEndpoint = bulkOut
        aoaHidRegistered = false
        val effectiveMode = if (_wireMode.value == UsbWireMode.AOA_HID) UsbWireMode.HID_BINARY else _wireMode.value
        _status.value = UsbStatus.Connected(label, baudRate, effectiveMode, aoaHidActive = false)
    }

    /** Probes peer with AOA_GET_PROTOCOL (51); if >= 2 sends strings (52) & AOA_START (53). */
    private fun trySwitchPeerToAoa2(conn: UsbDeviceConnection): Boolean {
        val verBuf = ByteArray(2)
        val got = conn.controlTransfer(0xC0, AOA_GET_PROTOCOL, 0, 0, verBuf, 2, 300)
        if (got < 2) return false
        val protocolVersion = (verBuf[0].toInt() and 0xFF) or ((verBuf[1].toInt() and 0xFF) shl 8)
        if (protocolVersion < 2) return false

        val strings = listOf(
            "RC Open Spec",
            "RC Universal Controller",
            "Wired USB-C HID Gamepad, Remote, Mouse & Keyboard",
            "1.0",
            "https://usb.org/hid",
            "RC-AOA-0001",
        )
        strings.forEachIndexed { idx, value ->
            val bytes = value.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
            val sent = conn.controlTransfer(0x40, AOA_SEND_STRING, 0, idx, bytes, bytes.size, 300)
            if (sent < 0) return false
        }
        return conn.controlTransfer(0x40, AOA_START, 0, 0, null, 0, 300) >= 0
    }

    /** Registers composite Keyboard/Mouse/Consumer/Gamepad HID descriptor via AOA 2.0 (54 & 56). */
    private fun registerAoaHidDescriptor(conn: UsbDeviceConnection): Boolean {
        val desc = HidDescriptors.COMPOSITE_REPORT_MAP
        val reg = conn.controlTransfer(0x40, AOA_REGISTER_HID, AOA_HID_ID, desc.size, null, 0, 400)
        if (reg < 0) return false
        var offset = 0
        val chunkSize = 64
        while (offset < desc.size) {
            val end = minOf(offset + chunkSize, desc.size)
            val chunk = desc.copyOfRange(offset, end)
            val ok = conn.controlTransfer(0x40, AOA_SET_HID_REPORT_DESC, AOA_HID_ID, offset, chunk, chunk.size, 400)
            if (ok < 0) {
                runCatching { conn.controlTransfer(0x40, AOA_UNREGISTER_HID, AOA_HID_ID, 0, null, 0, 200) }
                return false
            }
            offset = end
        }
        return true
    }

    private fun findBulkOutEndpoint(dev: UsbDevice): Pair<UsbInterface, UsbEndpoint>? {
        for (i in 0 until dev.interfaceCount) {
            val iface = dev.getInterface(i)
            for (j in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(j)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK && ep.direction == UsbConstants.USB_DIR_OUT) {
                    return iface to ep
                }
            }
        }
        return null
    }

    val isConnected: Boolean
        get() = connection != null && (aoaHidRegistered || outEndpoint != null)

    val isAoaHidConnected: Boolean
        get() = connection != null && aoaHidRegistered

    /**
     * Sends a USB HID input report (Keyboard=1, Mouse=2, Consumer=3, Gamepad=4):
     * - Over **AOA 2.0 HID** (`ACCESSORY_SEND_HID_EVENT`, req 57) when attached to an Android/TV accessory.
     * - Over **CDC-ACM serial** as a framed `[0xAA, 0x55, reportId, len, payload..., xor]` packet when in `HID_BINARY`.
     */
    fun sendHidReport(reportId: Int, data: ByteArray): Boolean {
        val conn = connection ?: return false
        if (released.get()) return false
        if (aoaHidRegistered) {
            val packet = ByteArray(1 + data.size)
            packet[0] = (reportId and 0xFF).toByte()
            System.arraycopy(data, 0, packet, 1, data.size)
            return runCatching {
                ioExecutor.execute {
                    if (!released.get() && aoaHidRegistered) {
                        runCatching {
                            conn.controlTransfer(0x40, AOA_SEND_HID_EVENT, AOA_HID_ID, 0, packet, packet.size, 80)
                        }
                    }
                }
                true
            }.getOrDefault(false)
        }
        val active = _status.value as? UsbStatus.Connected ?: return false
        if (active.mode != UsbWireMode.HID_BINARY) return false
        return sendBytesAsync(encodeHidSerialFrame(reportId, data))
    }

    /** Sends a newline-delimited `rc.v1` JSON message over CDC-ACM serial when in `RC_V1_JSON` mode. */
    fun sendJsonLine(json: String): Boolean {
        val active = _status.value as? UsbStatus.Connected ?: return false
        if (active.aoaHidActive || active.mode != UsbWireMode.RC_V1_JSON) return false
        return sendBytesAsync((json + "\n").toByteArray(Charsets.UTF_8))
    }

    /** Sends raw MAVLink v2 bytes over CDC-ACM serial when in `MAVLINK_V2` mode. */
    fun sendMavlinkBytes(bytes: ByteArray): Boolean {
        val active = _status.value as? UsbStatus.Connected ?: return false
        if (active.aoaHidActive || active.mode != UsbWireMode.MAVLINK_V2) return false
        return sendBytesAsync(bytes)
    }

    fun sendBytes(bytes: ByteArray): Boolean = sendBytesAsync(bytes)

    private fun sendBytesAsync(bytes: ByteArray): Boolean {
        val conn = connection ?: return false
        val ep = outEndpoint ?: return false
        if (bytes.isEmpty() || released.get()) return false
        return runCatching {
            ioExecutor.execute {
                if (!released.get()) {
                    runCatching { conn.bulkTransfer(ep, bytes, bytes.size, 150) }
                }
            }
            true
        }.getOrDefault(false)
    }

    private fun closeConnectionOnly() {
        val conn = connection
        val iface = activeInterface
        val hadAoa = aoaHidRegistered
        connection = null
        activeInterface = null
        outEndpoint = null
        aoaHidRegistered = false
        if (conn != null) {
            runCatching {
                if (hadAoa) {
                    conn.controlTransfer(0x40, AOA_UNREGISTER_HID, AOA_HID_ID, 0, null, 0, 200)
                }
                if (iface != null) conn.releaseInterface(iface)
                conn.close()
            }
        }
    }

    fun disconnect() {
        awaitingAoaReenum = false
        closeConnectionOnly()
        if (_status.value !is UsbStatus.Unsupported) {
            _status.value = UsbStatus.Idle
        }
    }

    fun detectUsbTetheringIpv4(): String? {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            while (interfaces.hasMoreElements()) {
                val ni = interfaces.nextElement()
                val name = ni.name.lowercase()
                if (!ni.isUp || ni.isLoopback) continue
                if (name.startsWith("usb") || name.startsWith("rndis") || name.startsWith("ncm")) {
                    val addrs = ni.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            return addr.hostAddress
                        }
                    }
                }
            }
            null
        }.getOrNull()
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        disconnect()
        if (receiverRegistered) {
            runCatching { context.unregisterReceiver(usbReceiver) }
            receiverRegistered = false
        }
        ioExecutor.shutdownNow()
    }
}
