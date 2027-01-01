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

    // Canonical RNS/Resource.py wire constants
    const val MAPHASH_LEN = 4
    const val RANDOM_HASH_SIZE = 4
    const val HASHMAP_IS_NOT_EXHAUSTED: Byte = 0x00
    const val HASHMAP_IS_EXHAUSTED: Byte = 0xFF.toByte()
    const val FLAG_ENCRYPTED = 0x01
    const val FLAG_COMPRESSED = 0x02
    const val FLAG_SPLIT = 0x04
    const val FLAG_REQUEST = 0x08
    const val FLAG_RESPONSE = 0x10
    const val FLAG_METADATA = 0x20

    data class CanonicalResourceAdv(
        val transferSize: Int,
        val totalDataSize: Int,
        val partCount: Int,
        val resourceHash: ByteArray,
        val randomHash: ByteArray,
        val originalHash: ByteArray,
        val hashmapBytes: ByteArray,
        val flags: Int,
        val requestId: ByteArray? = null,
        val segmentIndex: Int = 1,
        val totalSegments: Int = 1,
    ) {
        val isEncrypted: Boolean get() = (flags and FLAG_ENCRYPTED) != 0
        val isCompressed: Boolean get() = (flags and FLAG_COMPRESSED) != 0
        val isResponse: Boolean get() = (flags and FLAG_RESPONSE) != 0
        val idHex: String get() = toHex(resourceHash).take(32)
    }

    /** Parses a real `RNS/Resource.py` MsgPack `RESOURCE_ADV` dictionary (`t`,`d`,`n`,`h`,`r`,`o`,`m`,`f`,`q`). */
    fun parseCanonicalAdv(data: ByteArray): CanonicalResourceAdv? {
        val map = runCatching { MsgPackCodec.decode(data) }.getOrNull() as? Map<*, *> ?: return null
        val t = (map["t"] as? Number)?.toInt() ?: return null
        val d = (map["d"] as? Number)?.toInt() ?: t
        val n = (map["n"] as? Number)?.toInt() ?: return null
        val h = map["h"] as? ByteArray ?: return null
        val r = map["r"] as? ByteArray ?: return null
        val m = map["m"] as? ByteArray ?: return null
        if (t < 0 || d < 0 || n !in 1..40_000 || h.size != 32 || r.size != RANDOM_HASH_SIZE) return null
        if (m.size % MAPHASH_LEN != 0) return null
        val o = (map["o"] as? ByteArray)?.takeIf { it.size == 32 } ?: h
        val f = (map["f"] as? Number)?.toInt() ?: 0
        val q = (map["q"] as? ByteArray)?.takeIf { it.isNotEmpty() }
        val segIdx = (map["i"] as? Number)?.toInt() ?: 1
        val totalSeg = (map["l"] as? Number)?.toInt() ?: 1
        return CanonicalResourceAdv(
            transferSize = t,
            totalDataSize = d,
            partCount = n,
            resourceHash = h.copyOf(),
            randomHash = r.copyOf(),
            originalHash = o.copyOf(),
            hashmapBytes = m.copyOf(),
            flags = f,
            requestId = q?.copyOf(),
            segmentIndex = segIdx,
            totalSegments = totalSeg,
        )
    }

    /**
     * Canonical `RNS/Resource.py` receiver:
     * - Builds `CTX_RESOURCE_REQ` packets requesting missing 4-byte `map_hash` parts
     * - Matches incoming raw `CTX_RESOURCE` parts via `SHA-256(part + randomHash)[0..4]`
     * - Builds `CTX_RESOURCE_PRF` (`resourceHash(32) + SHA-256(plaintext + resourceHash)(32)`) on completion
     */
    class CanonicalResourceReceiver(val adv: CanonicalResourceAdv) {
        private val mapHashes: MutableList<ByteArray> = ArrayList(adv.partCount)
        private val indexByHashHex = HashMap<String, MutableList<Int>>()
        private val parts = HashMap<Int, ByteArray>()
        private var receivedBytes = 0

        init {
            val count = adv.hashmapBytes.size / MAPHASH_LEN
            for (i in 0 until count) {
                val mh = adv.hashmapBytes.copyOfRange(i * MAPHASH_LEN, (i + 1) * MAPHASH_LEN)
                appendMapHash(mh)
            }
        }

        private fun appendMapHash(mh: ByteArray) {
            val idx = mapHashes.size
            mapHashes.add(mh)
            val key = toHex(mh)
            indexByHashHex.getOrPut(key) { mutableListOf() }.add(idx)
        }

        @Synchronized
        fun applyHashmapUpdate(data: ByteArray): Boolean {
            val list = runCatching { MsgPackCodec.decode(data) }.getOrNull() as? List<*> ?: return false
            val resHash = list.getOrNull(0) as? ByteArray ?: return false
            if (!resHash.contentEquals(adv.resourceHash)) return false
            val payload = runCatching { MsgPackCodec.decode(list.getOrNull(1) as? ByteArray ?: return false) }.getOrNull() as? List<*> ?: return false
            val segmentStart = (payload.getOrNull(0) as? Number)?.toInt() ?: return false
            val rawMap = payload.getOrNull(1) as? ByteArray ?: return false
            if (rawMap.size % MAPHASH_LEN != 0) return false
            if (segmentStart == mapHashes.size) {
                val count = rawMap.size / MAPHASH_LEN
                for (i in 0 until count) {
                    appendMapHash(rawMap.copyOfRange(i * MAPHASH_LEN, (i + 1) * MAPHASH_LEN))
                }
            }
            return true
        }

        @Synchronized
        fun addRawPart(partBytes: ByteArray): Boolean {
            val mh = computeMapHash(partBytes, adv.randomHash)
            val candidates = indexByHashHex[toHex(mh)] ?: return false
            val targetIdx = candidates.firstOrNull { !parts.containsKey(it) } ?: return false
            parts[targetIdx] = partBytes.copyOf()
            receivedBytes += partBytes.size
            return true
        }

        @Synchronized
        fun receivedPartCount(): Int = parts.size

        @Synchronized
        fun receivedByteCount(): Int = receivedBytes

        @Synchronized
        fun isComplete(): Boolean = parts.size >= adv.partCount

        @Synchronized
        fun hasMissingKnownHashes(): Boolean =
            (0 until min(adv.partCount, mapHashes.size)).any { !parts.containsKey(it) }

        @Synchronized
        fun buildNextRequestPacket(linkId: ByteArray, window: Int = WINDOW_DEFAULT): RnsPacketCodec.RnsPacket? {
            if (isComplete()) return null
            val safeWindow = window.coerceIn(WINDOW_MIN, WINDOW_MAX)
            val missing = ArrayList<ByteArray>(safeWindow)
            for (i in 0 until min(adv.partCount, mapHashes.size)) {
                if (!parts.containsKey(i)) {
                    missing.add(mapHashes[i])
                    if (missing.size >= safeWindow) break
                }
            }
            val exhausted = mapHashes.size < adv.partCount && missing.isEmpty()
            if (!exhausted && missing.isEmpty()) return null
            val out = java.io.ByteArrayOutputStream(1 + 4 + 32 + missing.size * MAPHASH_LEN)
            if (exhausted) {
                out.write(HASHMAP_IS_EXHAUSTED.toInt() and 0xFF)
                val last = mapHashes.lastOrNull() ?: ByteArray(MAPHASH_LEN)
                out.write(last)
            } else {
                out.write(HASHMAP_IS_NOT_EXHAUSTED.toInt() and 0xFF)
            }
            out.write(adv.resourceHash)
            missing.forEach { out.write(it) }
            return RnsPacketCodec.RnsPacket(
                destinationType = RnsPacketCodec.DEST_LINK,
                packetType = RnsPacketCodec.PKT_DATA,
                destinationHash = linkId.copyOf(),
                context = RnsPacketCodec.CTX_RESOURCE_REQ,
                data = out.toByteArray(),
            )
        }

        @Synchronized
        fun assembleIfComplete(): ByteArray? {
            if (!isComplete()) return null
            val total = (0 until adv.partCount).sumOf { parts[it]?.size ?: return null }
            val out = ByteArray(total)
            var cursor = 0
            for (i in 0 until adv.partCount) {
                val chunk = parts[i] ?: return null
                System.arraycopy(chunk, 0, out, cursor, chunk.size)
                cursor += chunk.size
            }
            return out
        }

        /** Builds canonical `CTX_RESOURCE_PRF`: `resourceHash(32B) || SHA-256(plaintext || resourceHash)(32B)`. */
        fun buildProofPacket(linkId: ByteArray, plaintext: ByteArray): RnsPacketCodec.RnsPacket {
            val md = MessageDigest.getInstance("SHA-256")
            md.update(plaintext)
            md.update(adv.resourceHash)
            val proof = ByteArray(64)
            adv.resourceHash.copyInto(proof, 0)
            md.digest().copyInto(proof, 32)
            return RnsPacketCodec.RnsPacket(
                destinationType = RnsPacketCodec.DEST_LINK,
                packetType = RnsPacketCodec.PKT_PROOF,
                destinationHash = linkId.copyOf(),
                context = RnsPacketCodec.CTX_RESOURCE_PRF,
                data = proof,
            )
        }
    }

    fun computeMapHash(partData: ByteArray, randomHash: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(partData)
        md.update(randomHash)
        return md.digest().copyOfRange(0, MAPHASH_LEN)
    }

    private fun toHex(digest: ByteArray): String {
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(HEX_CHARS[(b.toInt() ushr 4) and 0x0F])
            sb.append(HEX_CHARS[b.toInt() and 0x0F])
        }
        return sb.toString()
    }

    private fun sha256Hex(bytes: ByteArray): String = toHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private const val HEX_CHARS = "0123456789abcdef"
}
