package com.example.protocol

import java.util.Locale

/**
 * Pure Kotlin **HLS (HTTP Live Streaming, RFC 8216)** playlist generator and parser.
 *
 * Used for:
 * - Serving live screen-mirror / local MPEG-TS streams as RFC 8216 `.m3u8` playlists
 *   for Smart TVs, Safari, Chrome, mpv, and Android VideoView
 * - Validating and inspecting `.m3u8` master & media playlists before casting
 */
object HlsProtocol {

    const val MIME_PLAYLIST = "application/vnd.apple.mpegurl"
    const val MIME_TS_SEGMENT = "video/mp2t"

    data class HlsSegment(
        val index: Long,
        val durationSec: Double,
        val uri: String,
        val title: String = "",
    )

    data class HlsPlaylist(
        val isValid: Boolean,
        val isMaster: Boolean,
        val isVod: Boolean,
        val version: Int,
        val targetDurationSec: Int,
        val mediaSequence: Long,
        val segments: List<HlsSegment>,
        val variantUrls: List<String>,
    )

    /** Generates an RFC 8216 live sliding-window media playlist for `/mirror.m3u8`. */
    fun buildLiveMediaPlaylist(
        targetDurationSec: Int,
        mediaSequence: Long,
        segments: List<HlsSegment>,
        version: Int = 3,
    ): String = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-VERSION:$version")
        appendLine("#EXT-X-TARGETDURATION:${targetDurationSec.coerceAtLeast(1)}")
        appendLine("#EXT-X-MEDIA-SEQUENCE:${mediaSequence.coerceAtLeast(0L)}")
        for (seg in segments) {
            val dur = if (seg.durationSec.isFinite() && seg.durationSec > 0.0) seg.durationSec else 1.0
            appendLine("#EXTINF:${String.format(Locale.US, "%.3f", dur)},${seg.title}")
            appendLine(seg.uri)
        }
    }

    /** Generates an RFC 8216 VOD playlist referencing one or more `.ts` media segments. */
    fun buildVodPlaylist(
        targetDurationSec: Int,
        segments: List<HlsSegment>,
        version: Int = 3,
    ): String = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-VERSION:$version")
        appendLine("#EXT-X-PLAYLIST-TYPE:VOD")
        appendLine("#EXT-X-TARGETDURATION:${targetDurationSec.coerceAtLeast(1)}")
        appendLine("#EXT-X-MEDIA-SEQUENCE:0")
        for (seg in segments) {
            val dur = if (seg.durationSec.isFinite() && seg.durationSec > 0.0) seg.durationSec else 1.0
            appendLine("#EXTINF:${String.format(Locale.US, "%.3f", dur)},${seg.title}")
            appendLine(seg.uri)
        }
        appendLine("#EXT-X-ENDLIST")
    }

    /** Parses and validates an RFC 8216 `.m3u8` playlist (master or media). */
    fun parsePlaylist(raw: String): HlsPlaylist {
        val lines = raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (lines.isEmpty() || !lines.first().startsWith("#EXTM3U")) {
            return HlsPlaylist(
                isValid = false,
                isMaster = false,
                isVod = false,
                version = 0,
                targetDurationSec = 0,
                mediaSequence = 0L,
                segments = emptyList(),
                variantUrls = emptyList(),
            )
        }

        var version = 1
        var targetDuration = 0
        var mediaSeq = 0L
        var isMaster = false
        var isVod = false
        var pendingDur: Double? = null
        var pendingTitle = ""
        var expectingVariant = false
        val segments = mutableListOf<HlsSegment>()
        val variants = mutableListOf<String>()
        var nextIndex = 0L

        for (line in lines.drop(1)) {
            when {
                line.startsWith("#EXT-X-VERSION:") -> {
                    version = line.substringAfter(':').trim().toIntOrNull() ?: version
                }
                line.startsWith("#EXT-X-TARGETDURATION:") -> {
                    targetDuration = line.substringAfter(':').trim().toIntOrNull() ?: targetDuration
                }
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
                    mediaSeq = line.substringAfter(':').trim().toLongOrNull() ?: mediaSeq
                    nextIndex = mediaSeq
                }
                line.startsWith("#EXT-X-ENDLIST") -> isVod = true
                line.startsWith("#EXT-X-STREAM-INF:") -> {
                    isMaster = true
                    expectingVariant = true
                }
                line.startsWith("#EXTINF:") -> {
                    val body = line.substringAfter(':')
                    pendingDur = body.substringBefore(',').trim().toDoubleOrNull() ?: 0.0
                    pendingTitle = body.substringAfter(',', "").trim()
                }
                line.startsWith("#") -> Unit
                expectingVariant -> {
                    variants.add(line)
                    expectingVariant = false
                }
                pendingDur != null -> {
                    segments.add(HlsSegment(nextIndex++, pendingDur, line, pendingTitle))
                    pendingDur = null
                    pendingTitle = ""
                }
            }
        }

        return HlsPlaylist(
            isValid = true,
            isMaster = isMaster,
            isVod = isVod,
            version = version,
            targetDurationSec = targetDuration,
            mediaSequence = mediaSeq,
            segments = segments,
            variantUrls = variants,
        )
    }

    fun isHlsUrl(url: String): Boolean {
        val clean = url.trim().substringBefore('?').substringBefore('#').lowercase(Locale.US)
        return clean.endsWith(".m3u8") || clean.endsWith(".m3u")
    }
}
