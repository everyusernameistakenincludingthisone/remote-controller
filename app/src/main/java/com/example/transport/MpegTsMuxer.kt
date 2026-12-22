package com.example.transport

import java.io.ByteArrayOutputStream

/**
 * Pure-Kotlin ISO/IEC 13818-1 MPEG-TS live muxer for H.264 (AVC) Annex-B access units.
 * Produces spec-compliant 188-byte TS packets (`PAT`, `PMT`, `PES`, PCR, MPEG-2 CRC-32)
 * playable natively by GStreamer (Windows/Linux FCast Receiver), VLC, mpv, ffmpeg, and Android.
 */
class MpegTsMuxer {

    private var patContinuity = 0
    private var pmtContinuity = 0
    private var videoContinuity = 0
    private var cachedSpsPps: ByteArray? = null
    private var firstPtsUs: Long? = null
    private var lastPts90k: Long = 0L
    private var lastPcr90k: Long = -1L

    fun reset() {
        patContinuity = 0
        pmtContinuity = 0
        videoContinuity = 0
        cachedSpsPps = null
        firstPtsUs = null
        lastPts90k = 0L
        lastPcr90k = -1L
    }

    /** Updates cached SPS/PPS configuration bytes from `MediaCodec.INFO_OUTPUT_FORMAT_CHANGED` or CSD NAL units. */
    fun setConfig(csd: ByteArray) {
        if (csd.isNotEmpty()) {
            cachedSpsPps = csd.copyOf()
        }
    }

    /**
     * Muxes one Annex-B H.264 access unit into 188-byte MPEG-TS packets.
     * On keyframes, prepends `PAT` + `PMT` and cached `SPS/PPS` (if missing) so late-joining
     * receivers lock on immediately with zero decoder errors.
     */
    @Synchronized
    fun muxAccessUnit(
        annexB: ByteArray,
        ptsUs: Long,
        isKeyframe: Boolean,
    ): ByteArray {
        if (annexB.isEmpty()) return ByteArray(0)

        val out = ByteArrayOutputStream(annexB.size + 1024)

        // Build clean H.264 payload with AUD + optional SPS/PPS before IDR
        val payload = ByteArrayOutputStream(annexB.size + 128)
        if (!startsWithAud(annexB)) {
            payload.write(H264_AUD)
        }
        val hasSps = containsNalType(annexB, 7)
        if (isKeyframe && !hasSps) {
            cachedSpsPps?.let { payload.write(it) }
        }
        if (hasSps && containsNalType(annexB, 8)) {
            extractSpsPps(annexB)?.let { cachedSpsPps = it }
        }
        payload.write(annexB)
        val auBytes = payload.toByteArray()

        // Repeat PAT + PMT on every keyframe so any receiver joining mid-stream decodes immediately
        if (isKeyframe) {
            out.write(buildPatPacket())
            out.write(buildPmtPacket())
        }

        // Normalize PTS relative to the first frame so streams start at 0 without jumps,
        // and guarantee monotonic 33-bit 90 kHz timestamps.
        val safePtsUs = ptsUs.coerceAtLeast(0L)
        val baseUs = firstPtsUs ?: safePtsUs.also { firstPtsUs = it }
        val relUs = (safePtsUs - baseUs).coerceAtLeast(0L)
        val candidate90k = ((relUs * 90L) / 1000L) and 0x1FFFFFFFFL
        val pts90k = if (candidate90k < lastPts90k) lastPts90k else candidate90k
        lastPts90k = pts90k
        val pesHeader = buildVideoPesHeader(pts90k)

        // Combine PES header + AU bytes
        val pes = ByteArray(pesHeader.size + auBytes.size)
        System.arraycopy(pesHeader, 0, pes, 0, pesHeader.size)
        System.arraycopy(auBytes, 0, pes, pesHeader.size, auBytes.size)

        var offset = 0
        var firstPacket = true
        while (offset < pes.size) {
            val remaining = pes.size - offset
            val packet = ByteArray(TS_PACKET_SIZE) { 0xFF.toByte() }
            packet[0] = SYNC_BYTE

            val pidHigh = (PID_VIDEO ushr 8) and 0x1F
            val pidLow = PID_VIDEO and 0xFF
            packet[1] = ((if (firstPacket) 0x40 else 0x00) or pidHigh).toByte()
            packet[2] = pidLow.toByte()

            // Emit PCR on every keyframe and at least every 80ms (7200 ticks @ 90kHz) per ISO/IEC 13818-1.
            val pcrDue = lastPcr90k < 0L || (pts90k - lastPcr90k) >= PCR_INTERVAL_90K
            val includePcr = firstPacket && (isKeyframe || pcrDue)
            val pcrFieldLen = if (includePcr) 8 else 0 // 1 adapt_len + 1 flags + 6 PCR bytes
            val maxPayloadWithoutStuff = TS_PACKET_SIZE - 4 - pcrFieldLen

            if (includePcr) {
                val payloadLen = minOf(remaining, maxPayloadWithoutStuff)
                val adaptTotal = TS_PACKET_SIZE - 4 - payloadLen // >= 8
                packet[3] = (0x30 or (videoContinuity and 0x0F)).toByte()
                packet[4] = (adaptTotal - 1).toByte()
                packet[5] = (if (isKeyframe) 0x50 else 0x10).toByte() // random_access on IDR + PCR_flag
                writePcr(packet, 6, pts90k)
                lastPcr90k = pts90k
                System.arraycopy(pes, offset, packet, 4 + adaptTotal, payloadLen)
                offset += payloadLen
            } else if (remaining < 184) {
                // Need adaptation field stuffing to reach exactly 188 bytes
                val adaptTotal = TS_PACKET_SIZE - 4 - remaining // >= 1
                packet[3] = (0x30 or (videoContinuity and 0x0F)).toByte()
                packet[4] = (adaptTotal - 1).toByte()
                if (adaptTotal >= 2) {
                    packet[5] = 0x00 // no flags; remaining bytes already 0xFF
                }
                System.arraycopy(pes, offset, packet, 4 + adaptTotal, remaining)
                offset += remaining
            } else {
                packet[3] = (0x10 or (videoContinuity and 0x0F)).toByte()
                System.arraycopy(pes, offset, packet, 4, 184)
                offset += 184
            }

            videoContinuity = (videoContinuity + 1) and 0x0F
            firstPacket = false
            out.write(packet)
        }
        return out.toByteArray()
    }

    private fun buildPatPacket(): ByteArray {
        val section = ByteArray(16)
        section[0] = 0x00 // table_id = PAT
        section[1] = 0xB0.toByte() // section_syntax_indicator=1, length high
        section[2] = 0x0D // section_length = 13 (5 header + 4 entry + 4 CRC)
        section[3] = 0x00 // transport_stream_id high
        section[4] = 0x01 // transport_stream_id low
        section[5] = 0xC1.toByte() // version 0, current_next=1
        section[6] = 0x00 // section_number
        section[7] = 0x00 // last_section_number
        // Program 1 -> PMT PID 0x1000
        section[8] = 0x00
        section[9] = 0x01
        section[10] = (0xE0 or ((PID_PMT ushr 8) and 0x1F)).toByte()
        section[11] = (PID_PMT and 0xFF).toByte()
        writeCrc32(section, 0, 12, 12)
        return wrapPsiPacket(PID_PAT, section, patContinuity).also {
            patContinuity = (patContinuity + 1) and 0x0F
        }
    }

    private fun buildPmtPacket(): ByteArray {
        val section = ByteArray(21)
        section[0] = 0x02 // table_id = PMT
        section[1] = 0xB0.toByte()
        section[2] = 0x12 // section_length = 18 (5 header + 4 pcr/info + 5 stream + 4 CRC)
        section[3] = 0x00 // program_number = 1
        section[4] = 0x01
        section[5] = 0xC1.toByte() // version 0, current_next=1
        section[6] = 0x00
        section[7] = 0x00
        // PCR PID = PID_VIDEO
        section[8] = (0xE0 or ((PID_VIDEO ushr 8) and 0x1F)).toByte()
        section[9] = (PID_VIDEO and 0xFF).toByte()
        section[10] = 0xF0.toByte() // program_info_length = 0
        section[11] = 0x00
        // Elementary stream: H.264/AVC (0x1B) on PID_VIDEO
        section[12] = 0x1B
        section[13] = (0xE0 or ((PID_VIDEO ushr 8) and 0x1F)).toByte()
        section[14] = (PID_VIDEO and 0xFF).toByte()
        section[15] = 0xF0.toByte() // ES_info_length = 0
        section[16] = 0x00
        writeCrc32(section, 0, 17, 17)
        return wrapPsiPacket(PID_PMT, section, pmtContinuity).also {
            pmtContinuity = (pmtContinuity + 1) and 0x0F
        }
    }

    private fun wrapPsiPacket(pid: Int, section: ByteArray, cc: Int): ByteArray {
        val pkt = ByteArray(TS_PACKET_SIZE) { 0xFF.toByte() }
        pkt[0] = SYNC_BYTE
        pkt[1] = (0x40 or ((pid ushr 8) and 0x1F)).toByte()
        pkt[2] = (pid and 0xFF).toByte()
        pkt[3] = (0x10 or (cc and 0x0F)).toByte()
        pkt[4] = 0x00 // pointer_field = 0
        System.arraycopy(section, 0, pkt, 5, section.size)
        return pkt
    }

    private fun buildVideoPesHeader(pts90k: Long): ByteArray {
        return byteArrayOf(
            0x00, 0x00, 0x01, 0xE0.toByte(), // start code + video stream id 0xE0
            0x00, 0x00,                      // PES_packet_length = 0 (unbounded video stream)
            0x80.toByte(),                   // marker bits 10
            0x80.toByte(),                   // PTS only flag
            0x05,                            // PES_header_data_length = 5
            ((0x21) or (((pts90k ushr 30) and 0x07).toInt() shl 1)).toByte(),
            ((pts90k ushr 22) and 0xFF).toByte(),
            ((0x01) or (((pts90k ushr 15) and 0x7F).toInt() shl 1)).toByte(),
            ((pts90k ushr 7) and 0xFF).toByte(),
            ((0x01) or ((pts90k and 0x7F).toInt() shl 1)).toByte(),
        )
    }

    private fun writePcr(dst: ByteArray, pos: Int, pcrBase90k: Long) {
        dst[pos] = ((pcrBase90k ushr 25) and 0xFF).toByte()
        dst[pos + 1] = ((pcrBase90k ushr 17) and 0xFF).toByte()
        dst[pos + 2] = ((pcrBase90k ushr 9) and 0xFF).toByte()
        dst[pos + 3] = ((pcrBase90k ushr 1) and 0xFF).toByte()
        dst[pos + 4] = ((((pcrBase90k and 0x01).toInt()) shl 7) or 0x7E).toByte()
        dst[pos + 5] = 0x00
    }

    private fun startsWithAud(data: ByteArray): Boolean {
        if (data.size >= 5 && data[0] == 0.toByte() && data[1] == 0.toByte() && data[2] == 0.toByte() && data[3] == 1.toByte()) {
            return (data[4].toInt() and 0x1F) == 9
        }
        if (data.size >= 4 && data[0] == 0.toByte() && data[1] == 0.toByte() && data[2] == 1.toByte()) {
            return (data[3].toInt() and 0x1F) == 9
        }
        return false
    }

    private fun containsNalType(data: ByteArray, nalType: Int): Boolean {
        var i = 0
        while (i + 3 < data.size) {
            if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) {
                val startLen = when {
                    data[i + 2] == 1.toByte() -> 3
                    i + 4 < data.size && data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte() -> 4
                    else -> 0
                }
                if (startLen > 0) {
                    val idx = i + startLen
                    if (idx < data.size && (data[idx].toInt() and 0x1F) == nalType) return true
                    i = idx + 1
                    continue
                }
            }
            i++
        }
        return false
    }

    private fun extractSpsPps(data: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream()
        var i = 0
        val starts = mutableListOf<Pair<Int, Int>>() // (offset, startCodeLen)
        while (i + 3 < data.size) {
            if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) {
                val scLen = when {
                    data[i + 2] == 1.toByte() -> 3
                    i + 4 <= data.size && data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte() -> 4
                    else -> 0
                }
                if (scLen > 0) {
                    starts.add(i to scLen)
                    i += scLen + 1
                    continue
                }
            }
            i++
        }
        for (idx in starts.indices) {
            val (pos, scLen) = starts[idx]
            val end = if (idx + 1 < starts.size) starts[idx + 1].first else data.size
            val typeIdx = pos + scLen
            if (typeIdx < end) {
                val nalType = data[typeIdx].toInt() and 0x1F
                if (nalType == 7 || nalType == 8) {
                    out.write(data, pos, end - pos)
                }
            }
        }
        return out.toByteArray().takeIf { it.isNotEmpty() }
    }

    companion object {
        const val TS_PACKET_SIZE = 188
        const val SYNC_BYTE: Byte = 0x47
        const val PID_PAT = 0x0000
        const val PID_PMT = 0x1000
        const val PID_VIDEO = 0x0100
        private const val PCR_INTERVAL_90K = 7200L // 80 ms at 90 kHz

        private val H264_AUD = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x09, 0xF0.toByte())

        /** Standard ISO/IEC 13818-1 MPEG-2 CRC-32 (polynomial 0x04C11DB7, init 0xFFFFFFFF). */
        internal fun mpeg2Crc32(data: ByteArray, offset: Int, length: Int): Int {
            var crc = -1 // 0xFFFFFFFF
            for (i in offset until offset + length) {
                crc = crc xor ((data[i].toInt() and 0xFF) shl 24)
                repeat(8) {
                    crc = if ((crc and Int.MIN_VALUE) != 0) {
                        (crc shl 1) xor 0x04C11DB7
                    } else {
                        crc shl 1
                    }
                }
            }
            return crc
        }

        private fun writeCrc32(dst: ByteArray, srcOff: Int, srcLen: Int, crcPos: Int) {
            val crc = mpeg2Crc32(dst, srcOff, srcLen)
            dst[crcPos] = ((crc ushr 24) and 0xFF).toByte()
            dst[crcPos + 1] = ((crc ushr 16) and 0xFF).toByte()
            dst[crcPos + 2] = ((crc ushr 8) and 0xFF).toByte()
            dst[crcPos + 3] = (crc and 0xFF).toByte()
        }
    }
}
