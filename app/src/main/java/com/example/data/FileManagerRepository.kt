package com.example.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.example.util.ArchiveEngine
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * Play-policy-compliant File Manager backend operating over RC's managed workspace folders
 * (Home, Torrents, I2P Torrents, Movies, Music, Pictures, Archives, Downloads) plus SAF imports/exports.
 */
object FileManagerRepository {

    enum class SortField(val label: String) {
        NAME("Name"),
        SIZE("Size"),
        DATE("Date"),
        TYPE("Type"),
    }

    data class Bookmark(
        val id: String,
        val label: String,
        val dir: File,
    )

    data class FileProperties(
        val name: String,
        val path: String,
        val isDirectory: Boolean,
        val sizeBytes: Long,
        val itemCount: Int,
        val mimeType: String,
        val lastModifiedMs: Long,
        val sha256: String?,
    )

    fun rootDir(context: Context): File = File(context.filesDir, "rc_files").apply { mkdirs() }

    fun bookmarks(context: Context): List<Bookmark> {
        val root = rootDir(context)
        val list = mutableListOf(
            Bookmark("home", "Home", root),
            Bookmark("movies", "Movies", File(root, "Movies").apply { mkdirs() }),
            Bookmark("music", "Music", File(root, "Music").apply { mkdirs() }),
            Bookmark("archives", "Archives", File(root, "Archives").apply { mkdirs() }),
            Bookmark("torrents", "Torrents", File(root, "Torrents").apply { mkdirs() }),
            Bookmark("i2p_torrents", "I2P Torrents", File(root, "I2P_Torrents").apply { mkdirs() }),
        )
        runCatching {
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.let { dl ->
                dl.mkdirs()
                list.add(Bookmark("downloads", "Downloads", dl))
            }
        }
        return list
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
                .maxDepth(4)
                .filter { it != dir && (showHidden || !it.name.startsWith(".")) && it.name.lowercase(Locale.US).contains(q) }
                .take(400)
                .toList()
        } else {
            dir.listFiles()?.filter { showHidden || !it.name.startsWith(".") }.orEmpty()
        }
        val comparator = when (sortField) {
            SortField.NAME -> compareBy<File> { it.name.lowercase(Locale.US) }
            SortField.SIZE -> compareBy<File> { if (it.isDirectory) 0L else it.length() }
            SortField.DATE -> compareBy<File> { it.lastModified() }
            SortField.TYPE -> compareBy<File> { it.extension.lowercase(Locale.US) }.thenBy { it.name.lowercase(Locale.US) }
        }
        val ordered = if (ascending) raw.sortedWith(comparator) else raw.sortedWith(comparator.reversed())
        return ordered.sortedByDescending { it.isDirectory }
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
        input.use { src ->
            BufferedOutputStream(FileOutputStream(out), 32 * 1024).use { dst ->
                src.copyTo(dst)
            }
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

    fun computeProperties(file: File, includeSha256: Boolean = false): FileProperties {
        val isDir = file.isDirectory
        val count = if (isDir) file.listFiles()?.size ?: 0 else 1
        val size = if (isDir) {
            file.walkTopDown().maxDepth(6).filter { it.isFile }.sumOf { it.length() }
        } else {
            file.length()
        }
        val sha = if (!isDir && includeSha256 && file.length() <= 512L * 1024L * 1024L) {
            runCatching {
                val md = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(32 * 1024)
                FileInputStream(file).use { input ->
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        md.update(buf, 0, r)
                    }
                }
                md.digest().joinToString("") { "%02x".format(it) }
            }.getOrNull()
        } else null
        return FileProperties(
            name = file.name,
            path = file.absolutePath,
            isDirectory = isDir,
            sizeBytes = size,
            itemCount = count,
            mimeType = if (isDir) "Folder" else guessMimeType(file.name),
            lastModifiedMs = file.lastModified(),
            sha256 = sha,
        )
    }

    fun shareFiles(context: Context, files: List<File>): Result<Unit> = runCatching {
        val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
        val uris = ArrayList<Uri>()
        for (f in files.filter { it.isFile }.take(25)) {
            val cached = File(shareDir, sanitizeName(f.name))
            f.copyTo(cached, overwrite = true)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", cached)
            uris.add(uri)
        }
        require(uris.isNotEmpty()) { "Select one or more files to share" }
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = guessMimeType(files.first().name)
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
        val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
        val cached = File(shareDir, sanitizeName(file.name))
        file.copyTo(cached, overwrite = true)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", cached)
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
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    fun isMediaFile(fileName: String): Boolean {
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
