package com.example.reticulum.protocol

import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure-Kotlin Reticulum forward-secrecy ratchet store implementing `RNS/Identity.py`
 * and `RNS/Destination.py` constants and lifecycle:
 *   - `RATCHET_INTERVAL_SEC = 1800` (30 minutes minimum between outbound key rotations)
 *   - `RATCHET_COUNT = 512` (maximum retained outbound ratchets per destination)
 *   - `RATCHET_EXPIRY_SEC = 2_592_000` (30 days retention for received peer ratchets)
 */
class RnsRatchetStore(
    private val maxPeerEntries: Int = 512,
    private val maxOutboundHistory: Int = RATCHET_COUNT,
) {
    companion object {
        const val RATCHET_BYTES = RnsPacketCodec.RATCHET_BYTES // 32 bytes
        const val RATCHET_INTERVAL_SEC = 1_800L // 30 minutes
        const val RATCHET_COUNT = 512
        const val RATCHET_EXPIRY_SEC = 2_592_000L // 30 days
        private val JSON_ENTRY_REGEX = Regex(
            """"dest"\s*:\s*"([0-9a-fA-F]+)"\s*,\s*"ratchet"\s*:\s*"([0-9a-fA-F]{64})"\s*,\s*"ts"\s*:\s*(\d+)""",
        )
    }

    data class PeerRatchet(
        val destinationHex: String,
        val publicKeyBytes: ByteArray,
        val receivedAtSec: Long,
    ) {
        fun isExpired(nowSec: Long = System.currentTimeMillis() / 1000L): Boolean =
            (nowSec - receivedAtSec) >= RATCHET_EXPIRY_SEC
    }

    data class OutboundRatchet(
        val publicKeyBytes: ByteArray,
        val createdAtSec: Long,
    )

    private val peerRatchets = ConcurrentHashMap<String, PeerRatchet>()
    private val outboundRatchets = ConcurrentHashMap<String, ArrayDeque<OutboundRatchet>>()
    private val rng = SecureRandom()

    /** Remembers a peer's 32-byte public ratchet received in an announce (`contextFlag = true`). */
    fun remember(
        destinationHex: String,
        ratchetPublicKey: ByteArray,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ): Boolean {
        val key = destinationHex.trim().lowercase()
        if (key.isEmpty() || ratchetPublicKey.size != RATCHET_BYTES) return false
        peerRatchets[key] = PeerRatchet(key, ratchetPublicKey.copyOf(), nowSec)
        if (peerRatchets.size > maxPeerEntries) {
            pruneExpired(nowSec)
            while (peerRatchets.size > maxPeerEntries) {
                val oldestKey = peerRatchets.entries.minByOrNull { it.value.receivedAtSec }?.key ?: break
                peerRatchets.remove(oldestKey)
            }
        }
        return true
    }

    /** Recalls a valid, non-expired peer ratchet key, or `null` if missing or expired past 30 days. */
    fun recall(
        destinationHex: String,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ): ByteArray? {
        val key = destinationHex.trim().lowercase()
        val entry = peerRatchets[key] ?: return null
        if (entry.isExpired(nowSec)) {
            peerRatchets.remove(key)
            return null
        }
        return entry.publicKeyBytes.copyOf()
    }

    fun pruneExpired(nowSec: Long = System.currentTimeMillis() / 1000L): Int {
        var removed = 0
        val it = peerRatchets.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.value.isExpired(nowSec)) {
                it.remove()
                removed++
            }
        }
        return removed
    }

    fun peerRatchetCount(nowSec: Long = System.currentTimeMillis() / 1000L): Int {
        pruneExpired(nowSec)
        return peerRatchets.size
    }

    /**
     * Returns the current outbound public ratchet key for `destinationHex`, rotating a fresh
     * 32-byte key when none exists or at least `RATCHET_INTERVAL_SEC` (30m) has elapsed.
     */
    @Synchronized
    fun currentOrRotateOutbound(
        destinationHex: String,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ): OutboundRatchet {
        val key = destinationHex.trim().lowercase()
        val history = outboundRatchets.getOrPut(key) { ArrayDeque() }
        val latest = history.firstOrNull()
        if (latest != null && (nowSec - latest.createdAtSec) < RATCHET_INTERVAL_SEC) {
            return latest.copy(publicKeyBytes = latest.publicKeyBytes.copyOf())
        }
        val nextPub = ByteArray(RATCHET_BYTES).also { rng.nextBytes(it) }
        val next = OutboundRatchet(nextPub, nowSec)
        history.addFirst(next)
        while (history.size > maxOutboundHistory) {
            history.removeLast().publicKeyBytes.fill(0)
        }
        return next.copy(publicKeyBytes = next.publicKeyBytes.copyOf())
    }

    /** Wipes all in-memory peer and outbound ratchets (called by Emergency Kill Switch). */
    @Synchronized
    fun clear() {
        peerRatchets.values.forEach { it.publicKeyBytes.fill(0) }
        peerRatchets.clear()
        outboundRatchets.values.forEach { q -> q.forEach { it.publicKeyBytes.fill(0) } }
        outboundRatchets.clear()
    }

    /** Exports non-expired received peer public ratchets as pure-Kotlin JSON for backup/persistence. */
    fun exportPeerRatchetsJson(nowSec: Long = System.currentTimeMillis() / 1000L): String {
        pruneExpired(nowSec)
        val sorted = peerRatchets.values.sortedByDescending { it.receivedAtSec }
        return buildString {
            append('[')
            sorted.forEachIndexed { idx, entry ->
                if (idx > 0) append(',')
                val safeDest = entry.destinationHex.filter { it in '0'..'9' || it in 'a'..'f' }
                append("{\"dest\":\"")
                append(safeDest)
                append("\",\"ratchet\":\"")
                append(RnsIdentityCrypto.toHex(entry.publicKeyBytes))
                append("\",\"ts\":")
                append(entry.receivedAtSec)
                append('}')
            }
            append(']')
        }
    }

    fun importPeerRatchetsJson(raw: String, nowSec: Long = System.currentTimeMillis() / 1000L): Int {
        if (raw.isBlank()) return 0
        var count = 0
        for (match in JSON_ENTRY_REGEX.findAll(raw)) {
            val dest = match.groupValues[1].lowercase()
            val hex = match.groupValues[2].lowercase()
            val ts = match.groupValues[3].toLongOrNull() ?: continue
            if (dest.isEmpty() || (nowSec - ts) >= RATCHET_EXPIRY_SEC) continue
            val bytes = hexToBytes(hex) ?: continue
            if (remember(dest, bytes, ts)) count++
        }
        return count
    }

    private fun hexToBytes(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        return runCatching {
            ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        }.getOrNull()
    }
}
