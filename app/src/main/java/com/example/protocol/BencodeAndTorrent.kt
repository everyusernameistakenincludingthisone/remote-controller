package com.example.protocol

import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale

/**
 * Pure-Kotlin BitTorrent specification codec:
 * - BEP 3: Canonical Bencode decoder/encoder + SHA-1 info-hash + compact IPv4 peer parsing
 * - BEP 9 / BEP 10: Magnet link metadata URI fields (`dn`, `tr`, `ws`, `xl`, `so`)
 * - BEP 52: BitTorrent v2 SHA-256 `urn:btmh:1220...` & hierarchical `file_tree` parsing (including hybrid v1+v2)
 * - I2P BitTorrent: Compact 32-byte destination hash -> canonical `.b32.i2p` decoding
 */
object BencodeAndTorrent {

    const val MAX_TORRENT_BYTES = 4 * 1024 * 1024 // 4 MiB safety cap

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

    // ==================== BEP 3 Bencode Decoder ====================

    fun decode(data: ByteArray): BValue {
        require(data.isNotEmpty() && data.size <= MAX_TORRENT_BYTES) {
            "Bencode payload is empty or exceeds ${MAX_TORRENT_BYTES / (1024 * 1024)} MiB"
        }
        val state = Cursor(data)
        return parseValue(state)
    }

    private class Cursor(val data: ByteArray, var pos: Int = 0) {
        fun peek(): Int {
            require(pos < data.size) { "Unexpected end of bencode at $pos" }
            return data[pos].toInt() and 0xFF
        }
        fun next(): Int = peek().also { pos++ }
    }

    private fun parseValue(c: Cursor): BValue = when (c.peek().toChar()) {
        'i' -> parseInt(c)
        'l' -> parseList(c)
        'd' -> parseDict(c)
        in '0'..'9' -> parseBytes(c)
        else -> throw IllegalArgumentException("Invalid bencode token '${c.peek().toChar()}' at ${c.pos}")
    }

    private fun parseInt(c: Cursor): BValue.BInt {
        require(c.next().toChar() == 'i')
        val start = c.pos
        while (c.pos < c.data.size && (c.data[c.pos].toInt() and 0xFF).toChar() != 'e') c.pos++
        require(c.pos < c.data.size) { "Unterminated bencode integer" }
        val numStr = c.data.copyOfRange(start, c.pos).toString(Charsets.US_ASCII)
        c.pos++ // skip 'e'
        val value = numStr.toLongOrNull() ?: throw IllegalArgumentException("Invalid bencode integer: $numStr")
        return BValue.BInt(value)
    }

    private fun parseBytes(c: Cursor): BValue.BBytes {
        val lenStart = c.pos
        while (c.pos < c.data.size && (c.data[c.pos].toInt() and 0xFF).toChar() != ':') c.pos++
        require(c.pos < c.data.size) { "Unterminated bencode string length" }
        val lenStr = c.data.copyOfRange(lenStart, c.pos).toString(Charsets.US_ASCII)
        val len = lenStr.toIntOrNull() ?: throw IllegalArgumentException("Invalid bencode length: $lenStr")
        require(len >= 0 && c.pos + 1 + len <= c.data.size) { "Bencode string length out of bounds: $len" }
        c.pos++ // skip ':'
        val bytes = c.data.copyOfRange(c.pos, c.pos + len)
        c.pos += len
        return BValue.BBytes(bytes)
    }

    private fun parseList(c: Cursor): BValue.BList {
        require(c.next().toChar() == 'l')
        val list = ArrayList<BValue>()
        while (c.peek().toChar() != 'e') {
            list.add(parseValue(c))
        }
        c.pos++ // skip 'e'
        return BValue.BList(list)
    }

    private fun parseDict(c: Cursor): BValue.BDict {
        val start = c.pos
        require(c.next().toChar() == 'd')
        val map = LinkedHashMap<String, BValue>()
        while (c.peek().toChar() != 'e') {
            val key = parseBytes(c).asUtf8()
            val value = parseValue(c)
            map[key] = value
        }
        c.pos++ // skip 'e'
        return BValue.BDict(map, c.data.copyOfRange(start, c.pos))
    }

    // ==================== BEP 3 Bencode Encoder ====================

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
                    .sortedBy { it.key }
                    .forEach { (k, v) ->
                        val kb = k.toByteArray(Charsets.UTF_8)
                        out.write(kb.size.toString().toByteArray(Charsets.US_ASCII))
                        out.write(':'.code)
                        out.write(kb)
                        writeValue(out, v)
                    }
                out.write('e'.code)
            }
        }
    }

    // ==================== .torrent Parser (BEP 3 + BEP 52) ====================

    fun parseTorrentBytes(bytes: ByteArray): Result<ParsedTorrentMeta> = runCatching {
        val root = decode(bytes) as? BValue.BDict
            ?: throw IllegalArgumentException("Invalid .torrent root (expected bencoded dict)")
        val info = root.entries["info"] as? BValue.BDict
            ?: throw IllegalArgumentException(".torrent missing 'info' dictionary")

        val metaVersion = (info.entries["meta version"] as? BValue.BInt)?.value?.toInt() ?: 1
        val rawInfo = if (info.rawSlice.isNotEmpty()) info.rawSlice else encode(info)

        val hasV1Pieces = info.entries.containsKey("pieces")
        val infoHashV1Hex = if (hasV1Pieces || metaVersion == 1) {
            digestHex("SHA-1", rawInfo)
        } else null
        val infoHashV2Hex = if (metaVersion >= 2 || info.entries.containsKey("file tree")) {
            digestHex("SHA-256", rawInfo)
        } else null

        val name = (info.entries["name"] as? BValue.BBytes)?.asUtf8()?.take(200)
            ?: "Torrent"
        val pieceLength = (info.entries["piece length"] as? BValue.BInt)?.value?.coerceAtLeast(0L) ?: 0L
        val piecesBytes = (info.entries["pieces"] as? BValue.BBytes)?.bytes
        val pieceCount = if (piecesBytes != null) piecesBytes.size / 20 else 0
        val isPrivate = (info.entries["private"] as? BValue.BInt)?.value == 1L

        val files = mutableListOf<TorrentFileEntry>()
        val singleLength = (info.entries["length"] as? BValue.BInt)?.value
        val v1Files = info.entries["files"] as? BValue.BList
        val v2Tree = info.entries["file tree"] as? BValue.BDict

        when {
            singleLength != null -> files.add(TorrentFileEntry(name, singleLength.coerceAtLeast(0L)))
            v1Files != null -> {
                v1Files.items.forEach { item ->
                    val fd = item as? BValue.BDict ?: return@forEach
                    val len = (fd.entries["length"] as? BValue.BInt)?.value?.coerceAtLeast(0L) ?: 0L
                    val pathParts = (fd.entries["path"] as? BValue.BList)?.items
                        ?.mapNotNull { (it as? BValue.BBytes)?.asUtf8() }
                        .orEmpty()
                    val rel = pathParts.joinToString("/").ifBlank { name }
                    files.add(TorrentFileEntry(rel, len))
                }
            }
            v2Tree != null -> {
                collectFileTree(v2Tree, "", files)
            }
        }

        val totalSize = files.sumOf { it.lengthBytes }
        val trackers = linkedSetOf<String>()
        (root.entries["announce"] as? BValue.BBytes)?.asUtf8()?.trim()?.takeIf { it.isNotBlank() }?.let {
            trackers.add(it)
        }
        (root.entries["announce-list"] as? BValue.BList)?.items?.forEach { tier ->
            (tier as? BValue.BList)?.items?.forEach { entry ->
                (entry as? BValue.BBytes)?.asUtf8()?.trim()?.takeIf { it.isNotBlank() }?.let {
                    trackers.add(it)
                }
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

    private fun collectFileTree(dict: BValue.BDict, prefix: String, out: MutableList<TorrentFileEntry>) {
        dict.entries.forEach { (key, value) ->
            if (value !is BValue.BDict) return@forEach
            val leafMeta = value.entries[""] as? BValue.BDict
            if (leafMeta != null) {
                val len = (leafMeta.entries["length"] as? BValue.BInt)?.value?.coerceAtLeast(0L) ?: 0L
                val rel = if (prefix.isEmpty()) key else "$prefix/$key"
                out.add(TorrentFileEntry(rel, len))
            } else {
                val nextPrefix = if (prefix.isEmpty()) key else "$prefix/$key"
                collectFileTree(value, nextPrefix, out)
            }
        }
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
                        val h = value.substring(9).trim()
                        v1Hash = normalizeBtih(h)
                    } else if (lower.startsWith("urn:btmh:1220")) {
                        val h = value.substring(13).trim().lowercase(Locale.US)
                        if (h.length == 64 && h.all { it in '0'..'9' || it in 'a'..'f' }) {
                            v2Hash = h
                        }
                    }
                }
                "dn" -> if (displayName.isBlank()) displayName = value.take(200)
                "tr" -> if (value.isNotBlank()) trackers.add(value)
                "ws" -> if (value.isNotBlank()) webSeeds.add(value)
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
            if (decoded.size == 20) return decoded.joinToString("") { "%02x".format(it) }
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
                val idx = (buffer ushr (bitsLeft - 5)) and 0x1F
                out.append(B32_ALPHABET[idx])
                bitsLeft -= 5
            }
        }
        if (bitsLeft > 0) {
            val idx = (buffer shl (5 - bitsLeft)) and 0x1F
            out.append(B32_ALPHABET[idx])
        }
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
        MessageDigest.getInstance(algo).digest(bytes).joinToString("") { "%02x".format(it) }
}
