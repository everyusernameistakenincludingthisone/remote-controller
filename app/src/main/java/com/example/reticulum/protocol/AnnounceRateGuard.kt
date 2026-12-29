package com.example.reticulum.protocol

/**
 * Community-friendly Reticulum announce rate limiter, duplicate suppressor,
 * path-request cooldown tracker, and outbound payload sanitizer.
 *
 * Prevents mobile reconnect storms, burst floods across low-bandwidth LoRa/RNode links,
 * and `ANNOUNCE_CAP` down-prioritization on community transport nodes.
 */
enum class AnnouncePolicy(
    val label: String,
    val autoCooldownMs: Long,
    val manualCooldownMs: Long,
    val maxPerHour: Int,
) {
    MANUAL_ONLY(
        label = "Manual Only",
        autoCooldownMs = Long.MAX_VALUE,
        manualCooldownMs = 60_000L,
        maxPerHour = 6,
    ),
    CONSERVATIVE_1H(
        label = "1h Safe",
        autoCooldownMs = 3_600_000L,
        manualCooldownMs = 60_000L,
        maxPerHour = 6,
    ),
    BALANCED_15M(
        label = "15m",
        autoCooldownMs = 900_000L,
        manualCooldownMs = 30_000L,
        maxPerHour = 12,
    ),
}

data class AnnounceGuardSnapshot(
    val usedLastHour: Int = 0,
    val maxPerHour: Int = AnnouncePolicy.CONSERVATIVE_1H.maxPerHour,
    val suppressedInbound: Long = 0L,
    val policy: AnnouncePolicy = AnnouncePolicy.CONSERVATIVE_1H,
    val autoOnConnect: Boolean = false,
    val pacingActive: Boolean = false,
)

class AnnounceRateGuard(
    private val inboundDedupWindowMs: Long = DEFAULT_INBOUND_DEDUP_MS,
    private val pathRequestCooldownMs: Long = DEFAULT_PATH_REQUEST_COOLDOWN_MS,
) {
    sealed class Decision {
        data object Allowed : Decision()
        data class Blocked(val reason: String, val retryAfterMs: Long) : Decision()
    }

    private val lock = Any()
    private val lastOutboundByAspect = HashMap<String, Long>()
    private val outboundHistoryMs = ArrayDeque<Long>()
    private val lastInboundByKey = HashMap<String, Long>()
    private val lastPathRequestByTarget = HashMap<String, Long>()
    private var suppressedInboundTotal: Long = 0L

    fun canSendOutbound(
        aspect: String,
        policy: AnnouncePolicy,
        isAuto: Boolean,
        batterySaver: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): Decision = synchronized(lock) {
        pruneHistory(nowMs)
        if (isAuto && batterySaver) {
            return Decision.Blocked("Auto-announce paused in Battery Saver", policy.autoCooldownMs)
        }
        if (isAuto && policy == AnnouncePolicy.MANUAL_ONLY) {
            return Decision.Blocked("Auto-announce disabled (Manual Only)", Long.MAX_VALUE)
        }
        val key = aspect.trim().lowercase()
        val cooldown = if (isAuto) policy.autoCooldownMs else policy.manualCooldownMs
        val lastSent = lastOutboundByAspect[key]
        if (lastSent != null) {
            val elapsed = (nowMs - lastSent).coerceAtLeast(0L)
            if (elapsed < cooldown) {
                val retry = cooldown - elapsed
                val secs = ((retry + 999L) / 1000L).coerceAtLeast(1L)
                return Decision.Blocked("Cooldown active for $key (${secs}s left)", retry)
            }
        }
        if (outboundHistoryMs.size >= policy.maxPerHour) {
            val oldest = outboundHistoryMs.firstOrNull() ?: nowMs
            val retry = (HOUR_MS - (nowMs - oldest)).coerceAtLeast(1_000L)
            val mins = ((retry + 59_999L) / 60_000L).coerceAtLeast(1L)
            return Decision.Blocked("Hourly announce budget reached (${policy.maxPerHour}/hr, ~${mins}m)", retry)
        }
        Decision.Allowed
    }

    fun recordOutbound(aspect: String, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        pruneHistory(nowMs)
        val key = aspect.trim().lowercase()
        lastOutboundByAspect[key] = nowMs
        outboundHistoryMs.addLast(nowMs)
    }

    fun canSendPathRequest(
        targetHex: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Decision = synchronized(lock) {
        val key = targetHex.trim().lowercase()
        if (key.isEmpty()) return Decision.Blocked("Empty target address", 0L)
        val lastSent = lastPathRequestByTarget[key]
        if (lastSent != null) {
            val elapsed = (nowMs - lastSent).coerceAtLeast(0L)
            if (elapsed < pathRequestCooldownMs) {
                val retry = pathRequestCooldownMs - elapsed
                val secs = ((retry + 999L) / 1000L).coerceAtLeast(1L)
                return Decision.Blocked("Path request cooldown (${secs}s left)", retry)
            }
        }
        Decision.Allowed
    }

    fun recordPathRequest(targetHex: String, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        val key = targetHex.trim().lowercase()
        if (key.isNotEmpty()) {
            lastPathRequestByTarget[key] = nowMs
            if (lastPathRequestByTarget.size > 256) {
                val cutoff = nowMs - pathRequestCooldownMs * 4
                lastPathRequestByTarget.entries.removeAll { it.value < cutoff }
            }
        }
    }

    /**
     * Suppresses rapid duplicate announces from the same `(address, aspect)` pair
     * so flooding nodes cannot thrash state updates or the live event log.
     */
    fun shouldAcceptInbound(
        address: String,
        aspect: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = synchronized(lock) {
        val key = "${address.trim().lowercase()}|${aspect.trim().lowercase()}"
        val lastSeen = lastInboundByKey[key]
        if (lastSeen != null && (nowMs - lastSeen) in 0 until inboundDedupWindowMs) {
            suppressedInboundTotal++
            return false
        }
        lastInboundByKey[key] = nowMs
        if (lastInboundByKey.size > 512) {
            val cutoff = nowMs - inboundDedupWindowMs * 6
            lastInboundByKey.entries.removeAll { it.value < cutoff }
        }
        true
    }

    fun usedLastHour(nowMs: Long = System.currentTimeMillis()): Int = synchronized(lock) {
        pruneHistory(nowMs)
        outboundHistoryMs.size
    }

    fun suppressedInboundCount(): Long = synchronized(lock) { suppressedInboundTotal }

    fun snapshot(
        policy: AnnouncePolicy,
        autoOnConnect: Boolean,
        pacingActive: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): AnnounceGuardSnapshot = synchronized(lock) {
        pruneHistory(nowMs)
        AnnounceGuardSnapshot(
            usedLastHour = outboundHistoryMs.size,
            maxPerHour = policy.maxPerHour,
            suppressedInbound = suppressedInboundTotal,
            policy = policy,
            autoOnConnect = autoOnConnect,
            pacingActive = pacingActive,
        )
    }

    private fun pruneHistory(nowMs: Long) {
        val cutoff = nowMs - HOUR_MS
        while (outboundHistoryMs.isNotEmpty() && outboundHistoryMs.first() <= cutoff) {
            outboundHistoryMs.removeFirst()
        }
    }

    companion object {
        const val HOUR_MS: Long = 3_600_000L
        const val DEFAULT_INBOUND_DEDUP_MS: Long = 10_000L
        const val DEFAULT_PATH_REQUEST_COOLDOWN_MS: Long = 60_000L
        const val MAX_DISPLAY_NAME_CHARS: Int = 48
        const val MAX_APP_DATA_BYTES: Int = 128

        private val CONTROL_AND_NEWLINE_REGEX = Regex("[\\p{Cntrl}\\u2028\\u2029]+")
        private val MULTI_SPACE_REGEX = Regex("\\s{2,}")

        /**
         * Strips control characters, newlines, and collapses repeated whitespace so peers
         * cannot spoof multi-line UI labels or inject oversized strings.
         */
        fun sanitizeDisplayName(raw: String, maxChars: Int = MAX_DISPLAY_NAME_CHARS): String {
            val cleaned = raw
                .replace(CONTROL_AND_NEWLINE_REGEX, " ")
                .replace(MULTI_SPACE_REGEX, " ")
                .trim()
            return if (cleaned.length <= maxChars) cleaned else cleaned.take(maxChars).trim()
        }

        /** Caps outbound announce `app_data` to keep packets small on LoRa / RNode links. */
        fun capAppData(bytes: ByteArray, maxBytes: Int = MAX_APP_DATA_BYTES): ByteArray {
            if (maxBytes <= 0) return ByteArray(0)
            return if (bytes.size <= maxBytes) bytes else bytes.copyOfRange(0, maxBytes)
        }
    }
}
