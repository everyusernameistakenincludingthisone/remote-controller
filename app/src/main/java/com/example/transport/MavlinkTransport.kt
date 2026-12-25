package com.example.transport

import com.example.protocol.MavlinkV2Protocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger

/**
 * MAVLink v2 UDP (:14550) & optional USB Type-C serial output transport for open-source
 * drone flight controllers (PX4, ArduPilot, SITL).
 */
class MavlinkTransport(
    private val scope: CoroutineScope,
    private val usbBytesSink: (ByteArray) -> Boolean = { false },
) {
    sealed interface Status {
        data object Idle : Status
        data class Active(val host: String, val port: Int, val viaUsb: Boolean = false) : Status
        data class Error(val message: String) : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _armed = MutableStateFlow(false)
    val armed: StateFlow<Boolean> = _armed.asStateFlow()

    private val seq = AtomicInteger(0)
    private val sessionGen = AtomicInteger(0)
    @Volatile
    private var udpSocket: DatagramSocket? = null
    @Volatile
    private var targetAddress: InetAddress? = null
    @Volatile
    private var targetPort: Int = MavlinkV2Protocol.DEFAULT_UDP_PORT
    private var heartbeatJob: Job? = null

    fun connectUdp(host: String, port: Int = MavlinkV2Protocol.DEFAULT_UDP_PORT) {
        val clean = host.trim()
        if (clean.isEmpty()) {
            _status.value = Status.Error("Enter drone / ground-station IP (e.g. 192.168.4.1)")
            return
        }
        val safePort = port.coerceIn(1, 65535)
        disconnect()
        val gen = sessionGen.incrementAndGet()
        scope.launch(Dispatchers.IO) {
            runCatching {
                val addr = InetAddress.getByName(clean)
                if (sessionGen.get() != gen) return@launch
                val sock = DatagramSocket()
                if (sessionGen.get() != gen) {
                    runCatching { sock.close() }
                    return@launch
                }
                udpSocket = sock
                targetAddress = addr
                targetPort = safePort
                _status.value = Status.Active(clean, safePort, viaUsb = false)
                startHeartbeat()
            }.onFailure { err ->
                if (sessionGen.get() == gen) {
                    _status.value = Status.Error("MAVLink UDP error: ${err.message ?: "Invalid host"}")
                }
            }
        }
    }

    @Volatile
    private var usbConnected: Boolean = false

    fun setUsbConnected(connected: Boolean, label: String = "USB-C Serial") {
        usbConnected = connected
        if (connected) {
            if (udpSocket == null) {
                _status.value = Status.Active(label, 0, viaUsb = true)
            }
            if (heartbeatJob?.isActive != true) {
                startHeartbeat()
            }
        } else if (udpSocket == null) {
            heartbeatJob?.cancel()
            heartbeatJob = null
            _status.value = Status.Idle
            _armed.value = false
        }
    }

    fun disconnect() {
        sessionGen.incrementAndGet()
        heartbeatJob?.cancel()
        heartbeatJob = null
        runCatching { udpSocket?.close() }
        udpSocket = null
        targetAddress = null
        if (usbConnected) {
            _status.value = Status.Active("USB-C Serial", 0, viaUsb = true)
            startHeartbeat()
        } else {
            _status.value = Status.Idle
            _armed.value = false
        }
    }

    private fun startHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                dispatchFrame(MavlinkV2Protocol.encodeHeartbeat(seq.getAndIncrement()))
                delay(1_000)
            }
        }
    }

    fun sendManualControl(pitch: Float, roll: Float, throttle: Float, yaw: Float, buttons: Int = 0) {
        val frame = MavlinkV2Protocol.encodeManualControl(
            seq = seq.getAndIncrement(),
            pitch = pitch,
            roll = roll,
            throttle = throttle,
            yaw = yaw,
            buttons = buttons,
        )
        scope.launch(Dispatchers.IO) { dispatchFrame(frame) }
    }

    fun setArmed(arm: Boolean) {
        _armed.value = arm
        val frame = MavlinkV2Protocol.encodeCommandLong(
            seq = seq.getAndIncrement(),
            command = MavlinkV2Protocol.CMD_COMPONENT_ARM_DISARM,
            param1 = if (arm) 1f else 0f,
        )
        scope.launch(Dispatchers.IO) { dispatchFrame(frame) }
    }

    fun sendTakeoff(altitudeMeters: Float = 5f) {
        val frame = MavlinkV2Protocol.encodeCommandLong(
            seq = seq.getAndIncrement(),
            command = MavlinkV2Protocol.CMD_NAV_TAKEOFF,
            param7 = altitudeMeters.coerceIn(1f, 50f),
        )
        scope.launch(Dispatchers.IO) { dispatchFrame(frame) }
    }

    fun sendLand() {
        val frame = MavlinkV2Protocol.encodeCommandLong(
            seq = seq.getAndIncrement(),
            command = MavlinkV2Protocol.CMD_NAV_LAND,
        )
        scope.launch(Dispatchers.IO) { dispatchFrame(frame) }
    }

    fun sendRtl() {
        val frame = MavlinkV2Protocol.encodeCommandLong(
            seq = seq.getAndIncrement(),
            command = MavlinkV2Protocol.CMD_NAV_RETURN_TO_LAUNCH,
        )
        scope.launch(Dispatchers.IO) { dispatchFrame(frame) }
    }

    private fun dispatchFrame(frame: ByteArray) {
        val usbSent = runCatching { usbBytesSink(frame) }.getOrDefault(false)
        val sock = udpSocket
        val addr = targetAddress
        if (sock != null && !sock.isClosed && addr != null) {
            runCatching {
                sock.send(DatagramPacket(frame, frame.size, addr, targetPort))
            }
        } else if (usbSent && _status.value !is Status.Active) {
            _status.value = Status.Active("USB-C Serial", 0, viaUsb = true)
        }
    }

    fun release() {
        disconnect()
    }
}
