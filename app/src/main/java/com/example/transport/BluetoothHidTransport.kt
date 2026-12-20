package com.example.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppQosSettings
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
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

/**
 * Real Bluetooth HID Device Profile (HIDP 1.1.1) implementation via Android BluetoothHidDevice (API 28+).
 * Exposes this phone as a composite Keyboard + Mouse + Consumer Remote + Standard Gamepad peripheral.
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

    private val executor = Executors.newSingleThreadExecutor()
    private val bluetoothManager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    private var hidDevice: BluetoothHidDevice? = null
    private var connectedHost: BluetoothDevice? = null
    private var appRegistered = false

    val isSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && adapter != null

    val isConnected: Boolean
        get() = connectedHost != null && hidDevice != null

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
        if (appRegistered && hidDevice != null) {
            _status.value = if (connectedHost != null) {
                HidStatus.Connected(connectedHost?.name ?: "Host", connectedHost?.address ?: "")
            } else {
                HidStatus.Registered(waitingForHost = true)
            }
            return
        }
        _status.value = HidStatus.Registering
        runCatching {
            btAdapter.getProfileProxy(context, serviceListener, BluetoothProfile.HID_DEVICE)
        }.onFailure {
            _status.value = HidStatus.Error(it.message ?: "Unable to bind Bluetooth HID profile.")
        }
    }

    @SuppressLint("MissingPermission")
    fun connectTo(address: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val btAdapter = adapter ?: return
        val hid = hidDevice ?: run {
            registerHidApp()
            _status.value = HidStatus.Error("Registering HID profile. Tap Connect again once Ready.")
            return
        }
        val device = runCatching { btAdapter.getRemoteDevice(address) }.getOrNull() ?: return
        _status.value = HidStatus.Connecting(device.name ?: address)
        runCatching {
            hid.connect(device)
        }.onFailure {
            _status.value = HidStatus.Error("Connect failed: ${it.message}")
        }
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val host = connectedHost
        val hid = hidDevice
        if (host != null && hid != null) {
            runCatching { hid.disconnect(host) }
        }
        connectedHost = null
        if (appRegistered) {
            _status.value = HidStatus.Registered(waitingForHost = true)
        } else {
            _status.value = HidStatus.Idle
        }
    }

    @SuppressLint("MissingPermission")
    fun release() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val hid = hidDevice
            if (hid != null) {
                runCatching {
                    connectedHost?.let { hid.disconnect(it) }
                    if (appRegistered) hid.unregisterApp()
                    adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid)
                }
            }
        }
        connectedHost = null
        hidDevice = null
        appRegistered = false
        executor.shutdownNow()
    }

    @SuppressLint("MissingPermission")
    fun sendKeyboardReport(modifiers: Int, keyUsages: List<Byte>): Boolean {
        return sendRaw(HidDescriptors.REPORT_ID_KEYBOARD, HidDescriptors.encodeKeyboardReport(modifiers, keyUsages))
    }

    @SuppressLint("MissingPermission")
    fun sendMouseReport(buttons: Int, dx: Int, dy: Int, wheel: Int): Boolean {
        return sendRaw(HidDescriptors.REPORT_ID_MOUSE, HidDescriptors.encodeMouseReport(buttons, dx, dy, wheel))
    }

    @SuppressLint("MissingPermission")
    fun sendConsumerReport(bitMask: Int): Boolean {
        return sendRaw(HidDescriptors.REPORT_ID_CONSUMER, HidDescriptors.encodeConsumerReport(bitMask))
    }

    @SuppressLint("MissingPermission")
    fun sendGamepadReport(state: GamepadState): Boolean {
        return sendRaw(HidDescriptors.REPORT_ID_GAMEPAD, HidDescriptors.encodeGamepadReport(state))
    }

    @SuppressLint("MissingPermission")
    private fun sendRaw(reportId: Int, data: ByteArray): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val hid = hidDevice ?: return false
        val host = connectedHost ?: return false
        return runCatching { hid.sendReport(host, reportId, data) }.getOrDefault(false)
    }

    private val serviceListener = object : BluetoothProfile.ServiceListener {
        @SuppressLint("MissingPermission")
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
            if (profile != BluetoothProfile.HID_DEVICE) return
            val hid = proxy as? BluetoothHidDevice ?: return
            hidDevice = hid
            val sdp = BluetoothHidDeviceAppSdpSettings(
                "RC Universal Controller",
                "Composite Keyboard, Mouse, TV Remote & Gamepad (HIDP 1.1.1)",
                "RC Open Spec",
                BluetoothHidDevice.SUBCLASS1_COMBO,
                HidDescriptors.COMPOSITE_REPORT_MAP,
            )
            val qosOut = BluetoothHidDeviceAppQosSettings(
                BluetoothHidDeviceAppQosSettings.SERVICE_BEST_EFFORT,
                800, 9, 0, 11250, BluetoothHidDeviceAppQosSettings.MAX,
            )
            runCatching {
                hid.registerApp(sdp, null, qosOut, executor, hidCallback)
            }.onFailure {
                _status.value = HidStatus.Error("HID registration failed: ${it.message}")
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                hidDevice = null
                connectedHost = null
                appRegistered = false
                _status.value = HidStatus.Idle
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private val hidCallback = object : BluetoothHidDevice.Callback() {
        @SuppressLint("MissingPermission")
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            appRegistered = registered
            if (registered) {
                refreshBondedDevices()
                if (pluggedDevice != null) {
                    _status.value = HidStatus.Registered(waitingForHost = false)
                } else {
                    _status.value = HidStatus.Registered(waitingForHost = true)
                }
            } else {
                _status.value = HidStatus.Idle
            }
        }

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    connectedHost = device
                    _status.value = HidStatus.Connected(
                        deviceName = device?.name ?: "HID Host",
                        address = device?.address ?: "",
                    )
                }
                BluetoothProfile.STATE_CONNECTING -> {
                    _status.value = HidStatus.Connecting(device?.name ?: "HID Host")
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
