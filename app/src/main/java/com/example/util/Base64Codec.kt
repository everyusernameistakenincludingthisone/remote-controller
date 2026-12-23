package com.example.util

/**
 * Pure-Kotlin RFC 4648 Base64 and Base64URL codec.
 *
 * Works identically on Android API 24+ (avoiding `java.util.Base64` API 26+ crashes)
 * and on plain JVM unit tests without mocking `android.util.Base64`.
 */
object Base64Codec {

    private const val STD_ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val URL_ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    private val DECODE_TABLE = IntArray(128) { -1 }.apply {
        for (i in STD_ALPHABET.indices) this[STD_ALPHABET[i].code] = i
        this['-'.code] = 62
        this['_'.code] = 63
    }

    fun encode(data: ByteArray, pad: Boolean = true): String =
        encodeWith(data, STD_ALPHABET, pad)

    fun encodeUrlNoPadding(data: ByteArray): String =
        encodeWith(data, URL_ALPHABET, pad = false)

    fun decode(input: String): ByteArray {
        val cleaned = buildString(input.length) {
            for (ch in input) {
                when (ch) {
                    '\r', '\n', ' ', '\t', '=' -> Unit
                    else -> append(ch)
                }
            }
        }
        val len = cleaned.length
        if (len == 0) return ByteArray(0)
        require(len % 4 != 1) { "Invalid Base64 length" }

        val outLen = (len * 3) / 4
        val out = ByteArray(outLen)
        var outPos = 0
        var i = 0
        while (i < len) {
            val c0 = decodeChar(cleaned[i++])
            val c1 = decodeChar(cleaned[i++])
            val hasC2 = i < len
            val c2 = if (hasC2) decodeChar(cleaned[i++]) else 0
            val hasC3 = i < len
            val c3 = if (hasC3) decodeChar(cleaned[i++]) else 0

            val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
            out[outPos++] = ((triple ushr 16) and 0xFF).toByte()
            if (hasC2 && outPos < outLen) {
                out[outPos++] = ((triple ushr 8) and 0xFF).toByte()
            }
            if (hasC3 && outPos < outLen) {
                out[outPos++] = (triple and 0xFF).toByte()
            }
        }
        return out
    }

    fun decodeUrl(input: String): ByteArray = decode(input)

    private fun decodeChar(ch: Char): Int {
        val code = ch.code
        require(code in 0..127 && DECODE_TABLE[code] >= 0) {
            "Invalid Base64 character"
        }
        return DECODE_TABLE[code]
    }

    private fun encodeWith(data: ByteArray, alphabet: String, pad: Boolean): String {
        if (data.isEmpty()) return ""
        val sb = StringBuilder(((data.size + 2) / 3) * 4)
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 0xFF
            val hasB1 = i + 1 < data.size
            val b1 = if (hasB1) data[i + 1].toInt() and 0xFF else 0
            val hasB2 = i + 2 < data.size
            val b2 = if (hasB2) data[i + 2].toInt() and 0xFF else 0

            val triple = (b0 shl 16) or (b1 shl 8) or b2
            sb.append(alphabet[(triple ushr 18) and 0x3F])
            sb.append(alphabet[(triple ushr 12) and 0x3F])
            if (hasB1) sb.append(alphabet[(triple ushr 6) and 0x3F]) else if (pad) sb.append('=')
            if (hasB2) sb.append(alphabet[triple and 0x3F]) else if (pad) sb.append('=')
            i += 3
        }
        return sb.toString()
    }
}
