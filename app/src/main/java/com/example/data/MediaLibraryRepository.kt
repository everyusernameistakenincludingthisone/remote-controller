package com.example.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.example.model.MediaCategory
import com.example.model.MediaItemEntry
import com.example.model.MediaPlaylist
import com.example.model.MediaSourceType
import com.example.model.inferCategoryFromMime
import com.example.model.parseSeriesHint
import com.example.protocol.FCastProtocol
import com.example.security.AppSecurityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Local atomic JSON repository for the RC Multimedia Manager.
 * Persists Movies, Series (seasons/episodes), Songs, Videos, Photos, Streams, Received FCast items,
 * playlists, and resume positions — zero extra permissions needed (uses SAF persistable URI grants).
 */
class MediaLibraryRepository(
    private val context: Context,
    private val storageFile: File = File(context.filesDir, "media_library_v1.json"),
) {
    private val lock = Any()

    private val _items = MutableStateFlow<List<MediaItemEntry>>(emptyList())
    val items: StateFlow<List<MediaItemEntry>> = _items.asStateFlow()

    private val _playlists = MutableStateFlow<List<MediaPlaylist>>(emptyList())
    val playlists: StateFlow<List<MediaPlaylist>> = _playlists.asStateFlow()

    init {
        loadFromDisk()
    }

    private fun loadFromDisk() {
        synchronized(lock) {
            if (!storageFile.exists()) return
            runCatching {
                val raw = storageFile.readText(Charsets.UTF_8)
                val root = JSONObject(raw)
                _items.value = parseItemsJson(root.optJSONArray("items"))
                _playlists.value = parsePlaylistsJson(root.optJSONArray("playlists"))
            }
        }
    }

    private fun persistLocked() {
        runCatching {
            val root = JSONObject()
                .put("version", SCHEMA_VERSION)
                .put("items", itemsToJson(_items.value))
                .put("playlists", playlistsToJson(_playlists.value))
            val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(storageFile)) {
                storageFile.writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    suspend fun addLocalUri(
        uri: Uri,
        requestedCategory: MediaCategory? = null,
        seriesNameOverride: String = "",
        persistNow: Boolean = true,
    ): MediaItemEntry = withContext(Dispatchers.IO) {
        val uriString = uri.toString()
        synchronized(lock) {
            _items.value.firstOrNull { it.uriOrUrl == uriString }
        }?.let { return@withContext it }

        val rawMime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        var displayName = uri.lastPathSegment?.substringAfterLast('/')?.substringBefore('?') ?: "Media"
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0 && !cursor.isNull(idx)) {
                            displayName = cursor.getString(idx).ifBlank { displayName }
                        }
                    }
                }
        }

        val mime = rawMime?.takeIf { it.isNotBlank() } ?: FCastProtocol.guessMimeType(displayName)
        var title = displayName.substringBeforeLast('.').ifBlank { displayName }
        var durationSec = 0.0
        var artistOrAlbum = ""

        if (!mime.startsWith("image/")) {
            val mmr = MediaMetadataRetriever()
            runCatching {
                mmr.setDataSource(context, uri)
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.trim()?.takeIf { it.isNotBlank() }?.let { title = it }
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.let { ms -> if (ms > 0L) durationSec = ms / 1000.0 }
                val artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.trim().orEmpty()
                val album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.trim().orEmpty()
                artistOrAlbum = listOf(artist, album).filter { it.isNotBlank() }.joinToString(" • ")
            }
            runCatching { mmr.release() }
        }

        val detectedCategory = requestedCategory
            ?.takeIf { it != MediaCategory.ALL }
            ?: inferCategoryFromMime(mime, displayName)
        val seriesHint = parseSeriesHint(displayName) ?: parseSeriesHint(title)
        val finalCategory = when {
            requestedCategory != null && requestedCategory != MediaCategory.ALL -> requestedCategory
            seriesHint != null && mime.startsWith("video/") -> MediaCategory.SERIES
            detectedCategory == MediaCategory.VIDEOS && (durationSec >= 2700.0 || displayName.contains("movie", ignoreCase = true)) -> MediaCategory.MOVIES
            detectedCategory == MediaCategory.SONGS && artistOrAlbum.contains(" • ") -> MediaCategory.ALBUMS
            else -> detectedCategory
        }

        val entry = MediaItemEntry(
            id = UUID.randomUUID().toString().take(12),
            title = title.take(120),
            category = finalCategory,
            sourceType = MediaSourceType.LOCAL_URI,
            uriOrUrl = uri.toString(),
            mimeType = mime,
            seriesName = seriesNameOverride.ifBlank { seriesHint?.first ?: "" },
            seasonNumber = seriesHint?.second ?: 1,
            episodeNumber = seriesHint?.third ?: 1,
            artistOrAlbum = artistOrAlbum.take(120),
            durationSec = durationSec,
            addedAtMs = System.currentTimeMillis(),
            sourceOrigin = "local",
        )
        upsertItem(entry, persistNow = persistNow)
        entry
    }

    fun addRemoteUrl(
        url: String,
        title: String = "",
        category: MediaCategory? = null,
        seriesName: String = "",
        seasonNumber: Int = 0,
        episodeNumber: Int = 0,
        artistOrAlbum: String = "",
        sourceOrigin: String = "url",
    ): MediaItemEntry? {
        val cleanUrl = url.trim()
        AppSecurityManager.extractSafeHttpHost(cleanUrl) ?: return null
        val mime = FCastProtocol.guessMimeType(cleanUrl)
        val rawTitle = title.trim().ifBlank {
            cleanUrl.substringAfterLast('/').substringBefore('?').ifBlank { "Stream" }
        }
        val seriesHint = parseSeriesHint(rawTitle)
        val resolvedCategory = category?.takeIf { it != MediaCategory.ALL }
            ?: if (sourceOrigin == "received") MediaCategory.RECEIVED
            else inferCategoryFromMime(mime, cleanUrl)

        // Dedupe exact URL for received items so re-casting updates timestamp instead of cloning
        val existing = synchronized(lock) {
            _items.value.firstOrNull {
                it.sourceType == MediaSourceType.REMOTE_URL && it.uriOrUrl == cleanUrl
            }
        }
        if (existing != null && sourceOrigin == "received") {
            val updated = existing.copy(
                title = if (title.isNotBlank()) title.trim().take(120) else existing.title,
                lastPlayedAtMs = System.currentTimeMillis(),
            )
            upsertItem(updated)
            return updated
        }

        val entry = MediaItemEntry(
            id = existing?.id ?: UUID.randomUUID().toString().take(12),
            title = rawTitle.take(120),
            category = resolvedCategory,
            sourceType = MediaSourceType.REMOTE_URL,
            uriOrUrl = cleanUrl,
            mimeType = mime,
            seriesName = seriesName.ifBlank { seriesHint?.first ?: "" },
            seasonNumber = if (seasonNumber > 0) seasonNumber else (seriesHint?.second ?: 1),
            episodeNumber = if (episodeNumber > 0) episodeNumber else (seriesHint?.third ?: 1),
            artistOrAlbum = artistOrAlbum.trim().take(120),
            addedAtMs = existing?.addedAtMs ?: System.currentTimeMillis(),
            lastPlayedAtMs = if (sourceOrigin == "received") System.currentTimeMillis() else (existing?.lastPlayedAtMs ?: 0L),
            sourceOrigin = existing?.sourceOrigin ?: sourceOrigin,
        )
        upsertItem(entry)
        return entry
    }

    fun upsertItem(item: MediaItemEntry, persistNow: Boolean = true) {
        synchronized(lock) {
            val next = _items.value.toMutableList()
            val idx = next.indexOfFirst { it.id == item.id }
            if (idx >= 0) next[idx] = item else next.add(0, item)
            _items.value = next
            if (persistNow) persistLocked()
        }
    }

    /**
     * Zero-permission SAF folder tree scanner (`OpenDocumentTree`).
     * Recursively finds media files up to [maxFiles] and smartly categorizes them into
     * Movies, Series, Videos, Songs, Albums, and Photos while skipping already-indexed URIs.
     */
    suspend fun scanDocumentTree(treeUri: Uri, maxFiles: Int = 250): Int = withContext(Dispatchers.IO) {
        val existingUris = synchronized(lock) { _items.value.map { it.uriOrUrl }.toHashSet() }
        val discovered = mutableListOf<Uri>()
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return@withContext 0
        val stack = ArrayDeque<String>().apply { add(rootDocId) }

        while (stack.isNotEmpty() && discovered.size < maxFiles) {
            val dirId = stack.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            )
            runCatching {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    while (cursor.moveToNext() && discovered.size < maxFiles) {
                        val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                        val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                        val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty().lowercase() else ""
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            stack.add(docId)
                        } else if (
                            mime.startsWith("video/") || mime.startsWith("audio/") || mime.startsWith("image/") ||
                            name.endsWith(".mkv") || name.endsWith(".mp4") || name.endsWith(".avi") ||
                            name.endsWith(".webm") || name.endsWith(".mov") || name.endsWith(".mp3") ||
                            name.endsWith(".flac") || name.endsWith(".ogg") || name.endsWith(".m4a") ||
                            name.endsWith(".opus") || name.endsWith(".jpg") || name.endsWith(".png") ||
                            name.endsWith(".webp") || name.endsWith(".m3u8")
                        ) {
                            val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                            if (existingUris.add(fileUri.toString())) {
                                discovered.add(fileUri)
                            }
                        }
                    }
                }
            }
        }

        var addedCount = 0
        discovered.forEach { uri ->
            if (runCatching { addLocalUri(uri, requestedCategory = null, persistNow = false) }.isSuccess) {
                addedCount++
            }
        }
        if (addedCount > 0) {
            synchronized(lock) { persistLocked() }
        }
        addedCount
    }

    fun deleteItem(id: String) {
        synchronized(lock) {
            _items.value = _items.value.filterNot { it.id == id }
            _playlists.value = _playlists.value.map { pl ->
                pl.copy(itemIds = pl.itemIds.filterNot { it == id })
            }
            persistLocked()
        }
    }

    fun updateProgress(id: String, positionSec: Double, durationSec: Double = 0.0) {
        synchronized(lock) {
            val idx = _items.value.indexOfFirst { it.id == id }
            if (idx < 0) return
            val cur = _items.value[idx]
            val finalDur = if (durationSec > 0.0) durationSec else cur.durationSec
            val clampedPos = if (finalDur > 0.0) positionSec.coerceIn(0.0, finalDur) else positionSec.coerceAtLeast(0.0)
            val isWatched = cur.watched || (finalDur > 30.0 && clampedPos >= finalDur * 0.9)
            val updated = cur.copy(
                positionSec = clampedPos,
                durationSec = finalDur,
                watched = isWatched,
                lastPlayedAtMs = System.currentTimeMillis(),
            )
            val next = _items.value.toMutableList()
            next[idx] = updated
            _items.value = next
            persistLocked()
        }
    }

    fun markWatched(id: String, watched: Boolean) {
        synchronized(lock) {
            val idx = _items.value.indexOfFirst { it.id == id }
            if (idx < 0) return
            val cur = _items.value[idx]
            val next = _items.value.toMutableList()
            next[idx] = cur.copy(watched = watched, positionSec = if (watched) cur.durationSec else 0.0)
            _items.value = next
            persistLocked()
        }
    }

    fun exportJson(): String {
        synchronized(lock) {
            return JSONObject()
                .put("format", EXPORT_FORMAT)
                .put("version", SCHEMA_VERSION)
                .put("items", itemsToJson(_items.value))
                .put("playlists", playlistsToJson(_playlists.value))
                .toString(2)
        }
    }

    fun importJson(rawJson: String): Result<Int> = runCatching {
        require(rawJson.length <= 2 * 1024 * 1024) { "Library file exceeds 2 MiB limit" }
        val root = JSONObject(rawJson)
        val importedItems = parseItemsJson(root.optJSONArray("items"))
        val importedPlaylists = parsePlaylistsJson(root.optJSONArray("playlists"))
        synchronized(lock) {
            val merged = _items.value.associateBy { it.id }.toMutableMap()
            importedItems.forEach { merged[it.id] = it }
            _items.value = merged.values.sortedByDescending { it.addedAtMs }

            val mergedPl = _playlists.value.associateBy { it.id }.toMutableMap()
            importedPlaylists.forEach { mergedPl[it.id] = it }
            _playlists.value = mergedPl.values.toList()
            persistLocked()
        }
        importedItems.size
    }

    companion object {
        const val EXPORT_FORMAT = "rc-media-library"
        const val SCHEMA_VERSION = 1

        private fun itemsToJson(items: List<MediaItemEntry>): JSONArray = JSONArray().apply {
            items.forEach { item ->
                put(
                    JSONObject()
                        .put("id", item.id)
                        .put("title", item.title)
                        .put("category", item.category.id)
                        .put("sourceType", item.sourceType.id)
                        .put("uriOrUrl", item.uriOrUrl)
                        .put("mimeType", item.mimeType)
                        .put("seriesName", item.seriesName)
                        .put("seasonNumber", item.seasonNumber)
                        .put("episodeNumber", item.episodeNumber)
                        .put("artistOrAlbum", item.artistOrAlbum)
                        .put("durationSec", item.durationSec)
                        .put("positionSec", item.positionSec)
                        .put("watched", item.watched)
                        .put("addedAtMs", item.addedAtMs)
                        .put("lastPlayedAtMs", item.lastPlayedAtMs)
                        .put("sourceOrigin", item.sourceOrigin)
                )
            }
        }

        private fun parseItemsJson(arr: JSONArray?): List<MediaItemEntry> {
            if (arr == null) return emptyList()
            val out = mutableListOf<MediaItemEntry>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val uri = obj.optString("uriOrUrl").trim()
                if (uri.isEmpty()) continue
                out.add(
                    MediaItemEntry(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString().take(12) },
                        title = obj.optString("title").ifBlank { "Media" }.take(120),
                        category = MediaCategory.fromId(obj.optString("category")),
                        sourceType = MediaSourceType.fromId(obj.optString("sourceType")),
                        uriOrUrl = uri,
                        mimeType = obj.optString("mimeType").ifBlank { "video/mp4" },
                        seriesName = obj.optString("seriesName").take(100),
                        seasonNumber = obj.optInt("seasonNumber", 1).coerceAtLeast(1),
                        episodeNumber = obj.optInt("episodeNumber", 1).coerceAtLeast(1),
                        artistOrAlbum = obj.optString("artistOrAlbum").take(120),
                        durationSec = obj.optDouble("durationSec", 0.0).coerceAtLeast(0.0),
                        positionSec = obj.optDouble("positionSec", 0.0).coerceAtLeast(0.0),
                        watched = obj.optBoolean("watched", false),
                        addedAtMs = obj.optLong("addedAtMs", System.currentTimeMillis()),
                        lastPlayedAtMs = obj.optLong("lastPlayedAtMs", 0L),
                        sourceOrigin = obj.optString("sourceOrigin", "local"),
                    )
                )
            }
            return out
        }

        private fun playlistsToJson(playlists: List<MediaPlaylist>): JSONArray = JSONArray().apply {
            playlists.forEach { pl ->
                put(
                    JSONObject()
                        .put("id", pl.id)
                        .put("name", pl.name)
                        .put("itemIds", JSONArray().apply { pl.itemIds.forEach { put(it) } })
                )
            }
        }

        private fun parsePlaylistsJson(arr: JSONArray?): List<MediaPlaylist> {
            if (arr == null) return emptyList()
            val out = mutableListOf<MediaPlaylist>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").ifBlank { continue }
                val ids = mutableListOf<String>()
                val idsArr = obj.optJSONArray("itemIds")
                if (idsArr != null) {
                    for (j in 0 until idsArr.length()) {
                        idsArr.optString(j)?.takeIf { it.isNotBlank() }?.let { ids.add(it) }
                    }
                }
                out.add(MediaPlaylist(id, obj.optString("name", "Playlist").take(80), ids))
            }
            return out
        }
    }
}
