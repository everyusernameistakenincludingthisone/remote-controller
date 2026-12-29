package com.example.reticulum.protocol

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin RFC 8949 CBOR encoder/decoder preserving integer map keys.
 * Required by the Reticulum Relay Chat (RRC) wire specification.
 */
object CborCodec {

    private const val MAX_DEPTH = 32
    private const val MAX_ITEMS = 65_536
    private const val MAX_BYTES = 16 * 1024 * 1024

    fun encode(value: Any?): ByteArray {
        val out = ByteArrayOutputStream(128)
        writeItem(out, value, 0)
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): Any? {
        require(bytes.size <= MAX_BYTES) { "CBOR payload exceeds limit" }
        val r = Reader(bytes)
        return readItem(r, 0)
    }

    private fun writeItem(out: ByteArrayOutputStream, value: Any?, depth: Int) {
        require(depth <= MAX_DEPTH) { "CBOR nesting too deep" }
        when (value) {
            null -> out.write(0xF6)
            is Boolean -> out.write(if (value) 0xF5 else 0xF4)
            is Byte -> writeInt(out, value.toLong())
            is Short -> writeInt(out, value.toLong())
            is Int -> writeInt(out, value.toLong())
            is Long -> writeInt(out, value)
            is Float -> {
                out.write(0xFA)
                out.write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putFloat(value).array())
            }
            is Double -> {
                out.write(0xFB)
                out.write(ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putDouble(value).array())
            }
            is ByteArray -> {
                writeHead(out, 2, value.size.toLong())
                out.write(value)
            }
            is String -> {
                val utf8 = value.toByteArray(Charsets.UTF_8)
                writeHead(out, 3, utf8.size.toLong())
                out.write(utf8)
            }
            is List<*> -> {
                writeHead(out, 4, value.size.toLong())
                value.forEach { writeItem(out, it, depth + 1) }
            }
            is Map<*, *> -> {
                writeHead(out, 5, value.size.toLong())
                value.forEach { (k, v) ->
                    writeItem(out, k, depth + 1)
                    writeItem(out, v, depth + 1)
                }
            }
            else -> throw IllegalArgumentException("Unsupported CBOR type: ${value::class.java.simpleName}")
        }
    }

    private fun writeInt(out: ByteArrayOutputStream, v: Long) {
        if (v >= 0L) {
            writeHead(out, 0, v)
        } else {
            writeHead(out, 1, -1L - v)
        }
    }

    private fun writeHead(out: ByteArrayOutputStream, major: Int, arg: Long) {
        val prefix = (major and 0x07) shl 5
        when {
            arg in 0L..23L -> out.write(prefix or arg.toInt())
            arg in 0L..0xFFL -> {
                out.write(prefix or 24)
                out.write(arg.toInt())
            }
            arg in 0L..0xFFFFL -> {
                out.write(prefix or 25)
                out.write(((arg ushr 8) and 0xFFL).toInt())
                out.write((arg and 0xFFL).toInt())
            }
            arg in 0L..0xFFFFFFFFL -> {
                out.write(prefix or 26)
                for (shift in 24 downTo 0 step 8) {
                    out.write(((arg ushr shift) and 0xFFL).toInt())
                }
            }
            else -> {
                out.write(prefix or 27)
                for (shift in 56 downTo 0 step 8) {
                    out.write(((arg ushr shift) and 0xFFL).toInt())
                }
            }
        }
    }

    private fun readItem(r: Reader, depth: Int): Any? {
        require(depth <= MAX_DEPTH) { "CBOR nesting too deep" }
        val initial = r.readU8()
        val major = (initial ushr 5) and 0x07
        val additional = initial and 0x1F

        return when (major) {
            0 -> {
                val u = r.readArg(additional)
                if (u in 0L..Int.MAX_VALUE.toLong()) u.toInt() else u
            }
            1 -> {
                val v = -1L - r.readArg(additional)
                if (v in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) v.toInt() else v
            }
            2 -> {
                if (additional == 31) readIndefiniteBytes(r, expectedMajor = 2)
                else r.readBytes(r.readLengthSafe(additional))
            }
            3 -> {
                if (additional == 31) String(readIndefiniteBytes(r, expectedMajor = 3), Charsets.UTF_8)
                else String(r.readBytes(r.readLengthSafe(additional)), Charsets.UTF_8)
            }
            4 -> {
                if (additional == 31) {
                    val list = mutableListOf<Any?>()
                    while (!r.peekIsBreak()) {
                        require(list.size < MAX_ITEMS) { "CBOR array too large" }
                        list.add(readItem(r, depth + 1))
                    }
                    r.readU8() // consume 0xFF
                    list
                } else {
                    val count = r.readLengthSafe(additional)
                    require(count <= MAX_ITEMS) { "CBOR array too large: $count" }
                    val list = ArrayList<Any?>(minOf(count, 64))
                    repeat(count) { list.add(readItem(r, depth + 1)) }
                    list
                }
            }
            5 -> {
                val map = LinkedHashMap<Any?, Any?>()
                if (additional == 31) {
                    while (!r.peekIsBreak()) {
                        require(map.size < MAX_ITEMS) { "CBOR map too large" }
                        val k = readItem(r, depth + 1)
                        val v = readItem(r, depth + 1)
                        map[k] = v
                    }
                    r.readU8() // consume 0xFF
                } else {
                    val count = r.readLengthSafe(additional)
                    require(count <= MAX_ITEMS) { "CBOR map too large: $count" }
                    repeat(count) {
                        val k = readItem(r, depth + 1)
                        val v = readItem(r, depth + 1)
                        map[k] = v
                    }
                }
                map
            }
            6 -> {
                // Skip tag number and decode tagged item
                r.readArg(additional)
                readItem(r, depth + 1)
            }
            7 -> when (additional) {
                20 -> false
                21 -> true
                22 -> null
                23 -> null // undefined
                25 -> decodeFloat16(r.readU16())
                26 -> ByteBuffer.wrap(r.readBytes(4)).order(ByteOrder.BIG_ENDIAN).float
                27 -> ByteBuffer.wrap(r.readBytes(8)).order(ByteOrder.BIG_ENDIAN).double
                else -> throw IllegalArgumentException("Unsupported CBOR simple value: $additional")
            }
            else -> throw IllegalArgumentException("Invalid CBOR major type: $major")
        }
    }

    private fun readIndefiniteBytes(r: Reader, expectedMajor: Int): ByteArray {
        val out = ByteArrayOutputStream()
        while (!r.peekIsBreak()) {
            val head = r.readU8()
            val major = (head ushr 5) and 0x07
            val add = head and 0x1F
            require(major == expectedMajor && add != 31) {
                "Invalid CBOR chunk inside indefinite string (major=$major, add=$add)"
            }
            val len = r.readLengthSafe(add)
            val chunk = r.readBytes(len)
            require(out.size() + chunk.size <= MAX_BYTES) { "CBOR indefinite bytes too large" }
            out.write(chunk)
        }
        r.readU8()
        return out.toByteArray()
    }

    private fun decodeFloat16(bits: Int): Double {
        val sign = if ((bits and 0x8000) != 0) -1.0 else 1.0
        val exp = (bits ushr 10) and 0x1F
        val mant = bits and 0x03FF
        return when (exp) {
            0 -> sign * mant * Math.pow(2.0, -24.0)
            31 -> if (mant == 0) sign * Double.POSITIVE_INFINITY else Double.NaN
            else -> sign * (1.0 + mant / 1024.0) * Math.pow(2.0, (exp - 15).toDouble())
        }
    }

    private class Reader(private val data: ByteArray) {
        private var pos = 0

        fun readU8(): Int {
            if (pos >= data.size) throw EOFException("Unexpected end of CBOR stream")
            return data[pos++].toInt() and 0xFF
        }

        fun peekIsBreak(): Boolean {
            if (pos >= data.size) throw EOFException("Unterminated CBOR indefinite item")
            return (data[pos].toInt() and 0xFF) == 0xFF
        }

        fun readU16(): Int = (readU8() shl 8) or readU8()

        fun readArg(additional: Int): Long = when {
            additional in 0..23 -> additional.toLong()
            additional == 24 -> readU8().toLong()
            additional == 25 -> readU16().toLong()
            additional == 26 -> {
                var acc = 0L
                repeat(4) { acc = (acc shl 8) or readU8().toLong() }
                acc
            }
            additional == 27 -> {
                var acc = 0L
                repeat(8) { acc = (acc shl 8) or readU8().toLong() }
                acc
            }
            else -> throw IllegalArgumentException("Invalid CBOR additional info: $additional")
        }

        fun readLengthSafe(additional: Int): Int {
            val len = readArg(additional)
            require(len in 0L..MAX_BYTES.toLong()) { "CBOR length exceeds limit: $len" }
            return len.toInt()
        }

        fun readBytes(len: Int): ByteArray {
            require(len in 0..MAX_BYTES && pos + len <= data.size) { "Truncated CBOR bytes ($len)" }
            val out = data.copyOfRange(pos, pos + len)
            pos += len
            return out
        }
    }
}
