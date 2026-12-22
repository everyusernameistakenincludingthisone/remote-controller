package com.example.protocol

import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * FCast Protocol v4 (by FUTO) wire implementation.
 * - Transport: TCP port 46899 (plaintext Version handshake → in-place TLS 1.3 upgrade)
 * - Discovery: mDNS `_fcast._tcp.` with TXT records `v=4` and `fp=<base64 sha256 spki>`
 * - Framing: uint32_le size (= 1 + body.size) | uint8 opcode | payload
 * - Max packet size: 512 KiB
 *
 * Official specification: https://docs.fcast.org
 * Repository: https://gitlab.futo.org/videostreaming/fcast
 */
object FCastProtocol {
    const val DEFAULT_PORT = 46899
    const val MEDIA_SERVER_PORT = 46898
    const val SERVICE_TYPE = "_fcast._tcp."
    const val PROTOCOL_VERSION = 4
    const val MAX_PACKET_SIZE = 512 * 1024

    // Opcodes (v1..v4)
    const val OP_NONE: Int = 0
    const val OP_PLAY: Int = 1
    const val OP_PAUSE: Int = 2
    const val OP_RESUME: Int = 3
    const val OP_STOP: Int = 4
    const val OP_SEEK: Int = 5
    const val OP_PLAYBACK_UPDATE: Int = 6
    const val OP_VOLUME_UPDATE: Int = 7
    const val OP_SET_VOLUME: Int = 8
    const val OP_PLAYBACK_ERROR: Int = 9
    const val OP_SET_SPEED: Int = 10
    const val OP_VERSION: Int = 11
    const val OP_PING: Int = 12
    const val OP_PONG: Int = 13
    const val OP_INITIAL: Int = 14
    const val OP_PLAY_UPDATE: Int = 15
    const val OP_SET_PLAYLIST_ITEM: Int = 16
    const val OP_SUBSCRIBE_EVENT: Int = 17
    const val OP_UNSUBSCRIBE_EVENT: Int = 18
    const val OP_EVENT: Int = 19
    const val OP_FLATBUF: Int = 20
    const val OP_RESOURCE: Int = 21

    // PlaybackState values per FCast spec
    const val STATE_IDLE = 0
    const val STATE_PLAYING = 1
    const val STATE_PAUSED = 2

    data class Packet(val opcode: Int, val bodyJson: String?)

    data class PlayRequest(
        val container: String,
        val url: String? = null,
        val content: String? = null,
        val time: Double? = null,
        val volume: Double? = null,
        val speed: Double? = null,
        val title: String? = null,
    )

    data class PlaybackStateUpdate(
        val state: Int = STATE_IDLE,
        val time: Double = 0.0,
        val duration: Double = 0.0,
        val speed: Double = 1.0,
        val itemIndex: Int = 0,
    )

    fun encodePacket(opcode: Int, jsonBody: String? = null): ByteArray {
        val bodyBytes = jsonBody?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
        val sizeField = 1 + bodyBytes.size
        require(sizeField <= MAX_PACKET_SIZE) { "FCast packet exceeds 512 KiB limit ($sizeField bytes)" }
        val buf = ByteBuffer.allocate(4 + sizeField).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(sizeField)
        buf.put((opcode and 0xFF).toByte())
        if (bodyBytes.isNotEmpty()) buf.put(bodyBytes)
        return buf.array()
    }

    fun writePacket(out: OutputStream, opcode: Int, jsonBody: String? = null) {
        val packet = encodePacket(opcode, jsonBody)
        synchronized(out) {
            out.write(packet)
            out.flush()
        }
    }

    fun readPacket(input: InputStream): Packet? {
        val header = ByteArray(5)
        if (!readFully(input, header)) return null
        val size = ByteBuffer.wrap(header, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
        if (size < 1 || size > MAX_PACKET_SIZE) return null
        val opcode = header[4].toInt() and 0xFF
        val bodyLen = size - 1
        if (bodyLen == 0) return Packet(opcode, null)
        val body = ByteArray(bodyLen)
        if (!readFully(input, body)) return null
        return Packet(opcode, String(body, Charsets.UTF_8))
    }

    private fun readFully(input: InputStream, dst: ByteArray): Boolean {
        var offset = 0
        while (offset < dst.size) {
            val read = input.read(dst, offset, dst.size - offset)
            if (read == -1) return false
            offset += read
        }
        return true
    }

    fun versionBody(version: Int = PROTOCOL_VERSION): String =
        JSONObject().put("version", version).toString()

    fun initialSenderBody(displayName: String = "RC Universal"): String =
        JSONObject().put("displayName", displayName).put("appName", "RC").toString()

    fun initialReceiverBody(
        displayName: String = "RC Receiver",
        volume: Double = 1.0,
        playUrl: String? = null,
        container: String? = null,
    ): String {
        val obj = JSONObject()
            .put("displayName", displayName)
            .put("appName", "RC")
            .put("volume", volume)
        if (playUrl != null && container != null) {
            obj.put("playData", JSONObject().put("container", container).put("url", playUrl))
        }
        return obj.toString()
    }

    fun playBody(req: PlayRequest): String {
        val obj = JSONObject().put("container", req.container)
        if (req.url != null) obj.put("url", req.url)
        if (req.content != null) obj.put("content", req.content)
        if (req.time != null) obj.put("time", req.time)
        if (req.volume != null) obj.put("volume", req.volume.coerceIn(0.0, 1.0))
        if (req.speed != null) obj.put("speed", req.speed.coerceIn(0.25, 4.0))
        if (!req.title.isNullOrBlank()) {
            obj.put(
                "metadata",
                JSONObject().put("type", 0).put("title", req.title),
            )
        }
        return obj.toString()
    }

    fun seekBody(timeSeconds: Double): String =
        JSONObject().put("time", timeSeconds.coerceAtLeast(0.0)).toString()

    fun setVolumeBody(volume: Double): String =
        JSONObject().put("volume", volume.coerceIn(0.0, 1.0)).toString()

    fun setSpeedBody(speed: Double): String =
        JSONObject().put("speed", speed.coerceIn(0.25, 4.0)).toString()

    fun playbackUpdateBody(update: PlaybackStateUpdate): String =
        JSONObject()
            .put("generationTime", System.currentTimeMillis())
            .put("state", update.state)
            .put("time", update.time)
            .put("duration", update.duration)
            .put("speed", update.speed)
            .put("itemIndex", update.itemIndex)
            .toString()

    fun volumeUpdateBody(volume: Double): String =
        JSONObject()
            .put("generationTime", System.currentTimeMillis())
            .put("volume", volume.coerceIn(0.0, 1.0))
            .toString()

    fun playbackErrorBody(message: String): String =
        JSONObject().put("message", message).toString()

    fun parsePlayRequest(json: String?): PlayRequest? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(json)
            val meta = obj.optJSONObject("metadata")
            PlayRequest(
                container = obj.optString("container", "video/mp4"),
                url = if (obj.has("url") && !obj.isNull("url")) obj.getString("url") else null,
                content = if (obj.has("content") && !obj.isNull("content")) obj.getString("content") else null,
                time = if (obj.has("time") && !obj.isNull("time")) obj.getDouble("time") else null,
                volume = if (obj.has("volume") && !obj.isNull("volume")) obj.getDouble("volume") else null,
                speed = if (obj.has("speed") && !obj.isNull("speed")) obj.getDouble("speed") else null,
                title = meta?.optString("title")?.takeIf { it.isNotBlank() },
            )
        }.getOrNull()
    }

    fun parsePlaybackUpdate(json: String?): PlaybackStateUpdate? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(json)
            PlaybackStateUpdate(
                state = obj.optInt("state", STATE_IDLE),
                time = obj.optDouble("time", 0.0),
                duration = obj.optDouble("duration", 0.0),
                speed = obj.optDouble("speed", 1.0),
                itemIndex = obj.optInt("itemIndex", 0),
            )
        }.getOrNull()
    }

    fun parseVolumeUpdate(json: String?): Double? {
        if (json.isNullOrBlank()) return null
        return runCatching { JSONObject(json).optDouble("volume", Double.NaN).takeIf { !it.isNaN() } }.getOrNull()
    }

    fun parseVersion(json: String?): Int? {
        if (json.isNullOrBlank()) return null
        return runCatching { JSONObject(json).optInt("version", -1).takeIf { it > 0 } }.getOrNull()
    }

    fun guessMimeType(urlOrName: String): String {
        val lower = urlOrName.lowercase()
        return when {
            lower.contains(".m3u8") -> "application/vnd.apple.mpegurl"
            lower.contains(".mpd") -> "application/dash+xml"
            lower.contains(".webm") -> "video/webm"
            lower.contains(".mkv") -> "video/x-matroska"
            lower.contains(".mov") -> "video/quicktime"
            lower.contains(".mp3") -> "audio/mpeg"
            lower.contains(".flac") -> "audio/flac"
            lower.contains(".ogg") || lower.contains(".opus") -> "audio/ogg"
            lower.contains(".wav") -> "audio/wav"
            lower.contains(".m4a") || lower.contains(".aac") -> "audio/mp4"
            lower.contains(".jpg") || lower.contains(".jpeg") -> "image/jpeg"
            lower.contains(".png") -> "image/png"
            lower.contains(".webp") -> "image/webp"
            else -> "video/mp4"
        }
    }

    /**
     * Parses `rawHost` (supports plain IP/hostname or `host:port`) and `rawPort` into `(host, port)`.
     */
    fun parseHostAndPort(
        rawHost: String,
        rawPort: String = "",
        defaultPort: Int = DEFAULT_PORT,
    ): Pair<String, Int> {
        val trimmedHost = rawHost.trim()
        val parsedInline = if (trimmedHost.count { it == ':' } == 1) {
            val h = trimmedHost.substringBefore(':').trim()
            val p = trimmedHost.substringAfter(':').trim().toIntOrNull()
            if (p != null && p in 1..65535) h to p else trimmedHost to null
        } else {
            trimmedHost to null
        }
        val explicitPort = rawPort.trim().toIntOrNull()?.takeIf { it in 1..65535 }
        val finalPort = parsedInline.second ?: explicitPort ?: defaultPort
        return parsedInline.first to finalPort
    }
}
