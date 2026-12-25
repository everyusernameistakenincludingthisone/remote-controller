package com.example.transport

import android.graphics.Bitmap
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
import java.io.EOFException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Spec-compliant **RFC 6143 (RFB 3.8 / VNC)** remote desktop viewer & input client.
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
 * - Strictly bounds server `FramebufferUpdate` rectangle counts, dimensions, and byte payloads
 *   to prevent memory exhaustion from malformed packets.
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

    data class RfbFrame(
        val bitmap: Bitmap,
        val width: Int,
        val height: Int,
        val version: Long,
    )

    private val _status = MutableStateFlow<RfbStatus>(RfbStatus.Idle)
    val status: StateFlow<RfbStatus> = _status.asStateFlow()

    private val _frame = MutableStateFlow<RfbFrame?>(null)
    val frame: StateFlow<RfbFrame?> = _frame.asStateFlow()

    private val _viewerActive = MutableStateFlow(false)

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
    @Volatile
    private var buttonMask: Int = 0

    private val sessionGen = AtomicInteger(0)
    private val frameVersion = AtomicLong(0L)
    private var txChannel: Channel<ByteArray>? = null
    private var writerJob: Job? = null
    private var readerJob: Job? = null

    private val bitmapLock = Any()
    private var backingBitmap: Bitmap? = null

    fun setViewerActive(active: Boolean) {
        _viewerActive.value = active
        if (active && isConnected) {
            requestFullRefresh()
        }
    }

    fun requestFullRefresh() {
        if (!isConnected) return
        val w = desktopWidth.coerceIn(1, RfbProtocol.MAX_FRAMEBUFFER_DIM)
        val h = desktopHeight.coerceIn(1, RfbProtocol.MAX_FRAMEBUFFER_DIM)
        enqueue(RfbProtocol.encodeFramebufferUpdateRequest(incremental = false, 0, 0, w, h))
    }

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

        writerJob = scope.launch(Dispatchers.IO) {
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

                val width = input.readUnsignedShort().coerceIn(1, RfbProtocol.MAX_FRAMEBUFFER_DIM)
                val height = input.readUnsignedShort().coerceIn(1, RfbProtocol.MAX_FRAMEBUFFER_DIM)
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

                // Negotiate 32-bit little-endian BGRX pixel format + Raw encoding for live viewer
                out.write(RfbProtocol.encodeSetPixelFormat32Bit())
                out.write(RfbProtocol.encodeSetEncodings(intArrayOf(RfbProtocol.ENCODING_RAW)))
                if (_viewerActive.value) {
                    out.write(RfbProtocol.encodeFramebufferUpdateRequest(incremental = false, 0, 0, width, height))
                }
                out.flush()

                // Clear read timeout for idle connected session
                sock.soTimeout = 0

                if (sessionGen.get() != gen) return@launch
                _status.value = RfbStatus.Connected(cleanHost, safePort, desktopName, width, height)

                // Start reader loop decoding incoming FramebufferUpdate rectangles
                readerJob = scope.launch(Dispatchers.IO) {
                    runReaderLoop(input, width, height, gen)
                }

                // Writer loop sending queued input events & framebuffer update requests
                for (frameBytes in channel) {
                    if (sessionGen.get() != gen || sock.isClosed) break
                    out.write(frameBytes)
                    out.flush()
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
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

    private suspend fun runReaderLoop(input: DataInputStream, fbW: Int, fbH: Int, gen: Int) {
        val canAllocateFb = fbW.toLong() * fbH.toLong() <= RfbProtocol.MAX_FRAMEBUFFER_PIXELS.toLong()
        try {
            while (sessionGen.get() == gen) {
                val msgType = input.readUnsignedByte()
                when (msgType) {
                    RfbProtocol.SERVER_FRAMEBUFFER_UPDATE -> {
                        input.readUnsignedByte() // padding
                        val rectCount = input.readUnsignedShort()
                        if (rectCount > RfbProtocol.MAX_RECT_COUNT) {
                            throw IllegalStateException("Server sent too many screen regions ($rectCount)")
                        }
                        var updatedAny = false
                        for (i in 0 until rectCount) {
                            val rx = input.readUnsignedShort()
                            val ry = input.readUnsignedShort()
                            val rw = input.readUnsignedShort()
                            val rh = input.readUnsignedShort()
                            val encoding = input.readInt()
                            if (encoding != RfbProtocol.ENCODING_RAW) {
                                throw IllegalStateException("Unsupported screen encoding ($encoding)")
                            }
                            if (!canAllocateFb || !RfbProtocol.isRectInBounds(rx, ry, rw, rh, fbW, fbH)) {
                                throw IllegalStateException("Screen update exceeded safe bounds")
                            }
                            val byteCount = rw * rh * 4
                            val raw = ByteArray(byteCount)
                            input.readFully(raw)
                            val argb = RfbProtocol.decodeRawBgrxToArgb(raw, rw, rh)
                            synchronized(bitmapLock) {
                                val target = backingBitmap?.takeIf { !it.isRecycled && it.width == fbW && it.height == fbH }
                                    ?: Bitmap.createBitmap(fbW, fbH, Bitmap.Config.ARGB_8888).also { backingBitmap = it }
                                target.setPixels(argb, 0, rw, rx, ry, rw, rh)
                            }
                            updatedAny = true
                        }
                        if (updatedAny && sessionGen.get() == gen) {
                            val snapshot = synchronized(bitmapLock) {
                                val bmp = backingBitmap ?: return@synchronized null
                                if (bmp.isRecycled) null else bmp.copy(Bitmap.Config.ARGB_8888, false)
                            }
                            if (snapshot != null) {
                                _frame.value = RfbFrame(
                                    bitmap = snapshot,
                                    width = fbW,
                                    height = fbH,
                                    version = frameVersion.incrementAndGet(),
                                )
                            }
                        }
                        if (_viewerActive.value && sessionGen.get() == gen) {
                            delay(55L)
                            enqueue(RfbProtocol.encodeFramebufferUpdateRequest(incremental = true, 0, 0, fbW, fbH))
                        }
                    }

                    RfbProtocol.SERVER_SET_COLOUR_MAP -> {
                        input.readUnsignedByte() // padding
                        input.readUnsignedShort() // first-colour
                        val numColors = input.readUnsignedShort().coerceIn(0, 65535)
                        input.skipBytes(numColors * 6)
                    }

                    RfbProtocol.SERVER_BELL -> Unit

                    RfbProtocol.SERVER_CUT_TEXT -> {
                        input.readUnsignedByte()
                        input.readUnsignedByte()
                        input.readUnsignedByte()
                        val length = input.readInt()
                        if (length < 0 || length > 1024 * 1024) {
                            throw IllegalStateException("Clipboard message exceeded safety limit")
                        }
                        var remaining = length
                        while (remaining > 0) {
                            val skipped = input.skipBytes(remaining)
                            if (skipped <= 0) break
                            remaining -= skipped
                        }
                    }

                    else -> throw IllegalStateException("Unknown desktop message ($msgType)")
                }
            }
        } catch (_: EOFException) {
            if (sessionGen.get() == gen) {
                _status.value = RfbStatus.Idle
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            if (sessionGen.get() == gen && isConnected) {
                _status.value = RfbStatus.Error(t.message ?: "Desktop stream closed")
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

    fun sendPointerAbsolute(x: Int, y: Int, buttonsOverride: Int? = null) {
        if (!isConnected) return
        val nx = x.coerceIn(0, (desktopWidth - 1).coerceAtLeast(0))
        val ny = y.coerceIn(0, (desktopHeight - 1).coerceAtLeast(0))
        cursorX.set(nx)
        cursorY.set(ny)
        val mask = buttonsOverride ?: buttonMask
        buttonMask = mask
        enqueue(RfbProtocol.encodePointerEvent(mask, nx, ny))
    }

    fun sendPointerButton(w3cButton: Int, down: Boolean) {
        if (!isConnected) return
        val bit = RfbProtocol.w3cButtonToRfbMask(w3cButton)
        buttonMask = if (down) buttonMask or bit else buttonMask and bit.inv()
        enqueue(RfbProtocol.encodePointerEvent(buttonMask, cursorX.get(), cursorY.get()))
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
        _frame.value = null
        synchronized(bitmapLock) {
            backingBitmap = null
        }
        txChannel?.close()
        txChannel = null
        readerJob?.cancel()
        readerJob = null
        writerJob?.cancel()
        writerJob = null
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
