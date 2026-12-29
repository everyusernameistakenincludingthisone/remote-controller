package com.example.reticulum.protocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Official LXMF `LXStamper` implementation:
 * - HKDF-SHA256 workblock expansion (`stampWorkblock`) matching LXMF's round-salted construction.
 * - Proof-of-work generation & validation against the expanded workblock (`STAMP_SIZE = 32`).
 * - Cancellable coroutine wrapper on `Dispatchers.Default` with progress callbacks.
 * - Support for `FIELD_TICKET` exemption tokens to skip PoW for trusted peers.
 */
object LxmfStamper {

    const val STAMP_SIZE = 32
    const val WORKBLOCK_EXPAND_ROUNDS_DELIVERY = 3_000
    const val WORKBLOCK_EXPAND_ROUNDS_PEERING = 1_000
    const val WORKBLOCK_EXPAND_ROUNDS_MOBILE_SAFE = 64
    const val TICKET_EXPIRY_SEC = 21L * 24L * 3600L // 21 days per LXMF spec

    data class StampResult(
        val stamp: ByteArray,
        val value: Int,
        val rounds: Int,
    )

    /** Standard RFC 5869 HKDF-SHA256 extract + expand used by RNS & LXMF `LXStamper`. */
    fun hkdfSha256(
        ikm: ByteArray,
        salt: ByteArray,
        length: Int,
        info: ByteArray = ByteArray(0),
        mac: Mac = Mac.getInstance("HmacSHA256"),
    ): ByteArray {
        val safeSalt = if (salt.isEmpty()) ByteArray(32) else salt
        mac.init(SecretKeySpec(safeSalt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val out = ByteArrayOutputStream(length)
        var t = ByteArray(0)
        var counter = 1
        while (out.size() < length) {
            mac.reset()
            if (t.isNotEmpty()) mac.update(t)
            if (info.isNotEmpty()) mac.update(info)
            mac.update((counter and 0xFF).toByte())
            t = mac.doFinal()
            out.write(t)
            counter++
        }
        return out.toByteArray().copyOfRange(0, length)
    }

    /**
     * Expands `material` (e.g., 32-byte LXMF message ID) into a contiguous workblock
     * using HKDF-SHA256 with per-round MsgPack-encoded round salt.
     */
    fun stampWorkblock(
        material: ByteArray,
        expandRounds: Int = WORKBLOCK_EXPAND_ROUNDS_MOBILE_SAFE,
    ): ByteArray {
        val safeRounds = expandRounds.coerceAtLeast(1)
        val md = MessageDigest.getInstance("SHA-256")
        val mac = Mac.getInstance("HmacSHA256")
        val out = ByteArray(safeRounds * 256)
        var offset = 0
        for (n in 0 until safeRounds) {
            val roundBytes = MsgPackCodec.encode(n)
            md.reset()
            md.update(material)
            val salt = md.digest(roundBytes)
            val block = hkdfSha256(ikm = material, salt = salt, length = 256, mac = mac)
            block.copyInto(out, destinationOffset = offset)
            offset += 256
        }
        return out
    }

    /** Computes the achieved stamp value (number of leading zero bits of `SHA-256(workblock || stamp)`). */
    fun stampValue(workblock: ByteArray, stamp: ByteArray): Int {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(workblock)
        val digest = md.digest(stamp)
        return countLeadingZeroBits(digest)
    }

    fun isStampValid(workblock: ByteArray, stamp: ByteArray, targetCost: Int): Boolean {
        if (targetCost <= 0) return true
        if (stamp.size != STAMP_SIZE) return false
        return stampValue(workblock, stamp) >= targetCost
    }

    /**
     * Cancellable background proof-of-work stamp generator on `Dispatchers.Default`.
     * Reports progress via `onProgress(attempts)` every `progressInterval` iterations.
     */
    suspend fun generateStampAsync(
        material: ByteArray,
        targetCost: Int,
        expandRounds: Int = WORKBLOCK_EXPAND_ROUNDS_MOBILE_SAFE,
        maxAttempts: Int = 60_000,
        progressInterval: Int = 2_000,
        onProgress: ((Int) -> Unit)? = null,
    ): StampResult? = withContext(Dispatchers.Default) {
        val safeTarget = targetCost.coerceIn(0, LxmfCodec.STAMP_COST_CAP_MOBILE)
        if (safeTarget == 0) {
            return@withContext StampResult(ByteArray(STAMP_SIZE), 0, 0)
        }
        val workblock = stampWorkblock(material, expandRounds)
        val md = MessageDigest.getInstance("SHA-256")
        val candidate = ByteArray(STAMP_SIZE)
        for (i in 0 until maxAttempts) {
            if (i % 512 == 0) currentCoroutineContext().ensureActive()
            if (progressInterval > 0 && i > 0 && i % progressInterval == 0) {
                onProgress?.invoke(i)
            }
            // Deterministic counter encoding into first 8 bytes (caller can pre-seed remaining bytes)
            var v = i.toLong()
            for (b in 0..7) {
                candidate[b] = (v and 0xFF).toByte()
                v = v ushr 8
            }
            md.reset()
            md.update(workblock)
            val digest = md.digest(candidate)
            val bits = countLeadingZeroBits(digest)
            if (bits >= safeTarget) {
                return@withContext StampResult(candidate.copyOf(), bits, i + 1)
            }
        }
        null
    }

    /**
     * Encodes an LXMF `FIELD_TICKET` (`[expiresAtSec, ticketBytes]`) for contact-exemption shortcuts.
     */
    fun createTicket(
        secretBytes: ByteArray,
        nowSec: Long = System.currentTimeMillis() / 1000L,
        ttlSec: Long = TICKET_EXPIRY_SEC,
    ): Pair<Long, ByteArray> {
        val md = MessageDigest.getInstance("SHA-256")
        return (nowSec + ttlSec) to md.digest(secretBytes).copyOfRange(0, 16)
    }

    fun isTicketValid(expiresAtSec: Long, ticketBytes: ByteArray?, nowSec: Long = System.currentTimeMillis() / 1000L): Boolean =
        ticketBytes != null && ticketBytes.isNotEmpty() && expiresAtSec > nowSec

    fun countLeadingZeroBits(digest: ByteArray): Int {
        var total = 0
        for (b in digest) {
            val u = b.toInt() and 0xFF
            if (u == 0) {
                total += 8
            } else {
                var mask = 0x80
                while (mask > 0 && (u and mask) == 0) {
                    total++
                    mask = mask ushr 1
                }
                return total
            }
        }
        return total
    }
}
