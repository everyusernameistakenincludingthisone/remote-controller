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

        // Canonical Reticulum AutoInterface UDP discovery/data ports (diagnostic reference)
        const val AUTO_INTERFACE_DISCOVERY_PORT: Int = 29_716
        const val AUTO_INTERFACE_DATA_PORT: Int = 42_671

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

    /**
     * Allocation-friendly HDLC stream deframer with RFC 1662 abort (`0x7D 0x7E`) handling
     * and strict overflow rejection so truncated frames are dropped instead of emitted corrupted.
     */
    class HdlcDeframer(private val maxFrameBytes: Int = MAX_FRAME_BYTES) {
        private var frameBuf = ByteArrayOutputStream(512)
        private var inFrame = false
        private var escaping = false
        private var overflowing = false
        var droppedFrames: Long = 0L
            private set

        fun feed(chunk: ByteArray, length: Int = chunk.size, onFrame: (ByteArray) -> Unit) {
            val safeLen = length.coerceIn(0, chunk.size)
            for (idx in 0 until safeLen) {
                val b = chunk[idx].toInt() and 0xFF
                when {
                    b == HDLC_FLAG -> {
                        if (escaping || overflowing) {
                            // RFC 1662 abort sequence (ESC+FLAG) or oversized frame -> discard cleanly
                            // Stay inFrame=true so a single shared 0x7E delimiter starts the next frame.
                            droppedFrames++
                            resetFrame(shrink = true)
                            inFrame = true
                        } else if (inFrame && frameBuf.size() > 0) {
                            val rawFrame = frameBuf.toByteArray()
                            resetFrame(shrink = frameBuf.size() > 8_192)
                            onFrame(rawFrame)
                            inFrame = true
                        } else {
                            inFrame = true
                        }
                        escaping = false
                        overflowing = false
                    }
                    !inFrame || overflowing -> Unit
                    escaping -> {
                        if (frameBuf.size() >= maxFrameBytes) {
                            overflowing = true
                        } else {
                            frameBuf.write(b xor HDLC_ESC_MASK)
                        }
                        escaping = false
                    }
                    b == HDLC_ESC -> escaping = true
                    else -> {
                        if (frameBuf.size() >= maxFrameBytes) {
                            overflowing = true
                        } else {
                            frameBuf.write(b)
                        }
                    }
                }
            }
        }

        private fun resetFrame(shrink: Boolean) {
            if (shrink) frameBuf = ByteArrayOutputStream(512) else frameBuf.reset()
        }
    }

    private val _status = MutableStateFlow<Status>(Status.Disconnected)
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _incomingFrames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 512)
    val incomingFrames: SharedFlow<ByteArray> = _incomingFrames.asSharedFlow()

    private val _incomingPackets = MutableSharedFlow<RnsPacketCodec.RnsPacket>(extraBufferCapacity = 512)
    val incomingPackets: SharedFlow<RnsPacketCodec.RnsPacket> = _incomingPackets.asSharedFlow()

    @Volatile
    private var socket: Socket? = null
    @Volatile
    private var activeEndpoint: String = ""
    private val rxFrames = AtomicLong(0L)
    private val txFrames = AtomicLong(0L)
    private val droppedFrames = AtomicLong(0L)
    private val connectionGen = AtomicLong(0L)
    @Volatile
    private var lastStatusUpdateMs = 0L

    fun droppedFramesCount(): Long = droppedFrames.get()
    @Volatile
    private var powerMode: PowerMode = PowerMode.BALANCED
    @Volatile
    private var selfDestHash: ByteArray = ByteArray(RnsPacketCodec.TRUNCATED_HASH_BYTES)
    private val writeChannel = kotlinx.coroutines.channels.Channel<ByteArray>(
        capacity = 128,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )
    private var readerJob: Job? = null
    private var writerJob: Job? = null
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
        val myGen = connectionGen.incrementAndGet()
        activeEndpoint = endpoint

        writerJob = scope.launch(Dispatchers.IO) {
            for (framed in writeChannel) {
                val s = socket ?: continue
                if (s.isClosed || !s.isConnected) continue
                val ok = runCatching {
                    synchronized(s) {
                        val out = s.getOutputStream()
                        out.write(framed)
                        out.flush()
                    }
                    true
                }.getOrDefault(false)
                if (ok) {
                    txFrames.incrementAndGet()
                    val ep = activeEndpoint
                    if (ep.isNotEmpty() && _status.value is Status.Connected) {
                        publishConnectedStatus(ep, force = false)
                    }
                }
            }
        }

        readerJob = scope.launch(Dispatchers.IO) {
            var attempt = 0
            while (isActive) {
                _status.value = Status.Connecting(endpoint)
                var currentSocket: Socket? = null
                try {
                    val s = Socket()
                    currentSocket = s
                    s.tcpNoDelay = true
                    s.keepAlive = true
                    s.connect(InetSocketAddress(cleanHost, safePort), 3_500)
                    socket = s
                    attempt = 0
                    publishConnectedStatus(endpoint, force = true)
                    runCatching { onConnected?.invoke() }

                    val input = BufferedInputStream(s.getInputStream(), READ_BUFFER_BYTES)
                    val readChunk = ByteArray(READ_BUFFER_BYTES)
                    val deframer = HdlcDeframer(MAX_FRAME_BYTES)

                    while (isActive && !s.isClosed) {
                        val readCount = input.read(readChunk)
                        if (readCount < 0) break
                        if (readCount == 0) continue
                        val beforeDrop = deframer.droppedFrames
                        deframer.feed(readChunk, readCount) { rawFrame ->
                            rxFrames.incrementAndGet()
                            _incomingFrames.tryEmit(rawFrame)
                            RnsPacketCodec.decode(rawFrame)?.let { _incomingPackets.tryEmit(it) }
                            publishConnectedStatus(endpoint, force = false)
                        }
                        val newDrops = deframer.droppedFrames - beforeDrop
                        if (newDrops > 0) droppedFrames.addAndGet(newDrops)
                    }
                } catch (_: Exception) {
                    if (!isActive) break
                    _status.value = Status.Unavailable("No shared instance at $endpoint")
                } finally {
                    currentSocket?.let { s ->
                        runCatching { s.close() }
                        if (socket === s) socket = null
                    }
                    if (connectionGen.get() == myGen) {
                        drainWriteChannel()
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

    /** Sends a canonical Reticulum 2-byte-header packet over HDLC. */
    fun sendRnsPacket(packet: RnsPacketCodec.RnsPacket): Boolean =
        sendRawFrame(RnsPacketCodec.encode(packet))

    /** Sends an HDLC-framed MessagePack map (preserving integer keys) to the Shared Instance. */
    fun sendMsgPackFrame(payload: Map<Any?, Any?>): Boolean {
        val encoded = runCatching { MsgPackCodec.encode(payload) }.getOrNull() ?: return false
        return sendRawFrame(encoded)
    }

    /** Non-blocking: queues an HDLC-escaped frame for sequential IO transmission. */
    fun sendRawFrame(payload: ByteArray): Boolean {
        val s = socket ?: return false
        if (s.isClosed || !s.isConnected) return false
        return writeChannel.trySend(hdlcEscape(payload)).isSuccess
    }

    private fun drainWriteChannel() {
        while (writeChannel.tryReceive().isSuccess) Unit
    }

    private fun closeSocket() {
        val s = socket
        socket = null
        runCatching { s?.close() }
    }

    fun disconnect() {
        connectionGen.incrementAndGet()
        writerJob?.cancel()
        writerJob = null
        readerJob?.cancel()
        readerJob = null
        drainWriteChannel()
        closeSocket()
        _status.value = Status.Disconnected
    }
}
