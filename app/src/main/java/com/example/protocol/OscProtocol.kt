package com.example.protocol

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure Kotlin encoder for **Open Sound Control (OSC) 1.0**.
 * Specification: https://opensoundcontrol.org/spec-1_0.html
 *
 * Encodes exact 4-byte null-padded OSC strings, `,` type tag strings (`i`, `f`, `s`, `T`, `F`),
 * and big-endian 32-bit signed integers and IEEE-754 floats for interoperable LAN/VPN/Internet
 * remote input dispatch.
 */
object OscProtocol {

    const val DEFAULT_PORT = 9000

    sealed interface OscArg {
        data class IntArg(val value: Int) : OscArg
        data class FloatArg(val value: Float) : OscArg
        data class StringArg(val value: String) : OscArg
        data class BoolArg(val value: Boolean) : OscArg
    }

    /** Writes a null-terminated UTF-8 string padded with zero bytes to a multiple of 4 bytes. */
    fun encodeOscString(value: String): ByteArray {
        val raw = value.toByteArray(Charsets.UTF_8)
        val total = ((raw.size + 1) + 3) and 3.inv()
        val out = ByteArray(total)
        System.arraycopy(raw, 0, out, 0, raw.size)
        return out
    }

    /** Encodes a complete OSC 1.0 message packet. */
    fun encodeMessage(address: String, vararg args: OscArg): ByteArray {
        val cleanAddr = if (address.startsWith("/")) address else "/$address"
        val out = ByteArrayOutputStream(64)
        out.write(encodeOscString(cleanAddr))

        val typeTag = buildString {
            append(',')
            for (arg in args) {
                when (arg) {
                    is OscArg.IntArg -> append('i')
                    is OscArg.FloatArg -> append('f')
                    is OscArg.StringArg -> append('s')
                    is OscArg.BoolArg -> append(if (arg.value) 'T' else 'F')
                }
            }
        }
        out.write(encodeOscString(typeTag))

        val buf4 = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
        for (arg in args) {
            when (arg) {
                is OscArg.IntArg -> {
                    buf4.clear()
                    buf4.putInt(arg.value)
                    out.write(buf4.array())
                }
                is OscArg.FloatArg -> {
                    buf4.clear()
                    buf4.putFloat(arg.value)
                    out.write(buf4.array())
                }
                is OscArg.StringArg -> out.write(encodeOscString(arg.value))
                is OscArg.BoolArg -> Unit // Encoded solely in type tag (`T`/`F`)
            }
        }
        return out.toByteArray()
    }

    fun intArg(v: Int): OscArg = OscArg.IntArg(v)
    fun floatArg(v: Float): OscArg = OscArg.FloatArg(v)
    fun stringArg(v: String): OscArg = OscArg.StringArg(v)
    fun boolArg(v: Boolean): OscArg = OscArg.BoolArg(v)
}
