package com.example.reticulum.protocol

/**
 * Initiator-side `RNS/Link.py` session state machine for encrypted Reticulum Links
 * (required by real NomadNet nodes to accept `CTX_REQUEST` and return `CTX_RESPONSE`).
 */
class RnsLinkSession(
    val destHash: ByteArray,
    val ephX25519Priv: ByteArray,
    val ephX25519Pub: ByteArray,
    val ephEd25519Seed: ByteArray,
    val ephEd25519Pub: ByteArray,
    val linkId: ByteArray,
    val mode: Int = RnsPacketCodec.LINK_MODE_AES256_CBC,
    val mtu: Int = RnsPacketCodec.DEFAULT_MTU,
    val initiatedAtMs: Long = System.currentTimeMillis(),
) {
    enum class State { PENDING, ACTIVE, CLOSED }

    val destHex: String = RnsPacketCodec.destHashToHex(destHash)
    val linkIdHex: String = RnsPacketCodec.destHashToHex(linkId)

    @Volatile var state: State = State.PENDING
        private set

    @Volatile var rttSeconds: Double? = null
        private set

    @Volatile var negotiatedMtu: Int = mtu
        private set

    @Volatile var negotiatedMode: Int = mode
        private set

    @Volatile var sentOnWire: Boolean = false

    private var signingKey: ByteArray? = null
    private var encryptionKey: ByteArray? = null

    fun isExpired(nowMs: Long = System.currentTimeMillis(), timeoutMs: Long = ESTABLISH_TIMEOUT_MS): Boolean =
        state == State.PENDING && (nowMs - initiatedAtMs) > timeoutMs

    /**
     * Validates an incoming `CTX_LRPROOF` packet, derives session keys via X25519 + HKDF-SHA256,
     * marks the link `ACTIVE`, and returns the encrypted `CTX_LRRTT` packet to transmit.
     *
     * When [peerIdentityPub64] (`X25519(32) || Ed25519(32)`) is known from the destination's announce,
     * the Ed25519 signature inside `LRPROOF` is strictly verified before accepting the proof.
     */
    @Synchronized
    fun handleLrProof(
        proofData: ByteArray,
        peerIdentityPub64: ByteArray? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): RnsPacketCodec.RnsPacket? {
        if (state != State.PENDING) return null
        val proof = RnsPacketCodec.decodeLrProofPayload(proofData) ?: return null
        val peerEphX25519Pub = if (proof.ephemeralPublicKey.size >= 32) {
            proof.ephemeralPublicKey.copyOfRange(0, 32)
        } else return null

        val sigMode = proof.signalling?.mode ?: mode
        val sigMtu = proof.signalling?.mtu ?: mtu
        val trailer = proof.signalling?.let { RnsPacketCodec.packLinkSignalling(it.mtu, it.mode) }

        if (peerIdentityPub64 != null && peerIdentityPub64.size == 64) {
            val peerEd25519Pub = peerIdentityPub64.copyOfRange(32, 64)
            val responderPub64 = ByteArray(64).apply {
                peerEphX25519Pub.copyInto(this, 0)
                peerEd25519Pub.copyInto(this, 32)
            }
            val signedData = RnsPacketCodec.buildLrProofSignedData(linkId, responderPub64, trailer)
            if (!RnsLinkCrypto.verifyEd25519(signedData, proof.signature, peerEd25519Pub)) {
                return null
            }
        }

        val sharedSecret = runCatching {
            RnsLinkCrypto.x25519(ephX25519Priv, peerEphX25519Pub)
        }.getOrNull() ?: return null
        // Reject low-order all-zero shared secret per RFC 7748 Section 6.1
        if (sharedSecret.all { it == 0.toByte() }) return null

        val keySize = if (sigMode == RnsPacketCodec.LINK_MODE_AES128_CBC) 16 else 32
        val derived = RnsLinkCrypto.hkdfSha256(
            length = keySize * 2,
            ikm = sharedSecret,
            salt = linkId,
            context = null,
        )
        val sk = derived.copyOfRange(0, keySize)
        val ek = derived.copyOfRange(keySize, keySize * 2)

        val rtt = ((nowMs - initiatedAtMs).coerceAtLeast(1L)) / 1000.0
        val rttPayload = MsgPackCodec.encode(rtt)
        val encrypted = runCatching { RnsLinkCrypto.encryptToken(rttPayload, sk, ek) }.getOrNull() ?: return null

        signingKey = sk
        encryptionKey = ek
        negotiatedMode = sigMode
        negotiatedMtu = minOf(mtu, sigMtu)
        rttSeconds = rtt
        state = State.ACTIVE

        return RnsPacketCodec.RnsPacket(
            destinationType = RnsPacketCodec.DEST_LINK,
            packetType = RnsPacketCodec.PKT_DATA,
            destinationHash = linkId.copyOf(),
            context = RnsPacketCodec.CTX_LRRTT,
            data = encrypted,
        )
    }

    @Synchronized
    fun encrypt(plaintext: ByteArray): ByteArray? {
        val sk = signingKey ?: return null
        val ek = encryptionKey ?: return null
        return runCatching { RnsLinkCrypto.encryptToken(plaintext, sk, ek) }.getOrNull()
    }

    @Synchronized
    fun decrypt(token: ByteArray): ByteArray? {
        val sk = signingKey ?: return null
        val ek = encryptionKey ?: return null
        return RnsLinkCrypto.decryptToken(token, sk, ek)
    }

    /**
     * Builds an encrypted `CTX_REQUEST` packet matching `RNS/Link.py:request(path, data)`:
     * plaintext = MsgPack `[timestampSeconds, truncatedSha256(path), data]`.
     * Returns `(requestId16, packet)` so responses can be correlated 1:1.
     */
    @Synchronized
    fun buildEncryptedRequest(
        path: String,
        data: Map<String, String>? = null,
        timestampSec: Double = System.currentTimeMillis() / 1000.0,
    ): Pair<ByteArray, RnsPacketCodec.RnsPacket>? {
        if (state != State.ACTIVE) return null
        val pathHash = RnsLinkCrypto.truncatedHash(path.toByteArray(Charsets.UTF_8))
        val packed = MsgPackCodec.encode(listOf<Any?>(timestampSec, pathHash, data?.takeIf { it.isNotEmpty() }))
        val token = encrypt(packed) ?: return null
        val packet = RnsPacketCodec.RnsPacket(
            destinationType = RnsPacketCodec.DEST_LINK,
            packetType = RnsPacketCodec.PKT_DATA,
            destinationHash = linkId.copyOf(),
            context = RnsPacketCodec.CTX_REQUEST,
            data = token,
        )
        val requestId = RnsLinkCrypto.truncatedHash(packet.hashablePart())
        return requestId to packet
    }

    /**
     * Decrypts a `CTX_RESPONSE` payload received over this link.
     * Returns `(requestId, decodedUtf8Text)` for valid Micron/string/bytes responses.
     */
    fun decryptResponse(token: ByteArray): Pair<ByteArray?, String?>? {
        val plain = decrypt(token) ?: return null
        val decoded = runCatching { MsgPackCodec.decode(plain) }.getOrNull()
        return when (decoded) {
            is List<*> -> {
                val reqId = decoded.getOrNull(0) as? ByteArray
                val body = when (val raw = decoded.getOrNull(1)) {
                    is ByteArray -> String(raw, Charsets.UTF_8)
                    is String -> raw
                    else -> null
                }
                reqId to body?.takeIf { it.isNotBlank() && '\u0000' !in it }
            }
            is ByteArray -> null to String(decoded, Charsets.UTF_8).takeIf { it.isNotBlank() && '\u0000' !in it }
            is String -> null to decoded.takeIf { it.isNotBlank() && '\u0000' !in it }
            else -> null
        }
    }

    /** Builds an encrypted `CTX_LINKIDENTIFY` packet proving the initiator's identity over this active link. */
    @Synchronized
    fun buildEncryptedIdentify(
        identityPubKey64: ByteArray,
        signer: (ByteArray) -> ByteArray?,
    ): RnsPacketCodec.RnsPacket? {
        if (state != State.ACTIVE) return null
        val plain = RnsPacketCodec.encodeLinkIdentifyPayload(linkId, identityPubKey64, signer)
        val token = encrypt(plain) ?: return null
        return RnsPacketCodec.RnsPacket(
            destinationType = RnsPacketCodec.DEST_LINK,
            packetType = RnsPacketCodec.PKT_DATA,
            destinationHash = linkId.copyOf(),
            context = RnsPacketCodec.CTX_LINKIDENTIFY,
            data = token,
        )
    }

    fun buildKeepalivePacket(): RnsPacketCodec.RnsPacket =
        RnsPacketCodec.buildKeepalivePacket(linkId.copyOf())

    @Synchronized
    fun buildClosePacket(): RnsPacketCodec.RnsPacket? {
        val token = encrypt(linkId.copyOf()) ?: return null
        state = State.CLOSED
        return RnsPacketCodec.RnsPacket(
            destinationType = RnsPacketCodec.DEST_LINK,
            packetType = RnsPacketCodec.PKT_DATA,
            destinationHash = linkId.copyOf(),
            context = RnsPacketCodec.CTX_LINKCLOSE,
            data = token,
        )
    }

    @Synchronized
    fun close() {
        state = State.CLOSED
        signingKey?.fill(0)
        encryptionKey?.fill(0)
        ephX25519Priv.fill(0)
        ephEd25519Seed.fill(0)
        signingKey = null
        encryptionKey = null
    }

    companion object {
        const val ESTABLISH_TIMEOUT_MS: Long = 15_000L
        /**
         * Canonical `RNS/Link.py:link_id_from_lr_packet`:
         * computes `truncated_hash(hashable_part_without_signalling_bytes)`.
         */
        fun computeLinkIdFromLrPacket(packet: RnsPacketCodec.RnsPacket): ByteArray {
            val hashable = packet.hashablePart()
            val trimmed = if (packet.data.size > RnsPacketCodec.LINK_EC_PUB_BYTES) {
                val extra = packet.data.size - RnsPacketCodec.LINK_EC_PUB_BYTES
                hashable.copyOfRange(0, (hashable.size - extra).coerceAtLeast(0))
            } else {
                hashable
            }
            return RnsLinkCrypto.truncatedHash(trimmed)
        }

        /** Creates a new pending link session and its canonical outbound `PKT_LINKREQUEST` packet. */
        fun initiate(
            destHash: ByteArray,
            mode: Int = RnsPacketCodec.LINK_MODE_AES256_CBC,
            mtu: Int = RnsPacketCodec.DEFAULT_MTU,
            nowMs: Long = System.currentTimeMillis(),
        ): Pair<RnsLinkSession, RnsPacketCodec.RnsPacket> {
            val dest16 = if (destHash.size == RnsPacketCodec.TRUNCATED_HASH_BYTES) destHash.copyOf()
            else ByteArray(RnsPacketCodec.TRUNCATED_HASH_BYTES).also { destHash.copyInto(it, 0, 0, minOf(destHash.size, it.size)) }
            val (ephXPriv, ephXPub) = RnsLinkCrypto.generateX25519KeyPair()
            val ephEdSeed = RnsLinkCrypto.generateEd25519Seed()
            val ephEdPub = RnsLinkCrypto.ed25519PublicFromSeed(ephEdSeed)
            val combinedPub = ephXPub + ephEdPub
            val payload = RnsPacketCodec.buildLinkRequestPayload(combinedPub, mtu = mtu, mode = mode)
            val lrPacket = RnsPacketCodec.RnsPacket(
                destinationType = RnsPacketCodec.DEST_SINGLE,
                packetType = RnsPacketCodec.PKT_LINKREQUEST,
                destinationHash = dest16,
                context = RnsPacketCodec.CTX_NONE,
                data = payload,
            )
            val linkId = computeLinkIdFromLrPacket(lrPacket)
            val session = RnsLinkSession(
                destHash = dest16,
                ephX25519Priv = ephXPriv,
                ephX25519Pub = ephXPub,
                ephEd25519Seed = ephEdSeed,
                ephEd25519Pub = ephEdPub,
                linkId = linkId,
                mode = mode,
                mtu = mtu,
                initiatedAtMs = nowMs,
            )
            return session to lrPacket
        }
    }
}
