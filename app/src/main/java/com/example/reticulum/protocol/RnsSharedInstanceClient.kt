package com.example.reticulum.protocol

import com.example.model.PowerMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong

/**
 * External Reticulum Shared Instance client using HDLC framing (`0x7E` FLAG, `0x7D` ESC).
 * Never embeds a Reticulum daemon or CLI tools (`rnstatus`, `rnodeconf`).
 */
class RnsSharedInstanceClient(
    private val scope: CoroutineScope,
) {
    sealed class Status {
        data object Disconnected : Status()
        data class Connecting(val endpoint: String) : Status()
        data class Connected(val endpoint: String, val rxFrames: Long, val txFrames: Long) : Status()
        data class Unavailable(val message: String) : Status()
    }

    companion object {
        private const val HDLC_FLAG: Int = 0x7E
        private const val HDLC_ESC: Int = 0x7D
        private const val HDLC_ESC_MASK: Int = 0x20
        private const val MAX_FRAME_BYTES: Int = 65_536
        private const val STATUS_THROTTLE_MS: Long = 250L
        private const val READ_BUFFER_BYTES: Int = 8_192

        fun hdlcEscape(payload: ByteArray): ByteArray {
            val out = ByteArrayOutputStream(payload.size + 8)
            out.write(HDLC_FLAG)
            for (b in payload) {
                val u = b.toInt() and 0xFF
                if (u == HDLC_FLAG || u == HDLC_ESC) {
                    out.write(HDLC_ESC)
                    out.write(u xor HDLC_ESC_MASK)
                } else {
                    out.write(u)
                }
            }
            out.write(HDLC_FLAG)
            return out.toByteArray()
        }

        fun hdlcUnescape(frame: ByteArray): ByteArray {
            val out = ByteArrayOutputStream(frame.size)
            var esc = false
            for (b in frame) {
                val u = b.toInt() and 0xFF
                if (esc) {
                    out.write(u xor HDLC_ESC_MASK)
                    esc = false
                } else if (u == HDLC_ESC) {
                    esc = true
                } else if (u != HDLC_FLAG) {
                    out.write(u)
                }
            }
            return out.toByteArray()
        }
    }

    private val _status = MutableStateFlow<Status>(Status.Disconnected)
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _incomingFrames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    val incomingFrames: SharedFlow<ByteArray> = _incomingFrames.asSharedFlow()

    private val _incomingPackets = MutableSharedFlow<RnsPacketCodec.RnsPacket>(extraBufferCapacity = 64)
    val incomingPackets: SharedFlow<RnsPacketCodec.RnsPacket> = _incomingPackets.asSharedFlow()

    @Volatile
    private var socket: Socket? = null
    @Volatile
    private var activeEndpoint: String = ""
    private val rxFrames = AtomicLong(0L)
    private val txFrames = AtomicLong(0L)
    @Volatile
    private var lastStatusUpdateMs = 0L
    @Volatile
    private var powerMode: PowerMode = PowerMode.BALANCED
    @Volatile
    private var selfDestHash: ByteArray = ByteArray(RnsPacketCodec.TRUNCATED_HASH_BYTES)
    private var readerJob: Job? = null
    private var keepaliveJob: Job? = null
    var onConnected: (() -> Unit)? = null

    fun setPowerMode(mode: PowerMode) {
        powerMode = mode
    }

    fun setSelfDestinationHash(hashHex: String) {
        selfDestHash = RnsPacketCodec.hexToDestHash(hashHex)
    }

    fun connect(host: String, port: Int) {
        disconnect()
        val cleanHost = host.trim().ifBlank { "127.0.0.1" }
        val safePort = port.coerceIn(1, 65535)
        val endpoint = "$cleanHost:$safePort"
        activeEndpoint = endpoint

        readerJob = scope.launch(Dispatchers.IO) {
            var attempt = 0
            while (isActive) {
                _status.value = Status.Connecting(endpoint)
                var currentSocket: Socket? = null
                try {
                    val s = Socket()
                    currentSocket = s
                    s.tcpNoDelay = true
                    s.connect(InetSocketAddress(cleanHost, safePort), 3_500)
                    socket = s
                    attempt = 0
                    publishConnectedStatus(endpoint, force = true)
                    startKeepaliveLoop(s)
                    runCatching { onConnected?.invoke() }

                    val input = BufferedInputStream(s.getInputStream(), READ_BUFFER_BYTES)
                    var frameBuf = ByteArrayOutputStream(512)
                    var inFrame = false
                    var escaping = false

                    while (isActive && !s.isClosed) {
                        val b = input.read()
                        if (b < 0) break
                        when {
                            b == HDLC_FLAG -> {
                                if (inFrame && frameBuf.size() > 0) {
                                    val rawFrame = frameBuf.toByteArray()
                                    rxFrames.incrementAndGet()
                                    _incomingFrames.tryEmit(rawFrame)
                                    RnsPacketCodec.decode(rawFrame)?.let { _incomingPackets.tryEmit(it) }
                                    publishConnectedStatus(endpoint, force = false)
                                    if (frameBuf.size() > 8_192) {
                                        frameBuf = ByteArrayOutputStream(512)
                                    } else {
                                        frameBuf.reset()
                                    }
                                }
                                inFrame = true
                                escaping = false
                            }
                            !inFrame -> Unit
                            escaping -> {
                                if (frameBuf.size() < MAX_FRAME_BYTES) frameBuf.write(b xor HDLC_ESC_MASK)
                                escaping = false
                            }
                            b == HDLC_ESC -> escaping = true
                            else -> {
                                if (frameBuf.size() < MAX_FRAME_BYTES) frameBuf.write(b)
                            }
                        }
                    }
                } catch (_: Exception) {
                    if (!isActive) break
                    _status.value = Status.Unavailable("No shared instance at $endpoint")
                } finally {
                    keepaliveJob?.cancel()
                    keepaliveJob = null
                    currentSocket?.let { s ->
                        runCatching { s.close() }
                        if (socket === s) socket = null
                    }
                }

                if (!isActive) break
                attempt++
                val baseDelayMs = when (powerMode) {
                    PowerMode.FAST -> 2_500L
                    PowerMode.BALANCED -> 5_000L
                    PowerMode.BATTERY_SAVER -> 12_000L
                }
                delay((baseDelayMs * attempt.coerceAtMost(5)).coerceAtMost(60_000L))
            }
        }
    }

    private fun publishConnectedStatus(endpoint: String, force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastStatusUpdateMs < STATUS_THROTTLE_MS) return
        lastStatusUpdateMs = now
        _status.value = Status.Connected(endpoint, rxFrames.get(), txFrames.get())
    }

    private fun startKeepaliveLoop(expectedSocket: Socket) {
        keepaliveJob?.cancel()
        keepaliveJob = scope.launch(Dispatchers.IO) {
            while (isActive && socket === expectedSocket && !expectedSocket.isClosed && expectedSocket.isConnected) {
                val intervalMs = when (powerMode) {
                    PowerMode.FAST -> 30_000L
                    PowerMode.BALANCED -> 60_000L
                    PowerMode.BATTERY_SAVER -> 120_000L
                }
                delay(intervalMs)
                if (socket !== expectedSocket || expectedSocket.isClosed) break
                sendRnsPacket(RnsPacketCodec.buildKeepalivePacket(selfDestHash))
            }
        }
    }

    /** Sends a canonical Reticulum 2-byte-header packet over HDLC. */
    fun sendRnsPacket(packet: RnsPacketCodec.RnsPacket): Boolean =
        sendRawFrame(RnsPacketCodec.encode(packet))

    /** Sends an HDLC-framed MessagePack map (preserving integer keys) to the Shared Instance. */
    fun sendMsgPackFrame(payload: Map<Any?, Any?>): Boolean {
        val encoded = runCatching { MsgPackCodec.encode(payload) }.getOrNull() ?: return false
        return sendRawFrame(encoded)
    }

    fun sendRawFrame(payload: ByteArray): Boolean {
        val s = socket ?: return false
        if (s.isClosed || !s.isConnected) return false
        return runCatching {
            val framed = hdlcEscape(payload)
            synchronized(s) {
                val out = s.getOutputStream()
                out.write(framed)
                out.flush()
            }
            txFrames.incrementAndGet()
            val ep = activeEndpoint
            if (ep.isNotEmpty() && _status.value is Status.Connected) {
                publishConnectedStatus(ep, force = false)
            }
            true
        }.getOrDefault(false)
    }

    private fun closeSocket() {
        val s = socket
        socket = null
        runCatching { s?.close() }
    }

    fun disconnect() {
        keepaliveJob?.cancel()
        keepaliveJob = null
        readerJob?.cancel()
        readerJob = null
        closeSocket()
        _status.value = Status.Disconnected
    }
}
