package com.example.reticulum.protocol

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Official Reticulum Network Stack (RNS) wire-level packet codec.
 *
 * Header format:
 *   Byte 0 (flags):
 *     bits 7..6 = IFAC flag (0 or 1)
 *     bit  6    = header_type (0 = HEADER_1, 1 = HEADER_2) — spec layout:
 *                 bit 7: ifac (0x80), bit 6: header_type (0x40), bit 5: context_flag (0x20),
 *                 bit 4: propagation_type (0x10), bits 3..2: dest_type (0x0C), bits 1..0: packet_type (0x03)
 *   Byte 1: hops (unsigned 8-bit)
 *   HEADER_1: 16-byte destination_hash + 1-byte context + payload
 *   HEADER_2: 16-byte transport_id + 16-byte destination_hash + 1-byte context + payload
 */
object RnsPacketCodec {

    const val HEADER_1 = 0x00
    const val HEADER_2 = 0x01

    const val PROP_BROADCAST = 0x00
    const val PROP_TRANSPORT = 0x01

    const val DEST_SINGLE = 0x00
    const val DEST_GROUP = 0x01
    const val DEST_PLAIN = 0x02
    const val DEST_LINK = 0x03

    const val PKT_DATA = 0x00
    const val PKT_ANNOUNCE = 0x01
    const val PKT_LINKREQUEST = 0x02
    const val PKT_PROOF = 0x03

    const val CTX_NONE = 0x00
    const val CTX_RESOURCE = 0x01
    const val CTX_COMMAND = 0x05
    const val CTX_KEEPALIVE = 0xFA
    const val CTX_LINKIDENTIFY = 0xFB

    const val TRUNCATED_HASH_BYTES = 16
    const val SIGNATURE_BYTES = 64
    const val PUBLIC_KEY_BYTES = 64 // X25519(32) + Ed25519(32) in canonical RNS, or padded

    data class RnsPacket(
        val ifac: Boolean = false,
        val headerType: Int = HEADER_1,
        val contextFlag: Boolean = false,
        val propagationType: Int = PROP_BROADCAST,
        val destinationType: Int = DEST_SINGLE,
        val packetType: Int = PKT_DATA,
        val hops: Int = 0,
        val transportId: ByteArray? = null,
        val destinationHash: ByteArray,
        val context: Int = CTX_NONE,
        val data: ByteArray,
    ) {
        init {
            require(destinationHash.size == TRUNCATED_HASH_BYTES) { "destinationHash must be 16 bytes" }
            if (headerType == HEADER_2) {
                require(transportId != null && transportId.size == TRUNCATED_HASH_BYTES) {
                    "HEADER_2 requires a 16-byte transportId"
                }
            }
        }

        fun packFlags(): Int =
            ((if (ifac) 1 else 0) shl 7) or
                ((headerType and 0x01) shl 6) or
                ((if (contextFlag) 1 else 0) shl 5) or
                ((propagationType and 0x01) shl 4) or
                ((destinationType and 0x03) shl 2) or
                (packetType and 0x03)

        fun packetHashHex(): String {
            val md = MessageDigest.getInstance("SHA-256")
            md.update((packFlags() and 0x0F).toByte())
            md.update(destinationHash)
            md.update((context and 0xFF).toByte())
            md.update(data)
            return RnsIdentityCrypto.toHex(md.digest())
        }
    }

    data class AnnouncePayload(
        val publicKey: ByteArray,
        val nameHash: ByteArray,
        val randomHash: ByteArray,
        val signature: ByteArray,
        val appData: ByteArray,
    )

    fun encode(packet: RnsPacket): ByteArray {
        val out = ByteArrayOutputStream(2 + 32 + 1 + packet.data.size)
        out.write(packet.packFlags())
        out.write(packet.hops.coerceIn(0, 255))
        if (packet.headerType == HEADER_2 && packet.transportId != null) {
            out.write(packet.transportId)
        }
        out.write(packet.destinationHash)
        out.write(packet.context and 0xFF)
        out.write(packet.data)
        return out.toByteArray()
    }

    fun decode(raw: ByteArray): RnsPacket? {
        if (raw.size < 2 + TRUNCATED_HASH_BYTES + 1) return null
        val flags = raw[0].toInt() and 0xFF
        val ifac = (flags and 0x80) != 0
        val headerType = (flags ushr 6) and 0x01
        val contextFlag = (flags and 0x20) != 0
        val propagationType = (flags ushr 4) and 0x01
        val destType = (flags ushr 2) and 0x03
        val packetType = flags and 0x03
        val hops = raw[1].toInt() and 0xFF

        var pos = 2
        val transportId = if (headerType == HEADER_2) {
            if (raw.size < pos + TRUNCATED_HASH_BYTES * 2 + 1) return null
            raw.copyOfRange(pos, pos + TRUNCATED_HASH_BYTES).also { pos += TRUNCATED_HASH_BYTES }
        } else null

        val destHash = raw.copyOfRange(pos, pos + TRUNCATED_HASH_BYTES)
        pos += TRUNCATED_HASH_BYTES
        val context = raw[pos].toInt() and 0xFF
        pos += 1
        val data = raw.copyOfRange(pos, raw.size)

        return RnsPacket(
            ifac = ifac,
            headerType = headerType,
            contextFlag = contextFlag,
            propagationType = propagationType,
            destinationType = destType,
            packetType = packetType,
            hops = hops,
            transportId = transportId,
            destinationHash = destHash,
            context = context,
            data = data,
        )
    }

    private val nameHashCache = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    /** Computes the 10-byte RNS aspect name hash: `SHA-256(fullAspectName)[0..10]` (cached). */
    fun computeNameHash(aspectName: String): ByteArray =
        nameHashCache.getOrPut(aspectName) {
            MessageDigest.getInstance("SHA-256")
                .digest(aspectName.toByteArray(Charsets.UTF_8))
                .copyOfRange(0, 10)
        }.copyOf()

    /** Matches a 10-byte announce `nameHash` against a known list of canonical Reticulum aspects. */
    fun resolveAspectFromNameHash(nameHash: ByteArray, knownAspects: Iterable<String>): String? {
        if (nameHash.size != 10) return null
        for (aspect in knownAspects) {
            val expected = nameHashCache.getOrPut(aspect) {
                MessageDigest.getInstance("SHA-256")
                    .digest(aspect.toByteArray(Charsets.UTF_8))
                    .copyOfRange(0, 10)
            }
            if (nameHash.contentEquals(expected)) return aspect
        }
        return null
    }

    /** Builds a canonical RNS Announce packet payload: pubKey(64) + nameHash(10) + randomHash(10) + sig(64) + appData. */
    fun encodeAnnouncePayload(
        publicKeyBytes: ByteArray,
        aspectName: String,
        appData: ByteArray,
        signer: (ByteArray) -> ByteArray?,
        randomHash: ByteArray = generateRandomHash10(),
    ): ByteArray {
        val pub64 = fitFixedBytes(publicKeyBytes, PUBLIC_KEY_BYTES)
        val nameHash = computeNameHash(aspectName)
        val rand10 = fitFixedBytes(randomHash, 10)
        val signedBody = ByteArrayOutputStream(pub64.size + nameHash.size + rand10.size + appData.size).apply {
            write(pub64)
            write(nameHash)
            write(rand10)
            write(appData)
        }.toByteArray()
        val rawSig = signer(signedBody) ?: ByteArray(SIGNATURE_BYTES)
        val sig64 = fitFixedBytes(rawSig, SIGNATURE_BYTES)

        return ByteArrayOutputStream(PUBLIC_KEY_BYTES + 10 + 10 + SIGNATURE_BYTES + appData.size).apply {
            write(pub64)
            write(nameHash)
            write(rand10)
            write(sig64)
            write(appData)
        }.toByteArray()
    }

    fun decodeAnnouncePayload(data: ByteArray): AnnouncePayload? {
        val minLen = PUBLIC_KEY_BYTES + 10 + 10 + SIGNATURE_BYTES
        if (data.size < minLen) return null
        val pubKey = data.copyOfRange(0, PUBLIC_KEY_BYTES)
        val nameHash = data.copyOfRange(PUBLIC_KEY_BYTES, PUBLIC_KEY_BYTES + 10)
        val randomHash = data.copyOfRange(PUBLIC_KEY_BYTES + 10, PUBLIC_KEY_BYTES + 20)
        val sig = data.copyOfRange(PUBLIC_KEY_BYTES + 20, minLen)
        val appData = data.copyOfRange(minLen, data.size)
        return AnnouncePayload(pubKey, nameHash, randomHash, sig, appData)
    }

    /** Encodes a display-name Announce app_data using standard MsgPack `[nameBytes, null]` format. */
    fun encodeDisplayNameAppData(displayName: String): ByteArray =
        MsgPackCodec.encode(listOf(displayName.toByteArray(Charsets.UTF_8), null))

    fun decodeDisplayNameAppData(appData: ByteArray): String? {
        if (appData.isEmpty()) return null
        // Try LXMF MsgPack [displayNameBytes, stampCost] first, fallback to UTF-8 text
        val decoded = runCatching { MsgPackCodec.decode(appData) }.getOrNull()
        if (decoded is List<*> && decoded.isNotEmpty()) {
            val first = decoded[0]
            if (first is ByteArray) return String(first, Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }
            if (first is String) return first.trim().takeIf { it.isNotEmpty() }
        }
        return runCatching { String(appData, Charsets.UTF_8).trim() }.getOrNull()?.takeIf { it.isNotEmpty() && it.all { c -> c >= ' ' || c == '\t' } }
    }

    fun hexToDestHash(hex: String): ByteArray {
        val clean = hex.trim().lowercase().filter { it in '0'..'9' || it in 'a'..'f' }
        val padded = clean.padEnd(TRUNCATED_HASH_BYTES * 2, '0').take(TRUNCATED_HASH_BYTES * 2)
        return ByteArray(TRUNCATED_HASH_BYTES) { i ->
            padded.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    fun destHashToHex(hash: ByteArray): String = RnsIdentityCrypto.toHex(hash)

    fun generateRandomHash10(): ByteArray {
        val out = ByteArray(10)
        SecureRandom().nextBytes(out)
        val ts = (System.currentTimeMillis() / 1000L)
        out[5] = ((ts ushr 32) and 0xFF).toByte()
        out[6] = ((ts ushr 24) and 0xFF).toByte()
        out[7] = ((ts ushr 16) and 0xFF).toByte()
        out[8] = ((ts ushr 8) and 0xFF).toByte()
        out[9] = (ts and 0xFF).toByte()
        return out
    }

    fun buildKeepalivePacket(destHash: ByteArray): RnsPacket = RnsPacket(
        headerType = HEADER_1,
        destinationType = DEST_LINK,
        packetType = PKT_DATA,
        hops = 0,
        destinationHash = destHash,
        context = CTX_KEEPALIVE,
        data = byteArrayOf(0xFF.toByte()),
    )

    data class LinkIdentifyPayload(
        val publicKey: ByteArray,
        val signature: ByteArray,
    )

    /**
     * Canonical Reticulum `link.identify(identity)` proof payload:
     * `publicKey(64B) + signature(64B)` signing `linkId(16B) + publicKey(64B)`.
     */
    fun encodeLinkIdentifyPayload(
        linkId: ByteArray,
        publicKeyBytes: ByteArray,
        signer: (ByteArray) -> ByteArray?,
    ): ByteArray {
        val link16 = fitFixedBytes(linkId, TRUNCATED_HASH_BYTES)
        val pub64 = fitFixedBytes(publicKeyBytes, PUBLIC_KEY_BYTES)
        val signedData = ByteArrayOutputStream(link16.size + pub64.size).apply {
            write(link16)
            write(pub64)
        }.toByteArray()
        val sig64 = fitFixedBytes(signer(signedData) ?: ByteArray(SIGNATURE_BYTES), SIGNATURE_BYTES)
        return ByteArrayOutputStream(PUBLIC_KEY_BYTES + SIGNATURE_BYTES).apply {
            write(pub64)
            write(sig64)
        }.toByteArray()
    }

    fun decodeLinkIdentifyPayload(data: ByteArray): LinkIdentifyPayload? {
        if (data.size < PUBLIC_KEY_BYTES + SIGNATURE_BYTES) return null
        return LinkIdentifyPayload(
            publicKey = data.copyOfRange(0, PUBLIC_KEY_BYTES),
            signature = data.copyOfRange(PUBLIC_KEY_BYTES, PUBLIC_KEY_BYTES + SIGNATURE_BYTES),
        )
    }

    private fun fitFixedBytes(src: ByteArray, size: Int): ByteArray =
        if (src.size == size) src else if (src.size > size) src.copyOfRange(0, size) else ByteArray(size).also { src.copyInto(it) }
}
