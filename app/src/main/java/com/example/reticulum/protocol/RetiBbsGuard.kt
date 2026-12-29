package com.example.reticulum.protocol

import java.security.MessageDigest

/**
 * Thread-safe content-aware anti-spam guard inspired by kc1awv/RetiBBS.
 *  - Enforces a per-author posting cooldown.
 *  - Blocks repeated duplicate long posts inside a rolling window using SHA-256 content hashes.
 *  - Explicitly exempts short legitimate replies (e.g. "+1", "ok", "thanks", "bump") from duplicate-hash blocking.
 */
class RetiBbsGuard(
    private val duplicateWindowMs: Long = DEFAULT_DUPLICATE_WINDOW_MS,
    private val authorCooldownMs: Long = DEFAULT_AUTHOR_COOLDOWN_MS,
    private val shortReplyExemptMaxLen: Int = SHORT_REPLY_EXEMPT_MAX_LEN,
) {
    sealed class CheckResult {
        data object Allowed : CheckResult()
        data class Rejected(val reason: String) : CheckResult()
    }

    private val lastPostByAuthor = HashMap<String, Long>()
    private val recentHashes = HashMap<String, Long>() // sha256Hex -> timestampMs

    @Synchronized
    fun checkAndRecord(
        authorKey: String,
        text: String,
        isReply: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ): CheckResult {
        prune(nowMs)
        val cleanAuthor = authorKey.trim().lowercase().ifBlank { "anonymous" }
        val normalized = normalize(text)
        if (normalized.isEmpty()) {
            return CheckResult.Rejected("Post content cannot be empty")
        }

        val lastAuthorAt = lastPostByAuthor[cleanAuthor]
        if (lastAuthorAt != null) {
            val elapsed = nowMs - lastAuthorAt
            if (elapsed in 0 until authorCooldownMs) {
                val waitSec = ((authorCooldownMs - elapsed) + 999L) / 1000L
                return CheckResult.Rejected("Please wait ${waitSec}s before posting again")
            }
        }

        val exemptShortReply = isReply && normalized.length <= shortReplyExemptMaxLen
        val contentHash = sha256Hex(normalized)
        if (!exemptShortReply) {
            val seenAt = recentHashes[contentHash]
            if (seenAt != null && (nowMs - seenAt) in 0 until duplicateWindowMs) {
                return CheckResult.Rejected("Duplicate post blocked inside anti-spam window")
            }
        }

        lastPostByAuthor[cleanAuthor] = nowMs
        if (!exemptShortReply) {
            recentHashes[contentHash] = nowMs
        }
        return CheckResult.Allowed
    }

    @Synchronized
    fun clear() {
        lastPostByAuthor.clear()
        recentHashes.clear()
    }

    private fun prune(nowMs: Long) {
        recentHashes.entries.removeIf { (_, ts) -> (nowMs - ts) >= duplicateWindowMs || ts > nowMs }
        lastPostByAuthor.entries.removeIf { (_, ts) -> (nowMs - ts) >= authorCooldownMs * 4L || ts > nowMs }
    }

    private fun normalize(text: String): String =
        text.trim().lowercase().replace(WHITESPACE_REGEX, " ")

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(HEX_CHARS[(b.toInt() ushr 4) and 0x0F])
            sb.append(HEX_CHARS[b.toInt() and 0x0F])
        }
        return sb.toString()
    }

    companion object {
        const val SHORT_REPLY_EXEMPT_MAX_LEN = 12
        const val DEFAULT_DUPLICATE_WINDOW_MS = 300_000L
        const val DEFAULT_AUTHOR_COOLDOWN_MS = 5_000L
        private val WHITESPACE_REGEX = Regex("\\s+")
        private const val HEX_CHARS = "0123456789abcdef"
    }
}
