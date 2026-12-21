package com.example.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppQosSettings
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.annotation.RequiresApi
import com.example.model.DiscoveredDevice
import com.example.model.GamepadState
import com.example.model.TransportType
import com.example.protocol.HidDescriptors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Real Bluetooth HID Device Profile (HIDP 1.1.1) implementation via Android BluetoothHidDevice (API 28+).
 * Exposes this phone as a composite Keyboard + Mouse + Consumer Remote + Standard Gamepad peripheral.
 *
 * Windows 10/11 stability hardening:
 * - Zeroed best-effort QoS (`outQos` with all 0s and `MAX` latency, `inQos = null`) avoids strict host disconnects.
 * - All Binder IPC calls (`connect`, `disconnect`, `sendReport`) run on a dedicated single-thread executor
 *   so the UI thread never freezes.
 * - Guards proxy binding against duplicate concurrent binds and tracks `pendingConnectAddress` so tapping
 *   a host during registration auto-connects once `onAppStatusChanged(registered = true)` arrives.
 * - Observes `ACTION_STATE_CHANGED` and `ACTION_ACL_DISCONNECTED` for accurate live status.
 */
class BluetoothHidTransport(private val context: Context) {

    sealed interface HidStatus {
        data object Unsupported : HidStatus
        data object Disabled : HidStatus
        data object Idle : HidStatus
        data object Registering : HidStatus
        data class Registered(val waitingForHost: Boolean) : HidStatus
        data class Connecting(val deviceName: String) : HidStatus
        data class Connected(val deviceName: String, val address: String) : HidStatus
        data class Error(val message: String) : HidStatus
    }

    private val _status = MutableStateFlow<HidStatus>(HidStatus.Idle)
    val status: StateFlow<HidStatus> = _status.asStateFlow()

    private val _bondedDevices = MutableStateFlow<List<DiscoveredDevice>>(emptyList())
    val bondedDevices: StateFlow<List<DiscoveredDevice>> = _bondedDevices.asStateFlow()

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "rc-bt-hid").apply { isDaemon = true }
    }
    private val released = AtomicBoolean(false)
    private val proxyBindingInFlight = AtomicBoolean(false)
    private val receiverRegistered = AtomicBoolean(false)

    private val bluetoothManager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    @Volatile
    private var hidDevice: BluetoothHidDevice? = null
    @Volatile
    private var connectedHost: BluetoothDevice? = null
    @Volatile
    private var appRegistered = false
    @Volatile
    private var pendingConnectAddress: String? = null
    @Volatile
    private var lastConnectAttemptMs = 0L

    val isSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && adapter != null

    val isConnected: Boolean
        get() = connectedHost != null && hidDevice != null

    private val btStateReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (released.get() || intent == null) return
            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    when (state) {
                        BluetoothAdapter.STATE_OFF, BluetoothAdapter.STATE_TURNING_OFF -> {
                            connectedHost = null
                            appRegistered = false
                            pendingConnectAddress = null
                            _bondedDevices.value = emptyList()
                            _status.value = HidStatus.Disabled
                        }
                        BluetoothAdapter.STATE_ON -> {
                            refreshBondedDevices()
                            if (_status.value is HidStatus.Disabled) {
                                _status.value = HidStatus.Idle
                            }
                        }
                    }
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    val dev = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    if (dev != null && connectedHost?.address == dev.address) {
                        connectedHost = null
                        _status.value = if (appRegistered) {
                            HidStatus.Registered(waitingForHost = true)
                        } else {
                            HidStatus.Idle
                        }
                    }
                }
            }
        }
    }

    init {
        registerReceiversIfNeeded()
    }

    private fun registerReceiversIfNeeded() {
        if (!receiverRegistered.compareAndSet(false, true)) return
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(btStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(btStateReceiver, filter)
            }
        }.onFailure {
            receiverRegistered.set(false)
        }
    }

    private fun dispatch(block: () -> Unit) {
        if (released.get() || executor.isShutdown) return
        runCatching { executor.execute(block) }
    }

    @SuppressLint("MissingPermission")
    fun refreshBondedDevices() {
        val btAdapter = adapter
        if (btAdapter == null) {
            _status.value = HidStatus.Unsupported
            _bondedDevices.value = emptyList()
            return
        }
        if (!btAdapter.isEnabled) {
            _status.value = HidStatus.Disabled
            _bondedDevices.value = emptyList()
            return
        }
        dispatch {
            runCatching {
                _bondedDevices.value = btAdapter.bondedDevices.orEmpty().map { dev ->
                    DiscoveredDevice(
                        id = "bt_${dev.address}",
                        name = dev.name ?: "Bluetooth Device",
                        address = dev.address,
                        transport = TransportType.BLUETOOTH_HID,
                        subtitle = "Paired • HID Host candidate",
                        isBonded = true,
                    )
                }.sortedBy { it.name.lowercase() }
            }.onFailure {
                _status.value = HidStatus.Error("Grant Bluetooth permission to list paired hosts.")
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun registerHidApp() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            _status.value = HidStatus.Unsupported
            return
        }
        val btAdapter = adapter
        if (btAdapter == null) {
            _status.value = HidStatus.Unsupported
            return
        }
        if (!btAdapter.isEnabled) {
            _status.value = HidStatus.Disabled
            return
        }
        registerReceiversIfNeeded()

        val existingHid = hidDevice
        if (appRegistered && existingHid != null) {
            val host = connectedHost
            _status.value = if (host != null) {
                HidStatus.Connected(safeDeviceName(host, "Host"), host.address)
            } else {
                HidStatus.Registered(waitingForHost = true)
            }
            refreshBondedDevices()
            return
        }

        if (existingHid != null && !appRegistered) {
            _status.value = HidStatus.Registering
            registerSdpApp(existingHid)
            return
        }

        if (!proxyBindingInFlight.compareAndSet(false, true)) {
            _status.value = HidStatus.Registering
            return
        }

        _status.value = HidStatus.Registering
        runCatching {
            val ok = btAdapter.getProfileProxy(context, serviceListener, BluetoothProfile.HID_DEVICE)
            if (!ok) {
                proxyBindingInFlight.set(false)
                _status.value = HidStatus.Error("Bluetooth HID profile unavailable on this device.")
            }
        }.onFailure {
            proxyBindingInFlight.set(false)
            _status.value = HidStatus.Error(it.message ?: "Unable to bind Bluetooth HID profile.")
        }
    }

    @SuppressLint("MissingPermission")
    fun connectTo(address: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            _status.value = HidStatus.Unsupported
            return
        }
        val btAdapter = adapter ?: run {
            _status.value = HidStatus.Unsupported
            return
        }
        if (!btAdapter.isEnabled) {
            _status.value = HidStatus.Disabled
            return
        }
        val cleanAddr = address.trim()
        if (cleanAddr.isEmpty()) return

        val hid = hidDevice
        if (hid == null || !appRegistered) {
            pendingConnectAddress = cleanAddr
            registerHidApp()
            return
        }

        // Prevent rapid double-tap connect/disconnect storms that trigger Windows drops
        val now = System.currentTimeMillis()
        if (now - lastConnectAttemptMs < 1200L) return
        lastConnectAttemptMs = now

        dispatch {
            val device = runCatching { btAdapter.getRemoteDevice(cleanAddr) }.getOrNull() ?: return@dispatch
            val label = safeDeviceName(device, cleanAddr)
            val currentState = runCatching { hid.getConnectionState(device) }.getOrDefault(BluetoothProfile.STATE_DISCONNECTED)
            if (currentState == BluetoothProfile.STATE_CONNECTED) {
                connectedHost = device
                _status.value = HidStatus.Connected(label, device.address)
                return@dispatch
            }
            if (currentState == BluetoothProfile.STATE_CONNECTING) {
                _status.value = HidStatus.Connecting(label)
                return@dispatch
            }

            _status.value = HidStatus.Connecting(label)
            runCatching {
                val issued = hid.connect(device)
                if (!issued) {
                    _status.value = HidStatus.Error(
                        "Host rejected phone-initiated connect. On Windows, open Bluetooth & devices and click Connect on this phone."
                    )
                }
            }.onFailure {
                _status.value = HidStatus.Error("Connect failed: ${it.message ?: "Try connecting from host Bluetooth settings."}")
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        pendingConnectAddress = null
        val host = connectedHost
        val hid = hidDevice
        connectedHost = null
        _status.value = if (appRegistered) {
            HidStatus.Registered(waitingForHost = true)
        } else {
            HidStatus.Idle
        }
        if (host != null && hid != null) {
            dispatch {
                runCatching { hid.disconnect(host) }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun release() {
        if (!released.compareAndSet(false, true)) return
        pendingConnectAddress = null
        if (receiverRegistered.compareAndSet(true, false)) {
            runCatching { context.unregisterReceiver(btStateReceiver) }
        }
        val host = connectedHost
        val hid = hidDevice
        val wasRegistered = appRegistered
        connectedHost = null
        hidDevice = null
        appRegistered = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && hid != null) {
            runCatching {
                host?.let { hid.disconnect(it) }
                if (wasRegistered) hid.unregisterApp()
                adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid)
            }
        }
        executor.shutdownNow()
    }

    fun sendKeyboardReport(modifiers: Int, keyUsages: List<Byte>): Boolean {
        return sendRawAsync(HidDescriptors.REPORT_ID_KEYBOARD, HidDescriptors.encodeKeyboardReport(modifiers, keyUsages))
    }

    fun sendMouseReport(buttons: Int, dx: Int, dy: Int, wheel: Int): Boolean {
        return sendRawAsync(HidDescriptors.REPORT_ID_MOUSE, HidDescriptors.encodeMouseReport(buttons, dx, dy, wheel))
    }

    fun sendConsumerReport(bitMask: Int): Boolean {
        return sendRawAsync(HidDescriptors.REPORT_ID_CONSUMER, HidDescriptors.encodeConsumerReport(bitMask))
    }

    fun sendGamepadReport(state: GamepadState): Boolean {
        return sendRawAsync(HidDescriptors.REPORT_ID_GAMEPAD, HidDescriptors.encodeGamepadReport(state))
    }

    @SuppressLint("MissingPermission")
    private fun sendRawAsync(reportId: Int, data: ByteArray): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || released.get()) return false
        val hid = hidDevice ?: return false
        val host = connectedHost ?: return false
        dispatch {
            runCatching { hid.sendReport(host, reportId, data) }
        }
        return true
    }

    @RequiresApi(Build.VERSION_CODES.P)
    @SuppressLint("MissingPermission")
    private fun registerSdpApp(hid: BluetoothHidDevice) {
        val sdp = BluetoothHidDeviceAppSdpSettings(
            "RC Universal Controller",
            "Composite Keyboard, Mouse, TV Remote & Gamepad (HIDP 1.1.1)",
            "RC Open Spec",
            BluetoothHidDevice.SUBCLASS1_COMBO,
            HidDescriptors.COMPOSITE_REPORT_MAP,
        )
        // Explicit zeroed best-effort QoS prevents Windows 10/11 connect/disconnect loops.
        val qosOut = BluetoothHidDeviceAppQosSettings(
            BluetoothHidDeviceAppQosSettings.SERVICE_BEST_EFFORT,
            0, 0, 0, 0, BluetoothHidDeviceAppQosSettings.MAX,
        )
        dispatch {
            runCatching {
                val ok = hid.registerApp(sdp, null, qosOut, executor, hidCallback)
                if (!ok) {
                    _status.value = HidStatus.Error(
                        "HID registration was rejected. Close other remote apps or toggle Bluetooth OFF/ON."
                    )
                }
            }.onFailure {
                _status.value = HidStatus.Error("HID registration failed: ${it.message}")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceName(device: BluetoothDevice?, fallback: String): String {
        if (device == null) return fallback
        return runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: fallback
    }

    private val serviceListener = object : BluetoothProfile.ServiceListener {
        @SuppressLint("MissingPermission")
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
            proxyBindingInFlight.set(false)
            if (released.get() || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
            if (profile != BluetoothProfile.HID_DEVICE) return
            val hid = proxy as? BluetoothHidDevice ?: return
            hidDevice = hid
            registerSdpApp(hid)
        }

        override fun onServiceDisconnected(profile: Int) {
            proxyBindingInFlight.set(false)
            if (profile == BluetoothProfile.HID_DEVICE) {
                hidDevice = null
                connectedHost = null
                appRegistered = false
                if (!released.get()) {
                    _status.value = HidStatus.Idle
                }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private val hidCallback = object : BluetoothHidDevice.Callback() {
        @SuppressLint("MissingPermission")
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            if (released.get()) return
            appRegistered = registered
            if (registered) {
                refreshBondedDevices()
                val hid = hidDevice
                if (pluggedDevice != null && hid != null) {
                    val state = runCatching { hid.getConnectionState(pluggedDevice) }
                        .getOrDefault(BluetoothProfile.STATE_DISCONNECTED)
                    if (state == BluetoothProfile.STATE_CONNECTED) {
                        connectedHost = pluggedDevice
                        _status.value = HidStatus.Connected(
                            deviceName = safeDeviceName(pluggedDevice, "HID Host"),
                            address = pluggedDevice.address,
                        )
                        pendingConnectAddress = null
                        return
                    }
                }
                _status.value = HidStatus.Registered(waitingForHost = pluggedDevice == null)
                val pending = pendingConnectAddress
                pendingConnectAddress = null
                if (!pending.isNullOrBlank()) {
                    connectTo(pending)
                }
            } else {
                connectedHost = null
                _status.value = HidStatus.Idle
            }
        }

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
            if (released.get()) return
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    connectedHost = device
                    pendingConnectAddress = null
                    _status.value = HidStatus.Connected(
                        deviceName = safeDeviceName(device, "HID Host"),
                        address = device?.address ?: "",
                    )
                }
                BluetoothProfile.STATE_CONNECTING -> {
                    _status.value = HidStatus.Connecting(safeDeviceName(device, "HID Host"))
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (connectedHost?.address == device?.address) {
                        connectedHost = null
                    }
                    _status.value = if (appRegistered) {
                        HidStatus.Registered(waitingForHost = true)
                    } else {
                        HidStatus.Idle
                    }
                }
            }
        }
    }
}
