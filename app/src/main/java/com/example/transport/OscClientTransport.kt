package com.example.transport

import com.example.model.DroneState
import com.example.model.GamepadState
import com.example.model.RemoteAction
import com.example.protocol.OscProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger

/**
 * Spec-compliant **Open Sound Control (OSC) 1.0** UDP sender.
 *
 * Works over LAN, phone hotspot, VPN/Tailscale/WireGuard, IPv6, or Internet to any OSC 1.0
 * receiver on Windows, Linux, macOS, Android, TouchOSC, Godot, Unity, OBS, Pure Data, etc.
 */
class OscClientTransport(private val scope: CoroutineScope) {

    sealed interface OscStatus {
        data object Idle : OscStatus
        data class Connecting(val host: String, val port: Int) : OscStatus
        data class Active(val host: String, val port: Int) : OscStatus
        data class Error(val message: String) : OscStatus
    }

    private val _status = MutableStateFlow<OscStatus>(OscStatus.Idle)
    val status: StateFlow<OscStatus> = _status.asStateFlow()

    val isConnected: Boolean
        get() = _status.value is OscStatus.Active

    private val sessionGen = AtomicInteger(0)
    @Volatile
    private var socket: DatagramSocket? = null
    private var txChannel: Channel<ByteArray>? = null
    private var workerJob: Job? = null

    fun connect(host: String, port: Int) {
        disconnect()
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) {
            _status.value = OscStatus.Error("Enter a valid host or IP address")
            return
        }
        val safePort = port.coerceIn(1, 65535)
        val gen = sessionGen.incrementAndGet()
        _status.value = OscStatus.Connecting(cleanHost, safePort)
        val channel = Channel<ByteArray>(capacity = 256)
        txChannel = channel

        workerJob = scope.launch(Dispatchers.IO) {
            try {
                val resolved = InetAddress.getByName(cleanHost)
                if (sessionGen.get() != gen) return@launch
                val ds = DatagramSocket()
                if (sessionGen.get() != gen) {
                    runCatching { ds.close() }
                    return@launch
                }
                socket = ds
                _status.value = OscStatus.Active(cleanHost, safePort)

                var consecutiveFailures = 0
                for (payload in channel) {
                    if (sessionGen.get() != gen || ds.isClosed) break
                    val sent = runCatching {
                        ds.send(DatagramPacket(payload, payload.size, resolved, safePort))
                    }
                    if (sent.isFailure) {
                        consecutiveFailures++
                        if (consecutiveFailures >= 5) {
                            throw sent.exceptionOrNull()
                                ?: IllegalStateException("Network unreachable")
                        }
                    } else {
                        consecutiveFailures = 0
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (sessionGen.get() == gen) {
                    _status.value = OscStatus.Error(t.message ?: "Failed to resolve host")
                }
            } finally {
                if (sessionGen.get() == gen) {
                    closeSocketQuietly()
                }
            }
        }
    }

    private fun enqueue(bytes: ByteArray) {
        if (!isConnected) return
        txChannel?.trySend(bytes)
    }

    fun sendRemote(action: RemoteAction, modifiers: Int) {
        enqueue(
            OscProtocol.encodeMessage(
                "/rc/remote",
                OscProtocol.stringArg(action.name.lowercase()),
                OscProtocol.intArg(action.atvKeyCode),
                OscProtocol.intArg(modifiers),
            )
        )
    }

    fun sendKey(code: String, key: String, modifiers: Int) {
        enqueue(
            OscProtocol.encodeMessage(
                "/rc/key",
                OscProtocol.stringArg(code),
                OscProtocol.stringArg(key),
                OscProtocol.intArg(modifiers),
            )
        )
    }

    fun sendText(text: String) {
        enqueue(OscProtocol.encodeMessage("/rc/text", OscProtocol.stringArg(text)))
    }

    fun sendMouseMove(dx: Int, dy: Int) {
        enqueue(
            OscProtocol.encodeMessage(
                "/rc/mouse/move",
                OscProtocol.intArg(dx),
                OscProtocol.intArg(dy),
            )
        )
    }

    fun sendMouseClick(button: Int) {
        enqueue(OscProtocol.encodeMessage("/rc/mouse/click", OscProtocol.intArg(button)))
    }

    fun sendMouseScroll(wheelX: Int, wheelY: Int) {
        enqueue(
            OscProtocol.encodeMessage(
                "/rc/mouse/scroll",
                OscProtocol.intArg(wheelX),
                OscProtocol.intArg(wheelY),
            )
        )
    }

    fun sendGamepad(state: GamepadState) {
        enqueue(
            OscProtocol.encodeMessage(
                "/rc/gamepad",
                OscProtocol.floatArg(state.leftX),
                OscProtocol.floatArg(state.leftY),
                OscProtocol.floatArg(state.rightX),
                OscProtocol.floatArg(state.rightY),
                OscProtocol.floatArg(state.leftTrigger),
                OscProtocol.floatArg(state.rightTrigger),
                OscProtocol.intArg(state.buttons),
                OscProtocol.intArg(state.hat),
            )
        )
    }

    fun sendDrone(state: DroneState) {
        enqueue(
            OscProtocol.encodeMessage(
                "/rc/drone",
                OscProtocol.floatArg(state.throttle),
                OscProtocol.floatArg(state.yaw),
                OscProtocol.floatArg(state.pitch),
                OscProtocol.floatArg(state.roll),
                OscProtocol.boolArg(state.armed),
            )
        )
    }

    private fun closeSocketQuietly() {
        runCatching { socket?.close() }
        socket = null
    }

    fun disconnect() {
        sessionGen.incrementAndGet()
        _status.value = OscStatus.Idle
        txChannel?.close()
        txChannel = null
        workerJob?.cancel()
        workerJob = null
        closeSocketQuietly()
    }

    fun release() {
        disconnect()
    }
}
