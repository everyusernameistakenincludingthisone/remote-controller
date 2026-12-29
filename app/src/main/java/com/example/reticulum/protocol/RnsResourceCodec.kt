package com.example.reticulum.protocol

import java.security.MessageDigest
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Pure Kotlin Reticulum Resource wire-layer codec and reassembler.
 * Follows markqvist/Reticulum `Resource.py` sizing/windowing guidance:
 *  - `MAX_PART_SIZE` capped at `LINK_MDU` (431 bytes) so every part fits inside a single encrypted link packet.
 *  - Adaptive sliding window (`1..75`) scaled for bitrate and hop count to prevent multi-hop/LoRa queue drops.
 *  - Missing-part tracking and SHA-256 integrity verification on reassembly.
 */
object RnsResourceCodec {

    const val MAX_PART_SIZE = RnsPacketCodec.LINK_MDU
    const val WINDOW_MIN = 1
    const val WINDOW_DEFAULT = 4
    const val WINDOW_MAX = 75
    const val BASE_PREP_TIMEOUT_MS = 15_000L
    const val PER_HOP_MARGIN_MS = 4_000L

    data class ResourceAdvertisement(
        val idHex: String,
        val totalSizeBytes: Int,
        val partSize: Int,
        val partCount: Int,
        val sha256Hex: String,
        val recommendedWindow: Int,
    )

    fun recommendedWindowForBitrate(bitrateBps: Int, hops: Int = 1): Int {
        val safeBitrate = max(1, bitrateBps)
        val safeHops = max(1, hops)
        val base = when {
            safeBitrate <= 2_400 -> 2
            safeBitrate <= 19_200 -> WINDOW_DEFAULT
            safeBitrate <= 128_000 -> 12
            safeBitrate <= 1_000_000 -> 32
            else -> WINDOW_MAX
        }
        val hopAdjusted = when {
            safeHops >= 5 -> min(base, 2)
            safeHops >= 3 -> min(base, 4)
            else -> base
        }
        return hopAdjusted.coerceIn(WINDOW_MIN, WINDOW_MAX)
    }

    fun recommendedTimeoutMs(partCount: Int, bitrateBps: Int, hops: Int = 1): Long {
        val safeParts = max(1, partCount)
        val safeBitrate = max(100, bitrateBps)
        val safeHops = max(1, hops)
        val totalBits = safeParts.toLong() * MAX_PART_SIZE * 8L
        val airtimeMs = (totalBits * 1000L) / safeBitrate
        val hopBufferMs = safeHops.toLong() * PER_HOP_MARGIN_MS
        val marginMs = max(airtimeMs / 2L, 5_000L)
        return BASE_PREP_TIMEOUT_MS + airtimeMs + hopBufferMs + marginMs
    }

    fun segmentPayload(
        data: ByteArray,
        partSize: Int = MAX_PART_SIZE,
        bitrateBps: Int = 1_200,
        hops: Int = 1,
    ): Pair<ResourceAdvertisement, List<ByteArray>> {
        val safePartSize = partSize.coerceIn(16, MAX_PART_SIZE)
        val partCount = if (data.isEmpty()) 0 else ceil(data.size.toDouble() / safePartSize.toDouble()).toInt()
        val parts = ArrayList<ByteArray>(partCount)
        var offset = 0
        while (offset < data.size) {
            val end = min(offset + safePartSize, data.size)
            parts.add(data.copyOfRange(offset, end))
            offset = end
        }
        val digestHex = sha256Hex(data)
        val idHex = digestHex.take(32)
        val ad = ResourceAdvertisement(
            idHex = idHex,
            totalSizeBytes = data.size,
            partSize = safePartSize,
            partCount = parts.size,
            sha256Hex = digestHex,
            recommendedWindow = recommendedWindowForBitrate(bitrateBps, hops),
        )
        return ad to parts
    }

    class ResourceReassembler(val advertisement: ResourceAdvertisement) {
        private val parts = HashMap<Int, ByteArray>()
        private var receivedBytes = 0

        @Synchronized
        fun addPart(index: Int, bytes: ByteArray): Boolean {
            if (index < 0 || index >= advertisement.partCount) return false
            if (bytes.size > MAX_PART_SIZE || bytes.size > advertisement.partSize) return false
            if (parts.containsKey(index)) return false
            parts[index] = bytes.copyOf()
            receivedBytes += bytes.size
            return true
        }

        @Synchronized
        fun missingPartIndices(): List<Int> {
            val missing = ArrayList<Int>()
            for (i in 0 until advertisement.partCount) {
                if (!parts.containsKey(i)) missing.add(i)
            }
            return missing
        }

        @Synchronized
        fun progress(): Float {
            if (advertisement.partCount == 0) return 1f
            return (parts.size.toFloat() / advertisement.partCount.toFloat()).coerceIn(0f, 1f)
        }

        @Synchronized
        fun isComplete(): Boolean = parts.size == advertisement.partCount

        @Synchronized
        fun receivedByteCount(): Int = receivedBytes

        @Synchronized
        fun assembleAndVerify(): ByteArray? {
            if (!isComplete()) return null
            if (advertisement.totalSizeBytes == 0 && advertisement.partCount == 0) {
                return if (sha256Hex(ByteArray(0)).equals(advertisement.sha256Hex, ignoreCase = true)) ByteArray(0) else null
            }
            val total = parts.values.sumOf { it.size }
            if (total != advertisement.totalSizeBytes) return null
            val out = ByteArray(total)
            var cursor = 0
            for (i in 0 until advertisement.partCount) {
                val chunk = parts[i] ?: return null
                System.arraycopy(chunk, 0, out, cursor, chunk.size)
                cursor += chunk.size
            }
            val digest = sha256Hex(out)
            return if (digest.equals(advertisement.sha256Hex, ignoreCase = true)) out else null
        }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(HEX_CHARS[(b.toInt() ushr 4) and 0x0F])
            sb.append(HEX_CHARS[b.toInt() and 0x0F])
        }
        return sb.toString()
    }

    private const val HEX_CHARS = "0123456789abcdef"
}
