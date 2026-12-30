package com.example.reticulum.protocol

/**
 * Official Reticulum Network Stack `RNS/Channel.py` Envelope wire codec.
 *
 * Wire format (6-byte big-endian header `>HHH`):
 *   - `msgtype`  (uint16 BE): application-defined message type identifier
 *   - `sequence` (uint16 BE): rolling per-direction sequence number (0..65535)
 *   - `length`   (uint16 BE): exact payload length in bytes
 *   - `payload`  (length bytes)
 */
object RnsChannelCodec {

    const val HEADER_BYTES = 6
    const val MAX_PAYLOAD_BYTES = RnsPacketCodec.LINK_MDU - HEADER_BYTES // 425B

    data class Envelope(
        val msgType: Int,
        val sequence: Int,
        val payload: ByteArray,
    )

    fun encode(envelope: Envelope): ByteArray {
        require(envelope.msgType in 0..0xFFFF) { "msgType must fit in uint16" }
        require(envelope.sequence in 0..0xFFFF) { "sequence must fit in uint16" }
        require(envelope.payload.size <= MAX_PAYLOAD_BYTES) {
            "payload exceeds Channel MDU ($MAX_PAYLOAD_BYTES bytes)"
        }
        val len = envelope.payload.size
        val out = ByteArray(HEADER_BYTES + len)
        out[0] = ((envelope.msgType ushr 8) and 0xFF).toByte()
        out[1] = (envelope.msgType and 0xFF).toByte()
        out[2] = ((envelope.sequence ushr 8) and 0xFF).toByte()
        out[3] = (envelope.sequence and 0xFF).toByte()
        out[4] = ((len ushr 8) and 0xFF).toByte()
        out[5] = (len and 0xFF).toByte()
        System.arraycopy(envelope.payload, 0, out, HEADER_BYTES, len)
        return out
    }

    fun decode(bytes: ByteArray): Envelope? {
        if (bytes.size < HEADER_BYTES) return null
        val msgType = ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
        val sequence = ((bytes[2].toInt() and 0xFF) shl 8) or (bytes[3].toInt() and 0xFF)
        val length = ((bytes[4].toInt() and 0xFF) shl 8) or (bytes[5].toInt() and 0xFF)
        if (length > MAX_PAYLOAD_BYTES || HEADER_BYTES + length != bytes.size) return null
        val payload = bytes.copyOfRange(HEADER_BYTES, bytes.size)
        return Envelope(msgType, sequence, payload)
    }

    /**
     * Tracks incoming rolling 16-bit sequence numbers, rejecting exact duplicates and stale packets
     * within a sliding half-space window matching `RNS/Channel.py`.
     */
    class SequenceTracker {
        private var initialized = false
        private var nextExpected = 0
        var acceptedCount: Long = 0L
            private set
        var droppedStaleCount: Long = 0L
            private set

        @Synchronized
        fun accept(sequence: Int): Boolean {
            val seq = sequence and 0xFFFF
            if (!initialized) {
                initialized = true
                nextExpected = (seq + 1) and 0xFFFF
                acceptedCount++
                return true
            }
            val diff = ((seq - nextExpected) and 0xFFFF).let { if (it >= 0x8000) it - 0x10000 else it }
            return if (diff < 0) {
                droppedStaleCount++
                false
            } else {
                nextExpected = (seq + 1) and 0xFFFF
                acceptedCount++
                true
            }
        }
    }
}
