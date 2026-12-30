package com.example.reticulum.protocol

import java.io.ByteArrayOutputStream

/**
 * Official Reticulum Network Stack `RNS/Buffer.py` `StreamDataMessage` wire codec.
 *
 * Layered over `RNS/Channel.py` (`RnsChannelCodec.Envelope`) using system message type
 * `SMT_STREAM_DATA = 0xFF00`.
 *
 * Wire format (`>H` 2-byte big-endian header + data):
 *   - Bit 15 (`0x8000`): EOF flag (end of stream)
 *   - Bit 14 (`0x4000`): Compressed flag (chunk payload is compressed)
 *   - Bits 0..13 (`0x3FFF`): Stream ID (0..16383)
 */
object RnsBufferCodec {

    const val SMT_STREAM_DATA = 0xFF00
    const val HEADER_BYTES = 2
    const val STREAM_ID_MASK = 0x3FFF
    const val COMPRESSED_MASK = 0x4000
    const val EOF_MASK = 0x8000
    const val MAX_STREAM_CHUNK_BYTES = RnsChannelCodec.MAX_PAYLOAD_BYTES - HEADER_BYTES // 423B

    data class StreamDataMessage(
        val streamId: Int,
        val data: ByteArray,
        val eof: Boolean = false,
        val compressed: Boolean = false,
    ) {
        init {
            require(streamId in 0..STREAM_ID_MASK) { "streamId must fit in 14 bits (0..$STREAM_ID_MASK)" }
        }
    }

    fun packHeader(streamId: Int, compressed: Boolean = false, eof: Boolean = false): Int {
        require(streamId in 0..STREAM_ID_MASK) { "streamId must fit in 14 bits (0..$STREAM_ID_MASK)" }
        var header = streamId and STREAM_ID_MASK
        if (compressed) header = header or COMPRESSED_MASK
        if (eof) header = header or EOF_MASK
        return header
    }

    fun encode(message: StreamDataMessage): ByteArray {
        val header = packHeader(message.streamId, message.compressed, message.eof)
        val out = ByteArray(HEADER_BYTES + message.data.size)
        out[0] = ((header ushr 8) and 0xFF).toByte()
        out[1] = (header and 0xFF).toByte()
        System.arraycopy(message.data, 0, out, HEADER_BYTES, message.data.size)
        return out
    }

    fun decode(bytes: ByteArray): StreamDataMessage? {
        if (bytes.size < HEADER_BYTES) return null
        val header = ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
        val eof = (header and EOF_MASK) != 0
        val compressed = (header and COMPRESSED_MASK) != 0
        val streamId = header and STREAM_ID_MASK
        val data = bytes.copyOfRange(HEADER_BYTES, bytes.size)
        return StreamDataMessage(
            streamId = streamId,
            data = data,
            eof = eof,
            compressed = compressed,
        )
    }

    /** Wraps a `StreamDataMessage` directly into an `RNS/Channel.py` envelope (`SMT_STREAM_DATA = 0xFF00`). */
    fun encodeChannelEnvelope(message: StreamDataMessage, sequence: Int): RnsChannelCodec.Envelope {
        require(message.data.size <= MAX_STREAM_CHUNK_BYTES) {
            "stream chunk exceeds Channel Stream MDU ($MAX_STREAM_CHUNK_BYTES bytes)"
        }
        return RnsChannelCodec.Envelope(
            msgType = SMT_STREAM_DATA,
            sequence = sequence and 0xFFFF,
            payload = encode(message),
        )
    }

    /** Decodes an `RNS/Channel.py` envelope if its `msgType` is `SMT_STREAM_DATA`. */
    fun decodeChannelEnvelope(envelope: RnsChannelCodec.Envelope): StreamDataMessage? {
        if (envelope.msgType != SMT_STREAM_DATA) return null
        return decode(envelope.payload)
    }

    /** Segments an arbitrary byte array into MTU-safe `StreamDataMessage` chunks with `eof = true` on the final frame. */
    fun chunkPayload(streamId: Int, data: ByteArray, maxChunkBytes: Int = MAX_STREAM_CHUNK_BYTES): List<StreamDataMessage> {
        val safeChunk = maxChunkBytes.coerceIn(1, MAX_STREAM_CHUNK_BYTES)
        if (data.isEmpty()) {
            return listOf(StreamDataMessage(streamId = streamId, data = ByteArray(0), eof = true))
        }
        val chunks = mutableListOf<StreamDataMessage>()
        var offset = 0
        while (offset < data.size) {
            val end = minOf(offset + safeChunk, data.size)
            chunks += StreamDataMessage(
                streamId = streamId,
                data = data.copyOfRange(offset, end),
                eof = end == data.size,
            )
            offset = end
        }
        return chunks
    }

    /** Bounded per-stream reassembler backed by `RnsChannelCodec.SequenceTracker`. */
    class StreamReassembler(
        val streamId: Int,
        private val maxTotalBytes: Int = 4 * 1024 * 1024,
    ) {
        private val tracker = RnsChannelCodec.SequenceTracker()
        private val buffer = ByteArrayOutputStream(512)
        var eofReceived: Boolean = false
            private set
        var overflowed: Boolean = false
            private set
        var unsupportedCompression: Boolean = false
            private set

        @Synchronized
        fun accept(envelope: RnsChannelCodec.Envelope): Boolean {
            if (eofReceived || overflowed || unsupportedCompression) return false
            val msg = decodeChannelEnvelope(envelope) ?: return false
            if (msg.streamId != streamId) return false
            if (!tracker.accept(envelope.sequence)) return false
            if (msg.compressed) {
                unsupportedCompression = true
                return false
            }
            if (buffer.size() + msg.data.size > maxTotalBytes) {
                overflowed = true
                return false
            }
            if (msg.data.isNotEmpty()) buffer.write(msg.data)
            if (msg.eof) eofReceived = true
            return true
        }

        @Synchronized
        fun bytesReceived(): Int = buffer.size()

        @Synchronized
        fun assembledOrNull(): ByteArray? =
            if (eofReceived && !overflowed && !unsupportedCompression) buffer.toByteArray() else null
    }
}
