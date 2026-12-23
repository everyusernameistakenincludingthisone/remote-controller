package com.example.protocol

import com.example.security.AppSecurityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale

/**
 * External I2P Router client following the **Invisible Internet Client Protocol (I2CP)**
 * specification (geti2p.net / i2pd / I2P Java).
 *
 * IMPORTANT: RC does **NOT** embed an I2P router. It connects strictly to the user's running
 * `i2pd` or `I2P Java` router over I2CP (default `127.0.0.1:7654`, init byte `0x2A`) and
 * routes `.i2p` / `.b32.i2p` tracker announces exclusively through the router's HTTP proxy
 * (default `127.0.0.1:4444`) — never falling back to clearnet.
 */
object I2cpClient {

    const val DEFAULT_I2CP_HOST = "127.0.0.1"
    const val DEFAULT_I2CP_PORT = 7654
    const val DEFAULT_HTTP_PROXY_HOST = "127.0.0.1"
    const val DEFAULT_HTTP_PROXY_PORT = 4444

    // Official I2CP protocol version byte & core message type IDs (geti2p.net)
    const val PROTOCOL_BYTE: Byte = 0x2A
    const val MSG_CREATE_SESSION: Int = 1
    const val MSG_DESTROY_SESSION: Int = 3
    const val MSG_GET_BANDWIDTH_LIMITS: Int = 8
    const val MSG_SESSION_STATUS: Int = 20
    const val MSG_BANDWIDTH_LIMITS: Int = 23
    const val MSG_DISCONNECT: Int = 30
    const val MSG_GET_DATE: Int = 32
    const val MSG_SET_DATE: Int = 33
    const val MSG_DEST_LOOKUP: Int = 34
    const val MSG_DEST_REPLY: Int = 35
    const val MSG_HOST_LOOKUP: Int = 38
    const val MSG_HOST_REPLY: Int = 39

    // SessionStatus status codes (geti2p.net I2CP spec)
    const val SESSION_STATUS_DESTROYED = 0
    const val SESSION_STATUS_CREATED = 1
    const val SESSION_STATUS_UPDATED = 2
    const val SESSION_STATUS_INVALID = 3
    const val SESSION_STATUS_REFUSED = 4

    // HostReply result codes (geti2p.net I2CP spec)
    const val HOST_REPLY_SUCCESS = 0
    const val HOST_REPLY_FAILURE = 1

    data class I2cpMessage(val type: Int, val payload: ByteArray)

    data class SessionStatusReply(val sessionId: Int, val status: Int)

    data class HostReply(
        val sessionId: Int,
        val requestId: Long,
        val resultCode: Int,
        val destinationBytes: ByteArray?,
    )

    data class RouterProbeResult(
        val connected: Boolean,
        val endpoint: String,
        val routerVersion: String = "",
        val routerDateMs: Long = 0L,
        val clockSkewMs: Long = 0L,
        val inboundLimitKBps: Int = 0,
        val outboundLimitKBps: Int = 0,
        val message: String,
    )

    data class TrackerAnnounceResult(
        val ok: Boolean,
        val trackerUrl: String,
        val peers: List<String>,
        val intervalSec: Int = 0,
        val completeSeeders: Int = 0,
        val incompleteLeechers: Int = 0,
        val error: String? = null,
    )

    // ==================== Canonical I2CP Wire Framing ====================

    fun encodeFrame(type: Int, payload: ByteArray = ByteArray(0)): ByteArray {
        val buf = ByteBuffer.allocate(5 + payload.size).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(payload.size)
        buf.put((type and 0xFF).toByte())
        if (payload.isNotEmpty()) buf.put(payload)
        return buf.array()
    }

    fun readFrame(input: DataInputStream): I2cpMessage? {
        return runCatching {
            val len = input.readInt()
            if (len < 0 || len > 512 * 1024) return null
            val type = input.readUnsignedByte()
            val payload = ByteArray(len)
            if (len > 0) input.readFully(payload)
            I2cpMessage(type, payload)
        }.getOrNull()
    }

    /**
     * Encodes a canonical I2CP `Mapping` structure (2-byte BE total length + sorted UTF-8 entries
     * formatted as `keyLen|key=valLen|val;`).
     */
    fun encodeMapping(entries: Map<String, String>): ByteArray {
        val body = ByteArrayOutputStream()
        entries.entries
            .map { (k, v) -> Triple(k.toByteArray(Charsets.UTF_8), v.toByteArray(Charsets.UTF_8), k) }
            .sortedWith { a, b -> BencodeAndTorrent.compareUnsignedBytes(a.first, b.first) }
            .forEach { (kb, vb, _) ->
                require(kb.size <= 255 && vb.size <= 255) { "I2CP Mapping key/value exceeds 255 bytes" }
                body.write(kb.size)
                body.write(kb)
                body.write('='.code)
                body.write(vb.size)
                body.write(vb)
                body.write(';'.code)
            }
        val bodyBytes = body.toByteArray()
        require(bodyBytes.size <= 65535) { "I2CP Mapping exceeds 65535 bytes" }
        return ByteBuffer.allocate(2 + bodyBytes.size).order(ByteOrder.BIG_ENDIAN)
            .putShort(bodyBytes.size.toShort())
            .put(bodyBytes)
            .array()
    }

    /** Decodes a canonical I2CP `Mapping` starting at offset 0 of [bytes]. */
    fun decodeMapping(bytes: ByteArray): Map<String, String>? {
        if (bytes.size < 2) return null
        val totalLen = ByteBuffer.wrap(bytes, 0, 2).order(ByteOrder.BIG_ENDIAN).short.toInt() and 0xFFFF
        if (2 + totalLen > bytes.size) return null
        val end = 2 + totalLen
        var pos = 2
        val map = LinkedHashMap<String, String>()
        while (pos < end) {
            val kLen = bytes[pos++].toInt() and 0xFF
            if (pos + kLen + 1 > end) return null
            val key = String(bytes, pos, kLen, Charsets.UTF_8)
            pos += kLen
            if (bytes[pos++] != '='.code.toByte()) return null
            if (pos >= end) return null
            val vLen = bytes[pos++].toInt() and 0xFF
            if (pos + vLen + 1 > end) return null
            val value = String(bytes, pos, vLen, Charsets.UTF_8)
            pos += vLen
            if (bytes[pos++] != ';'.code.toByte()) return null
            map[key] = value
        }
        return map
    }

    /** Encodes I2CP `CreateSession` (type 1): SessionConfig = Destination + Options Mapping + Date + Signature. */
    fun encodeCreateSession(
        destinationBytes: ByteArray,
        options: Map<String, String>,
        dateMs: Long,
        signatureBytes: ByteArray,
    ): ByteArray {
        val opts = encodeMapping(options)
        val payload = ByteBuffer.allocate(destinationBytes.size + opts.size + 8 + signatureBytes.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(destinationBytes)
            .put(opts)
            .putLong(dateMs)
            .put(signatureBytes)
            .array()
        return encodeFrame(MSG_CREATE_SESSION, payload)
    }

    /** Decodes I2CP `SessionStatus` (type 20): 2-byte BE sessionId + 1-byte status code. */
    fun decodeSessionStatus(payload: ByteArray): SessionStatusReply? {
        if (payload.size < 3) return null
        val sid = ByteBuffer.wrap(payload, 0, 2).order(ByteOrder.BIG_ENDIAN).short.toInt() and 0xFFFF
        val status = payload[2].toInt() and 0xFF
        return SessionStatusReply(sid, status)
    }

    /** Decodes I2CP `Disconnect` (type 30): 1-byte len + UTF-8 reason string. */
    fun decodeDisconnect(payload: ByteArray): String {
        if (payload.isEmpty()) return "Router closed I2CP session"
        val len = (payload[0].toInt() and 0xFF).coerceAtMost(payload.size - 1)
        return String(payload, 1, len, Charsets.UTF_8).ifBlank { "Router closed I2CP session" }
    }

    /** Encodes I2CP `GetDate` (type 32) with protocol version string `"0.9.63"`. */
    fun encodeGetDate(clientVersion: String = "0.9.63"): ByteArray {
        val vBytes = clientVersion.toByteArray(Charsets.UTF_8)
        require(vBytes.size <= 255)
        val payload = byteArrayOf(vBytes.size.toByte()) + vBytes
        return encodeFrame(MSG_GET_DATE, payload)
    }

    /** Decodes I2CP `SetDate` (type 33): 8-byte BE millis + 1-byte len + UTF-8 router version. */
    fun decodeSetDate(payload: ByteArray): Pair<Long, String>? {
        if (payload.size < 8) return null
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN)
        val dateMs = buf.long
        val version = if (payload.size > 9) {
            val strLen = (payload[8].toInt() and 0xFF).coerceAtMost(payload.size - 9)
            String(payload, 9, strLen, Charsets.UTF_8)
        } else ""
        return dateMs to version
    }

    /** Encodes I2CP `DestLookup` (type 34) with 32-byte SHA-256 destination hash. */
    fun encodeDestLookup(hash32: ByteArray): ByteArray {
        require(hash32.size == 32) { "I2P destination hash must be 32 bytes" }
        return encodeFrame(MSG_DEST_LOOKUP, hash32)
    }

    /** Encodes I2CP `HostLookup` (type 38) for `.i2p` hostname resolution (lookupType=1). */
    fun encodeHostLookup(
        sessionId: Int,
        requestId: Long,
        timeoutMs: Long,
        hostname: String,
    ): ByteArray {
        val hostBytes = hostname.trim().toByteArray(Charsets.UTF_8)
        require(hostBytes.size in 1..255) { "Invalid I2P hostname length" }
        val payload = ByteBuffer.allocate(2 + 4 + 4 + 1 + 1 + hostBytes.size)
            .order(ByteOrder.BIG_ENDIAN)
            .putShort((sessionId and 0xFFFF).toShort())
            .putInt(requestId.toInt())
            .putInt(timeoutMs.coerceIn(1000L, 120_000L).toInt())
            .put(1) // lookup type 1 = hostname
            .put(hostBytes.size.toByte())
            .put(hostBytes)
            .array()
        return encodeFrame(MSG_HOST_LOOKUP, payload)
    }

    /** Decodes I2CP `HostReply` (type 39). */
    fun decodeHostReply(payload: ByteArray): HostReply? {
        if (payload.size < 7) return null
        val bb = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN)
        val sid = bb.short.toInt() and 0xFFFF
        val reqId = bb.int.toLong() and 0xFFFFFFFFL
        val code = bb.get().toInt() and 0xFF
        val dest = if (code == HOST_REPLY_SUCCESS && payload.size > 7) {
            payload.copyOfRange(7, payload.size)
        } else null
        return HostReply(sid, reqId, code, dest)
    }

    // ==================== Base32 `.b32.i2p` Addressing ====================

    /** Computes canonical lowercase `<52-char-base32>.b32.i2p` from a 32-byte SHA-256 destination hash. */
    fun destHashToB32(hash32: ByteArray): String {
        require(hash32.size == 32) { "I2P destination hash must be 32 bytes" }
        return "${BencodeAndTorrent.encodeBase32(hash32)}.b32.i2p"
    }

    /** Computes `.b32.i2p` from a full raw I2P Destination binary blob. */
    fun destinationBytesToB32(destinationBytes: ByteArray): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(destinationBytes)
        return destHashToB32(hash)
    }

    fun isValidB32I2p(host: String): Boolean {
        val h = host.trim().lowercase(Locale.US).trimEnd('.')
        if (!h.endsWith(".b32.i2p")) return false
        val label = h.removeSuffix(".b32.i2p")
        // Standard I2P b32 is 52 chars (32 bytes); LS2 blinded/encrypted b32 can be 56+ chars
        return label.length >= 52 && label.all { it in 'a'..'z' || it in '2'..'7' }
    }

    fun isValidI2pTrackerUrl(url: String): Boolean = AppSecurityManager.isI2pTrackerUrl(url)

    // ==================== Live External Router Probe (i2pd / I2P Java) ====================

    suspend fun probeRouter(
        host: String = DEFAULT_I2CP_HOST,
        port: Int = DEFAULT_I2CP_PORT,
        timeoutMs: Int = 3500,
    ): RouterProbeResult = withContext(Dispatchers.IO) {
        val cleanHost = host.trim().ifBlank { DEFAULT_I2CP_HOST }
        val safePort = port.coerceIn(1, 65535)
        val endpoint = "$cleanHost:$safePort"

        runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(cleanHost, safePort), timeoutMs)
                socket.soTimeout = timeoutMs
                val out: OutputStream = socket.getOutputStream()
                val input = DataInputStream(socket.getInputStream())

                // Step 1: Send I2CP protocol byte 0x2A
                out.write(PROTOCOL_BYTE.toInt())
                // Step 2: Send GetDate (32) + GetBandwidthLimits (8)
                out.write(encodeGetDate())
                out.write(encodeFrame(MSG_GET_BANDWIDTH_LIMITS))
                out.flush()

                var sawI2cpReply = false
                var routerDate = 0L
                var routerVersion = ""
                var inLimit = 0
                var outLimit = 0
                var disconnectReason: String? = null
                val deadline = System.currentTimeMillis() + timeoutMs

                while (System.currentTimeMillis() < deadline) {
                    val msg = readFrame(input) ?: break
                    when (msg.type) {
                        MSG_SET_DATE -> {
                            decodeSetDate(msg.payload)?.let { (d, v) ->
                                sawI2cpReply = true
                                routerDate = d
                                routerVersion = v
                            }
                        }
                        MSG_BANDWIDTH_LIMITS -> {
                            if (msg.payload.size >= 8) {
                                val bb = ByteBuffer.wrap(msg.payload).order(ByteOrder.BIG_ENDIAN)
                                inLimit = bb.int
                                outLimit = bb.int
                                sawI2cpReply = true
                            }
                            break
                        }
                        MSG_DISCONNECT -> {
                            disconnectReason = decodeDisconnect(msg.payload)
                            break
                        }
                    }
                }

                if (disconnectReason != null) {
                    return@runCatching RouterProbeResult(
                        connected = false,
                        endpoint = endpoint,
                        message = "I2P router disconnected: $disconnectReason",
                    )
                }

                if (!sawI2cpReply) {
                    return@runCatching RouterProbeResult(
                        connected = false,
                        endpoint = endpoint,
                        message = "Service at $endpoint did not reply with I2CP SetDate/BandwidthLimits",
                    )
                }

                val skew = if (routerDate > 0L) routerDate - System.currentTimeMillis() else 0L
                val msgText = buildString {
                    append("Connected to I2P router")
                    if (routerVersion.isNotBlank()) append(" v$routerVersion")
                    if (inLimit > 0 || outLimit > 0) append(" (${inLimit}/${outLimit} KB/s)")
                }
                RouterProbeResult(
                    connected = true,
                    endpoint = endpoint,
                    routerVersion = routerVersion,
                    routerDateMs = routerDate,
                    clockSkewMs = skew,
                    inboundLimitKBps = inLimit,
                    outboundLimitKBps = outLimit,
                    message = msgText,
                )
            }
        }.getOrElse { err ->
            RouterProbeResult(
                connected = false,
                endpoint = endpoint,
                message = "No i2pd / I2P Java router at $endpoint (${err.message ?: "unreachable"})",
            )
        }
    }

    // ==================== Strict `.i2p` Tracker Announce via Router Proxy ====================

    suspend fun announceI2pTrackerViaProxy(
        trackerUrl: String,
        infoHashHex: String,
        peerId: String,
        proxyHost: String = DEFAULT_HTTP_PROXY_HOST,
        proxyPort: Int = DEFAULT_HTTP_PROXY_PORT,
        timeoutMs: Int = 12_000,
    ): TrackerAnnounceResult = withContext(Dispatchers.IO) {
        if (!isValidI2pTrackerUrl(trackerUrl)) {
            return@withContext TrackerAnnounceResult(
                ok = false,
                trackerUrl = trackerUrl,
                peers = emptyList(),
                error = "Blocked: I2P tracker must use .i2p or .b32.i2p host (no clearnet fallback).",
            )
        }
        val safeProxyHost = proxyHost.trim().ifBlank { DEFAULT_HTTP_PROXY_HOST }
        val safeProxyPort = proxyPort.coerceIn(1, 65535)
        if (infoHashHex.length < 40) {
            return@withContext TrackerAnnounceResult(
                ok = false,
                trackerUrl = trackerUrl,
                peers = emptyList(),
                error = "Invalid info-hash length (expected >= 40 hex chars).",
            )
        }
        val encodedHash = BencodeAndTorrent.hexToUrlEncodedInfoHash(infoHashHex.take(40))
        val sep = if (trackerUrl.contains('?')) '&' else '?'
        val fullUrl = "$trackerUrl${sep}info_hash=$encodedHash&peer_id=$peerId&port=6881&uploaded=0&downloaded=0&left=1&compact=1"

        runCatching {
            val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress(safeProxyHost, safeProxyPort))
            val conn = (URL(fullUrl).openConnection(proxy) as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("User-Agent", "RC-I2P-Client/1.0")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    return@withContext TrackerAnnounceResult(
                        ok = false,
                        trackerUrl = trackerUrl,
                        peers = emptyList(),
                        error = "I2P tracker returned HTTP $code",
                    )
                }
                val body = readLimited(conn, 512 * 1024)
                parseTrackerResponse(trackerUrl, body, isI2p = true)
            } finally {
                conn.disconnect()
            }
        }.getOrElse { err ->
            TrackerAnnounceResult(
                ok = false,
                trackerUrl = trackerUrl,
                peers = emptyList(),
                error = "I2P proxy error ($safeProxyHost:$safeProxyPort): ${err.message}",
            )
        }
    }

    /** Performs a clearnet BEP 3 HTTP tracker announce (caller MUST enforce `!i2pOnlyMode`). */
    suspend fun announceClearnetTracker(
        trackerUrl: String,
        infoHashHex: String,
        peerId: String,
        timeoutMs: Int = 8_000,
    ): TrackerAnnounceResult = withContext(Dispatchers.IO) {
        val host = AppSecurityManager.extractSafeHttpHost(trackerUrl)
            ?: return@withContext TrackerAnnounceResult(
                ok = false,
                trackerUrl = trackerUrl,
                peers = emptyList(),
                error = "Unsupported tracker scheme (HTTP/HTTPS only)",
            )
        if (AppSecurityManager.isI2pHost(host)) {
            return@withContext TrackerAnnounceResult(
                ok = false,
                trackerUrl = trackerUrl,
                peers = emptyList(),
                error = "Use the I2P Torrent tab for .i2p trackers.",
            )
        }
        if (infoHashHex.length < 40) {
            return@withContext TrackerAnnounceResult(
                ok = false,
                trackerUrl = trackerUrl,
                peers = emptyList(),
                error = "Invalid info-hash length (expected >= 40 hex chars).",
            )
        }
        val encodedHash = BencodeAndTorrent.hexToUrlEncodedInfoHash(infoHashHex.take(40))
        val sep = if (trackerUrl.contains('?')) '&' else '?'
        val fullUrl = "$trackerUrl${sep}info_hash=$encodedHash&peer_id=$peerId&port=6881&uploaded=0&downloaded=0&left=1&compact=1"

        runCatching {
            val conn = (URL(fullUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("User-Agent", "RC-BT-Client/1.0")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    return@withContext TrackerAnnounceResult(
                        ok = false,
                        trackerUrl = trackerUrl,
                        peers = emptyList(),
                        error = "Tracker returned HTTP $code",
                    )
                }
                val body = readLimited(conn, 512 * 1024)
                parseTrackerResponse(trackerUrl, body, isI2p = false)
            } finally {
                conn.disconnect()
            }
        }.getOrElse { err ->
            TrackerAnnounceResult(
                ok = false,
                trackerUrl = trackerUrl,
                peers = emptyList(),
                error = err.message ?: "Tracker unreachable",
            )
        }
    }

    internal fun parseTrackerResponse(trackerUrl: String, body: ByteArray, isI2p: Boolean): TrackerAnnounceResult {
        val root = runCatching { BencodeAndTorrent.decode(body) as? BencodeAndTorrent.BValue.BDict }.getOrNull()
            ?: return TrackerAnnounceResult(false, trackerUrl, emptyList(), error = "Invalid bencoded tracker reply")
        val failure = (root.entries["failure reason"] as? BencodeAndTorrent.BValue.BBytes)?.asUtf8()
        if (!failure.isNullOrBlank()) {
            return TrackerAnnounceResult(false, trackerUrl, emptyList(), error = failure)
        }
        val interval = (root.entries["interval"] as? BencodeAndTorrent.BValue.BInt)?.value?.toInt() ?: 1800
        val seeders = (root.entries["complete"] as? BencodeAndTorrent.BValue.BInt)?.value?.toInt() ?: 0
        val leechers = (root.entries["incomplete"] as? BencodeAndTorrent.BValue.BInt)?.value?.toInt() ?: 0
        val peers = mutableListOf<String>()
        when (val p = root.entries["peers"]) {
            is BencodeAndTorrent.BValue.BBytes -> {
                peers.addAll(
                    if (isI2p) BencodeAndTorrent.parseCompactI2pPeers(p.bytes)
                    else BencodeAndTorrent.parseCompactIpv4Peers(p.bytes)
                )
            }
            is BencodeAndTorrent.BValue.BList -> {
                p.items.forEach { item ->
                    val d = item as? BencodeAndTorrent.BValue.BDict ?: return@forEach
                    val ip = (d.entries["ip"] as? BencodeAndTorrent.BValue.BBytes)?.asUtf8().orEmpty()
                    val port = (d.entries["port"] as? BencodeAndTorrent.BValue.BInt)?.value ?: 0L
                    if (ip.isNotBlank()) peers.add(if (port > 0) "$ip:$port" else ip)
                }
            }
            else -> Unit
        }
        // BEP 7 compact IPv6 peers6 (18 bytes each, clearnet only)
        if (!isI2p) {
            (root.entries["peers6"] as? BencodeAndTorrent.BValue.BBytes)?.let { p6 ->
                peers.addAll(BencodeAndTorrent.parseCompactIpv6Peers(p6.bytes))
            }
        }
        return TrackerAnnounceResult(
            ok = true,
            trackerUrl = trackerUrl,
            peers = peers.distinct(),
            intervalSec = interval,
            completeSeeders = seeders,
            incompleteLeechers = leechers,
        )
    }

    private fun readLimited(conn: HttpURLConnection, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        conn.inputStream.use { input ->
            val buf = ByteArray(8192)
            while (out.size() < maxBytes) {
                val n = input.read(buf, 0, minOf(buf.size, maxBytes - out.size()))
                if (n <= 0) break
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }
}
