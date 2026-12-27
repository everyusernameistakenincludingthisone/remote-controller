package com.example.reticulum.protocol

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin binary MessagePack encoder/decoder strictly preserving integer map keys
 * (required for wire-level LXMF, LXST, and Reticulum payload compatibility).
 *
 * Supported types: null, Boolean, Int, Long, Float, Double, String, ByteArray,
 * List<Any?>, and Map<Any?, Any?> (with Int/Long/String/ByteArray keys preserved verbatim).
 */
object MsgPackCodec {

    private const val MAX_DEPTH = 32
    private const val MAX_ITEMS = 65_536
    private const val MAX_BYTES = 16 * 1024 * 1024

    fun encode(value: Any?): ByteArray {
        val out = ByteArrayOutputStream(128)
        writeValue(out, value, 0)
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): Any? {
        require(bytes.size <= MAX_BYTES) { "MessagePack payload exceeds limit" }
        val reader = Reader(bytes)
        return readValue(reader, 0)
    }

    private fun writeValue(out: ByteArrayOutputStream, value: Any?, depth: Int) {
        require(depth <= MAX_DEPTH) { "MessagePack nesting too deep" }
        when (value) {
            null -> out.write(0xC0)
            is Boolean -> out.write(if (value) 0xC3 else 0xC2)
            is Byte -> writeLong(out, value.toLong())
            is Short -> writeLong(out, value.toLong())
            is Int -> writeLong(out, value.toLong())
            is Long -> writeLong(out, value)
            is Float -> {
                out.write(0xCA)
                out.write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putFloat(value).array())
            }
            is Double -> {
                out.write(0xCB)
                out.write(ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putDouble(value).array())
            }
            is ByteArray -> {
                val len = value.size
                when {
                    len <= 0xFF -> {
                        out.write(0xC4)
                        out.write(len)
                    }
                    len <= 0xFFFF -> {
                        out.write(0xC5)
                        writeU16(out, len)
                    }
                    else -> {
                        out.write(0xC6)
                        writeU32(out, len)
                    }
                }
                out.write(value)
            }
            is String -> {
                val raw = value.toByteArray(Charsets.UTF_8)
                val len = raw.size
                when {
                    len <= 31 -> out.write(0xA0 or len)
                    len <= 0xFF -> {
                        out.write(0xD9)
                        out.write(len)
                    }
                    len <= 0xFFFF -> {
                        out.write(0xDA)
                        writeU16(out, len)
                    }
                    else -> {
                        out.write(0xDB)
                        writeU32(out, len)
                    }
                }
                out.write(raw)
            }
            is List<*> -> {
                val len = value.size
                when {
                    len <= 15 -> out.write(0x90 or len)
                    len <= 0xFFFF -> {
                        out.write(0xDC)
                        writeU16(out, len)
                    }
                    else -> {
                        out.write(0xDD)
                        writeU32(out, len)
                    }
                }
                value.forEach { writeValue(out, it, depth + 1) }
            }
            is Map<*, *> -> {
                val len = value.size
                when {
                    len <= 15 -> out.write(0x80 or len)
                    len <= 0xFFFF -> {
                        out.write(0xDE)
                        writeU16(out, len)
                    }
                    else -> {
                        out.write(0xDF)
                        writeU32(out, len)
                    }
                }
                value.forEach { (k, v) ->
                    writeValue(out, k, depth + 1)
                    writeValue(out, v, depth + 1)
                }
            }
            else -> throw IllegalArgumentException("Unsupported MessagePack type: ${value::class.java.simpleName}")
        }
    }

    private fun writeLong(out: ByteArrayOutputStream, v: Long) {
        when {
            v in 0L..127L -> out.write(v.toInt())
            v in -32L..-1L -> out.write(v.toInt() and 0xFF)
            v in 0L..0xFFL -> {
                out.write(0xCC)
                out.write(v.toInt())
            }
            v in 0L..0xFFFFL -> {
                out.write(0xCD)
                writeU16(out, v.toInt())
            }
            v in 0L..0xFFFFFFFFL -> {
                out.write(0xCE)
                writeU32(out, v.toInt())
            }
            v >= 0L -> {
                out.write(0xCF)
                writeU64(out, v)
            }
            v in -128L..-1L -> {
                out.write(0xD0)
                out.write(v.toInt() and 0xFF)
            }
            v in -32768L..-1L -> {
                out.write(0xD1)
                writeU16(out, v.toInt())
            }
            v in Int.MIN_VALUE.toLong()..-1L -> {
                out.write(0xD2)
                writeU32(out, v.toInt())
            }
            else -> {
                out.write(0xD3)
                writeU64(out, v)
            }
        }
    }

    private fun writeU16(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun writeU32(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 24) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun writeU64(out: ByteArrayOutputStream, v: Long) {
        for (shift in 56 downTo 0 step 8) {
            out.write(((v ushr shift) and 0xFFL).toInt())
        }
    }

    private fun readValue(r: Reader, depth: Int): Any? {
        require(depth <= MAX_DEPTH) { "MessagePack nesting too deep" }
        val b = r.readU8()
        return when {
            b in 0x00..0x7F -> b
            b in 0xE0..0xFF -> b - 256
            b in 0x80..0x8F -> readMap(r, b and 0x0F, depth + 1)
            b in 0x90..0x9F -> readArray(r, b and 0x0F, depth + 1)
            b in 0xA0..0xBF -> String(r.readBytes(b and 0x1F), Charsets.UTF_8)
            b == 0xC0 -> null
            b == 0xC2 -> false
            b == 0xC3 -> true
            b == 0xC4 -> r.readBytes(r.readU8())
            b == 0xC5 -> r.readBytes(r.readU16())
            b == 0xC6 -> r.readBytes(r.readU32Safe())
            b == 0xCA -> ByteBuffer.wrap(r.readBytes(4)).order(ByteOrder.BIG_ENDIAN).float
            b == 0xCB -> ByteBuffer.wrap(r.readBytes(8)).order(ByteOrder.BIG_ENDIAN).double
            b == 0xCC -> r.readU8()
            b == 0xCD -> r.readU16()
            b == 0xCE -> {
                val u = r.readU32Unsigned()
                if (u <= Int.MAX_VALUE) u.toInt() else u
            }
            b == 0xCF -> r.readI64()
            b == 0xD0 -> r.readU8().toByte().toInt()
            b == 0xD1 -> r.readU16().toShort().toInt()
            b == 0xD2 -> r.readI32()
            b == 0xD3 -> r.readI64()
            b == 0xD9 -> String(r.readBytes(r.readU8()), Charsets.UTF_8)
            b == 0xDA -> String(r.readBytes(r.readU16()), Charsets.UTF_8)
            b == 0xDB -> String(r.readBytes(r.readU32Safe()), Charsets.UTF_8)
            b == 0xDC -> readArray(r, r.readU16(), depth + 1)
            b == 0xDD -> readArray(r, r.readU32Safe(), depth + 1)
            b == 0xDE -> readMap(r, r.readU16(), depth + 1)
            b == 0xDF -> readMap(r, r.readU32Safe(), depth + 1)
            else -> throw IllegalArgumentException("Unsupported MessagePack marker: 0x${b.toString(16)}")
        }
    }

    private fun readArray(r: Reader, count: Int, depth: Int): List<Any?> {
        require(count in 0..MAX_ITEMS) { "Array too large: $count" }
        val list = ArrayList<Any?>(minOf(count, 64))
        repeat(count) { list.add(readValue(r, depth)) }
        return list
    }

    private fun readMap(r: Reader, count: Int, depth: Int): Map<Any?, Any?> {
        require(count in 0..MAX_ITEMS) { "Map too large: $count" }
        val map = LinkedHashMap<Any?, Any?>(minOf(count, 32))
        repeat(count) {
            val k = readValue(r, depth)
            val v = readValue(r, depth)
            map[k] = v
        }
        return map
    }

    private class Reader(private val data: ByteArray) {
        private var pos = 0

        fun readU8(): Int {
            if (pos >= data.size) throw EOFException("Unexpected end of MessagePack stream")
            return data[pos++].toInt() and 0xFF
        }

        fun readU16(): Int = (readU8() shl 8) or readU8()

        fun readI32(): Int {
            val b0 = readU8()
            val b1 = readU8()
            val b2 = readU8()
            val b3 = readU8()
            return (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
        }

        fun readU32Unsigned(): Long = readI32().toLong() and 0xFFFFFFFFL

        fun readU32Safe(): Int {
            val v = readU32Unsigned()
            require(v in 0L..MAX_BYTES.toLong()) { "Length exceeds safety limit: $v" }
            return v.toInt()
        }

        fun readI64(): Long {
            var acc = 0L
            repeat(8) { acc = (acc shl 8) or readU8().toLong() }
            return acc
        }

        fun readBytes(len: Int): ByteArray {
            require(len in 0..MAX_BYTES && pos + len <= data.size) { "Truncated MessagePack bytes ($len)" }
            val out = data.copyOfRange(pos, pos + len)
            pos += len
            return out
        }
    }
}
