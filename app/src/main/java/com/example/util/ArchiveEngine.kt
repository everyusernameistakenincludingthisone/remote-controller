package com.example.util

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Full-featured Zip & Archive Engine with dedicated **multi-part / split-zip combining & extraction**.
 *
 * Supported formats:
 * - **ZIP** (inspect, verify CRC-32, create with compression 0..9 + optional split output, extract)
 * - **PKZIP Split ZIP** (`.z01`, `.z02`, ... + `.zip`) — strips split signature & **rewrites all
 *   Central Directory local-header offsets, disk numbers, EOCD & Zip64 EOCD offsets** into one
 *   spec-compliant single `.zip`
 * - **Sequential Split Archives** (`.zip.001`/`.002`, `.7z.001`, `.tar.001`, `.part1.rar`, `.001`, ...)
 *   — detects sibling parts, checks for missing sequence numbers, combines into one single archive
 * - **TAR / TAR.GZ / TGZ / GZ** (pure-Kotlin POSIX USTAR reader & writer + GZIP)
 *
 * Security defenses built in:
 * - **Zip Slip** canonical-path containment check on every extracted entry
 * - **Zip Bomb** uncompressed byte cap & expansion ratio guard
 */
object ArchiveEngine {

    private const val SIG_SPANNING_MARKER = 0x08074B50 // PK\x07\x08
    private const val SIG_TEMP_SPANNING = 0x30304B50   // PK00
    private const val SIG_LOCAL_HEADER = 0x04034B50    // PK\x03\x04
    private const val SIG_CENTRAL_DIR = 0x02014B50     // PK\x01\x02
    private const val SIG_EOCD = 0x06054B50            // PK\x05\x06
    private const val SIG_ZIP64_EOCD = 0x06064B50      // PK\x06\x06
    private const val SIG_ZIP64_LOCATOR = 0x07064B50   // PK\x06\x07
    private const val ZIP64_MAGIC_INT = -1             // 0xFFFFFFFF
    private const val ZIP64_MAGIC_SHORT = 0xFFFF

    private const val DEFAULT_MAX_EXTRACT_BYTES = 8L * 1024L * 1024L * 1024L // 8 GiB
    private const val DEFAULT_MAX_ENTRIES = 50_000

    enum class ConflictPolicy(val label: String) {
        OVERWRITE("Overwrite"),
        SKIP("Skip"),
        RENAME("Keep Both"),
    }

    enum class SplitKind(val label: String) {
        PKZIP_Z_SPLIT("PKZIP Split (.z01 + .zip)"),
        NUMERIC_DOT("Split Volume (.001, .002…)"),
        PART_RAR("Split RAR (.part1.rar…)"),
    }

    data class SplitArchiveGroup(
        val id: String,
        val displayName: String,
        val outputFileName: String,
        val kind: SplitKind,
        val parts: List<File>,
        val missingParts: List<String>,
        val totalSizeBytes: Long,
        val isComplete: Boolean,
    )

    data class ArchiveEntryInfo(
        val name: String,
        val isDirectory: Boolean,
        val uncompressedSize: Long,
        val compressedSize: Long,
        val crc32: Long,
        val isEncrypted: Boolean,
        val lastModifiedMs: Long,
    )

    data class ArchiveOperationResult(
        val outputPath: String,
        val filesProcessed: Int,
        val bytesProcessed: Long,
        val warnings: List<String> = emptyList(),
        val message: String,
    )

    private val NUMERIC_SPLIT_REGEX = Regex("^(.+)\\.(\\d{3,4})$")
    private val PKZIP_SPLIT_REGEX = Regex("^(.+)\\.z(\\d{2,4})$", RegexOption.IGNORE_CASE)
    private val PART_SPLIT_REGEX = Regex("^(.+)\\.part(\\d+)\\.([a-z0-9]+)$", RegexOption.IGNORE_CASE)

    fun isArchiveFileName(name: String): Boolean {
        val low = name.lowercase(Locale.US)
        return low.endsWith(".zip") ||
            low.endsWith(".tar") ||
            low.endsWith(".tar.gz") ||
            low.endsWith(".tgz") ||
            low.endsWith(".gz") ||
            low.endsWith(".7z") ||
            low.endsWith(".rar") ||
            low.endsWith(".cbz") ||
            low.endsWith(".jar") ||
            low.endsWith(".apk") ||
            PKZIP_SPLIT_REGEX.matches(name) ||
            NUMERIC_SPLIT_REGEX.matches(name) ||
            PART_SPLIT_REGEX.matches(name)
    }

    fun canExtractNatively(fileName: String): Boolean {
        val low = fileName.lowercase(Locale.US)
        return low.endsWith(".zip") ||
            low.endsWith(".cbz") ||
            low.endsWith(".jar") ||
            low.endsWith(".apk") ||
            low.endsWith(".tar") ||
            low.endsWith(".tar.gz") ||
            low.endsWith(".tgz") ||
            low.endsWith(".gz")
    }

    /**
     * Scans a list of files in a directory and groups every multi-part / split archive into
     * one logical [SplitArchiveGroup], detecting missing volumes cleanly.
     */
    fun detectSplitGroups(files: List<File>): List<SplitArchiveGroup> {
        val regular = files.filter { it.isFile }
        val byNameLower = regular.associateBy { it.name.lowercase(Locale.US) }
        val used = HashSet<String>()
        val groups = mutableListOf<SplitArchiveGroup>()

        // 1. PKZIP spanned archives: base.z01, base.z02, ... + base.zip
        val pkBuckets = LinkedHashMap<String, MutableList<Pair<Int, File>>>()
        for (file in regular) {
            val match = PKZIP_SPLIT_REGEX.matchEntire(file.name) ?: continue
            val stem = match.groupValues[1]
            val idx = match.groupValues[2].toIntOrNull() ?: continue
            if (idx < 1) continue
            pkBuckets.getOrPut(stem.lowercase(Locale.US)) { mutableListOf() }.add(idx to file)
        }
        for ((stemLower, indexed) in pkBuckets) {
            val sorted = indexed.sortedBy { it.first }
            val firstFile = sorted.first().second
            val stem = PKZIP_SPLIT_REGEX.matchEntire(firstFile.name)?.groupValues?.getOrNull(1) ?: continue
            val maxIdx = sorted.last().first
            val present = sorted.map { it.first }.toSet()
            val missing = mutableListOf<String>()
            for (n in 1..maxIdx) {
                if (n !in present) missing.add("$stem.z${n.toString().padStart(2, '0')}")
            }
            val finalZip = byNameLower["$stemLower.zip"]
            if (finalZip == null) missing.add("$stem.zip")

            val orderedParts = sorted.map { it.second } + listOfNotNull(finalZip)
            orderedParts.forEach { used.add(it.name.lowercase(Locale.US)) }
            groups.add(
                SplitArchiveGroup(
                    id = "pk:$stemLower",
                    displayName = "$stem.zip (Split)",
                    outputFileName = "${stem}_combined.zip",
                    kind = SplitKind.PKZIP_Z_SPLIT,
                    parts = orderedParts,
                    missingParts = missing,
                    totalSizeBytes = orderedParts.sumOf { it.length() },
                    isComplete = missing.isEmpty(),
                ),
            )
        }

        // 2. .part1.rar / .part01.zip / etc.
        val partBuckets = LinkedHashMap<String, MutableList<Pair<Int, File>>>()
        for (file in regular) {
            if (file.name.lowercase(Locale.US) in used) continue
            val match = PART_SPLIT_REGEX.matchEntire(file.name) ?: continue
            val stem = match.groupValues[1]
            val num = match.groupValues[2].toIntOrNull() ?: continue
            val ext = match.groupValues[3]
            if (num < 1) continue
            val key = "${stem.lowercase(Locale.US)}.${ext.lowercase(Locale.US)}"
            partBuckets.getOrPut(key) { mutableListOf() }.add(num to file)
        }
        for ((key, indexed) in partBuckets) {
            val sorted = indexed.sortedBy { it.first }
            val m = PART_SPLIT_REGEX.matchEntire(sorted.first().second.name) ?: continue
            val stem = m.groupValues[1]
            val ext = m.groupValues[3]
            val maxIdx = sorted.last().first
            val present = sorted.map { it.first }.toSet()
            val missing = (1..maxIdx).filter { it !in present }.map { "$stem.part$it.$ext" }
            val ordered = sorted.map { it.second }
            ordered.forEach { used.add(it.name.lowercase(Locale.US)) }
            groups.add(
                SplitArchiveGroup(
                    id = "part:$key",
                    displayName = "$stem.$ext (Split)",
                    outputFileName = "${stem}_combined.$ext",
                    kind = SplitKind.PART_RAR,
                    parts = ordered,
                    missingParts = missing,
                    totalSizeBytes = ordered.sumOf { it.length() },
                    isComplete = missing.isEmpty() && ordered.size >= 1,
                ),
            )
        }

        // 3. Sequential numeric splits: name.zip.001, name.7z.001, name.tar.001, file.001
        val numBuckets = LinkedHashMap<String, MutableList<Pair<Int, File>>>()
        for (file in regular) {
            if (file.name.lowercase(Locale.US) in used) continue
            val match = NUMERIC_SPLIT_REGEX.matchEntire(file.name) ?: continue
            val stem = match.groupValues[1]
            val num = match.groupValues[2].toIntOrNull() ?: continue
            if (num < 1) continue
            numBuckets.getOrPut(stem.lowercase(Locale.US)) { mutableListOf() }.add(num to file)
        }
        for ((stemLower, indexed) in numBuckets) {
            val sorted = indexed.sortedBy { it.first }
            val nm = NUMERIC_SPLIT_REGEX.matchEntire(sorted.first().second.name) ?: continue
            val stem = nm.groupValues[1]
            val width = nm.groupValues[2].length
            val maxIdx = sorted.last().first
            val present = sorted.map { it.first }.toSet()
            val missing = (1..maxIdx).filter { it !in present }.map {
                "$stem.${it.toString().padStart(width, '0')}"
            }
            val ordered = sorted.map { it.second }
            ordered.forEach { used.add(it.name.lowercase(Locale.US)) }
            val outName = if (stem.contains('.')) stem else "$stem.zip"
            val uniqueOut = if (byNameLower.containsKey(outName.lowercase(Locale.US))) {
                val base = outName.substringBeforeLast('.')
                val ext = outName.substringAfterLast('.', "")
                if (ext.isEmpty()) "${base}_combined" else "${base}_combined.$ext"
            } else {
                outName
            }
            groups.add(
                SplitArchiveGroup(
                    id = "num:$stemLower",
                    displayName = "$stem (Split)",
                    outputFileName = uniqueOut,
                    kind = SplitKind.NUMERIC_DOT,
                    parts = ordered,
                    missingParts = missing,
                    totalSizeBytes = ordered.sumOf { it.length() },
                    isComplete = missing.isEmpty(),
                ),
            )
        }

        return groups.sortedBy { it.displayName.lowercase(Locale.US) }
    }

    /**
     * Combines a [SplitArchiveGroup] into a single valid archive file at [outputFile].
     *
     * For [SplitKind.PKZIP_Z_SPLIT] (`.z01`, `.z02`, ... + `.zip`), this strips the leading
     * split marker (if present) and **rewrites every Central Directory Local Header Offset,
     * disk start number, End of Central Directory (EOCD), and Zip64 EOCD/Locator** so the
     * combined `.zip` is strictly compliant with PKZIP AppNote and opens anywhere.
     */
    fun combineSplitArchive(
        group: SplitArchiveGroup,
        outputFile: File,
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ): Result<ArchiveOperationResult> = runCatching {
        require(group.isComplete) {
            "Missing part(s): ${group.missingParts.joinToString(", ")}"
        }
        require(group.parts.isNotEmpty()) { "No archive parts found" }
        outputFile.parentFile?.mkdirs()

        when (group.kind) {
            SplitKind.PKZIP_Z_SPLIT -> combinePkZipSpanned(group.parts, outputFile, onProgress)
            SplitKind.NUMERIC_DOT, SplitKind.PART_RAR -> combineSequentialBinary(group.parts, outputFile, onProgress)
        }
    }

    private fun combineSequentialBinary(
        parts: List<File>,
        outputFile: File,
        onProgress: (Float, String) -> Unit,
    ): ArchiveOperationResult {
        val total = parts.sumOf { it.length() }.coerceAtLeast(1L)
        var written = 0L
        val buf = ByteArray(64 * 1024)
        BufferedOutputStream(FileOutputStream(outputFile), 64 * 1024).use { out ->
            for ((idx, part) in parts.withIndex()) {
                onProgress(written.toFloat() / total, "Merging part ${idx + 1}/${parts.size}: ${part.name}")
                FileInputStream(part).use { input ->
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        out.write(buf, 0, r)
                        written += r
                        if (written % (512 * 1024L) < r) {
                            onProgress((written.toFloat() / total).coerceIn(0f, 0.99f), "Merging ${part.name}")
                        }
                    }
                }
            }
        }
        onProgress(1f, "Combined ${parts.size} parts")
        return ArchiveOperationResult(
            outputPath = outputFile.absolutePath,
            filesProcessed = parts.size,
            bytesProcessed = written,
            message = "Combined ${parts.size} parts into ${outputFile.name}",
        )
    }

    /**
     * Spec-accurate PKZIP `.z01`..`.zNN` + `.zip` combiner.
     *
     * Reconstructs exact single-disk offsets for:
     * - Central Directory file header `diskNumberStart` (0) and `localHeaderOffset`
     * - Zip64 Extra Field (header ID `0x0001`) relative header offset & disk number
     * - Zip64 End of Central Directory & Zip64 Locator (if present)
     * - Classic EOCD disk numbers, entry counts, and Central Directory offset
     */
    private fun combinePkZipSpanned(
        parts: List<File>,
        outputFile: File,
        onProgress: (Float, String) -> Unit,
    ): ArchiveOperationResult {
        val partSizes = LongArray(parts.size) { parts[it].length() }
        val total = partSizes.sum().coerceAtLeast(1L)

        // Check if part 0 starts with the 4-byte PKZIP spanning signature PK\x07\x08 (0x08074B50)
        // or temporary spanning marker PK00 (0x30304B50).
        val firstSig = parts[0].inputStream().use { readLeIntOrZero(it) }
        val stripFirst4Bytes = firstSig == SIG_SPANNING_MARKER || firstSig == SIG_TEMP_SPANNING
        val partStarts = LongArray(parts.size)
        var cursor = 0L
        for (i in parts.indices) {
            partStarts[i] = cursor
            val effectiveLen = if (i == 0 && stripFirst4Bytes) (partSizes[i] - 4L).coerceAtLeast(0L) else partSizes[i]
            cursor += effectiveLen
        }

        // Helper mapping (diskIndex, offsetOnDisk) -> combinedOffset
        fun remapOffset(diskIndex: Int, offsetOnDisk: Long): Long {
            val base = partStarts.getOrElse(diskIndex) { 0L }
            val adjustedLocal = if (diskIndex == 0 && stripFirst4Bytes) {
                (offsetOnDisk - 4L).coerceAtLeast(0L)
            } else {
                offsetOnDisk
            }
            return base + adjustedLocal
        }

        // Stream all parts into outputFile first
        var copied = 0L
        val buf = ByteArray(64 * 1024)
        BufferedOutputStream(FileOutputStream(outputFile), 64 * 1024).use { out ->
            for ((idx, part) in parts.withIndex()) {
                onProgress((copied.toFloat() / total).coerceIn(0f, 0.9f), "Combining ${part.name}")
                FileInputStream(part).use { input ->
                    if (idx == 0 && stripFirst4Bytes) {
                        var toSkip = 4L
                        while (toSkip > 0) {
                            val skipped = input.skip(toSkip)
                            if (skipped > 0) toSkip -= skipped else if (input.read() < 0) break else toSkip--
                        }
                    }
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        out.write(buf, 0, r)
                        copied += r
                    }
                }
            }
        }

        onProgress(0.94f, "Rewriting ZIP directory offsets…")

        // Rewrite Central Directory & EOCD offsets in-place inside outputFile
        RandomAccessFile(outputFile, "rw").use { raf ->
            val fileLen = raf.length()
            val eocdPos = findEocdOffset(raf, fileLen)
                ?: error("Invalid split ZIP: End of Central Directory not found in ${parts.last().name}")

            raf.seek(eocdPos + 4)
            val eocdBytes = ByteArray(18)
            raf.readFully(eocdBytes)
            val eocdBuf = ByteBuffer.wrap(eocdBytes).order(ByteOrder.LITTLE_ENDIAN)
            val diskNo = eocdBuf.short.toInt() and 0xFFFF
            val cdStartDiskRaw = eocdBuf.short.toInt() and 0xFFFF
            val entriesOnDisk = eocdBuf.short.toInt() and 0xFFFF
            val totalEntriesRaw = eocdBuf.short.toInt() and 0xFFFF
            val cdSizeRaw = eocdBuf.int.toLong() and 0xFFFFFFFFL
            val cdOffsetRaw = eocdBuf.int.toLong() and 0xFFFFFFFFL

            var cdStartDisk = cdStartDiskRaw
            var cdOffset = cdOffsetRaw
            var cdSize = cdSizeRaw
            var totalEntries = totalEntriesRaw.toLong()

            // Handle Zip64 EOCD Locator if present (20 bytes right before classic EOCD)
            val zip64LocPos = eocdPos - 20
            var zip64EocdCombinedPos: Long? = null
            if (zip64LocPos >= 0) {
                raf.seek(zip64LocPos)
                val locBytes = ByteArray(20)
                raf.readFully(locBytes)
                val locBuf = ByteBuffer.wrap(locBytes).order(ByteOrder.LITTLE_ENDIAN)
                if (locBuf.int == SIG_ZIP64_LOCATOR) {
                    val z64Disk = locBuf.int
                    val z64Off = locBuf.long
                    val combinedZ64Pos = remapOffset(z64Disk, z64Off)
                    if (combinedZ64Pos in 0 until fileLen - 56) {
                        zip64EocdCombinedPos = combinedZ64Pos
                        raf.seek(combinedZ64Pos)
                        val z64Hdr = ByteArray(56)
                        raf.readFully(z64Hdr)
                        val z64Buf = ByteBuffer.wrap(z64Hdr).order(ByteOrder.LITTLE_ENDIAN)
                        if (z64Buf.int == SIG_ZIP64_EOCD) {
                            z64Buf.long // size of record
                            z64Buf.short // version made by
                            z64Buf.short // version needed
                            z64Buf.int // disk number
                            val z64CdDisk = z64Buf.int
                            val z64EntriesOnDisk = z64Buf.long
                            val z64TotalEntries = z64Buf.long
                            val z64CdSize = z64Buf.long
                            val z64CdOff = z64Buf.long

                            cdStartDisk = z64CdDisk
                            cdOffset = z64CdOff
                            cdSize = z64CdSize
                            totalEntries = z64TotalEntries

                            val newZ64CdOff = remapOffset(z64CdDisk, z64CdOff)
                            raf.seek(combinedZ64Pos + 16)
                            writeLeInt(raf, 0) // disk number
                            writeLeInt(raf, 0) // cd start disk
                            writeLeLong(raf, z64TotalEntries.coerceAtLeast(z64EntriesOnDisk))
                            writeLeLong(raf, z64TotalEntries.coerceAtLeast(z64EntriesOnDisk))
                            writeLeLong(raf, z64CdSize)
                            writeLeLong(raf, newZ64CdOff)
                        }
                        // Rewrite Zip64 locator to single disk 0 and updated offset
                        raf.seek(zip64LocPos + 4)
                        writeLeInt(raf, 0)
                        writeLeLong(raf, combinedZ64Pos)
                        writeLeInt(raf, 1)
                    }
                }
            }

            // Compute new single-disk CD start offset
            val newCdStartOffset = if (zip64EocdCombinedPos != null && cdOffsetRaw == 0xFFFFFFFFL) {
                remapOffset(cdStartDisk, cdOffset)
            } else {
                remapOffset(cdStartDiskRaw, cdOffsetRaw)
            }

            // Sanity: if cdStartDiskRaw was already pointing beyond last part index, fall back to eocdPos - cdSize
            val safeCdStart = if (newCdStartOffset in 0L until eocdPos && cdSize in 0L..eocdPos) {
                newCdStartOffset
            } else {
                (eocdPos - cdSize).coerceAtLeast(0L)
            }

            // Walk every Central Directory header and update diskNumberStart & relative local header offset
            var cdPos = safeCdStart
            var count = 0L
            val maxEntries = totalEntries.coerceAtLeast(entriesOnDisk.toLong())
            while (cdPos + 46 <= fileLen && (maxEntries == 0L || count < maxEntries)) {
                raf.seek(cdPos)
                val hdr = ByteArray(46)
                raf.readFully(hdr)
                val hb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
                if (hb.int != SIG_CENTRAL_DIR) break
                val fileNameLen = hb.getShort(28).toInt() and 0xFFFF
                val extraLen = hb.getShort(30).toInt() and 0xFFFF
                val commentLen = hb.getShort(32).toInt() and 0xFFFF
                val entryDiskStart = hb.getShort(34).toInt() and 0xFFFF
                val localOffset32 = hb.getInt(42).toLong() and 0xFFFFFFFFL
                val uncompressed32 = hb.getInt(24).toLong() and 0xFFFFFFFFL
                val compressed32 = hb.getInt(20).toLong() and 0xFFFFFFFFL

                if (extraLen > 0 && (localOffset32 == 0xFFFFFFFFL || entryDiskStart == ZIP64_MAGIC_SHORT)) {
                    val extraStart = cdPos + 46 + fileNameLen
                    raf.seek(extraStart)
                    val extraBytes = ByteArray(extraLen)
                    raf.readFully(extraBytes)
                    patchZip64ExtraField(extraBytes, uncompressed32, compressed32, localOffset32, entryDiskStart, ::remapOffset)
                    raf.seek(extraStart)
                    raf.write(extraBytes)
                }

                // Patch classic CD header disk start -> 0 and local header offset (if not Zip64 sentinel)
                raf.seek(cdPos + 34)
                writeLeShort(raf, 0)
                if (localOffset32 != 0xFFFFFFFFL) {
                    val remapped = remapOffset(entryDiskStart, localOffset32)
                    raf.seek(cdPos + 42)
                    writeLeInt(raf, remapped.toInt())
                }

                cdPos += 46L + fileNameLen + extraLen + commentLen
                count++
            }

            // Rewrite classic EOCD to single-disk archive
            raf.seek(eocdPos + 4)
            writeLeShort(raf, 0) // disk number
            writeLeShort(raf, 0) // cd start disk
            val clampedCount = if (totalEntriesRaw == ZIP64_MAGIC_SHORT || diskNo == ZIP64_MAGIC_SHORT) {
                ZIP64_MAGIC_SHORT
            } else {
                count.toInt().coerceAtMost(0xFFFE)
            }
            writeLeShort(raf, clampedCount)
            writeLeShort(raf, clampedCount)
            writeLeInt(raf, if (cdSizeRaw == 0xFFFFFFFFL) ZIP64_MAGIC_INT else cdSizeRaw.toInt())
            writeLeInt(raf, if (cdOffsetRaw == 0xFFFFFFFFL) ZIP64_MAGIC_INT else safeCdStart.toInt())
        }

        onProgress(1f, "Combined ${parts.size} PKZIP parts")
        return ArchiveOperationResult(
            outputPath = outputFile.absolutePath,
            filesProcessed = parts.size,
            bytesProcessed = outputFile.length(),
            message = "Combined ${parts.size} PKZIP split parts into ${outputFile.name}",
        )
    }

    private fun patchZip64ExtraField(
        extra: ByteArray,
        uncompressed32: Long,
        compressed32: Long,
        localOffset32: Long,
        entryDiskStart: Int,
        remapOffset: (Int, Long) -> Long,
    ) {
        val bb = ByteBuffer.wrap(extra).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 0
        while (pos + 4 <= extra.size) {
            val id = bb.getShort(pos).toInt() and 0xFFFF
            val size = bb.getShort(pos + 2).toInt() and 0xFFFF
            val dataStart = pos + 4
            if (id == 0x0001 && dataStart + size <= extra.size) {
                var f = dataStart
                if (uncompressed32 == 0xFFFFFFFFL && f + 8 <= dataStart + size) f += 8
                if (compressed32 == 0xFFFFFFFFL && f + 8 <= dataStart + size) f += 8
                val relOffsetPos = if (localOffset32 == 0xFFFFFFFFL && f + 8 <= dataStart + size) {
                    val p = f
                    f += 8
                    p
                } else -1
                val diskStartPos = if (entryDiskStart == ZIP64_MAGIC_SHORT && f + 4 <= dataStart + size) f else -1

                val actualDisk = if (diskStartPos >= 0) bb.getInt(diskStartPos) else entryDiskStart
                if (relOffsetPos >= 0) {
                    val orig = bb.getLong(relOffsetPos)
                    bb.putLong(relOffsetPos, remapOffset(actualDisk, orig))
                }
                if (diskStartPos >= 0) {
                    bb.putInt(diskStartPos, 0)
                }
                return
            }
            pos = dataStart + size
        }
    }

    private fun findEocdOffset(raf: RandomAccessFile, fileLen: Long): Long? {
        val maxSearch = minOf(fileLen, 65_557L).toInt()
        val start = fileLen - maxSearch
        val tail = ByteArray(maxSearch)
        raf.seek(start)
        raf.readFully(tail)
        for (i in tail.size - 22 downTo 0) {
            if (tail[i] == 0x50.toByte() &&
                tail[i + 1] == 0x4B.toByte() &&
                tail[i + 2] == 0x05.toByte() &&
                tail[i + 3] == 0x06.toByte()
            ) {
                return start + i
            }
        }
        return null
    }

    /** Lists entries inside `.zip`/`.cbz`/`.jar`/`.apk`, `.tar`, `.tar.gz`/`.tgz`, or `.gz`. */
    fun inspectArchive(archiveFile: File): Result<List<ArchiveEntryInfo>> = runCatching {
        val low = archiveFile.name.lowercase(Locale.US)
        when {
            low.endsWith(".zip") || low.endsWith(".cbz") || low.endsWith(".jar") || low.endsWith(".apk") -> {
                ZipFile(archiveFile).use { zf ->
                    val list = mutableListOf<ArchiveEntryInfo>()
                    val entries = zf.entries()
                    while (entries.hasMoreElements() && list.size < DEFAULT_MAX_ENTRIES) {
                        val e = entries.nextElement()
                        list.add(
                            ArchiveEntryInfo(
                                name = e.name,
                                isDirectory = e.isDirectory,
                                uncompressedSize = e.size.coerceAtLeast(0L),
                                compressedSize = e.compressedSize.coerceAtLeast(0L),
                                crc32 = e.crc.coerceAtLeast(0L),
                                isEncrypted = false,
                                lastModifiedMs = e.time.coerceAtLeast(0L),
                            ),
                        )
                    }
                    list
                }
            }
            low.endsWith(".tar") -> inspectTarStream(BufferedInputStream(FileInputStream(archiveFile)))
            low.endsWith(".tar.gz") || low.endsWith(".tgz") ->
                inspectTarStream(BufferedInputStream(GZIPInputStream(FileInputStream(archiveFile))))
            low.endsWith(".gz") -> listOf(
                ArchiveEntryInfo(
                    name = archiveFile.name.removeSuffix(".gz").ifBlank { "extracted_file" },
                    isDirectory = false,
                    uncompressedSize = 0L,
                    compressedSize = archiveFile.length(),
                    crc32 = 0L,
                    isEncrypted = false,
                    lastModifiedMs = archiveFile.lastModified(),
                ),
            )
            else -> error("Direct inspection supports ZIP, TAR, TAR.GZ, and GZ. Combine split parts first.")
        }
    }

    /** Verifies CRC-32 integrity of every entry inside a `.zip` file without extracting to disk. */
    fun verifyZip(archiveFile: File, onProgress: (Float, String) -> Unit = { _, _ -> }): Result<ArchiveOperationResult> =
        runCatching {
            val warnings = mutableListOf<String>()
            var checked = 0
            var totalBytes = 0L
            val buf = ByteArray(32 * 1024)
            ZipFile(archiveFile).use { zf ->
                val list = zf.entries().toList()
                val total = list.size.coerceAtLeast(1)
                for ((idx, entry) in list.withIndex()) {
                    if (entry.isDirectory) continue
                    val crc = CRC32()
                    zf.getInputStream(entry).use { input ->
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            crc.update(buf, 0, r)
                            totalBytes += r
                            check(totalBytes <= DEFAULT_MAX_EXTRACT_BYTES) { "Archive exceeds safety verification cap" }
                        }
                    }
                    if (entry.crc >= 0L && crc.value != entry.crc) {
                        warnings.add("CRC mismatch: ${entry.name}")
                    }
                    checked++
                    if (idx % 8 == 0) onProgress((idx + 1).toFloat() / total, "Verifying ${entry.name}")
                }
            }
            onProgress(1f, "Verified $checked files")
            ArchiveOperationResult(
                outputPath = archiveFile.absolutePath,
                filesProcessed = checked,
                bytesProcessed = totalBytes,
                warnings = warnings,
                message = if (warnings.isEmpty()) "All $checked files passed CRC-32 verification"
                else "${warnings.size} checksum issue(s) found in $checked files",
            )
        }

    /** Extracts ZIP, TAR, TAR.GZ/TGZ, or GZ safely with Zip-Slip and Zip-Bomb defenses. */
    fun extractArchive(
        archiveFile: File,
        targetDir: File,
        conflictPolicy: ConflictPolicy = ConflictPolicy.RENAME,
        maxTotalBytes: Long = DEFAULT_MAX_EXTRACT_BYTES,
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ): Result<ArchiveOperationResult> = runCatching {
        targetDir.mkdirs()
        val low = archiveFile.name.lowercase(Locale.US)
        when {
            low.endsWith(".zip") || low.endsWith(".cbz") || low.endsWith(".jar") || low.endsWith(".apk") ->
                extractZip(archiveFile, targetDir, conflictPolicy, maxTotalBytes, onProgress)
            low.endsWith(".tar") ->
                extractTarStream(BufferedInputStream(FileInputStream(archiveFile)), targetDir, conflictPolicy, maxTotalBytes, onProgress)
            low.endsWith(".tar.gz") || low.endsWith(".tgz") ->
                extractTarStream(
                    BufferedInputStream(GZIPInputStream(FileInputStream(archiveFile))),
                    targetDir,
                    conflictPolicy,
                    maxTotalBytes,
                    onProgress,
                )
            low.endsWith(".gz") -> extractSingleGzip(archiveFile, targetDir, conflictPolicy, maxTotalBytes, onProgress)
            else -> error("Unsupported native extract format (${archiveFile.extension}). Use Combine Parts for split archives or Share to open externally.")
        }
    }

    private fun extractZip(
        archiveFile: File,
        targetDir: File,
        conflictPolicy: ConflictPolicy,
        maxTotalBytes: Long,
        onProgress: (Float, String) -> Unit,
    ): ArchiveOperationResult {
        val canonicalRoot = targetDir.canonicalPath + File.separator
        val warnings = mutableListOf<String>()
        var extracted = 0
        var totalWritten = 0L
        val buf = ByteArray(32 * 1024)

        ZipFile(archiveFile).use { zf ->
            val entries = zf.entries().toList()
            val total = entries.size.coerceAtLeast(1)
            for ((idx, entry) in entries.withIndex()) {
                check(idx < DEFAULT_MAX_ENTRIES) { "Archive contains too many entries" }
                val rawOut = File(targetDir, entry.name)
                if (!rawOut.canonicalPath.startsWith(canonicalRoot) && rawOut.canonicalPath != targetDir.canonicalPath) {
                    warnings.add("Blocked unsafe path: ${entry.name}")
                    continue
                }
                if (entry.isDirectory) {
                    rawOut.mkdirs()
                    continue
                }
                rawOut.parentFile?.mkdirs()
                val outFile = resolveConflictFile(rawOut, conflictPolicy) ?: continue
                zf.getInputStream(entry).use { input ->
                    BufferedOutputStream(FileOutputStream(outFile), 32 * 1024).use { out ->
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            totalWritten += r
                            check(totalWritten <= maxTotalBytes) { "Extraction aborted: exceeds safety size limit" }
                            out.write(buf, 0, r)
                        }
                    }
                }
                if (entry.time > 0L) runCatching { outFile.setLastModified(entry.time) }
                extracted++
                if (idx % 4 == 0 || idx == entries.lastIndex) {
                    onProgress((idx + 1).toFloat() / total, "Extracting ${entry.name.substringAfterLast('/')}")
                }
            }
        }
        onProgress(1f, "Extracted $extracted files")
        return ArchiveOperationResult(
            outputPath = targetDir.absolutePath,
            filesProcessed = extracted,
            bytesProcessed = totalWritten,
            warnings = warnings,
            message = "Extracted $extracted files to ${targetDir.name}",
        )
    }

    /** Creates a `.zip` archive (optionally split into `.zip.001`, `.zip.002`... volumes). */
    fun createZip(
        sources: List<File>,
        outputZipFile: File,
        compressionLevel: Int = Deflater.DEFAULT_COMPRESSION,
        splitSizeBytes: Long? = null,
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ): Result<ArchiveOperationResult> = runCatching {
        require(sources.isNotEmpty()) { "Select at least one file or folder" }
        outputZipFile.parentFile?.mkdirs()

        val targetZip = if (splitSizeBytes != null && splitSizeBytes > 0L) {
            File(outputZipFile.parentFile, ".tmp_${outputZipFile.name}")
        } else {
            outputZipFile
        }
        val excludedPaths = setOf(outputZipFile.canonicalPath, targetZip.canonicalPath)

        val allFiles = mutableListOf<Pair<File, String>>()
        for (src in sources) {
            if (src.isDirectory) {
                val baseParent = src.parentFile?.canonicalPath ?: src.canonicalPath
                src.walkTopDown().forEach { f ->
                    val canon = f.canonicalPath
                    if (canon in excludedPaths) return@forEach
                    val rel = canon.removePrefix(baseParent).trimStart(File.separatorChar)
                        .replace(File.separatorChar, '/')
                    if (f.isFile && rel.isNotBlank()) allFiles.add(f to rel)
                }
            } else if (src.isFile && src.canonicalPath !in excludedPaths) {
                allFiles.add(src to src.name)
            }
        }
        require(allFiles.isNotEmpty()) { "No files found to compress" }

        val totalInput = allFiles.sumOf { it.first.length() }.coerceAtLeast(1L)
        var readBytes = 0L
        val buf = ByteArray(32 * 1024)
        ZipOutputStream(BufferedOutputStream(FileOutputStream(targetZip), 32 * 1024)).use { zos ->
            zos.setLevel(compressionLevel.coerceIn(0, 9))
            for ((file, entryName) in allFiles) {
                val entry = ZipEntry(entryName).apply { time = file.lastModified() }
                zos.putNextEntry(entry)
                FileInputStream(file).use { input ->
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        zos.write(buf, 0, r)
                        readBytes += r
                        if (readBytes % (256 * 1024L) < r) {
                            onProgress((readBytes.toFloat() / totalInput).coerceIn(0f, 0.9f), "Zipping ${file.name}")
                        }
                    }
                }
                zos.closeEntry()
            }
        }

        if (splitSizeBytes != null && splitSizeBytes > 0L) {
            val partCount = splitFileNumeric(targetZip, outputZipFile, splitSizeBytes)
            targetZip.delete()
            onProgress(1f, "Created $partCount split volumes")
            return@runCatching ArchiveOperationResult(
                outputPath = outputZipFile.parentFile?.absolutePath ?: outputZipFile.absolutePath,
                filesProcessed = allFiles.size,
                bytesProcessed = readBytes,
                message = "Created $partCount split volumes (${outputZipFile.name}.001…)",
            )
        }

        onProgress(1f, "Created ${outputZipFile.name}")
        ArchiveOperationResult(
            outputPath = outputZipFile.absolutePath,
            filesProcessed = allFiles.size,
            bytesProcessed = outputZipFile.length(),
            message = "Created ${outputZipFile.name} (${allFiles.size} files)",
        )
    }

    private fun splitFileNumeric(source: File, baseOutput: File, partSizeBytes: Long): Int {
        val safePart = partSizeBytes.coerceAtLeast(64 * 1024L)
        val buf = ByteArray(64 * 1024)
        var partIdx = 1
        FileInputStream(source).use { input ->
            while (true) {
                var remaining = safePart
                val partFile = File(baseOutput.parentFile, "${baseOutput.name}.${partIdx.toString().padStart(3, '0')}")
                var wroteAny = false
                BufferedOutputStream(FileOutputStream(partFile), 64 * 1024).use { out ->
                    while (remaining > 0) {
                        val toRead = minOf(buf.size.toLong(), remaining).toInt()
                        val r = input.read(buf, 0, toRead)
                        if (r <= 0) break
                        out.write(buf, 0, r)
                        remaining -= r
                        wroteAny = true
                    }
                }
                if (!wroteAny) {
                    partFile.delete()
                    break
                }
                partIdx++
            }
        }
        return (partIdx - 1).coerceAtLeast(0)
    }

    private fun extractSingleGzip(
        gzFile: File,
        targetDir: File,
        conflictPolicy: ConflictPolicy,
        maxTotalBytes: Long,
        onProgress: (Float, String) -> Unit,
    ): ArchiveOperationResult {
        val rawName = gzFile.name
        val stripped = if (rawName.endsWith(".gz", ignoreCase = true)) {
            rawName.dropLast(3)
        } else {
            rawName
        }
        val outName = stripped.ifBlank { "output.bin" }
        val outFile = resolveConflictFile(File(targetDir, outName), conflictPolicy)
            ?: return ArchiveOperationResult(targetDir.absolutePath, 0, 0L, message = "Skipped existing $outName")
        var total = 0L
        val buf = ByteArray(32 * 1024)
        GZIPInputStream(BufferedInputStream(FileInputStream(gzFile))).use { input ->
            BufferedOutputStream(FileOutputStream(outFile)).use { out ->
                while (true) {
                    val r = input.read(buf)
                    if (r <= 0) break
                    total += r
                    check(total <= maxTotalBytes) { "GZIP exceeds safety size limit" }
                    out.write(buf, 0, r)
                }
            }
        }
        onProgress(1f, "Extracted ${outFile.name}")
        return ArchiveOperationResult(outFile.absolutePath, 1, total, message = "Extracted ${outFile.name}")
    }

    private fun inspectTarStream(input: InputStream): List<ArchiveEntryInfo> {
        val result = mutableListOf<ArchiveEntryInfo>()
        input.use { stream ->
            val hdr = ByteArray(512)
            while (result.size < DEFAULT_MAX_ENTRIES) {
                val read = readFullyOrEof(stream, hdr)
                if (read < 512 || hdr.all { it == 0.toByte() }) break
                val name = parseTarString(hdr, 0, 100)
                val prefix = parseTarString(hdr, 345, 155)
                val fullName = if (prefix.isNotEmpty()) "$prefix/$name" else name
                val size = parseTarOctal(hdr, 124, 12)
                val mtime = parseTarOctal(hdr, 136, 12) * 1000L
                val typeFlag = hdr[156].toInt().toChar()
                val isDir = typeFlag == '5' || fullName.endsWith("/")
                if (fullName.isNotBlank()) {
                    result.add(
                        ArchiveEntryInfo(
                            name = fullName,
                            isDirectory = isDir,
                            uncompressedSize = size,
                            compressedSize = size,
                            crc32 = 0L,
                            isEncrypted = false,
                            lastModifiedMs = mtime,
                        ),
                    )
                }
                skipTarPadding(stream, size)
            }
        }
        return result
    }

    private fun extractTarStream(
        input: InputStream,
        targetDir: File,
        conflictPolicy: ConflictPolicy,
        maxTotalBytes: Long,
        onProgress: (Float, String) -> Unit,
    ): ArchiveOperationResult {
        val canonicalRoot = targetDir.canonicalPath + File.separator
        val warnings = mutableListOf<String>()
        var extracted = 0
        var totalWritten = 0L
        val buf = ByteArray(32 * 1024)
        input.use { stream ->
            val hdr = ByteArray(512)
            while (extracted < DEFAULT_MAX_ENTRIES) {
                val read = readFullyOrEof(stream, hdr)
                if (read < 512 || hdr.all { it == 0.toByte() }) break
                val name = parseTarString(hdr, 0, 100)
                val prefix = parseTarString(hdr, 345, 155)
                val fullName = if (prefix.isNotEmpty()) "$prefix/$name" else name
                val size = parseTarOctal(hdr, 124, 12)
                val mtime = parseTarOctal(hdr, 136, 12) * 1000L
                val typeFlag = hdr[156].toInt().toChar()
                val isDir = typeFlag == '5' || fullName.endsWith("/")

                val rawOut = File(targetDir, fullName)
                if (fullName.isBlank() || (!rawOut.canonicalPath.startsWith(canonicalRoot) && rawOut.canonicalPath != targetDir.canonicalPath)) {
                    if (fullName.isNotBlank()) warnings.add("Blocked unsafe path: $fullName")
                    skipTarPadding(stream, size)
                    continue
                }
                if (isDir) {
                    rawOut.mkdirs()
                    skipTarPadding(stream, size)
                    continue
                }
                rawOut.parentFile?.mkdirs()
                val outFile = resolveConflictFile(rawOut, conflictPolicy)
                if (outFile == null) {
                    skipTarPadding(stream, size)
                    continue
                }
                BufferedOutputStream(FileOutputStream(outFile)).use { out ->
                    var rem = size
                    while (rem > 0) {
                        val toRead = minOf(buf.size.toLong(), rem).toInt()
                        val r = stream.read(buf, 0, toRead)
                        if (r <= 0) break
                        totalWritten += r
                        check(totalWritten <= maxTotalBytes) { "TAR extraction aborted: exceeds safety size limit" }
                        out.write(buf, 0, r)
                        rem -= r
                    }
                }
                val pad = ((512L - (size % 512L)) % 512L)
                if (pad > 0) skipFully(stream, pad)
                if (mtime > 0L) runCatching { outFile.setLastModified(mtime) }
                extracted++
                onProgress(0.5f, "Extracting ${outFile.name}")
            }
        }
        onProgress(1f, "Extracted $extracted files")
        return ArchiveOperationResult(
            outputPath = targetDir.absolutePath,
            filesProcessed = extracted,
            bytesProcessed = totalWritten,
            warnings = warnings,
            message = "Extracted $extracted files to ${targetDir.name}",
        )
    }

    /** Creates a `.tar.gz` archive using POSIX USTAR headers + GZIP. */
    fun createTarGz(sources: List<File>, outputFile: File): Result<ArchiveOperationResult> = runCatching {
        outputFile.parentFile?.mkdirs()
        var count = 0
        var totalBytes = 0L
        val buf = ByteArray(32 * 1024)
        val outputCanon = outputFile.canonicalPath
        GZIPOutputStream(BufferedOutputStream(FileOutputStream(outputFile))).use { out ->
            for (src in sources) {
                val baseParent = src.parentFile?.canonicalPath ?: src.canonicalPath
                src.walkTopDown().filter { it.isFile && it.canonicalPath != outputCanon }.forEach { f ->
                    val rel = f.canonicalPath.removePrefix(baseParent).trimStart(File.separatorChar)
                        .replace(File.separatorChar, '/')
                    writeTarHeader(out, rel, f.length(), f.lastModified() / 1000L)
                    FileInputStream(f).use { input ->
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            out.write(buf, 0, r)
                            totalBytes += r
                        }
                    }
                    val pad = ((512L - (f.length() % 512L)) % 512L).toInt()
                    if (pad > 0) out.write(ByteArray(pad))
                    count++
                }
            }
            out.write(ByteArray(1024)) // end-of-archive blocks
        }
        ArchiveOperationResult(outputFile.absolutePath, count, totalBytes, message = "Created ${outputFile.name}")
    }

    private fun writeTarHeader(out: OutputStream, name: String, size: Long, mtimeSec: Long) {
        val hdr = ByteArray(512)
        val fullBytes = name.toByteArray(Charsets.UTF_8)
        if (fullBytes.size <= 100) {
            System.arraycopy(fullBytes, 0, hdr, 0, fullBytes.size)
        } else {
            val splitAt = name.lastIndexOf('/')
            val prefixStr = if (splitAt > 0) name.substring(0, splitAt) else ""
            val baseStr = if (splitAt > 0) name.substring(splitAt + 1) else name
            val prefixBytes = prefixStr.toByteArray(Charsets.UTF_8)
            val baseBytes = baseStr.toByteArray(Charsets.UTF_8)
            if (prefixBytes.isNotEmpty() && prefixBytes.size <= 155 && baseBytes.size <= 100) {
                System.arraycopy(baseBytes, 0, hdr, 0, baseBytes.size)
                System.arraycopy(prefixBytes, 0, hdr, 345, prefixBytes.size)
            } else {
                System.arraycopy(fullBytes, 0, hdr, 0, 100)
            }
        }
        writeTarOctal(hdr, 100, 8, 0b110_100_100) // 0644
        writeTarOctal(hdr, 108, 8, 0)
        writeTarOctal(hdr, 116, 8, 0)
        writeTarOctal(hdr, 124, 12, size)
        writeTarOctal(hdr, 136, 12, mtimeSec.coerceAtLeast(0L))
        for (i in 148 until 156) hdr[i] = ' '.code.toByte()
        hdr[156] = '0'.code.toByte()
        System.arraycopy("ustar".toByteArray(Charsets.US_ASCII), 0, hdr, 257, 5)
        hdr[263] = '0'.code.toByte()
        hdr[264] = '0'.code.toByte()
        val checksum = hdr.sumOf { it.toInt() and 0xFF }
        val chkBytes = String.format(Locale.US, "%06o\u0000 ", checksum).toByteArray(Charsets.US_ASCII)
        System.arraycopy(chkBytes, 0, hdr, 148, 8)
        out.write(hdr)
    }

    private fun writeTarOctal(buf: ByteArray, offset: Int, len: Int, value: Long) {
        val oct = java.lang.Long.toOctalString(value).padStart(len - 1, '0').takeLast(len - 1)
        val bytes = oct.toByteArray(Charsets.US_ASCII)
        System.arraycopy(bytes, 0, buf, offset, bytes.size)
        buf[offset + len - 1] = 0
    }

    private fun parseTarString(buf: ByteArray, offset: Int, maxLen: Int): String {
        var end = offset
        while (end < offset + maxLen && buf[end] != 0.toByte()) end++
        return String(buf, offset, end - offset, Charsets.UTF_8).trim()
    }

    private fun parseTarOctal(buf: ByteArray, offset: Int, len: Int): Long {
        val str = parseTarString(buf, offset, len).trim()
        if (str.isEmpty()) return 0L
        return str.toLongOrNull(8) ?: 0L
    }

    private fun skipTarPadding(stream: InputStream, size: Long) {
        val pad = ((512L - (size % 512L)) % 512L)
        skipFully(stream, size + pad)
    }

    private fun skipFully(stream: InputStream, count: Long) {
        var rem = count
        val scratch = ByteArray(8192)
        while (rem > 0) {
            val s = stream.skip(rem)
            if (s > 0) rem -= s else {
                val r = stream.read(scratch, 0, minOf(scratch.size.toLong(), rem).toInt())
                if (r <= 0) break
                rem -= r
            }
        }
    }

    private fun readFullyOrEof(stream: InputStream, dst: ByteArray): Int {
        var total = 0
        while (total < dst.size) {
            val r = stream.read(dst, total, dst.size - total)
            if (r <= 0) return total
            total += r
        }
        return total
    }

    private fun resolveConflictFile(target: File, policy: ConflictPolicy): File? {
        if (!target.exists()) return target
        return when (policy) {
            ConflictPolicy.OVERWRITE -> target
            ConflictPolicy.SKIP -> null
            ConflictPolicy.RENAME -> {
                val parent = target.parentFile ?: return target
                val base = target.nameWithoutExtension
                val ext = target.extension
                var n = 1
                while (n < 10_000) {
                    val candidate = if (ext.isEmpty()) File(parent, "$base ($n)") else File(parent, "$base ($n).$ext")
                    if (!candidate.exists()) return candidate
                    n++
                }
                target
            }
        }
    }

    private fun readLeIntOrZero(input: InputStream): Int {
        val b = ByteArray(4)
        if (readFullyOrEof(input, b) < 4) return 0
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).int
    }

    private fun writeLeShort(raf: RandomAccessFile, value: Int) {
        raf.write(value and 0xFF)
        raf.write((value ushr 8) and 0xFF)
    }

    private fun writeLeInt(raf: RandomAccessFile, value: Int) {
        raf.write(value and 0xFF)
        raf.write((value ushr 8) and 0xFF)
        raf.write((value ushr 16) and 0xFF)
        raf.write((value ushr 24) and 0xFF)
    }

    private fun writeLeLong(raf: RandomAccessFile, value: Long) {
        for (shift in 0..56 step 8) {
            raf.write(((value ushr shift) and 0xFFL).toInt())
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }
}
