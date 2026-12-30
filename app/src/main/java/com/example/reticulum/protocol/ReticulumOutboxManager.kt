package com.example.reticulum.protocol

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Focused offline LXMF outbox queue with exponential backoff retries
 * plus a `PR_REQUEST_SENT` sync state machine guard that prevents permanent
 * propagation-node sync lockups after dropped links (matching upstream LXMF bug fixes).
 */
class ReticulumOutboxManager(
    private val maxRetries: Int = 6,
    private val syncTimeoutMs: Long = 45_000L,
) {
    enum class OutboxStatus(val label: String) {
        QUEUED("Queued"),
        STAMPING("Stamping"),
        RETRYING("Retrying"),
        SENT("Sent"),
        FAILED("Failed"),
    }

    data class OutboxItem(
        val id: String = UUID.randomUUID().toString(),
        val peerAddress: String,
        val peerName: String,
        val title: String = "",
        val body: String,
        val status: OutboxStatus = OutboxStatus.QUEUED,
        val attempts: Int = 0,
        val nextRetryAtMs: Long = 0L,
        val lastError: String = "",
        val createdAtMs: Long = System.currentTimeMillis(),
    )

    sealed class SyncState {
        data object Idle : SyncState()
        data class RequestSent(val nodeId: String, val nodeName: String, val requestId: String, val startedAtMs: Long) : SyncState()
        data class Receiving(val nodeId: String, val nodeName: String, val receivedCount: Int, val startedAtMs: Long = System.currentTimeMillis()) : SyncState()
        data class TimedOut(val nodeId: String, val nodeName: String) : SyncState()
        data class Completed(val nodeId: String, val nodeName: String, val syncedAtMs: Long) : SyncState()
    }

    private val lock = Any()
    private val _items = MutableStateFlow<List<OutboxItem>>(emptyList())
    val items: StateFlow<List<OutboxItem>> = _items.asStateFlow()

    private val _syncState = MutableStateFlow<SyncState>(SyncState.Idle)
    val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    fun enqueue(
        peerAddress: String,
        peerName: String,
        title: String,
        body: String,
        reason: String = "Offline",
        nowMs: Long = System.currentTimeMillis(),
    ): OutboxItem = synchronized(lock) {
        val item = OutboxItem(
            peerAddress = peerAddress.trim().lowercase(),
            peerName = AnnounceRateGuard.sanitizeDisplayName(peerName).ifBlank { RnsIdentityCrypto.shortAddress(peerAddress) },
            title = title.trim(),
            body = body,
            status = OutboxStatus.QUEUED,
            attempts = 0,
            nextRetryAtMs = nowMs + backoffDelayMs(1),
            lastError = reason,
            createdAtMs = nowMs,
        )
        _items.value = (listOf(item) + _items.value).take(100)
        item
    }

    fun dueItems(nowMs: Long = System.currentTimeMillis()): List<OutboxItem> = synchronized(lock) {
        _items.value.filter {
            (it.status == OutboxStatus.QUEUED || it.status == OutboxStatus.RETRYING) &&
                it.attempts < maxRetries &&
                nowMs >= it.nextRetryAtMs
        }
    }

    fun markSent(id: String) = synchronized(lock) {
        _items.value = _items.value.map {
            if (it.id == id) it.copy(status = OutboxStatus.SENT, lastError = "") else it
        }
    }

    fun markRetryOrFail(id: String, error: String, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        _items.value = _items.value.map { item ->
            if (item.id != id) {
                item
            } else {
                val nextAttempts = item.attempts + 1
                if (nextAttempts >= maxRetries) {
                    item.copy(status = OutboxStatus.FAILED, attempts = nextAttempts, lastError = error)
                } else {
                    item.copy(
                        status = OutboxStatus.RETRYING,
                        attempts = nextAttempts,
                        nextRetryAtMs = nowMs + backoffDelayMs(nextAttempts),
                        lastError = error,
                    )
                }
            }
        }
    }

    fun remove(id: String) = synchronized(lock) {
        _items.value = _items.value.filterNot { it.id == id }
    }

    fun clearCompleted() = synchronized(lock) {
        _items.value = _items.value.filterNot { it.status == OutboxStatus.SENT }
    }

    fun pendingCount(): Int = _items.value.count { it.status != OutboxStatus.SENT && it.status != OutboxStatus.FAILED }

    // ==================== PR_REQUEST_SENT Sync State Guard ====================

    fun beginSync(nodeId: String, nodeName: String, nowMs: Long = System.currentTimeMillis()): String = synchronized(lock) {
        val current = _syncState.value
        if (current is SyncState.RequestSent && (nowMs - current.startedAtMs) < syncTimeoutMs && current.nodeId == nodeId) {
            return current.requestId
        }
        val reqId = UUID.randomUUID().toString().take(8)
        _syncState.value = SyncState.RequestSent(nodeId, nodeName, reqId, nowMs)
        reqId
    }

    fun markSyncReceiving(requestId: String, count: Int, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        val cur = _syncState.value
        if (cur is SyncState.RequestSent && cur.requestId == requestId) {
            _syncState.value = SyncState.Receiving(cur.nodeId, cur.nodeName, count, nowMs)
        }
    }

    fun completeSync(nodeId: String, nodeName: String, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        val cur = _syncState.value
        val activeOther = (cur is SyncState.RequestSent && cur.nodeId != nodeId) ||
            (cur is SyncState.Receiving && cur.nodeId != nodeId)
        if (!activeOther) {
            _syncState.value = SyncState.Completed(nodeId, nodeName, nowMs)
        }
    }

    /** Clears stuck `RequestSent` or `Receiving` state when the request's link closes or times out. */
    fun resetIfStuckOrForRequest(requestId: String? = null, nowMs: Long = System.currentTimeMillis()): Boolean = synchronized(lock) {
        when (val cur = _syncState.value) {
            is SyncState.RequestSent -> {
                val expired = (nowMs - cur.startedAtMs) >= syncTimeoutMs
                val matches = requestId != null && cur.requestId == requestId
                if (expired || matches) {
                    _syncState.value = SyncState.TimedOut(cur.nodeId, cur.nodeName)
                    true
                } else false
            }
            is SyncState.Receiving -> {
                if ((nowMs - cur.startedAtMs) >= syncTimeoutMs) {
                    _syncState.value = SyncState.TimedOut(cur.nodeId, cur.nodeName)
                    true
                } else false
            }
            else -> false
        }
    }

    companion object {
        /** Exponential backoff capped at 10 minutes: `30s, 60s, 120s, 240s, 480s, 600s`. */
        fun backoffDelayMs(attempt: Int): Long {
            val shift = (attempt - 1).coerceIn(0, 5)
            return (30_000L shl shift).coerceAtMost(600_000L)
        }
    }
}
