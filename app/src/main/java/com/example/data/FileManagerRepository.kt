package com.example.data

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.example.util.ArchiveEngine
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.Locale

/**
 * Full-featured File Manager backend modeled after Files by Google.
 *
 * When All Files Access is granted (`MANAGE_EXTERNAL_STORAGE` on API 30+ or legacy
 * `READ/WRITE_EXTERNAL_STORAGE` on API 24–29), exposes the entire device storage
 * (`/storage/emulated/0` plus mounted SD/USB volumes) directly with categories,
 * search, favorites, text editing, storage cleaner, checksums, and zero-copy sharing.
 * Also preserves RC's managed workspace and optional SAF folder links.
 */
object FileManagerRepository {

    private const val PREFS_NAME = "rc_file_manager_prefs"
    private const val KEY_STARRED = "starred_paths"
    private const val LARGE_FILE_THRESHOLD = 50L * 1024L * 1024L
    private const val RECENT_WINDOW_MS = 7L * 24L * 60L * 60L * 1000L
    private const val MAX_SCAN_FILES = 15_000
    private const val MAX_SCAN_DEPTH = 9

    enum class SortField(val label: String) {
        NAME("Name"),
        SIZE("Size"),
        DATE("Date"),
        TYPE("Type"),
    }

    enum class FileCategory(val label: String) {
        DOWNLOADS("Downloads"),
        VIDEOS("Videos"),
        AUDIO("Audio"),
        IMAGES("Images"),
        DOCUMENTS("Documents"),
        ARCHIVES("Archives"),
        APKS("Apps"),
        LARGE("Large"),
        RECENT("Recent"),
    }

    data class CategorySummary(
        val category: FileCategory,
        val count: Int,
        val totalBytes: Long,
    )

    data class Bookmark(
        val id: String,
        val label: String,
        val dir: File,
    )

    data class StorageVolumeInfo(
        val id: String,
        val label: String,
        val rootDir: File,
        val totalBytes: Long,
        val usedBytes: Long,
        val freeBytes: Long,
        val isRemovable: Boolean,
    ) {
        val usedFraction: Float
            get() = if (totalBytes > 0L) (usedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
    }

    data class FileProperties(
        val name: String,
        val path: String,
        val isDirectory: Boolean,
        val sizeBytes: Long,
        val itemCount: Int,
        val mimeType: String,
        val lastModifiedMs: Long,
        val sha256: String?,
        val md5: String? = null,
    )

    data class StorageInfo(
        val totalBytes: Long,
        val usedBytes: Long,
        val freeBytes: Long,
    ) {
        val usedFraction: Float
            get() = if (totalBytes > 0L) (usedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
    }

    data class DuplicateGroup(
        val sizeBytes: Long,
        val files: List<File>,
    )

    data class CleanReport(
        val cacheBytes: Long,
        val emptyFolders: List<File>,
        val largeFiles: List<File>,
        val duplicateGroups: List<DuplicateGroup>,
    ) {
        val reclaimableDuplicateBytes: Long
            get() = duplicateGroups.sumOf { g -> g.sizeBytes * (g.files.size - 1).coerceAtLeast(0) }
    }

    enum class AndroidFolderPreset(val label: String, val relativePath: String?) {
        DOWNLOADS("Downloads", "Download"),
        MOVIES("Movies", "Movies"),
        MUSIC("Music", "Music"),
        PICTURES("Pictures", "Pictures"),
        DOCUMENTS("Documents", "Documents"),
        DCIM("DCIM", "DCIM"),
        ANY("Any Folder", null),
    }

    // ==================== Permissions & Storage Volumes ====================

    fun hasAllFilesAccess(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            val read = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
            read
        }
    }

    fun buildAllFilesAccessIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        }
    }

    fun buildAllFilesAccessFallbackIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        } else {
            Intent(Settings.ACTION_SETTINGS)
        }
    }

    fun primaryExternalRoot(): File = Environment.getExternalStorageDirectory()

    fun deviceStorageInfo(path: File = Environment.getDataDirectory()): StorageInfo {
        return runCatching {
            val stat = StatFs(path.path)
            val total = stat.totalBytes
            val free = stat.availableBytes
            StorageInfo(
                totalBytes = total,
                usedBytes = (total - free).coerceAtLeast(0L),
                freeBytes = free,
            )
        }.getOrDefault(StorageInfo(0L, 0L, 0L))
    }

    fun listStorageVolumes(context: Context): List<StorageVolumeInfo> {
        val result = mutableListOf<StorageVolumeInfo>()
        val primary = primaryExternalRoot()
        val primaryInfo = deviceStorageInfo(if (primary.exists()) primary else Environment.getDataDirectory())
        result.add(
            StorageVolumeInfo(
                id = "internal",
                label = "Internal Storage",
                rootDir = primary,
                totalBytes = primaryInfo.totalBytes,
                usedBytes = primaryInfo.usedBytes,
                freeBytes = primaryInfo.freeBytes,
                isRemovable = false,
            ),
        )
        runCatching {
            val extDirs = context.getExternalFilesDirs(null)
            extDirs.drop(1).filterNotNull().forEachIndexed { idx, appDir ->
                // Walk up from .../Android/data/<pkg>/files to volume root
                val root = appDir.absolutePath.substringBefore("/Android/").takeIf { it.isNotBlank() }?.let(::File)
                if (root != null && root.exists() && root.canonicalPath != primary.canonicalPath) {
                    val info = deviceStorageInfo(root)
                    if (info.totalBytes > 0L) {
                        result.add(
                            StorageVolumeInfo(
                                id = "ext_$idx",
                                label = root.name.ifBlank { "SD / USB ${idx + 1}" },
                                rootDir = root,
                                totalBytes = info.totalBytes,
                                usedBytes = info.usedBytes,
                                freeBytes = info.freeBytes,
                                isRemovable = true,
                            ),
                        )
                    }
                }
            }
        }
        return result
    }

    // ==================== Favorites / Starred ====================

    fun getStarredPaths(context: Context): Set<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getStringSet(KEY_STARRED, emptySet())?.toSet().orEmpty()
    }

    fun toggleStarred(context: Context, path: String): Set<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val updated = getStarredPaths(context).toMutableSet()
        if (!updated.add(path)) updated.remove(path)
        prefs.edit().putStringSet(KEY_STARRED, updated).apply()
        return updated
    }

    fun getStarredFiles(context: Context): List<File> {
        return getStarredPaths(context)
            .map(::File)
            .filter { it.exists() }
            .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase(Locale.US) })
    }

    // ==================== Categories & Storage Scan ====================

    private val documentExts = setOf(
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp",
        "txt", "md", "rtf", "csv", "json", "xml", "yaml", "yml", "ini", "conf",
        "log", "epub", "srt", "vtt", "sub", "html", "htm", "css", "js", "ts",
        "kt", "java", "py", "sh", "c", "cpp", "h", "rs", "go", "sql",
    )

    private val archiveExts = setOf(
        "zip", "7z", "rar", "tar", "gz", "tgz", "bz2", "xz", "zst", "iso",
        "z01", "z02", "z03", "001", "002", "003", "part1", "torrent",
    )

    private val videoExts = setOf(
        "mp4", "mkv", "webm", "avi", "mov", "wmv", "flv", "m4v", "ts", "m2ts", "3gp", "mpg", "mpeg", "ogv",
    )

    private val audioExts = setOf(
        "mp3", "flac", "wav", "ogg", "opus", "m4a", "aac", "wma", "alac", "aiff", "mid", "midi",
    )

    private val imageExts = setOf(
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif", "svg", "dng", "tiff", "tif",
    )

    private val textExts = setOf(
        "txt", "md", "json", "xml", "yaml", "yml", "ini", "conf", "cfg", "properties",
        "log", "csv", "tsv", "srt", "vtt", "ass", "sub", "m3u", "m3u8", "pls",
        "html", "htm", "css", "js", "ts", "kt", "java", "py", "sh", "bash",
        "c", "cpp", "h", "hpp", "rs", "go", "sql", "gradle", "toml", "env",
    )

    private fun shouldSkipDir(dir: File): Boolean {
        val path = dir.absolutePath
        if (path.endsWith("/Android/data") || path.endsWith("/Android/obb")) return true
        val name = dir.name
        return name == ".thumbnails" || name == ".trash" || name == ".Trash"
    }

    private fun walkReadableFiles(
        roots: List<File>,
        includeHidden: Boolean = false,
        maxFiles: Int = MAX_SCAN_FILES,
    ): List<File> {
        val out = ArrayList<File>(1024)
        val queue = ArrayDeque<Pair<File, Int>>()
        val visited = HashSet<String>()
        for (root in roots) {
            if (!root.exists() || !root.canRead()) continue
            val canon = runCatching { root.canonicalPath }.getOrDefault(root.absolutePath)
            if (visited.add(canon)) queue.add(root to 0)
        }
        while (queue.isNotEmpty() && out.size < maxFiles) {
            val (dir, depth) = queue.removeFirst()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (!includeHidden && child.name.startsWith(".")) continue
                if (child.isDirectory) {
                    if (depth < MAX_SCAN_DEPTH && !shouldSkipDir(child)) {
                        val canon = runCatching { child.canonicalPath }.getOrDefault(child.absolutePath)
                        if (visited.add(canon)) queue.add(child to depth + 1)
                    }
                } else if (child.isFile) {
                    out.add(child)
                    if (out.size >= maxFiles) break
                }
            }
        }
        return out
    }

    private fun scanRoots(context: Context): List<File> {
        val roots = mutableListOf<File>()
        if (hasAllFilesAccess(context)) {
            roots.add(primaryExternalRoot())
            listStorageVolumes(context).drop(1).forEach { roots.add(it.rootDir) }
        }
        roots.add(rootDir(context))
        return roots
    }

    private fun matchesCategory(file: File, category: FileCategory, downloadsPath: String, nowMs: Long): Boolean {
        val ext = file.extension.lowercase(Locale.US)
        val nameLower = file.name.lowercase(Locale.US)
        return when (category) {
            FileCategory.DOWNLOADS -> file.absolutePath.startsWith(downloadsPath) ||
                file.absolutePath.contains("/Download/", ignoreCase = true) ||
                file.absolutePath.contains("/Downloads/", ignoreCase = true)
            FileCategory.VIDEOS -> ext in videoExts
            FileCategory.AUDIO -> ext in audioExts
            FileCategory.IMAGES -> ext in imageExts
            FileCategory.DOCUMENTS -> ext in documentExts
            FileCategory.ARCHIVES -> ext in archiveExts ||
                nameLower.endsWith(".tar.gz") ||
                nameLower.endsWith(".tar.bz2") ||
                nameLower.endsWith(".tar.xz") ||
                ArchiveEngine.isArchiveFileName(file.name)
            FileCategory.APKS -> ext == "apk" || ext == "apks" || ext == "xapk"
            FileCategory.LARGE -> file.length() >= LARGE_FILE_THRESHOLD
            FileCategory.RECENT -> nowMs - file.lastModified() <= RECENT_WINDOW_MS
        }
    }

    fun computeCategorySummaries(context: Context): List<CategorySummary> {
        val roots = scanRoots(context)
        val files = walkReadableFiles(roots, includeHidden = false)
        val downloadsPath = File(primaryExternalRoot(), Environment.DIRECTORY_DOWNLOADS).absolutePath
        val nowMs = System.currentTimeMillis()
        return FileCategory.entries.map { cat ->
            var count = 0
            var bytes = 0L
            for (f in files) {
                if (matchesCategory(f, cat, downloadsPath, nowMs)) {
                    count++
                    bytes += f.length()
                }
            }
            CategorySummary(category = cat, count = count, totalBytes = bytes)
        }
    }

    fun scanCategory(
        context: Context,
        category: FileCategory,
        query: String = "",
        sortField: SortField = SortField.DATE,
        ascending: Boolean = false,
        showHidden: Boolean = false,
    ): List<File> {
        val roots = scanRoots(context)
        val files = walkReadableFiles(roots, includeHidden = showHidden)
        val downloadsPath = File(primaryExternalRoot(), Environment.DIRECTORY_DOWNLOADS).absolutePath
        val nowMs = System.currentTimeMillis()
        val q = query.trim().lowercase(Locale.US)
        val matched = files.filter { f ->
            matchesCategory(f, category, downloadsPath, nowMs) &&
                (q.isEmpty() || f.name.lowercase(Locale.US).contains(q))
        }
        return sortFiles(matched, sortField, ascending)
    }

    fun searchAllStorage(
        context: Context,
        query: String,
        sortField: SortField = SortField.NAME,
        ascending: Boolean = true,
        showHidden: Boolean = false,
    ): List<File> {
        val q = query.trim().lowercase(Locale.US)
        if (q.isEmpty()) return emptyList()
        val roots = scanRoots(context)
        val files = mutableListOf<File>()
        val queue = ArrayDeque<Pair<File, Int>>()
        val visited = HashSet<String>()
        roots.forEach { r ->
            if (r.exists() && r.canRead()) {
                val canon = runCatching { r.canonicalPath }.getOrDefault(r.absolutePath)
                if (visited.add(canon)) queue.add(r to 0)
            }
        }
        while (queue.isNotEmpty() && files.size < 400) {
            val (dir, depth) = queue.removeFirst()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (!showHidden && child.name.startsWith(".")) continue
                if (child.name.lowercase(Locale.US).contains(q)) {
                    files.add(child)
                    if (files.size >= 400) break
                }
                if (child.isDirectory && depth < MAX_SCAN_DEPTH && !shouldSkipDir(child)) {
                    val canon = runCatching { child.canonicalPath }.getOrDefault(child.absolutePath)
                    if (visited.add(canon)) queue.add(child to depth + 1)
                }
            }
        }
        return sortFiles(files, sortField, ascending)
    }

    // ==================== Storage Cleaner ====================

    fun scanCleanReport(context: Context): CleanReport {
        val cacheBytes = context.cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() } +
            (context.externalCacheDir?.walkTopDown()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L)

        val roots = scanRoots(context)
        val emptyFolders = mutableListOf<File>()
        val allFiles = mutableListOf<File>()
        val queue = ArrayDeque<Pair<File, Int>>()
        val visited = HashSet<String>()

        roots.forEach { r ->
            if (r.exists() && r.canRead()) {
                val canon = runCatching { r.canonicalPath }.getOrDefault(r.absolutePath)
                if (visited.add(canon)) queue.add(r to 0)
            }
        }

        while (queue.isNotEmpty() && allFiles.size < MAX_SCAN_FILES) {
            val (dir, depth) = queue.removeFirst()
            val children = dir.listFiles() ?: continue
            if (children.isEmpty() && depth > 0 && roots.none { it.absolutePath == dir.absolutePath }) {
                emptyFolders.add(dir)
                continue
            }
            for (child in children) {
                if (child.name.startsWith(".")) continue
                if (child.isDirectory) {
                    if (depth < 7 && !shouldSkipDir(child)) {
                        val canon = runCatching { child.canonicalPath }.getOrDefault(child.absolutePath)
                        if (visited.add(canon)) queue.add(child to depth + 1)
                    }
                } else if (child.isFile) {
                    allFiles.add(child)
                }
            }
        }

        val largeFiles = allFiles
            .filter { it.length() >= LARGE_FILE_THRESHOLD }
            .sortedByDescending { it.length() }
            .take(100)

        // Exact duplicate detection: group by size (> 4KB), then verify full/sampled SHA-256
        val candidates = allFiles
            .filter { it.length() >= 4096L }
            .groupBy { it.length() }
            .filter { it.value.size >= 2 }

        val dupGroups = mutableListOf<DuplicateGroup>()
        for ((size, group) in candidates) {
            if (dupGroups.size >= 50) break
            val byHash = group.groupBy { quickContentHash(it) }.filter { it.key != null && it.value.size >= 2 }
            for ((_, dupes) in byHash) {
                dupGroups.add(DuplicateGroup(sizeBytes = size, files = dupes.sortedBy { it.lastModified() }))
            }
        }
        dupGroups.sortByDescending { it.sizeBytes * (it.files.size - 1) }

        return CleanReport(
            cacheBytes = cacheBytes,
            emptyFolders = emptyFolders.take(150),
            largeFiles = largeFiles,
            duplicateGroups = dupGroups,
        )
    }

    private fun quickContentHash(file: File): String? = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(32 * 1024)
        val len = file.length()
        FileInputStream(file).use { input ->
            if (len <= 256L * 1024L) {
                while (true) {
                    val r = input.read(buf)
                    if (r <= 0) break
                    md.update(buf, 0, r)
                }
            } else {
                // Fast fingerprint for large files: first 64KB + middle 64KB + last 64KB + length
                md.update(len.toString().toByteArray())
                val first = input.read(buf)
                if (first > 0) md.update(buf, 0, first)
                val skipMid = ((len / 2) - 32 * 1024).coerceAtLeast(0L)
                input.channel.position(skipMid)
                val mid = input.read(buf)
                if (mid > 0) md.update(buf, 0, mid)
                val skipEnd = (len - 32 * 1024).coerceAtLeast(0L)
                input.channel.position(skipEnd)
                val end = input.read(buf)
                if (end > 0) md.update(buf, 0, end)
            }
        }
        com.example.reticulum.protocol.RnsIdentityCrypto.toHex(md.digest())
    }.getOrNull()

    fun clearAppCache(context: Context): Long {
        var freed = 0L
        listOfNotNull(context.cacheDir, context.externalCacheDir).forEach { dir ->
            dir.listFiles()?.forEach { child ->
                val size = if (child.isDirectory) {
                    child.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                } else {
                    child.length()
                }
                if (child.deleteRecursively()) freed += size
            }
        }
        return freed
    }

    // ==================== Quick Text / Code Editor ====================

    fun isTextFile(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        if (ext in textExts) return true
        val mime = guessMimeType(fileName)
        return mime.startsWith("text/") || mime == "application/json" || mime == "application/xml"
    }

    fun readTextFile(file: File, maxBytes: Int = 512 * 1024): Result<String> = runCatching {
        require(file.isFile && file.canRead()) { "Cannot read file" }
        require(file.length() <= maxBytes) { "File is larger than ${maxBytes / 1024} KB — open externally" }
        file.readText(Charsets.UTF_8)
    }

    fun writeTextFile(file: File, content: String): Result<Unit> = runCatching {
        file.writeText(content, Charsets.UTF_8)
    }

    // ==================== SAF Support (kept for restricted folders/OTG) ====================

    fun buildOpenFolderTreeIntent(preset: AndroidFolderPreset = AndroidFolderPreset.ANY): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
            )
            val rel = preset.relativePath
            if (rel != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val initialUri = DocumentsContract.buildDocumentUri(
                    "com.android.externalstorage.documents",
                    "primary:$rel",
                )
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, initialUri)
            }
        }
    }

    fun takePersistableFolderPermission(context: Context, treeUri: Uri): Boolean {
        val both = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val tookBoth = runCatching {
            context.contentResolver.takePersistableUriPermission(treeUri, both)
        }.isSuccess
        if (tookBoth) return true
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        return false
    }

    data class SafFolderBookmark(
        val treeUri: Uri,
        val label: String,
        val canWrite: Boolean = false,
    )

    data class SafEntry(
        val uri: Uri,
        val documentId: String,
        val name: String,
        val mimeType: String,
        val isDirectory: Boolean,
        val sizeBytes: Long,
        val lastModifiedMs: Long,
    )

    fun persistedSafFolders(context: Context): List<SafFolderBookmark> {
        return runCatching {
            context.contentResolver.persistedUriPermissions
                .filter { it.isReadPermission && DocumentsContract.isTreeUri(it.uri) }
                .map { perm ->
                    SafFolderBookmark(
                        treeUri = perm.uri,
                        label = resolveTreeDisplayName(context, perm.uri),
                        canWrite = perm.isWritePermission,
                    )
                }
                .sortedBy { it.label.lowercase(Locale.US) }
        }.getOrDefault(emptyList())
    }

    fun resolveTreeDisplayName(context: Context, treeUri: Uri): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return "Phone Folder"
        val docUri = runCatching { DocumentsContract.buildDocumentUriUsingTree(treeUri, docId) }.getOrNull()
        if (docUri != null) {
            runCatching {
                context.contentResolver.query(
                    docUri,
                    arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { c ->
                    if (c.moveToFirst()) {
                        val name = c.getString(0)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return docId.substringAfter(':').substringAfterLast('/').ifBlank { "Phone Storage" }
    }

    fun releaseSafFolder(context: Context, treeUri: Uri) {
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }.onFailure {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
        }
    }

    fun listSafDirectory(
        context: Context,
        treeUri: Uri,
        parentDocumentId: String? = null,
        query: String = "",
        sortField: SortField = SortField.NAME,
        ascending: Boolean = true,
        showHidden: Boolean = false,
    ): List<SafEntry> {
        val rootDocId = parentDocumentId ?: runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return emptyList()
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val items = mutableListOf<SafEntry>()
        val q = query.trim().lowercase(Locale.US)
        runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                val idCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                while (c.moveToNext()) {
                    val docId = if (idCol >= 0) c.getString(idCol).orEmpty() else continue
                    val name = if (nameCol >= 0) c.getString(nameCol).orEmpty().ifBlank { docId } else docId
                    if (!showHidden && name.startsWith(".")) continue
                    if (q.isNotEmpty() && !name.lowercase(Locale.US).contains(q)) continue
                    val mimeRaw = if (mimeCol >= 0) c.getString(mimeCol).orEmpty() else ""
                    val isDir = mimeRaw == DocumentsContract.Document.MIME_TYPE_DIR
                    val mime = if (isDir) mimeRaw else if (mimeRaw.isNotBlank() && mimeRaw != "application/octet-stream") mimeRaw else guessMimeType(name)
                    val size = if (sizeCol >= 0 && !c.isNull(sizeCol)) c.getLong(sizeCol) else 0L
                    val mod = if (modCol >= 0 && !c.isNull(modCol)) c.getLong(modCol) else 0L
                    items.add(
                        SafEntry(
                            uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId),
                            documentId = docId,
                            name = name,
                            mimeType = mime,
                            isDirectory = isDir,
                            sizeBytes = size,
                            lastModifiedMs = mod,
                        ),
                    )
                }
            }
        }
        val comparator = when (sortField) {
            SortField.NAME -> compareBy<SafEntry> { it.name.lowercase(Locale.US) }
            SortField.SIZE -> compareBy<SafEntry> { if (it.isDirectory) 0L else it.sizeBytes }
            SortField.DATE -> compareBy<SafEntry> { it.lastModifiedMs }
            SortField.TYPE -> compareBy<SafEntry> { it.name.substringAfterLast('.', "").lowercase(Locale.US) }.thenBy { it.name.lowercase(Locale.US) }
        }
        val ordered = if (ascending) items.sortedWith(comparator) else items.sortedWith(comparator.reversed())
        return ordered.sortedByDescending { it.isDirectory }
    }

    fun createSafFolder(
        context: Context,
        treeUri: Uri,
        parentDocumentId: String?,
        name: String,
    ): Result<Uri> = runCatching {
        val safe = sanitizeName(name)
        val parentId = parentDocumentId ?: DocumentsContract.getTreeDocumentId(treeUri)
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId)
        DocumentsContract.createDocument(
            context.contentResolver,
            parentUri,
            DocumentsContract.Document.MIME_TYPE_DIR,
            safe,
        ) ?: error("Folder provider refused creation (read-only folder)")
    }

    fun createSafFile(
        context: Context,
        treeUri: Uri,
        parentDocumentId: String?,
        name: String,
    ): Result<Uri> = runCatching {
        val safe = sanitizeName(name)
        val parentId = parentDocumentId ?: DocumentsContract.getTreeDocumentId(treeUri)
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId)
        val mime = guessMimeType(safe).ifBlank { "text/plain" }
        DocumentsContract.createDocument(
            context.contentResolver,
            parentUri,
            mime,
            safe,
        ) ?: error("Folder provider refused file creation (read-only folder)")
    }

    fun renameSafDocument(context: Context, docUri: Uri, newName: String): Result<Uri> = runCatching {
        val safe = sanitizeName(newName)
        DocumentsContract.renameDocument(context.contentResolver, docUri, safe)
            ?: error("Rename failed (provider may be read-only)")
    }

    fun deleteSafDocuments(context: Context, entries: List<SafEntry>): Result<Int> = runCatching {
        var count = 0
        for (entry in entries) {
            if (DocumentsContract.deleteDocument(context.contentResolver, entry.uri)) count++
        }
        count
    }

    fun readSafBytes(context: Context, uri: Uri, maxBytes: Int = 20 * 1024 * 1024): Result<ByteArray> = runCatching {
        val input = context.contentResolver.openInputStream(uri) ?: error("Cannot open file")
        input.use { stream ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val r = stream.read(buf)
                if (r <= 0) break
                total += r
                require(total <= maxBytes) { "File too large to read into memory" }
                out.write(buf, 0, r)
            }
            out.toByteArray()
        }
    }

    fun extractSafArchiveToDir(
        context: Context,
        entry: SafEntry,
        destDir: File,
        conflictPolicy: ArchiveEngine.ConflictPolicy,
        onProgress: (Float, String) -> Unit,
    ): Result<ArchiveEngine.ArchiveOperationResult> = runCatching {
        val tempDir = File(context.cacheDir, "saf_archive").apply { mkdirs() }
        val tempFile = File(tempDir, sanitizeName(entry.name))
        try {
            onProgress(0.05f, "Reading ${entry.name}…")
            val input = context.contentResolver.openInputStream(entry.uri) ?: error("Cannot open archive")
            input.use { src ->
                BufferedOutputStream(FileOutputStream(tempFile), 32 * 1024).use { dst ->
                    src.copyTo(dst)
                }
            }
            val baseArchiveName = if (tempFile.name.endsWith(".tar.gz", ignoreCase = true)) {
                tempFile.name.dropLast(7)
            } else {
                tempFile.name.substringBeforeLast('.')
            }.ifBlank { "extracted" }
            val outDir = File(destDir, baseArchiveName)
            ArchiveEngine.extractArchive(
                archiveFile = tempFile,
                targetDir = outDir,
                conflictPolicy = conflictPolicy,
                onProgress = onProgress,
            ).getOrThrow()
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    fun computeSafProperties(
        context: Context,
        entry: SafEntry,
        includeSha256: Boolean = false,
    ): FileProperties {
        var sha: String? = null
        var md5: String? = null
        if (!entry.isDirectory && includeSha256 && entry.sizeBytes <= 512L * 1024L * 1024L) {
            runCatching {
                val shaDigest = MessageDigest.getInstance("SHA-256")
                val md5Digest = MessageDigest.getInstance("MD5")
                val buf = ByteArray(32 * 1024)
                context.contentResolver.openInputStream(entry.uri)?.use { input ->
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        shaDigest.update(buf, 0, r)
                        md5Digest.update(buf, 0, r)
                    }
                } ?: return@runCatching
                sha = com.example.reticulum.protocol.RnsIdentityCrypto.toHex(shaDigest.digest())
                md5 = com.example.reticulum.protocol.RnsIdentityCrypto.toHex(md5Digest.digest())
            }
        }
        return FileProperties(
            name = entry.name,
            path = entry.documentId,
            isDirectory = entry.isDirectory,
            sizeBytes = entry.sizeBytes,
            itemCount = if (entry.isDirectory) 0 else 1,
            mimeType = if (entry.isDirectory) "Folder" else entry.mimeType,
            lastModifiedMs = entry.lastModifiedMs,
            sha256 = sha,
            md5 = md5,
        )
    }

    fun shareSafEntries(context: Context, entries: List<SafEntry>): Result<Unit> = runCatching {
        val files = entries.filter { !it.isDirectory }.take(25)
        require(files.isNotEmpty()) { "Select one or more files to share" }
        val intent = if (files.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = files.first().mimeType.ifBlank { "*/*" }
                putExtra(Intent.EXTRA_STREAM, files.first().uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(files.map { it.uri }))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        context.startActivity(Intent.createChooser(intent, "Share files").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun openSafExternal(context: Context, entry: SafEntry): Result<Unit> = runCatching {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(entry.uri, entry.mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Open ${entry.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun queryDisplayNameAndMime(context: Context, uri: Uri): Pair<String, String> {
        var name = uri.lastPathSegment?.substringAfterLast('/').orEmpty().ifBlank { "Media" }
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) {
                    c.getString(0)?.takeIf { it.isNotBlank() }?.let { name = it }
                }
            }
        }
        val resolvedMime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            ?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
            ?: guessMimeType(name)
        return name to resolvedMime
    }

    // ==================== Direct File Operations ====================

    fun rootDir(context: Context): File = File(context.filesDir, "rc_files").apply { mkdirs() }

    fun bookmarks(context: Context): List<Bookmark> {
        val root = rootDir(context)
        val list = mutableListOf(
            Bookmark("home", "RC Home", root),
            Bookmark("movies", "Movies", File(root, "Movies").apply { mkdirs() }),
            Bookmark("music", "Music", File(root, "Music").apply { mkdirs() }),
            Bookmark("archives", "Archives", File(root, "Archives").apply { mkdirs() }),
            Bookmark("torrents", "Torrents", File(root, "Torrents").apply { mkdirs() }),
            Bookmark("i2p_torrents", "I2P Torrents", File(root, "I2P_Torrents").apply { mkdirs() }),
        )
        runCatching {
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.let { dl ->
                dl.mkdirs()
                list.add(Bookmark("downloads", "RC Downloads", dl))
            }
        }
        return list
    }

    private fun sortFiles(items: List<File>, sortField: SortField, ascending: Boolean): List<File> {
        val comparator = when (sortField) {
            SortField.NAME -> compareBy<File> { it.name.lowercase(Locale.US) }
            SortField.SIZE -> compareBy<File> { if (it.isDirectory) 0L else it.length() }
            SortField.DATE -> compareBy<File> { it.lastModified() }
            SortField.TYPE -> compareBy<File> { it.extension.lowercase(Locale.US) }.thenBy { it.name.lowercase(Locale.US) }
        }
        val ordered = if (ascending) items.sortedWith(comparator) else items.sortedWith(comparator.reversed())
        return ordered.sortedByDescending { it.isDirectory }
    }

    fun listDirectory(
        dir: File,
        query: String = "",
        sortField: SortField = SortField.NAME,
        ascending: Boolean = true,
        showHidden: Boolean = false,
    ): List<File> {
        val raw = if (query.isNotBlank()) {
            val q = query.trim().lowercase(Locale.US)
            dir.walkTopDown()
                .maxDepth(5)
                .onEnter { d -> !shouldSkipDir(d) && (showHidden || !d.name.startsWith(".") || d == dir) }
                .filter { it != dir && (showHidden || !it.name.startsWith(".")) && it.name.lowercase(Locale.US).contains(q) }
                .take(400)
                .toList()
        } else {
            dir.listFiles()?.filter { showHidden || !it.name.startsWith(".") }.orEmpty()
        }
        return sortFiles(raw, sortField, ascending)
    }

    fun createFolder(parent: File, name: String): Result<File> = runCatching {
        val safe = sanitizeName(name)
        val target = File(parent, safe)
        check(!target.exists()) { "$safe already exists" }
        check(target.mkdirs()) { "Could not create folder" }
        target
    }

    fun createEmptyFile(parent: File, name: String): Result<File> = runCatching {
        val safe = sanitizeName(name)
        val target = File(parent, safe)
        check(!target.exists()) { "$safe already exists" }
        check(target.createNewFile()) { "Could not create file" }
        target
    }

    fun rename(file: File, newName: String): Result<File> = runCatching {
        val safe = sanitizeName(newName)
        val target = File(file.parentFile, safe)
        check(!target.exists()) { "$safe already exists" }
        check(file.renameTo(target)) { "Rename failed" }
        target
    }

    fun deleteItems(items: List<File>): Result<Int> = runCatching {
        var deleted = 0
        for (item in items) {
            if (item.deleteRecursively()) deleted++
        }
        deleted
    }

    fun copyOrMove(items: List<File>, destDir: File, move: Boolean): Result<Int> = runCatching {
        destDir.mkdirs()
        var done = 0
        val destCanon = destDir.canonicalPath
        for (src in items) {
            if (!src.exists()) continue
            val srcCanon = src.canonicalPath
            if (src.isDirectory && (destCanon == srcCanon || destCanon.startsWith("$srcCanon${File.separator}"))) {
                error("Cannot ${if (move) "move" else "copy"} a folder into itself (${src.name})")
            }
            val target = uniqueDestination(destDir, src.name)
            if (move && src.renameTo(target)) {
                done++
                continue
            }
            if (src.isDirectory) {
                src.copyRecursively(target, overwrite = false)
            } else {
                src.copyTo(target, overwrite = false)
            }
            if (move) src.deleteRecursively()
            done++
        }
        done
    }

    fun importUriIntoDir(context: Context, uri: Uri, destDir: File): Result<File> = runCatching {
        destDir.mkdirs()
        var displayName = "imported_${System.currentTimeMillis()}"
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && !c.isNull(idx)) displayName = c.getString(idx)
                }
            }
        }
        val safeName = sanitizeName(displayName)
        val out = uniqueDestination(destDir, safeName)
        val input = context.contentResolver.openInputStream(uri) ?: error("Unable to open picked file")
        try {
            input.use { src ->
                BufferedOutputStream(FileOutputStream(out), 32 * 1024).use { dst ->
                    src.copyTo(dst)
                }
            }
        } catch (t: Throwable) {
            runCatching { out.delete() }
            throw t
        }
        out
    }

    fun exportFileToUri(context: Context, file: File, destUri: Uri): Result<Long> = runCatching {
        val out = context.contentResolver.openOutputStream(destUri) ?: error("Unable to open destination")
        var total = 0L
        out.use { dst ->
            FileInputStream(file).use { src ->
                total = src.copyTo(dst)
            }
        }
        total
    }

    fun computeProperties(file: File, includeHashes: Boolean = true): FileProperties {
        val isDir = file.isDirectory
        val count = if (isDir) file.listFiles()?.size ?: 0 else 1
        val size = if (isDir) {
            file.walkTopDown().maxDepth(6).filter { it.isFile }.sumOf { it.length() }
        } else {
            file.length()
        }
        var sha: String? = null
        var md5: String? = null
        if (!isDir && includeHashes && file.length() <= 512L * 1024L * 1024L) {
            runCatching {
                val shaDigest = MessageDigest.getInstance("SHA-256")
                val md5Digest = MessageDigest.getInstance("MD5")
                val buf = ByteArray(32 * 1024)
                FileInputStream(file).use { input ->
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        shaDigest.update(buf, 0, r)
                        md5Digest.update(buf, 0, r)
                    }
                }
                sha = com.example.reticulum.protocol.RnsIdentityCrypto.toHex(shaDigest.digest())
                md5 = com.example.reticulum.protocol.RnsIdentityCrypto.toHex(md5Digest.digest())
            }
        }
        return FileProperties(
            name = file.name,
            path = file.absolutePath,
            isDirectory = isDir,
            sizeBytes = size,
            itemCount = count,
            mimeType = if (isDir) "Folder" else guessMimeType(file.name),
            lastModifiedMs = file.lastModified(),
            sha256 = sha,
            md5 = md5,
        )
    }

    private fun fileToProviderUri(context: Context, file: File): Uri {
        val authority = "${context.packageName}.fileprovider"
        return runCatching {
            FileProvider.getUriForFile(context, authority, file)
        }.getOrElse {
            val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
            val cached = File(shareDir, sanitizeName(file.name))
            file.copyTo(cached, overwrite = true)
            FileProvider.getUriForFile(context, authority, cached)
        }
    }

    fun shareFiles(context: Context, files: List<File>): Result<Unit> = runCatching {
        val regularFiles = files.filter { it.isFile }.take(25)
        require(regularFiles.isNotEmpty()) { "Select one or more files to share" }
        val uris = ArrayList<Uri>(regularFiles.size)
        for (f in regularFiles) {
            uris.add(fileToProviderUri(context, f))
        }
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = guessMimeType(regularFiles.first().name)
                putExtra(Intent.EXTRA_STREAM, uris.first())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        val chooser = Intent.createChooser(intent, "Share files").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    fun openExternal(context: Context, file: File): Result<Unit> = runCatching {
        val uri = fileToProviderUri(context, file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, guessMimeType(file.name))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Open ${file.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun guessMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        if (ext == "torrent") return "application/x-bittorrent"
        if (ext == "m3u8") return "application/vnd.apple.mpegurl"
        if (ext == "mkv") return "video/x-matroska"
        if (ext == "ts") return "video/mp2t"
        if (ext == "7z") return "application/x-7z-compressed"
        if (ext == "rar") return "application/vnd.rar"
        if (ext == "apk") return "application/vnd.android.package-archive"
        if (ext == "md") return "text/markdown"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    fun isMediaFile(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        if (ext in videoExts || ext in audioExts || ext in imageExts) return true
        val mime = guessMimeType(fileName)
        return mime.startsWith("video/") || mime.startsWith("audio/") || mime.startsWith("image/")
    }

    fun isArchiveFile(fileName: String): Boolean = ArchiveEngine.isArchiveFileName(fileName)

    fun sanitizeName(raw: String): String {
        val clean = raw.trim()
            .replace('/', '_')
            .replace('\\', '_')
            .replace("\u0000", "")
            .take(120)
        require(clean.isNotEmpty() && clean != "." && clean != "..") { "Invalid name" }
        return clean
    }

    private fun uniqueDestination(dir: File, name: String): File {
        val candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val base = candidate.nameWithoutExtension
        val ext = candidate.extension
        var n = 1
        while (n < 10_000) {
            val next = if (ext.isEmpty()) File(dir, "$base ($n)") else File(dir, "$base ($n).$ext")
            if (!next.exists()) return next
            n++
        }
        return File(dir, "${System.currentTimeMillis()}_$name")
    }
}
