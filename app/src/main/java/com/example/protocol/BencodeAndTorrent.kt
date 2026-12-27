package com.example.protocol

import java.io.ByteArrayOutputStream
import java.net.Inet6Address
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale

/**
 * Pure-Kotlin BitTorrent specification codec:
 * - BEP 3: Strict canonical Bencode decoder/encoder + SHA-1 info-hash + path-safe .torrent parser
 * - BEP 7: Compact IPv6 `peers6` (18-byte entries) decoding
 * - BEP 9 / BEP 10: Magnet link metadata URI fields (`dn`, `tr`, `ws`, `xl`) with scheme validation
 * - BEP 23: Compact IPv4 `peers` (6-byte entries) decoding
 * - BEP 52: BitTorrent v2 SHA-256 `urn:btmh:1220...`, `file tree`, and binary Merkle root helper
 * - I2P BitTorrent: Compact 32-byte destination hash -> canonical `.b32.i2p` decoding
 */
object BencodeAndTorrent {

    const val MAX_TORRENT_BYTES = 4 * 1024 * 1024 // 4 MiB safety cap
    const val MAX_DECODE_DEPTH = 64               // Anti-DoS nesting cap
    const val MAX_PATH_COMPONENTS = 64
    private val ALLOWED_TRACKER_SCHEMES = setOf("http", "https", "udp")
    private val ALLOWED_WEBSEED_SCHEMES = setOf("http", "https")

    sealed interface BValue {
        data class BBytes(val bytes: ByteArray) : BValue {
            fun asUtf8(): String = bytes.toString(Charsets.UTF_8)
        }
        data class BInt(val value: Long) : BValue
        data class BList(val items: List<BValue>) : BValue
        data class BDict(
            val entries: Map<String, BValue>,
            val rawSlice: ByteArray = ByteArray(0),
        ) : BValue
    }

    data class TorrentFileEntry(
        val path: String,
        val lengthBytes: Long,
    )

    data class ParsedTorrentMeta(
        val name: String,
        val infoHashV1Hex: String?, // 40 hex chars (BEP 3 SHA-1)
        val infoHashV2Hex: String?, // 64 hex chars (BEP 52 SHA-256)
        val metaVersion: Int,       // 1 = BEP 3, 2 = BEP 52 (hybrid if both hashes present)
        val totalSizeBytes: Long,
        val pieceLength: Long,
        val pieceCount: Int,
        val trackers: List<String>,
        val files: List<TorrentFileEntry>,
        val isPrivate: Boolean,
    ) {
        val primaryHash: String get() = infoHashV1Hex ?: infoHashV2Hex ?: ""
        val isHybrid: Boolean get() = infoHashV1Hex != null && infoHashV2Hex != null
    }

    data class ParsedMagnetUri(
        val infoHashV1Hex: String?,
        val infoHashV2Hex: String?,
        val displayName: String,
        val trackers: List<String>,
        val webSeeds: List<String>,
        val exactLengthBytes: Long,
    ) {
        val primaryHash: String get() = infoHashV1Hex ?: infoHashV2Hex ?: ""
        val isValid: Boolean get() = infoHashV1Hex != null || infoHashV2Hex != null
    }

    // ==================== BEP 3 Strict Canonical Bencode Decoder ====================

    /**
     * Decodes a bencoded value enforcing BEP 3 canonical rules (no `-0`, no leading zeros on
     * integers or byte lengths, strictly ascending raw unsigned byte dictionary keys, no
     * duplicate keys, nesting depth limit, and no trailing garbage bytes).
     */
    fun decode(data: ByteArray, allowTrailing: Boolean = false): BValue {
        require(data.isNotEmpty() && data.size <= MAX_TORRENT_BYTES) {
            "Bencode payload is empty or exceeds ${MAX_TORRENT_BYTES / (1024 * 1024)} MiB"
        }
        val state = Cursor(data)
        val value = parseValue(state, depth = 0)
        if (!allowTrailing) {
            require(state.pos == data.size) {
                "Unexpected trailing bytes after bencode root at offset ${state.pos}"
            }
        }
        return value
    }

    /**
     * Decodes a bencoded value at the front of [data] and returns `(value, bytesConsumed)`.
     * Used by BEP 9 `ut_metadata` frames where raw metadata follows the header dictionary.
     */
    fun decodePrefix(data: ByteArray): Pair<BValue, Int> {
        require(data.isNotEmpty() && data.size <= MAX_TORRENT_BYTES) {
            "Bencode payload is empty or exceeds ${MAX_TORRENT_BYTES / (1024 * 1024)} MiB"
        }
        val state = Cursor(data)
        val value = parseValue(state, depth = 0)
        return value to state.pos
    }

    private class Cursor(val data: ByteArray, var pos: Int = 0) {
        fun peek(): Int {
            require(pos < data.size) { "Unexpected end of bencode at $pos" }
            return data[pos].toInt() and 0xFF
        }
        fun next(): Int = peek().also { pos++ }
    }

    private fun parseValue(c: Cursor, depth: Int): BValue {
        require(depth <= MAX_DECODE_DEPTH) { "Bencode nesting depth exceeds $MAX_DECODE_DEPTH" }
        return when (val ch = c.peek().toChar()) {
            'i' -> parseInt(c)
            'l' -> parseList(c, depth + 1)
            'd' -> parseDict(c, depth + 1)
            in '0'..'9' -> parseBytes(c)
            else -> throw IllegalArgumentException("Invalid bencode token '$ch' at ${c.pos}")
        }
    }

    private fun parseInt(c: Cursor): BValue.BInt {
        require(c.next().toChar() == 'i')
        val start = c.pos
        while (c.pos < c.data.size && (c.data[c.pos].toInt() and 0xFF).toChar() != 'e') c.pos++
        require(c.pos < c.data.size) { "Unterminated bencode integer" }
        val numStr = c.data.copyOfRange(start, c.pos).toString(Charsets.US_ASCII)
        c.pos++ // skip 'e'
        require(numStr.isNotEmpty()) { "Empty bencode integer" }
        require(numStr != "-0") { "Non-canonical bencode integer: -0" }
        require(!numStr.startsWith("+")) { "Non-canonical bencode integer sign: $numStr" }
        if (numStr.startsWith("-")) {
            require(numStr.length >= 2 && numStr[1] in '1'..'9') {
                "Non-canonical bencode integer: $numStr"
            }
            require(numStr.drop(1).all { it in '0'..'9' }) {
                "Invalid bencode integer digits: $numStr"
            }
        } else {
            require(numStr.all { it in '0'..'9' }) { "Invalid bencode integer digits: $numStr" }
            require(numStr.length == 1 || numStr[0] != '0') {
                "Non-canonical leading zero in bencode integer: $numStr"
            }
        }
        val value = numStr.toLongOrNull() ?: throw IllegalArgumentException("Invalid bencode integer: $numStr")
        return BValue.BInt(value)
    }

    private fun parseBytes(c: Cursor): BValue.BBytes {
        val lenStart = c.pos
        while (c.pos < c.data.size && (c.data[c.pos].toInt() and 0xFF).toChar() != ':') c.pos++
        require(c.pos < c.data.size) { "Unterminated bencode string length" }
        val lenStr = c.data.copyOfRange(lenStart, c.pos).toString(Charsets.US_ASCII)
        require(lenStr.isNotEmpty() && lenStr.all { it in '0'..'9' }) {
            "Invalid bencode string length: $lenStr"
        }
        require(lenStr.length == 1 || lenStr[0] != '0') {
            "Non-canonical leading zero in bencode string length: $lenStr"
        }
        val len = lenStr.toIntOrNull() ?: throw IllegalArgumentException("Invalid bencode length: $lenStr")
        require(len >= 0 && len <= MAX_TORRENT_BYTES && c.pos + 1 + len <= c.data.size) {
            "Bencode string length out of bounds: $len"
        }
        c.pos++ // skip ':'
        val bytes = c.data.copyOfRange(c.pos, c.pos + len)
        c.pos += len
        return BValue.BBytes(bytes)
    }

    private fun parseList(c: Cursor, nextDepth: Int): BValue.BList {
        require(c.next().toChar() == 'l')
        val list = ArrayList<BValue>()
        while (c.peek().toChar() != 'e') {
            list.add(parseValue(c, nextDepth))
        }
        c.pos++ // skip 'e'
        return BValue.BList(list)
    }

    private fun parseDict(c: Cursor, nextDepth: Int): BValue.BDict {
        val start = c.pos
        require(c.next().toChar() == 'd')
        val map = LinkedHashMap<String, BValue>()
        var prevKeyBytes: ByteArray? = null
        while (c.peek().toChar() != 'e') {
            val keyVal = parseBytes(c)
            val keyBytes = keyVal.bytes
            if (prevKeyBytes != null) {
                val cmp = compareUnsignedBytes(prevKeyBytes, keyBytes)
                require(cmp < 0) {
                    if (cmp == 0) "Duplicate bencode dictionary key: '${keyVal.asUtf8()}'"
                    else "Bencode dictionary keys not sorted in raw byte order near '${keyVal.asUtf8()}'"
                }
            }
            prevKeyBytes = keyBytes
            val key = keyVal.asUtf8()
            val value = parseValue(c, nextDepth)
            map[key] = value
        }
        c.pos++ // skip 'e'
        return BValue.BDict(map, c.data.copyOfRange(start, c.pos))
    }

    // ==================== BEP 3 Canonical Bencode Encoder ====================

    fun encode(value: BValue): ByteArray {
        val out = ByteArrayOutputStream()
        writeValue(out, value)
        return out.toByteArray()
    }

    private fun writeValue(out: ByteArrayOutputStream, value: BValue) {
        when (value) {
            is BValue.BBytes -> {
                out.write(value.bytes.size.toString().toByteArray(Charsets.US_ASCII))
                out.write(':'.code)
                out.write(value.bytes)
            }
            is BValue.BInt -> {
                out.write('i'.code)
                out.write(value.value.toString().toByteArray(Charsets.US_ASCII))
                out.write('e'.code)
            }
            is BValue.BList -> {
                out.write('l'.code)
                value.items.forEach { writeValue(out, it) }
                out.write('e'.code)
            }
            is BValue.BDict -> {
                out.write('d'.code)
                value.entries.entries
                    .map { (k, v) -> Triple(k.toByteArray(Charsets.UTF_8), k, v) }
                    .sortedWith { a, b -> compareUnsignedBytes(a.first, b.first) }
                    .forEach { (kb, _, v) ->
                        out.write(kb.size.toString().toByteArray(Charsets.US_ASCII))
                        out.write(':'.code)
                        out.write(kb)
                        writeValue(out, v)
                    }
                out.write('e'.code)
            }
        }
    }

    internal fun compareUnsignedBytes(a: ByteArray, b: ByteArray): Int {
        val min = minOf(a.size, b.size)
        for (i in 0 until min) {
            val ai = a[i].toInt() and 0xFF
            val bi = b[i].toInt() and 0xFF
            if (ai != bi) return ai - bi
        }
        return a.size - b.size
    }

    // ==================== .torrent Parser (BEP 3 + BEP 52) ====================

    fun parseTorrentBytes(bytes: ByteArray): Result<ParsedTorrentMeta> = runCatching {
        val root = decode(bytes, allowTrailing = false) as? BValue.BDict
            ?: throw IllegalArgumentException("Invalid .torrent root (expected bencoded dict)")
        val info = root.entries["info"] as? BValue.BDict
            ?: throw IllegalArgumentException(".torrent missing 'info' dictionary")

        val metaVersion = (info.entries["meta version"] as? BValue.BInt)?.value?.toInt() ?: 1
        require(metaVersion == 1 || metaVersion == 2) {
            "Unsupported torrent meta version: $metaVersion"
        }
        val rawInfo = if (info.rawSlice.isNotEmpty()) info.rawSlice else encode(info)

        val piecesBytes = (info.entries["pieces"] as? BValue.BBytes)?.bytes
        if (piecesBytes != null) {
            require(piecesBytes.size % 20 == 0) {
                "Invalid BEP 3 'pieces' length (${piecesBytes.size}); must be a multiple of 20 bytes"
            }
        }

        val hasV1Pieces = piecesBytes != null
        val infoHashV1Hex = if (hasV1Pieces || metaVersion == 1) digestHex("SHA-1", rawInfo) else null
        val infoHashV2Hex = if (metaVersion >= 2 || info.entries.containsKey("file tree")) {
            digestHex("SHA-256", rawInfo)
        } else null

        val rawName = (info.entries["name"] as? BValue.BBytes)?.asUtf8() ?: "Torrent"
        val name = sanitizePathSegment(rawName).take(200)
        val pieceLength = (info.entries["piece length"] as? BValue.BInt)?.value ?: 0L
        require(pieceLength >= 0L) { "Negative piece length in .torrent" }
        val pieceCount = if (piecesBytes != null) piecesBytes.size / 20 else 0
        val isPrivate = (info.entries["private"] as? BValue.BInt)?.value == 1L

        val files = mutableListOf<TorrentFileEntry>()
        val singleLength = (info.entries["length"] as? BValue.BInt)?.value
        val v1Files = info.entries["files"] as? BValue.BList
        val v2Tree = info.entries["file tree"] as? BValue.BDict

        when {
            singleLength != null -> {
                require(singleLength >= 0L) { "Negative file length in .torrent" }
                files.add(TorrentFileEntry(name, singleLength))
            }
            v1Files != null -> {
                v1Files.items.forEach { item ->
                    val fd = item as? BValue.BDict ?: return@forEach
                    val len = (fd.entries["length"] as? BValue.BInt)?.value ?: 0L
                    require(len >= 0L) { "Negative file length in .torrent" }
                    val rawParts = (fd.entries["path"] as? BValue.BList)?.items
                        ?.mapNotNull { (it as? BValue.BBytes)?.asUtf8() }
                        .orEmpty()
                    require(rawParts.size <= MAX_PATH_COMPONENTS) { "Torrent file path too deep" }
                    val safeParts = rawParts.map { sanitizePathSegment(it) }
                    val rel = safeParts.joinToString("/").ifBlank { name }
                    files.add(TorrentFileEntry(rel, len))
                }
            }
            v2Tree != null -> {
                collectFileTree(v2Tree, "", 0, files)
            }
        }

        val totalSize = files.fold(0L) { acc, f ->
            require(Long.MAX_VALUE - acc >= f.lengthBytes) { "Torrent total size overflow" }
            acc + f.lengthBytes
        }

        val trackers = linkedSetOf<String>()
        (root.entries["announce"] as? BValue.BBytes)?.asUtf8()?.trim()
            ?.takeIf { isAllowedUrlScheme(it, ALLOWED_TRACKER_SCHEMES) }?.let { trackers.add(it) }
        (root.entries["announce-list"] as? BValue.BList)?.items?.forEach { tier ->
            (tier as? BValue.BList)?.items?.forEach { entry ->
                (entry as? BValue.BBytes)?.asUtf8()?.trim()
                    ?.takeIf { isAllowedUrlScheme(it, ALLOWED_TRACKER_SCHEMES) }?.let { trackers.add(it) }
            }
        }

        ParsedTorrentMeta(
            name = name,
            infoHashV1Hex = infoHashV1Hex,
            infoHashV2Hex = infoHashV2Hex,
            metaVersion = metaVersion,
            totalSizeBytes = totalSize,
            pieceLength = pieceLength,
            pieceCount = pieceCount,
            trackers = trackers.toList(),
            files = files,
            isPrivate = isPrivate,
        )
    }

    private fun collectFileTree(
        dict: BValue.BDict,
        prefix: String,
        depth: Int,
        out: MutableList<TorrentFileEntry>,
    ) {
        require(depth <= MAX_PATH_COMPONENTS) { "BEP 52 file tree exceeds max depth" }
        dict.entries.forEach { (rawKey, value) ->
            if (value !is BValue.BDict) return@forEach
            val key = sanitizePathSegment(rawKey)
            val leafMeta = value.entries[""] as? BValue.BDict
            if (leafMeta != null) {
                val len = (leafMeta.entries["length"] as? BValue.BInt)?.value ?: 0L
                require(len >= 0L) { "Negative BEP 52 file length" }
                val rel = if (prefix.isEmpty()) key else "$prefix/$key"
                out.add(TorrentFileEntry(rel, len))
            } else {
                val nextPrefix = if (prefix.isEmpty()) key else "$prefix/$key"
                collectFileTree(value, nextPrefix, depth + 1, out)
            }
        }
    }

    /** Rejects path traversal segments (`..`, `.`, slashes, backslashes, NUL, drive letters). */
    fun sanitizePathSegment(raw: String): String {
        require('\u0000' !in raw) { "Torrent path contains NUL byte" }
        val trimmed = raw.trim()
        require(
            trimmed.isNotEmpty() &&
                trimmed != "." &&
                trimmed != ".." &&
                !trimmed.contains('/') &&
                !trimmed.contains('\\') &&
                !trimmed.startsWith("/") &&
                !Regex("^[A-Za-z]:").containsMatchIn(trimmed)
        ) { "Unsafe path segment in torrent metadata: '$raw'" }
        return trimmed
    }

    fun isAllowedUrlScheme(url: String, allowedSchemes: Set<String>): Boolean {
        if (url.isBlank() || url.any { it == '\r' || it == '\n' || it == '\u0000' }) return false
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return false
        return scheme in allowedSchemes && !host.contains("..")
    }

    // ==================== Magnet URI Parser & Builder (BEP 9 / BEP 52) ====================

    fun parseMagnetUri(raw: String): Result<ParsedMagnetUri> = runCatching {
        val clean = raw.trim()
        require(clean.startsWith("magnet:?", ignoreCase = true)) {
            "Magnet URI must start with magnet:?"
        }
        val query = clean.substringAfter('?')
        var v1Hash: String? = null
        var v2Hash: String? = null
        var displayName = ""
        val trackers = linkedSetOf<String>()
        val webSeeds = linkedSetOf<String>()
        var exactLength = 0L

        query.split('&').forEach { pair ->
            val eq = pair.indexOf('=')
            if (eq <= 0) return@forEach
            val key = pair.substring(0, eq).lowercase(Locale.US)
            val value = runCatching {
                URLDecoder.decode(pair.substring(eq + 1), Charsets.UTF_8.name())
            }.getOrDefault(pair.substring(eq + 1)).trim()
            when (key) {
                "xt" -> {
                    val lower = value.lowercase(Locale.US)
                    if (lower.startsWith("urn:btih:")) {
                        v1Hash = normalizeBtih(value.substring(9).trim())
                    } else if (lower.startsWith("urn:btmh:1220")) {
                        val h = value.substring(13).trim().lowercase(Locale.US)
                        if (h.length == 64 && h.all { it in '0'..'9' || it in 'a'..'f' }) {
                            v2Hash = h
                        }
                    }
                }
                "dn" -> if (displayName.isBlank()) displayName = value.replace('\u0000', '_').take(200)
                "tr" -> if (isAllowedUrlScheme(value, ALLOWED_TRACKER_SCHEMES)) trackers.add(value)
                "ws" -> if (isAllowedUrlScheme(value, ALLOWED_WEBSEED_SCHEMES)) webSeeds.add(value)
                "xl" -> value.toLongOrNull()?.let { if (it >= 0L) exactLength = it }
            }
        }

        val parsed = ParsedMagnetUri(
            infoHashV1Hex = v1Hash,
            infoHashV2Hex = v2Hash,
            displayName = displayName.ifBlank { (v1Hash ?: v2Hash ?: "Magnet").take(12) },
            trackers = trackers.toList(),
            webSeeds = webSeeds.toList(),
            exactLengthBytes = exactLength,
        )
        require(parsed.isValid) { "Magnet URI is missing valid urn:btih or urn:btmh info-hash" }
        parsed
    }

    fun buildMagnetUri(
        infoHashV1Hex: String?,
        infoHashV2Hex: String?,
        displayName: String,
        trackers: List<String>,
    ): String = buildString {
        append("magnet:?")
        val parts = mutableListOf<String>()
        if (!infoHashV1Hex.isNullOrBlank()) parts.add("xt=urn:btih:${infoHashV1Hex.lowercase(Locale.US)}")
        if (!infoHashV2Hex.isNullOrBlank()) parts.add("xt=urn:btmh:1220${infoHashV2Hex.lowercase(Locale.US)}")
        if (displayName.isNotBlank()) parts.add("dn=${URLEncoder.encode(displayName, "UTF-8")}")
        trackers.forEach { tr -> parts.add("tr=${URLEncoder.encode(tr, "UTF-8")}") }
        append(parts.joinToString("&"))
    }

    /** Converts 20-byte hex (40 chars) or Base32 (32 chars) BTIH to canonical lowercase 40-char hex. */
    fun normalizeBtih(raw: String): String? {
        val clean = raw.trim().lowercase(Locale.US)
        if (clean.length == 40 && clean.all { it in '0'..'9' || it in 'a'..'f' }) return clean
        if (clean.length == 32) {
            val decoded = decodeBase32(clean) ?: return null
            if (decoded.size == 20) return com.example.reticulum.protocol.RnsIdentityCrypto.toHex(decoded)
        }
        return null
    }

    // ==================== Compact Peer Response Decoders ====================

    /** BEP 23 / BEP 3 compact IPv4 peers: 6 bytes each (4-byte IP + 2-byte big-endian port). */
    fun parseCompactIpv4Peers(rawPeers: ByteArray): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i + 6 <= rawPeers.size) {
            val a = rawPeers[i].toInt() and 0xFF
            val b = rawPeers[i + 1].toInt() and 0xFF
            val c = rawPeers[i + 2].toInt() and 0xFF
            val d = rawPeers[i + 3].toInt() and 0xFF
            val port = ((rawPeers[i + 4].toInt() and 0xFF) shl 8) or (rawPeers[i + 5].toInt() and 0xFF)
            if (port in 1..65535) out.add("$a.$b.$c.$d:$port")
            i += 6
        }
        return out
    }

    /** BEP 7 compact IPv6 `peers6`: 18 bytes each (16-byte IPv6 address + 2-byte big-endian port). */
    fun parseCompactIpv6Peers(rawPeers6: ByteArray): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i + 18 <= rawPeers6.size) {
            val addrBytes = rawPeers6.copyOfRange(i, i + 16)
            val port = ((rawPeers6[i + 16].toInt() and 0xFF) shl 8) or (rawPeers6[i + 17].toInt() and 0xFF)
            if (port in 1..65535) {
                val host = runCatching { Inet6Address.getByAddress(addrBytes).hostAddress }.getOrNull()
                if (!host.isNullOrBlank()) out.add("[$host]:$port")
            }
            i += 18
        }
        return out
    }

    /** I2P BitTorrent compact peers: concatenated 32-byte SHA-256 destination hashes -> `.b32.i2p`. */
    fun parseCompactI2pPeers(rawPeers: ByteArray): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i + 32 <= rawPeers.size) {
            val hash = rawPeers.copyOfRange(i, i + 32)
            out.add(I2cpClient.destHashToB32(hash))
            i += 32
        }
        return out
    }

    // ==================== BEP 52 SHA-256 Binary Merkle Root ====================

    /**
     * Computes the BEP 52 SHA-256 binary Merkle tree root over 16 KiB block hashes (or arbitrary
     * 32-byte leaf hashes), padding the leaf count to the next power of two with zero-hashes
     * (`ByteArray(32)`), matching the BitTorrent v2 specification.
     */
    fun computeMerkleRoot(leafHashes: List<ByteArray>): ByteArray {
        require(leafHashes.isNotEmpty()) { "Merkle tree requires at least one leaf hash" }
        leafHashes.forEach { require(it.size == 32) { "BEP 52 leaf hash must be 32 bytes (SHA-256)" } }
        if (leafHashes.size == 1) return leafHashes[0].copyOf()

        var size = 1
        while (size < leafHashes.size) size = size shl 1
        var level = ArrayList<ByteArray>(size)
        leafHashes.forEach { level.add(it) }
        val zeroHash = ByteArray(32)
        while (level.size < size) level.add(zeroHash)

        val md = MessageDigest.getInstance("SHA-256")
        while (level.size > 1) {
            val next = ArrayList<ByteArray>(level.size / 2)
            var i = 0
            while (i < level.size) {
                md.reset()
                md.update(level[i])
                md.update(level[i + 1])
                next.add(md.digest())
                i += 2
            }
            level = next
        }
        return level[0]
    }

    /** Converts 20-byte raw info_hash hex to URL-encoded `%XX` form for HTTP tracker announces. */
    fun hexToUrlEncodedInfoHash(hex: String): String {
        val clean = hex.lowercase(Locale.US)
        val out = StringBuilder()
        var i = 0
        while (i + 1 < clean.length) {
            out.append('%').append(clean[i]).append(clean[i + 1])
            i += 2
        }
        return out.toString()
    }

    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim().lowercase(Locale.US)
        require(clean.length % 2 == 0) { "Hex string must have even length" }
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    // ==================== RFC 4648 Base32 (no padding, lowercase) ====================

    private const val B32_ALPHABET = "abcdefghijklmnopqrstuvwxyz234567"

    fun encodeBase32(bytes: ByteArray): String {
        val out = StringBuilder((bytes.size * 8 + 4) / 5)
        var buffer = 0
        var bitsLeft = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                out.append(B32_ALPHABET[(buffer ushr (bitsLeft - 5)) and 0x1F])
                bitsLeft -= 5
            }
        }
        if (bitsLeft > 0) out.append(B32_ALPHABET[(buffer shl (5 - bitsLeft)) and 0x1F])
        return out.toString()
    }

    fun decodeBase32(input: String): ByteArray? {
        val clean = input.trim().lowercase(Locale.US).trimEnd('=')
        val out = ByteArrayOutputStream()
        var buffer = 0
        var bitsLeft = 0
        for (ch in clean) {
            val valIdx = B32_ALPHABET.indexOf(ch)
            if (valIdx < 0) return null
            buffer = (buffer shl 5) or valIdx
            bitsLeft += 5
            if (bitsLeft >= 8) {
                out.write((buffer ushr (bitsLeft - 8)) and 0xFF)
                bitsLeft -= 8
            }
        }
        return out.toByteArray()
    }

    private fun digestHex(algo: String, bytes: ByteArray): String =
        com.example.reticulum.protocol.RnsIdentityCrypto.toHex(MessageDigest.getInstance(algo).digest(bytes))
}
