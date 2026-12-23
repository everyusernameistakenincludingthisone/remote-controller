package com.example.transport

import com.example.protocol.RfbProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger

/**
 * Spec-compliant **RFC 6143 (RFB 3.8 / VNC)** remote desktop input client.
 *
 * Works over LAN, phone hotspot, VPN/Tailscale/WireGuard, SSH tunnel, or Internet to:
 * - Windows (TightVNC, TigerVNC, RealVNC)
 * - Linux (TigerVNC, x11vnc, wayvnc)
 * - macOS (built-in Screen Sharing)
 * - Android (droidVNC-NG)
 * - Browser (noVNC / websockify)
 *
 * Security notes:
 * - Passwords are held only in memory for the single DES handshake and never logged or persisted.
 * - Uses strict connection/read timeouts and bounded packet queue to prevent DoS / memory spikes.
 */
class RfbClientTransport(private val scope: CoroutineScope) {

    sealed interface RfbStatus {
        data object Idle : RfbStatus
        data class Connecting(val host: String, val port: Int) : RfbStatus
        data class Connected(
            val host: String,
            val port: Int,
            val desktopName: String,
            val width: Int,
            val height: Int,
        ) : RfbStatus
        data class Error(val message: String) : RfbStatus
    }

    private val _status = MutableStateFlow<RfbStatus>(RfbStatus.Idle)
    val status: StateFlow<RfbStatus> = _status.asStateFlow()

    val isConnected: Boolean
        get() = _status.value is RfbStatus.Connected

    @Volatile
    private var socket: Socket? = null
    @Volatile
    private var output: OutputStream? = null
    @Volatile
    private var desktopWidth: Int = 1920
    @Volatile
    private var desktopHeight: Int = 1080
    private val cursorX = AtomicInteger(960)
    private val cursorY = AtomicInteger(540)
    private var buttonMask: Int = 0

    private val sessionGen = AtomicInteger(0)
    private var txChannel: Channel<ByteArray>? = null
    private var workerJob: Job? = null

    fun connect(host: String, port: Int, password: String = "") {
        disconnect()
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) {
            _status.value = RfbStatus.Error("Enter a valid desktop address")
            return
        }
        val safePort = port.coerceIn(1, 65535)
        _status.value = RfbStatus.Connecting(cleanHost, safePort)

        val gen = sessionGen.incrementAndGet()
        val channel = Channel<ByteArray>(capacity = 256)
        txChannel = channel

        workerJob = scope.launch(Dispatchers.IO) {
            try {
                val sock = Socket()
                sock.connect(InetSocketAddress(cleanHost, safePort), 6000)
                if (sessionGen.get() != gen) {
                    runCatching { sock.close() }
                    return@launch
                }
                sock.soTimeout = 6000
                sock.tcpNoDelay = true
                socket = sock

                val input = DataInputStream(sock.getInputStream())
                val out = sock.getOutputStream()
                output = out

                // 1. ProtocolVersion handshake (RFC 6143 §7.1.1)
                val serverVerBytes = ByteArray(12)
                input.readFully(serverVerBytes)
                val serverVer = RfbProtocol.parseServerVersion(serverVerBytes)
                    ?: throw IllegalStateException("Host did not respond with a valid desktop handshake")
                out.write(serverVer.negotiatedHandshake())
                out.flush()

                // 2. Security handshake (RFC 6143 §7.1.2)
                val chosenSec: Int
                if (serverVer.minor >= 7 || serverVer.major > 3) {
                    val count = input.readUnsignedByte()
                    if (count == 0) {
                        val reasonLen = input.readInt().coerceIn(0, 512)
                        val reason = ByteArray(reasonLen).also { input.readFully(it) }
                        throw IllegalStateException(String(reason, Charsets.UTF_8).ifBlank { "Connection rejected by desktop" })
                    }
                    val offered = ByteArray(count).also { input.readFully(it) }
                    chosenSec = when {
                        offered.any { (it.toInt() and 0xFF) == RfbProtocol.SECURITY_NONE } && password.isEmpty() ->
                            RfbProtocol.SECURITY_NONE
                        offered.any { (it.toInt() and 0xFF) == RfbProtocol.SECURITY_VNC_AUTH } ->
                            RfbProtocol.SECURITY_VNC_AUTH
                        offered.any { (it.toInt() and 0xFF) == RfbProtocol.SECURITY_NONE } ->
                            RfbProtocol.SECURITY_NONE
                        else -> throw IllegalStateException("Desktop requires an unsupported sign-in method")
                    }
                    out.write(chosenSec)
                    out.flush()
                } else {
                    chosenSec = input.readInt()
                    if (chosenSec == RfbProtocol.SECURITY_INVALID) {
                        val reasonLen = input.readInt().coerceIn(0, 512)
                        val reason = ByteArray(reasonLen).also { input.readFully(it) }
                        throw IllegalStateException(String(reason, Charsets.UTF_8).ifBlank { "Connection rejected" })
                    }
                }

                // 3. Challenge-response if password auth selected
                if (chosenSec == RfbProtocol.SECURITY_VNC_AUTH) {
                    if (password.isEmpty()) {
                        throw IllegalStateException("This desktop requires a password")
                    }
                    val challenge = ByteArray(16).also { input.readFully(it) }
                    val response = RfbProtocol.encryptVncChallenge(password, challenge)
                    out.write(response)
                    out.flush()
                }

                // 4. SecurityResult (for 3.8 always, for 3.3/3.7 when auth was performed)
                if (serverVer.supports38() || chosenSec != RfbProtocol.SECURITY_NONE) {
                    val result = input.readInt()
                    if (result != 0) {
                        val msg = if (serverVer.supports38()) {
                            runCatching {
                                val len = input.readInt().coerceIn(0, 512)
                                String(ByteArray(len).also { input.readFully(it) }, Charsets.UTF_8)
                            }.getOrNull()
                        } else null
                        throw IllegalStateException(msg?.ifBlank { null } ?: "Authentication failed — check password")
                    }
                }

                // 5. ClientInit + ServerInit (RFC 6143 §7.3)
                out.write(RfbProtocol.encodeClientInit(shared = true))
                out.flush()

                val width = input.readUnsignedShort().coerceAtLeast(1)
                val height = input.readUnsignedShort().coerceAtLeast(1)
                val pixelFormat = ByteArray(16)
                input.readFully(pixelFormat)
                val nameLen = input.readInt().coerceIn(0, 256)
                val nameBytes = ByteArray(nameLen).also { input.readFully(it) }
                val desktopName = String(nameBytes, Charsets.UTF_8).ifBlank { cleanHost }

                desktopWidth = width
                desktopHeight = height
                cursorX.set(width / 2)
                cursorY.set(height / 2)
                buttonMask = 0

                // Clear read timeout for idle connected session
                sock.soTimeout = 0

                if (sessionGen.get() != gen) return@launch
                _status.value = RfbStatus.Connected(cleanHost, safePort, desktopName, width, height)

                // Writer loop sending queued input events
                for (frame in channel) {
                    if (sessionGen.get() != gen || sock.isClosed) break
                    out.write(frame)
                    out.flush()
                }
            } catch (t: Throwable) {
                if (sessionGen.get() == gen) {
                    _status.value = RfbStatus.Error(t.message ?: "Could not connect to desktop")
                }
            } finally {
                if (sessionGen.get() == gen) {
                    closeSocketQuietly()
                }
            }
        }
    }

    private fun enqueue(frame: ByteArray) {
        if (!isConnected) return
        txChannel?.trySend(frame)
    }

    fun sendPointerDelta(dx: Int, dy: Int) {
        if (!isConnected) return
        val nx = cursorX.updateAndGet { (it + dx).coerceIn(0, (desktopWidth - 1).coerceAtLeast(0)) }
        val ny = cursorY.updateAndGet { (it + dy).coerceIn(0, (desktopHeight - 1).coerceAtLeast(0)) }
        enqueue(RfbProtocol.encodePointerEvent(buttonMask, nx, ny))
    }

    fun sendPointerClick(w3cButton: Int) {
        if (!isConnected) return
        val gen = sessionGen.get()
        val bit = RfbProtocol.w3cButtonToRfbMask(w3cButton)
        val x = cursorX.get()
        val y = cursorY.get()
        enqueue(RfbProtocol.encodePointerEvent(buttonMask or bit, x, y))
        scope.launch {
            delay(28)
            if (sessionGen.get() == gen && isConnected) {
                enqueue(RfbProtocol.encodePointerEvent(buttonMask and bit.inv(), x, y))
            }
        }
    }

    fun sendScroll(wheelY: Int, wheelX: Int = 0) {
        if (!isConnected) return
        val x = cursorX.get()
        val y = cursorY.get()
        if (wheelY != 0) {
            val bit = if (wheelY > 0) RfbProtocol.BTN_WHEEL_UP else RfbProtocol.BTN_WHEEL_DOWN
            val steps = kotlin.math.abs(wheelY).coerceIn(1, 5)
            repeat(steps) {
                enqueue(RfbProtocol.encodePointerEvent(buttonMask or bit, x, y))
                enqueue(RfbProtocol.encodePointerEvent(buttonMask, x, y))
            }
        }
        if (wheelX != 0) {
            val bit = if (wheelX > 0) RfbProtocol.BTN_WHEEL_RIGHT else RfbProtocol.BTN_WHEEL_LEFT
            enqueue(RfbProtocol.encodePointerEvent(buttonMask or bit, x, y))
            enqueue(RfbProtocol.encodePointerEvent(buttonMask, x, y))
        }
    }

    fun sendKeysymTap(keysym: Int, modifierMask: Int = 0) {
        if (!isConnected || keysym == 0) return
        val mods = RfbProtocol.modifierKeysyms(modifierMask)
        mods.forEach { enqueue(RfbProtocol.encodeKeyEvent(it, down = true)) }
        enqueue(RfbProtocol.encodeKeyEvent(keysym, down = true))
        enqueue(RfbProtocol.encodeKeyEvent(keysym, down = false))
        mods.asReversed().forEach { enqueue(RfbProtocol.encodeKeyEvent(it, down = false)) }
    }

    fun sendKeyCombo(code: String, key: String, modifierMask: Int = 0) {
        val keysym = RfbProtocol.w3cToKeysym(code, key)
        if (keysym != 0) sendKeysymTap(keysym, modifierMask)
    }

    fun sendText(text: String) {
        if (!isConnected || text.isEmpty()) return
        // Type printable characters directly as RFC 6143 KeyEvents without overwriting clipboard
        for (ch in text) {
            val ks = RfbProtocol.charToKeysym(ch)
            enqueue(RfbProtocol.encodeKeyEvent(ks, down = true))
            enqueue(RfbProtocol.encodeKeyEvent(ks, down = false))
        }
    }

    private fun closeSocketQuietly() {
        runCatching { output?.close() }
        runCatching { socket?.close() }
        output = null
        socket = null
    }

    fun disconnect() {
        sessionGen.incrementAndGet()
        _status.value = RfbStatus.Idle
        txChannel?.close()
        txChannel = null
        workerJob?.cancel()
        workerJob = null
        val sockToClose = socket
        val outToClose = output
        socket = null
        output = null
        scope.launch(Dispatchers.IO) {
            withContext(Dispatchers.IO) {
                runCatching { outToClose?.close() }
                runCatching { sockToClose?.close() }
            }
        }
    }

    fun release() {
        disconnect()
    }
}
