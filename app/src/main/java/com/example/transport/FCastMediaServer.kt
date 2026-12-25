package com.example.transport

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.protocol.FCastProtocol
import com.example.protocol.HlsProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Local HTTP media streaming server (port 46898) for FCast v4 casting:
 * - Serves picked local videos, audio, and images from content:// URIs with strict RFC 9110 Range seeking.
 * - Serves live hardware-encoded H.264 MPEG-TS Screen Mirroring at `/mirror.ts` (`video/mp2t`),
 *   repeating PAT/PMT/SPS/PPS before every IDR keyframe so GStreamer (Windows FCast Receiver),
 *   VLC, mpv, and Android decode cleanly without `FC-E99` stream errors.
 */
class FCastMediaServer(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    data class SharedMedia(
        val id: String,
        val uri: Uri,
        val mimeType: String,
        val displayName: String,
        val sizeBytes: Long,
    )

    private val sharedLock = Any()
    private val shared = LinkedHashMap<String, SharedMedia>(16, 0.75f, true)
    private val startLock = Any()
    @Volatile
    private var configuredPort: Int = FCastProtocol.MEDIA_SERVER_PORT
    @Volatile
    private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null

    private val tsMuxer = MpegTsMuxer()
    private val latestKeyframeTs = AtomicReference<ByteArray?>(null)
    private val tsSubscribers = CopyOnWriteArrayList<LinkedBlockingQueue<ByteArray>>()

    // Rolling RFC 8216 HLS live segment buffer (capped to ~6 segments)
    private data class HlsChunk(val seq: Long, val durationSec: Double, val data: ByteArray)
    private val hlsLock = Any()
    private val hlsSegments = ArrayDeque<HlsChunk>()
    private val hlsAccumulator = java.io.ByteArrayOutputStream(128 * 1024)
    private var hlsNextSeq: Long = 0L
    private var hlsSegmentStartPtsUs: Long = -1L

    @Volatile
    var mirrorFrameSeq: Long = 0L
        private set

    @Volatile
    private var released: Boolean = false

    var onMirrorClientConnected: (() -> Unit)? = null

    fun activePort(): Int = serverSocket?.localPort ?: configuredPort

    fun ensureStarted(port: Int = FCastProtocol.MEDIA_SERVER_PORT) {
        synchronized(startLock) {
            if (serverSocket?.isClosed == false) return
            configuredPort = port
            released = false
            serverJob?.cancel()
            serverJob = scope.launch(Dispatchers.IO) {
                runCatching {
                    val ss = ServerSocket().apply {
                        reuseAddress = true
                        bind(java.net.InetSocketAddress(port))
                    }
                    synchronized(startLock) {
                        if (released) {
                            runCatching { ss.close() }
                            return@launch
                        }
                        serverSocket = ss
                    }
                    while (isActive && !ss.isClosed) {
                        val client = runCatching { ss.accept() }.getOrNull() ?: break
                        launch(Dispatchers.IO) { handleClient(client) }
                    }
                }
            }
        }
    }

    fun registerContentUri(uri: Uri, hostIp: String, fallbackMime: String? = null): Pair<String, SharedMedia> {
        released = false
        ensureStarted()
        val id = UUID.randomUUID().toString().take(8)
        val rawMime = context.contentResolver.getType(uri)
            ?: fallbackMime
            ?: (if (uri.scheme == "file") uri.lastPathSegment?.let { com.example.protocol.FCastProtocol.guessMimeType(it) } else null)
            ?: "video/mp4"
        val safeMime = rawMime.filter { it.isLetterOrDigit() || it in "/.+-" }.ifBlank { "application/octet-stream" }
        var name = "media_$id"
        var size = -1L
        if (uri.scheme == "file") {
            uri.path?.let { path ->
                val f = java.io.File(path)
                if (f.name.isNotBlank()) name = f.name
                if (f.isFile && f.length() > 0L) size = f.length()
            }
        } else {
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val nIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            val sIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                            if (nIdx >= 0 && !cursor.isNull(nIdx)) name = cursor.getString(nIdx)
                            if (sIdx >= 0 && !cursor.isNull(sIdx)) size = cursor.getLong(sIdx)
                        }
                    }
            }
        }
        val entry = SharedMedia(id, uri, safeMime, name, size)
        synchronized(sharedLock) {
            while (shared.size >= 48) {
                val eldestKey = shared.entries.iterator().next().key
                shared.remove(eldestKey)
            }
            shared[id] = entry
        }
        val url = "http://${formatHostForUrl(hostIp)}:${activePort()}/media/$id"
        return url to entry
    }

    fun resetMirrorStream() {
        tsMuxer.reset()
        latestKeyframeTs.set(null)
        tsSubscribers.forEach { it.clear() }
        synchronized(hlsLock) {
            hlsSegments.clear()
            hlsAccumulator.reset()
            hlsNextSeq = 0L
            hlsSegmentStartPtsUs = -1L
        }
        mirrorFrameSeq = 0L
    }

    fun publishH264Config(csd: ByteArray) {
        tsMuxer.setConfig(csd)
    }

    fun publishH264AccessUnit(annexB: ByteArray, ptsUs: Long, isKeyframe: Boolean) {
        val tsChunk = tsMuxer.muxAccessUnit(annexB, ptsUs, isKeyframe)
        if (tsChunk.isEmpty()) return
        if (isKeyframe) {
            latestKeyframeTs.set(tsChunk)
        }
        synchronized(hlsLock) {
            if (hlsSegmentStartPtsUs < 0L) hlsSegmentStartPtsUs = ptsUs
            val elapsedSec = (ptsUs - hlsSegmentStartPtsUs).coerceAtLeast(0L) / 1_000_000.0
            if (isKeyframe && hlsAccumulator.size() > 0 && elapsedSec >= 0.8) {
                finalizeHlsSegmentLocked(elapsedSec.coerceAtLeast(0.5))
                hlsSegmentStartPtsUs = ptsUs
            }
            hlsAccumulator.write(tsChunk)
            // Cap single segment at ~4 MB to protect memory on long sessions
            if (hlsAccumulator.size() >= 4 * 1024 * 1024) {
                finalizeHlsSegmentLocked(elapsedSec.coerceAtLeast(0.5))
                hlsSegmentStartPtsUs = ptsUs
            }
        }
        mirrorFrameSeq += 1
        for (queue in tsSubscribers) {
            if (!queue.offer(tsChunk)) {
                // Drop oldest stale chunk to stay low-latency instead of blocking encoder
                queue.poll()
                queue.offer(tsChunk)
            }
        }
    }

    private fun finalizeHlsSegmentLocked(durationSec: Double) {
        val bytes = hlsAccumulator.toByteArray()
        hlsAccumulator.reset()
        if (bytes.isEmpty()) return
        val seq = hlsNextSeq++
        hlsSegments.addLast(HlsChunk(seq, durationSec, bytes))
        while (hlsSegments.size > 6) {
            hlsSegments.removeFirst()
        }
    }

    /** Kept for legacy tests & quick frame counters. */
    fun publishMirrorFrame(bytes: ByteArray) {
        if (bytes.isNotEmpty()) {
            mirrorFrameSeq += 1
        }
    }

    fun getMirrorStreamUrl(hostIp: String): String {
        ensureStarted()
        return "http://${formatHostForUrl(hostIp)}:${activePort()}/mirror.ts"
    }

    fun getMirrorHlsUrl(hostIp: String): String {
        ensureStarted()
        return "http://${formatHostForUrl(hostIp)}:${activePort()}/mirror.m3u8"
    }

    fun getMirrorViewerUrl(hostIp: String): String {
        ensureStarted()
        return "http://${formatHostForUrl(hostIp)}:${activePort()}/mirror.ts"
    }

    private fun formatHostForUrl(hostIp: String): String {
        val clean = hostIp.trim().ifBlank { "127.0.0.1" }
        return if (clean.contains(':') && !clean.startsWith("[")) "[$clean]" else clean
    }

    private fun handleClient(socket: Socket) {
        runCatching {
            socket.tcpNoDelay = true
            socket.soTimeout = 10_000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val reqLine = reader.readLine()?.take(2048) ?: return
            val parts = reqLine.split(" ")
            val method = parts.getOrNull(0)?.uppercase() ?: "GET"
            val path = parts.getOrNull(1) ?: "/"
            val headOnly = method == "HEAD"
            var rangeHeader: String? = null
            var headerCount = 0
            while (headerCount < 64) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                headerCount++
                if (line.length <= 1024 && line.lowercase().startsWith("range:")) {
                    rangeHeader = line.substringAfter(':').trim()
                }
            }
            socket.soTimeout = 0
            val out = socket.getOutputStream()
            when {
                path.startsWith("/media/") -> {
                    val id = path.removePrefix("/media/")
                        .substringBefore("?")
                        .substringBefore("#")
                        .trimEnd('/')
                    val media = synchronized(sharedLock) { shared[id] }
                    if (media == null) {
                        sendSimple(out, "404 Not Found", "text/plain", "Not found".toByteArray(), headOnly)
                    } else {
                        serveMedia(out, media, rangeHeader, headOnly)
                    }
                }
                path.startsWith("/mirror.m3u8") -> {
                    val snapshot = synchronized(hlsLock) { hlsSegments.toList() }
                    val items = snapshot.map {
                        HlsProtocol.HlsSegment(
                            index = it.seq,
                            durationSec = it.durationSec,
                            uri = "/mirror/seg_${it.seq}.ts",
                        )
                    }
                    val targetDur = snapshot.maxOfOrNull { kotlin.math.ceil(it.durationSec).toInt() } ?: 2
                    val mediaSeq = snapshot.firstOrNull()?.seq ?: 0L
                    val body = HlsProtocol.buildLiveMediaPlaylist(targetDur, mediaSeq, items)
                        .toByteArray(Charsets.UTF_8)
                    val resp = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: ${HlsProtocol.MIME_PLAYLIST}\r\n" +
                        "Cache-Control: no-cache, no-store\r\n" +
                        "Content-Length: ${body.size}\r\n" +
                        "X-Content-Type-Options: nosniff\r\n" +
                        "Connection: close\r\n\r\n"
                    out.write(resp.toByteArray())
                    if (!headOnly) out.write(body)
                    out.flush()
                }
                path.startsWith("/mirror/seg_") -> {
                    val seq = path.removePrefix("/mirror/seg_")
                        .substringBefore(".ts")
                        .toLongOrNull()
                    val chunk = if (seq != null) synchronized(hlsLock) { hlsSegments.firstOrNull { it.seq == seq } } else null
                    if (chunk == null) {
                        sendSimple(out, "404 Not Found", "text/plain", "Segment expired".toByteArray(), headOnly)
                    } else {
                        sendSimple(out, "200 OK", HlsProtocol.MIME_TS_SEGMENT, chunk.data, headOnly)
                    }
                }
                path.startsWith("/mirror.ts") -> serveMpegTsStream(socket, out, headOnly)
                path.startsWith("/mirror") -> {
                    val html = """
                        <!doctype html><html><head><meta charset="utf-8"><title>RC Live Mirror</title>
                        <style>body{margin:0;padding:32px;background:#000;color:#e5e5e5;font-family:sans-serif}code{color:#00e5ff}</style>
                        </head><body><h2>RC Live Screen Mirror (MPEG-TS &amp; HLS RFC 8216)</h2>
                        <p>Open <code>/mirror.ts</code> or <code>/mirror.m3u8</code> in FCast, DLNA, VLC, Safari, or mpv.</p></body></html>
                    """.trimIndent().toByteArray(Charsets.UTF_8)
                    sendSimple(out, "200 OK", "text/html; charset=utf-8", html, headOnly)
                }
                else -> sendSimple(out, "200 OK", "text/plain", "FCast Media Server Ready".toByteArray(), headOnly)
            }
        }.also {
            runCatching { socket.close() }
        }
    }

    private fun serveMedia(out: OutputStream, media: SharedMedia, rangeHeader: String?, headOnly: Boolean) {
        val total = media.sizeBytes
        val pfd = runCatching { context.contentResolver.openAssetFileDescriptor(media.uri, "r") }.getOrNull()
        if (pfd == null) {
            sendSimple(out, "404 Not Found", "text/plain", "Media unavailable".toByteArray(), headOnly)
            return
        }
        pfd.use { afd ->
            val actualSize = if (total > 0) total else afd.length
            val input = afd.createInputStream()
            input.use { stream ->
                when (val parsed = parseHttpByteRange(rangeHeader, actualSize)) {
                    is ByteRangeResult.Unsatisfiable -> {
                        val header416 = "HTTP/1.1 416 Range Not Satisfiable\r\n" +
                            "Content-Range: bytes */$actualSize\r\n" +
                            "X-Content-Type-Options: nosniff\r\n" +
                            "Connection: close\r\n\r\n"
                        out.write(header416.toByteArray())
                        out.flush()
                    }
                    is ByteRangeResult.Partial -> {
                        val len = (parsed.end - parsed.start + 1).coerceAtLeast(0L)
                        val header = "HTTP/1.1 206 Partial Content\r\n" +
                            "Content-Type: ${media.mimeType}\r\n" +
                            "Accept-Ranges: bytes\r\n" +
                            "Content-Range: bytes ${parsed.start}-${parsed.end}/$actualSize\r\n" +
                            "Content-Length: $len\r\n" +
                            "X-Content-Type-Options: nosniff\r\n" +
                            "Connection: close\r\n\r\n"
                        out.write(header.toByteArray())
                        if (!headOnly) {
                            skipFully(stream, parsed.start)
                            copyBytes(stream, out, len)
                        }
                        out.flush()
                    }
                    is ByteRangeResult.Full -> {
                        val lenLine = if (actualSize > 0) "Content-Length: $actualSize\r\n" else ""
                        val header = "HTTP/1.1 200 OK\r\n" +
                            "Content-Type: ${media.mimeType}\r\n" +
                            "Accept-Ranges: bytes\r\n" +
                            "X-Content-Type-Options: nosniff\r\n" +
                            lenLine +
                            "Connection: close\r\n\r\n"
                        out.write(header.toByteArray())
                        if (!headOnly) {
                            val buf = ByteArray(16 * 1024)
                            while (!released) {
                                val r = stream.read(buf)
                                if (r == -1) break
                                out.write(buf, 0, r)
                            }
                        }
                        out.flush()
                    }
                }
            }
        }
    }

    private fun serveMpegTsStream(socket: Socket, out: OutputStream, headOnly: Boolean) {
        val header = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: video/mp2t\r\n" +
            "Cache-Control: no-cache, no-store\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray())
        out.flush()
        if (headOnly) return

        val queue = LinkedBlockingQueue<ByteArray>(90)
        tsSubscribers.add(queue)
        onMirrorClientConnected?.invoke()
        try {
            // Immediately seed late-joining receiver with cached PAT+PMT+SPS/PPS+IDR keyframe
            latestKeyframeTs.get()?.let { kf ->
                out.write(kf)
                out.flush()
            }
            while (!released && !socket.isClosed) {
                val chunk = queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                out.write(chunk)
                out.flush()
            }
        } catch (_: Throwable) {
            // Receiver disconnected cleanly
        } finally {
            tsSubscribers.remove(queue)
        }
    }

    private fun skipFully(input: java.io.InputStream, count: Long) {
        var remaining = count
        val scratch = ByteArray(8192)
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else {
                val r = input.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
                if (r <= 0) break
                remaining -= r
            }
        }
    }

    private fun copyBytes(input: java.io.InputStream, out: OutputStream, maxBytes: Long) {
        val buf = ByteArray(16 * 1024)
        var remaining = maxBytes
        while (remaining > 0 && !released) {
            val toRead = minOf(buf.size.toLong(), remaining).toInt()
            val r = input.read(buf, 0, toRead)
            if (r == -1) break
            out.write(buf, 0, r)
            remaining -= r
        }
    }

    private fun sendSimple(out: OutputStream, status: String, mime: String, body: ByteArray, headOnly: Boolean = false) {
        val resp = "HTTP/1.1 $status\r\n" +
            "Content-Type: $mime\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            "Connection: close\r\n\r\n"
        out.write(resp.toByteArray())
        if (!headOnly) out.write(body)
        out.flush()
    }

    fun release() {
        released = true
        tsSubscribers.clear()
        serverJob?.cancel()
        runCatching { serverSocket?.close() }
        serverSocket = null
        synchronized(sharedLock) { shared.clear() }
        synchronized(hlsLock) {
            hlsSegments.clear()
            hlsAccumulator.reset()
        }
        latestKeyframeTs.set(null)
    }

    sealed interface ByteRangeResult {
        data object Full : ByteRangeResult
        data class Partial(val start: Long, val end: Long) : ByteRangeResult
        data object Unsatisfiable : ByteRangeResult
    }

    companion object {
        internal fun parseHttpByteRange(rangeHeader: String?, totalSize: Long): ByteRangeResult {
            if (rangeHeader.isNullOrBlank() || totalSize <= 0L) return ByteRangeResult.Full
            val trimmed = rangeHeader.trim()
            if (!trimmed.startsWith("bytes=", ignoreCase = true)) return ByteRangeResult.Full
            val spec = trimmed.substring(6).substringBefore(',').trim()
            val dash = spec.indexOf('-')
            if (dash < 0) return ByteRangeResult.Full
            val startStr = spec.substring(0, dash).trim()
            val endStr = spec.substring(dash + 1).trim()
            if (startStr.isEmpty() && endStr.isEmpty()) return ByteRangeResult.Full

            return if (startStr.isEmpty()) {
                val suffixLen = endStr.toLongOrNull() ?: return ByteRangeResult.Full
                if (suffixLen <= 0L) return ByteRangeResult.Unsatisfiable
                val start = (totalSize - suffixLen).coerceAtLeast(0L)
                ByteRangeResult.Partial(start, totalSize - 1L)
            } else {
                val start = startStr.toLongOrNull() ?: return ByteRangeResult.Full
                if (start < 0L || start >= totalSize) return ByteRangeResult.Unsatisfiable
                val end = if (endStr.isEmpty()) {
                    totalSize - 1L
                } else {
                    val parsedEnd = endStr.toLongOrNull() ?: return ByteRangeResult.Full
                    if (parsedEnd < start) return ByteRangeResult.Unsatisfiable
                    parsedEnd.coerceAtMost(totalSize - 1L)
                }
                ByteRangeResult.Partial(start, end)
            }
        }
    }
}
