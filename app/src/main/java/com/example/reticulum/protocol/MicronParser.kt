package com.example.reticulum.protocol

/**
 * Pure native Micron (`.mu`) markup AST parser for NomadNet.
 * Supports headings, dividers, styles (`!`, `*`, `_`, `i`), 3-nibble RGB colors (`Fxxx`/`Bxxx`),
 * resets (`f`, `b`, `` `` ``), alignment (`c`, `r`, `l`, `a`), literal blocks (`=`),
 * form fields (`<width|name`default>`, `<!width|pass`default>`), checkboxes (`<?|name|*>Label`),
 * radio buttons (`<?|group|val>Label`), tables/boxes, and links with form field refs (`[Label`path`f1|f2]`).
 *
 * Strictly NO HTML, NO JavaScript, and NO WebView.
 */
object MicronParser {

    enum class Align { LEFT, CENTER, RIGHT }

    data class Span(
        val text: String,
        val bold: Boolean = false,
        val italic: Boolean = false,
        val underline: Boolean = false,
        val fgHex: String? = null,
        val bgHex: String? = null,
        val linkUrl: String? = null,
        val linkFields: List<String> = emptyList(),
    )

    sealed class Node {
        data class Heading(val level: Int, val spans: List<Span>, val align: Align = Align.LEFT) : Node()
        data class Paragraph(val spans: List<Span>, val align: Align = Align.LEFT) : Node()
        data class LiteralBlock(val text: String) : Node()
        data class Divider(val heavy: Boolean = false) : Node()
        data class FormField(
            val name: String,
            val defaultValue: String,
            val masked: Boolean = false,
            val width: Int? = null,
        ) : Node()
        data class Checkbox(
            val name: String,
            val label: String,
            val checkedByDefault: Boolean = false,
        ) : Node()
        data class RadioOption(
            val group: String,
            val value: String,
            val label: String,
            val selectedByDefault: Boolean = false,
        ) : Node()
        data class TableRow(val cells: List<String>, val isHeaderDivider: Boolean = false) : Node()
    }

    private val formInputRegex = Regex("""`?<(!?)(\d*\|)?([A-Za-z0-9_.\-]+)[|`]([^>]*)>""")
    private val checkOrRadioRegex = Regex("""^`?<([?^])\|([A-Za-z0-9_.\-]+)(?:\|([^>*`]*))?([|`]?\*)?[>`]\s*(.*)$""")
    private val tableDividerRegex = Regex("""^\|[\s:\-|+]+\|$""")

    fun parse(source: String): List<Node> {
        val nodes = mutableListOf<Node>()
        var currentAlign = Align.LEFT
        var bold = false
        var italic = false
        var underline = false
        var fgHex: String? = null
        var bgHex: String? = null
        var inLiteral = false
        val literalBuf = StringBuilder()

        val lines = source.replace("\r\n", "\n").split('\n')
        for (rawLine in lines) {
            val trimmed = rawLine.trim()

            // Literal / preformatted block toggle (`=)
            if (trimmed == "`=") {
                if (inLiteral) {
                    nodes += Node.LiteralBlock(literalBuf.toString().trimEnd('\n'))
                    literalBuf.setLength(0)
                    inLiteral = false
                } else {
                    inLiteral = true
                }
                continue
            }
            if (inLiteral) {
                literalBuf.append(rawLine).append('\n')
                continue
            }

            // Comments start with '#'
            if (rawLine.startsWith('#')) continue

            // Horizontal dividers (including NomadNet `-)
            if (trimmed == "-" || trimmed == "`-" || (trimmed.length >= 2 && trimmed.all { it == '-' })) {
                nodes += Node.Divider(heavy = false)
                continue
            }
            if (trimmed == "=" || (trimmed.length >= 2 && trimmed.all { it == '=' })) {
                nodes += Node.Divider(heavy = true)
                continue
            }

            // Table / box rows
            if (tableDividerRegex.matches(trimmed)) {
                nodes += Node.TableRow(emptyList(), isHeaderDivider = true)
                continue
            }
            if (trimmed.startsWith('|') && trimmed.endsWith('|') && trimmed.count { it == '|' } >= 2) {
                val cells = trimmed.substring(1, trimmed.length - 1).split('|').map { it.trim() }
                nodes += Node.TableRow(cells, isHeaderDivider = false)
                continue
            }

            // Checkboxes (`<?|...`) & Radio buttons (`<^|group|val`Label>` or `<?|group|val>Label`)
            val crMatch = checkOrRadioRegex.matchEntire(trimmed)
            if (crMatch != null) {
                val kind = crMatch.groupValues[1]
                val nameOrGroup = crMatch.groupValues[2]
                val maybeVal = crMatch.groupValues[3]
                val star = crMatch.groupValues[4]
                val label = crMatch.groupValues[5].removeSuffix(">").ifBlank { nameOrGroup }
                if (kind == "^" || maybeVal.isNotEmpty()) {
                    nodes += Node.RadioOption(
                        group = nameOrGroup,
                        value = maybeVal.ifBlank { label },
                        label = label,
                        selectedByDefault = star.contains('*'),
                    )
                } else {
                    nodes += Node.Checkbox(
                        name = nameOrGroup,
                        label = label,
                        checkedByDefault = star.contains('*'),
                    )
                }
                continue
            }

            // Detect leading section headings: >, >>, >>>
            var lineContent = rawLine
            var headingLevel = 0
            when {
                lineContent.startsWith(">>>") -> { headingLevel = 3; lineContent = lineContent.removePrefix(">>>").trimStart() }
                lineContent.startsWith(">>") -> { headingLevel = 2; lineContent = lineContent.removePrefix(">>").trimStart() }
                lineContent.startsWith(">") -> { headingLevel = 1; lineContent = lineContent.removePrefix(">").trimStart() }
            }

            // Form inputs: `<24|user`guest>`, `<!16|pass`>`, or `<user|guest>` (allows spaces between fields and inside defaults)
            val formMatches = formInputRegex.findAll(lineContent).toList()
            if (formMatches.isNotEmpty() && formInputRegex.replace(lineContent, "").isBlank()) {
                formMatches.forEach { m ->
                    val width = m.groupValues[2].removeSuffix("|").toIntOrNull()
                    nodes += Node.FormField(
                        name = m.groupValues[3],
                        defaultValue = m.groupValues[4],
                        masked = m.groupValues[1] == "!",
                        width = width,
                    )
                }
                continue
            }

            // Inline parser
            val spans = mutableListOf<Span>()
            val buf = StringBuilder()

            fun flush() {
                if (buf.isNotEmpty()) {
                    spans += Span(
                        text = buf.toString(),
                        bold = bold,
                        italic = italic,
                        underline = underline,
                        fgHex = fgHex,
                        bgHex = bgHex,
                    )
                    buf.setLength(0)
                }
            }

            var i = 0
            while (i < lineContent.length) {
                val ch = lineContent[i]
                if (ch == '`' && i + 1 < lineContent.length) {
                    val next = lineContent[i + 1]
                    when {
                        next == '`' -> {
                            flush()
                            bold = false; italic = false; underline = false
                            fgHex = null; bgHex = null
                            i += 2
                        }
                        next == '!' -> { flush(); bold = !bold; i += 2 }
                        next == '*' || next == 'i' -> { flush(); italic = !italic; i += 2 }
                        next == '_' -> { flush(); underline = !underline; i += 2 }
                        next == 'c' -> { flush(); currentAlign = Align.CENTER; i += 2 }
                        next == 'r' -> { flush(); currentAlign = Align.RIGHT; i += 2 }
                        next == 'l' -> { flush(); currentAlign = Align.LEFT; i += 2 }
                        next == 'a' -> {
                            flush()
                            currentAlign = Align.LEFT
                            bold = false; italic = false; underline = false
                            fgHex = null; bgHex = null
                            i += 2
                        }
                        next == 'f' -> { flush(); fgHex = null; i += 2 }
                        next == 'b' -> { flush(); bgHex = null; i += 2 }
                        next == 'F' && i + 4 < lineContent.length -> {
                            val code = lineContent.substring(i + 2, i + 5)
                            if (code.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }) {
                                flush(); fgHex = code; i += 5
                            } else { buf.append(ch); i += 1 }
                        }
                        next == 'B' && i + 4 < lineContent.length -> {
                            val code = lineContent.substring(i + 2, i + 5)
                            if (code.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }) {
                                flush(); bgHex = code; i += 5
                            } else { buf.append(ch); i += 1 }
                        }
                        next == '[' -> { buf.append('['); i += 2 }
                        else -> { buf.append(next); i += 2 }
                    }
                } else if (ch == '[') {
                    val closeIdx = lineContent.indexOf(']', startIndex = i + 1)
                    if (closeIdx > i + 1) {
                        val inside = lineContent.substring(i + 1, closeIdx)
                        val parts = inside.split('`')
                        if (parts.size >= 2) {
                            val label = parts[0].ifBlank { parts[1] }
                            val target = parts[1].trim()
                            val fieldRefs = if (parts.size >= 3) {
                                parts[2].split('|').map { it.trim() }.filter { it.isNotEmpty() }
                            } else emptyList()
                            flush()
                            spans += Span(
                                text = label,
                                bold = bold,
                                italic = italic,
                                underline = true,
                                fgHex = fgHex,
                                bgHex = bgHex,
                                linkUrl = target,
                                linkFields = fieldRefs,
                            )
                            i = closeIdx + 1
                            continue
                        }
                    }
                    buf.append(ch)
                    i += 1
                } else {
                    buf.append(ch)
                    i += 1
                }
            }
            flush()

            if (headingLevel > 0) {
                nodes += Node.Heading(headingLevel, spans.ifEmpty { listOf(Span("")) }, currentAlign)
            } else {
                nodes += Node.Paragraph(spans, currentAlign)
            }
        }

        if (inLiteral && literalBuf.isNotEmpty()) {
            nodes += Node.LiteralBlock(literalBuf.toString().trimEnd('\n'))
        }
        return nodes
    }

    /** Counts total case-insensitive occurrences of `query` in `source` for Find-in-page. */
    fun countMatches(source: String, query: String): Int {
        val q = query.trim()
        if (q.isEmpty()) return 0
        var count = 0
        var idx = 0
        while (true) {
            val found = source.indexOf(q, startIndex = idx, ignoreCase = true)
            if (found < 0) break
            count++
            idx = found + q.length
        }
        return count
    }

    /** Expands 3-nibble Micron RGB hex (e.g. `0cf`) to `#00CCFF`. */
    fun micronHexToArgb(code: String?): Long? {
        if (code == null || code.length != 3) return null
        val r = code[0].digitToIntOrNull(16) ?: return null
        val g = code[1].digitToIntOrNull(16) ?: return null
        val b = code[2].digitToIntOrNull(16) ?: return null
        val rr = (r shl 4) or r
        val gg = (g shl 4) or g
        val bb = (b shl 4) or b
        return (0xFFL shl 24) or (rr.toLong() shl 16) or (gg.toLong() shl 8) or bb.toLong()
    }

    private val nodeHashPrefixRegex = Regex("^([0-9a-fA-F]{32}):(/.*)$")
    private val bareHexRegex = Regex("^[0-9a-fA-F]{32}$")
    private val slashHashRegex = Regex("^([0-9a-fA-F]{32})(/.*)$")
    private val colonOnlyHashRegex = Regex("^([0-9a-fA-F]{32}):/?$")

    /** Normalizes bare hashes, `nomadnetwork://` URIs, `<hash>:/`, and `<hash>/path` into canonical `<hash>:/path` form. */
    fun normalizeUri(raw: String): String {
        val clean = raw.trim()
        if (clean.isEmpty()) return ""
        if (clean.startsWith("local://", ignoreCase = true)) return clean
        val stripped = clean.removePrefix("nomadnetwork://").removePrefix("NOMADNETWORK://").trim()
        return when {
            bareHexRegex.matches(stripped) -> "${stripped.lowercase()}:/page/index.mu"
            colonOnlyHashRegex.matches(stripped) -> "${stripped.substring(0, 32).lowercase()}:/page/index.mu"
            else -> {
                val colonMatch = nodeHashPrefixRegex.matchEntire(stripped)
                if (colonMatch != null) {
                    val path = colonMatch.groupValues[2].ifBlank { "/page/index.mu" }
                    "${colonMatch.groupValues[1].lowercase()}:${if (path == "/") "/page/index.mu" else path}"
                } else {
                    val slashMatch = slashHashRegex.matchEntire(stripped)
                    if (slashMatch != null) {
                        val path = slashMatch.groupValues[2]
                        "${slashMatch.groupValues[1].lowercase()}:${if (path == "/") "/page/index.mu" else path}"
                    } else {
                        stripped
                    }
                }
            }
        }
    }

    /** Resolves relative NomadNet links (`:/page/about.mu`, `/page/about.mu`, `about.mu`) against the current tab URI. */
    fun resolveUri(baseAddress: String, targetUrl: String): String {
        val target = targetUrl.trim()
        if (target.isEmpty()) return normalizeUri(baseAddress)
        if (target.startsWith("local://", ignoreCase = true)) return target
        if (target.startsWith("nomadnetwork://", ignoreCase = true)) return normalizeUri(target)
        val explicitHash = extractNodeHashFromUri(target)
        if (explicitHash != null) return normalizeUri(target)

        val baseHash = extractNodeHashFromUri(baseAddress)
        if (baseHash != null) {
            return when {
                target.startsWith(":/") -> "$baseHash$target"
                target.startsWith("/") -> "$baseHash:$target"
                else -> {
                    val baseRel = extractRelativePath(baseAddress)
                    val dir = baseRel.substringBeforeLast('/', "/page").ifBlank { "/page" }
                    val cleanRel = target.removePrefix("./")
                    "$baseHash:$dir/$cleanRel"
                }
            }
        }
        return normalizeUri(target)
    }

    /** Returns true if a NomadNet URI targets a downloadable resource under `/file/` rather than a Micron page. */
    fun isFileDownloadUri(uri: String): Boolean {
        val rel = extractRelativePath(uri).lowercase()
        return rel == "/file" || rel.startsWith("/file/")
    }

    /** Returns true if a NomadNet URI targets a navigable Micron page under `/page/` or ending in `.mu`. */
    fun isPageUri(uri: String): Boolean {
        val rel = extractRelativePath(uri).lowercase()
        return rel.startsWith("/page/") || rel == "/page" || rel.endsWith(".mu")
    }

    /** Extracts a 32-hex-char Reticulum destination hash from `<hash>:/page/...`, `<hash>:/file/...`, or `nomadnetwork://` URIs. */
    fun extractNodeHashFromUri(uri: String): String? {
        val trimmed = uri.trim().removePrefix("nomadnetwork://").removePrefix("NOMADNETWORK://")
        val match = nodeHashPrefixRegex.matchEntire(trimmed)
        if (match != null) return match.groupValues[1].lowercase()
        val bare = trimmed.substringBefore('/').substringBefore(':')
        return if (bareHexRegex.matches(bare)) bare.lowercase() else null
    }

    /** Extracts the relative path component (e.g. `/page/index.mu` or `/file/doc.pdf`) from a NomadNet URI. */
    fun extractRelativePath(uri: String): String {
        val trimmed = uri.trim().removePrefix("nomadnetwork://").removePrefix("NOMADNETWORK://")
        if (bareHexRegex.matches(trimmed) || colonOnlyHashRegex.matches(trimmed)) return "/page/index.mu"
        val match = nodeHashPrefixRegex.matchEntire(trimmed)
        if (match != null) {
            val rel = match.groupValues[2]
            return if (rel == "/" || rel.isBlank()) "/page/index.mu" else rel
        }
        val withoutScheme = trimmed.removePrefix("local://")
        val slash = withoutScheme.indexOf('/')
        return if (slash >= 0) withoutScheme.substring(slash) else "/$withoutScheme"
    }
}
