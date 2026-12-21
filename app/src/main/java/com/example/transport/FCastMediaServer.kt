package com.example.transport

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.protocol.FCastProtocol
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * Local HTTP media streaming server (port 46898) for FCast v4 casting:
 * - Serves picked local videos, audio, and images from content:// URIs with strict HTTP Range seeking.
 * - Serves live Screen Mirroring frames at `/mirror.mjpg` (MJPEG multipart) and `/mirror` HTML page.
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

    private val shared = ConcurrentHashMap<String, SharedMedia>()
    private val startLock = Any()
    @Volatile
    private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null

    private val latestMirrorJpeg = AtomicReference<ByteArray?>(null)
    @Volatile
    var mirrorFrameSeq: Long = 0L
        private set

    @Volatile
    private var released: Boolean = false

    fun ensureStarted(port: Int = FCastProtocol.MEDIA_SERVER_PORT) {
        synchronized(startLock) {
            if (serverSocket?.isClosed == false) return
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
        val rawMime = context.contentResolver.getType(uri) ?: fallbackMime ?: "video/mp4"
        val safeMime = rawMime.filter { it.isLetterOrDigit() || it in "/.+-" }.ifBlank { "application/octet-stream" }
        var name = "media_$id"
        var size = -1L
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
        // Keep shared map bounded to avoid unbounded memory growth
        if (shared.size >= 32) {
            shared.keys.firstOrNull()?.let { shared.remove(it) }
        }
        val entry = SharedMedia(id, uri, safeMime, name, size)
        shared[id] = entry
        val url = "http://$hostIp:${FCastProtocol.MEDIA_SERVER_PORT}/media/$id"
        return url to entry
    }

    fun publishMirrorFrame(jpegBytes: ByteArray) {
        latestMirrorJpeg.set(jpegBytes)
        mirrorFrameSeq += 1
    }

    fun getMirrorStreamUrl(hostIp: String): String {
        ensureStarted()
        return "http://$hostIp:${FCastProtocol.MEDIA_SERVER_PORT}/mirror.mjpg"
    }

    fun getMirrorViewerUrl(hostIp: String): String {
        ensureStarted()
        return "http://$hostIp:${FCastProtocol.MEDIA_SERVER_PORT}/mirror"
    }

    private fun handleClient(socket: Socket) {
        runCatching {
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
                    val id = path.removePrefix("/media/").substringBefore("?")
                    val media = shared[id]
                    if (media == null) {
                        sendSimple(out, "404 Not Found", "text/plain", "Not found".toByteArray(), headOnly)
                    } else {
                        serveMedia(out, media, rangeHeader, headOnly)
                    }
                }
                path.startsWith("/mirror.mjpg") -> serveMjpegStream(socket, out)
                path.startsWith("/mirror") -> {
                    val html = """
                        <!doctype html><html><head><meta charset="utf-8"><title>RC Mirror</title>
                        <style>html,body{margin:0;height:100%;background:#000;display:flex;align-items:center;justify-content:center}img{max-width:100%;max-height:100%;object-fit:contain}</style>
                        </head><body><img src="/mirror.mjpg" alt="Screen Mirror" /></body></html>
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
        val pfd = context.contentResolver.openAssetFileDescriptor(media.uri, "r") ?: return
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

    private fun serveMjpegStream(socket: Socket, out: OutputStream) {
        val boundary = "rcframe"
        val header = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: multipart/x-mixed-replace; boundary=$boundary\r\n" +
            "Cache-Control: no-cache\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray())
        out.flush()
        var lastSeq = -1L
        while (!released && !socket.isClosed) {
            val seq = mirrorFrameSeq
            val frame = latestMirrorJpeg.get()
            if (frame != null && seq != lastSeq) {
                lastSeq = seq
                val partHeader = "--$boundary\r\nContent-Type: image/jpeg\r\nContent-Length: ${frame.size}\r\n\r\n"
                val ok = runCatching {
                    out.write(partHeader.toByteArray())
                    out.write(frame)
                    out.write("\r\n".toByteArray())
                    out.flush()
                }.isSuccess
                if (!ok) break
            } else {
                Thread.sleep(33)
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
        serverJob?.cancel()
        runCatching { serverSocket?.close() }
        serverSocket = null
        shared.clear()
        latestMirrorJpeg.set(null)
    }

    sealed interface ByteRangeResult {
        data object Full : ByteRangeResult
        data class Partial(val start: Long, val end: Long) : ByteRangeResult
        data object Unsatisfiable : ByteRangeResult
    }

    companion object {
        /**
         * Parses an HTTP `Range` header strictly per RFC 9110 §14.1.2.
         * - Unknown units or malformed syntax are ignored ([ByteRangeResult.Full]).
         * - `bytes=-0`, `start >= totalSize`, or `end < start` return [ByteRangeResult.Unsatisfiable].
         * - Multi-range requests serve the first satisfiable range cleanly as `206 Partial Content`.
         */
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
