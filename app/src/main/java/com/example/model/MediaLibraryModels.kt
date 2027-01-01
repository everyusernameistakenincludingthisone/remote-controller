package com.example.model

enum class MediaCategory(val id: String, val label: String) {
    ALL("all", "All"),
    MOVIES("movies", "Movies"),
    SERIES("series", "Series"),
    SONGS("songs", "Songs"),
    ALBUMS("albums", "Albums"),
    VIDEOS("videos", "Videos"),
    PHOTOS("photos", "Photos"),
    STREAMS("streams", "Streams"),
    RECEIVED("received", "Received"),
    TORRENTS_BT("torrents_bt", "Torrents"),
    TORRENTS_I2P("torrents_i2p", "Private Torrents");

    companion object {
        val assignableEntries: List<MediaCategory> =
            listOf(MOVIES, SERIES, SONGS, ALBUMS, VIDEOS, PHOTOS, STREAMS, RECEIVED, TORRENTS_BT, TORRENTS_I2P)

        fun fromId(id: String?): MediaCategory =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: VIDEOS
    }
}

enum class MediaSourceType(val id: String) {
    LOCAL_URI("local"),
    REMOTE_URL("url");

    companion object {
        fun fromId(id: String?): MediaSourceType =
            if (id.equals("url", ignoreCase = true)) REMOTE_URL else LOCAL_URI
    }
}

data class MediaItemEntry(
    val id: String,
    val title: String,
    val category: MediaCategory,
    val sourceType: MediaSourceType,
    val uriOrUrl: String,
    val mimeType: String,
    val seriesName: String = "",
    val seasonNumber: Int = 1,
    val episodeNumber: Int = 1,
    val artistOrAlbum: String = "",
    val durationSec: Double = 0.0,
    val positionSec: Double = 0.0,
    val watched: Boolean = false,
    val addedAtMs: Long = System.currentTimeMillis(),
    val lastPlayedAtMs: Long = 0L,
    val sourceOrigin: String = "local", // "local", "url", "received"
) {
    val isImage: Boolean
        get() = category == MediaCategory.PHOTOS || mimeType.startsWith("image/")

    val isAudio: Boolean
        get() = category == MediaCategory.SONGS || category == MediaCategory.ALBUMS || mimeType.startsWith("audio/")

    val progressFraction: Float
        get() = if (durationSec > 0.0) (positionSec / durationSec).toFloat().coerceIn(0f, 1f) else 0f

    val subtitleLabel: String
        get() = buildString {
            when (category) {
                MediaCategory.SERIES -> {
                    if (seriesName.isNotBlank()) append(seriesName).append(" • ")
                    append("S%02dE%02d".format(seasonNumber.coerceAtLeast(1), episodeNumber.coerceAtLeast(1)))
                }
                MediaCategory.SONGS, MediaCategory.ALBUMS -> {
                    append(artistOrAlbum.ifBlank { category.label })
                }
                else -> {
                    append(category.label)
                }
            }
            if (durationSec > 0.0) {
                append(" • ").append(formatMediaDuration(durationSec))
            }
            if (sourceOrigin == "received" && category != MediaCategory.RECEIVED) {
                append(" • Received")
            }
        }
}

data class SeriesGroup(
    val name: String,
    val episodes: List<MediaItemEntry>,
) {
    val watchedCount: Int get() = episodes.count { it.watched }
    val nextEpisode: MediaItemEntry get() = episodes.firstOrNull { !it.watched } ?: episodes.first()
}

data class MediaPlaylist(
    val id: String,
    val name: String,
    val itemIds: List<String> = emptyList(),
)

private val SERIES_CATEGORY_REGEX = Regex("s\\d{1,2}e\\d{1,2}|ep\\s*\\d+|episode\\s*\\d+")
private val SERIES_HINT_REGEX = Regex("(.+?)[\\s._-]+S(\\d{1,2})E(\\d{1,2})", RegexOption.IGNORE_CASE)

fun inferCategoryFromMime(mimeType: String, nameOrUrl: String = ""): MediaCategory {
    val lowerMime = mimeType.lowercase()
    val lowerName = nameOrUrl.lowercase()
    return when {
        lowerMime.startsWith("image/") -> MediaCategory.PHOTOS
        lowerMime.startsWith("audio/") -> MediaCategory.SONGS
        lowerName.contains(".m3u8") || lowerName.contains(".mpd") -> MediaCategory.STREAMS
        SERIES_CATEGORY_REGEX.containsMatchIn(lowerName) -> MediaCategory.SERIES
        lowerMime.startsWith("video/") -> MediaCategory.VIDEOS
        else -> MediaCategory.STREAMS
    }
}

fun parseSeriesHint(title: String): Triple<String, Int, Int>? {
    val m = SERIES_HINT_REGEX.find(title) ?: return null
    val name = m.groupValues[1].replace('.', ' ').replace('_', ' ').trim()
    val season = m.groupValues[2].toIntOrNull()?.coerceAtLeast(1) ?: 1
    val ep = m.groupValues[3].toIntOrNull()?.coerceAtLeast(1) ?: 1
    return if (name.isNotBlank()) Triple(name, season, ep) else null
}

fun formatMediaDuration(sec: Double): String {
    val total = sec.coerceAtLeast(0.0).toInt()
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
