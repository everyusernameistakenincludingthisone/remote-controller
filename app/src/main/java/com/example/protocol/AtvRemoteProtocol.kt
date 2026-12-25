package com.example.protocol

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.math.BigInteger
import java.security.MessageDigest

/**
 * Minimal, zero-dependency Protobuf wire-format encoder/decoder matching the
 * Android TV Remote Protocol v2 specification (pairingmessage.proto & remotemessage.proto).
 * Reference: https://github.com/tronikos/androidtvremote2
 */
object AtvRemoteProtocol {

    const val PORT_REMOTE = 6466
    const val PORT_PAIRING = 6467

    const val DIR_START_LONG = 1
    const val DIR_END_LONG = 2
    const val DIR_SHORT = 3

    private const val WIRE_VARINT = 0
    private const val WIRE_LEN = 2

    fun frameMessage(payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(payload.size + 5)
        writeVarint(out, payload.size.toLong())
        out.write(payload)
        return out.toByteArray()
    }

    fun readDelimitedMessage(input: InputStream): ByteArray? {
        val length = readVarint(input) ?: return null
        if (length < 0 || length > 1024 * 1024) return null
        val buffer = ByteArray(length.toInt())
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read == -1) return null
            offset += read
        }
        return buffer
    }

    fun encodePairingRequest(serviceName: String = "androidtv-remote", clientName: String = "RC Universal"): ByteArray {
        val req = ByteArrayOutputStream()
        writeString(req, 1, serviceName)
        writeString(req, 2, clientName)
        val msg = ByteArrayOutputStream()
        writeVarintField(msg, 1, 2) // protocol_version = 2
        writeVarintField(msg, 2, 200) // status = STATUS_OK
        writeBytesField(msg, 10, req.toByteArray())
        return frameMessage(msg.toByteArray())
    }

    fun encodePairingOption(): ByteArray {
        // EncodingType: ENCODING_TYPE_HEXADECIMAL = 3, symbol_length = 6
        val encoding = ByteArrayOutputStream()
        writeVarintField(encoding, 1, 3)
        writeVarintField(encoding, 2, 6)
        val option = ByteArrayOutputStream()
        writeBytesField(option, 1, encoding.toByteArray()) // input_encodings
        writeVarintField(option, 3, 1) // preferred_role = ROLE_TYPE_INPUT
        val msg = ByteArrayOutputStream()
        writeVarintField(msg, 1, 2)
        writeVarintField(msg, 2, 200)
        writeBytesField(msg, 20, option.toByteArray())
        return frameMessage(msg.toByteArray())
    }

    fun encodePairingConfiguration(): ByteArray {
        val encoding = ByteArrayOutputStream()
        writeVarintField(encoding, 1, 3) // HEXADECIMAL
        writeVarintField(encoding, 2, 6)
        val cfg = ByteArrayOutputStream()
        writeBytesField(cfg, 1, encoding.toByteArray())
        writeVarintField(cfg, 2, 1) // client_role = ROLE_TYPE_INPUT
        val msg = ByteArrayOutputStream()
        writeVarintField(msg, 1, 2)
        writeVarintField(msg, 2, 200)
        writeBytesField(msg, 30, cfg.toByteArray())
        return frameMessage(msg.toByteArray())
    }

    fun encodePairingSecret(secretHash: ByteArray): ByteArray {
        val secret = ByteArrayOutputStream()
        writeBytesField(secret, 1, secretHash)
        val msg = ByteArrayOutputStream()
        writeVarintField(msg, 1, 2)
        writeVarintField(msg, 2, 200)
        writeBytesField(msg, 40, secret.toByteArray())
        return frameMessage(msg.toByteArray())
    }

    /**
     * Computes SHA-256(clientMod || clientExp || serverMod || serverExp || pinTailBytes)
     * as specified by the Android TV Remote Protocol v2 pairing handshake.
     *
     * Use [verifyPinPrefix] to confirm `digest[0]` matches the first hex byte of [pinHex]
     * before sending the secret to the TV.
     */
    fun computePairingChallenge(
        clientModulus: BigInteger,
        clientExponent: BigInteger,
        serverModulus: BigInteger,
        serverExponent: BigInteger,
        pinHex: String,
    ): ByteArray {
        val cleanHex = pinHex.trim().uppercase()
        require(cleanHex.length == 6 && cleanHex.all { it in '0'..'9' || it in 'A'..'F' }) {
            "PIN must be a 6-character hex code shown on your TV."
        }
        val sha = MessageDigest.getInstance("SHA-256")
        sha.update(stripLeadingZero(clientModulus.toByteArray()))
        sha.update(stripLeadingZero(clientExponent.toByteArray()))
        sha.update(stripLeadingZero(serverModulus.toByteArray()))
        sha.update(stripLeadingZero(serverExponent.toByteArray()))
        val codeBytes = byteArrayOf(
            cleanHex.substring(2, 4).toInt(16).toByte(),
            cleanHex.substring(4, 6).toInt(16).toByte(),
        )
        sha.update(codeBytes)
        return sha.digest()
    }

    /**
     * Per Android TV Remote v2 / Polo pairing, the first byte of the SHA-256 challenge digest
     * must equal the first byte (characters 0..1) of the 6-char hex PIN shown on the TV.
     */
    fun verifyPinPrefix(digest: ByteArray, pinHex: String): Boolean {
        val cleanHex = pinHex.trim().uppercase()
        if (digest.isEmpty() || cleanHex.length != 6) return false
        if (!cleanHex.all { it in '0'..'9' || it in 'A'..'F' }) return false
        val expectedFirstByte = cleanHex.substring(0, 2).toInt(16).toByte()
        return digest[0] == expectedFirstByte
    }

    fun encodeRemoteConfigure(
        code1: Int = 622,
        model: String = "RC Android",
        vendor: String = "RC",
        appVersion: String = "1.0.0",
    ): ByteArray {
        val info = ByteArrayOutputStream()
        writeString(info, 1, model)
        writeString(info, 2, vendor)
        writeVarintField(info, 3, 1)
        writeString(info, 4, "1")
        writeString(info, 5, "rc-universal")
        writeString(info, 6, appVersion)
        val cfg = ByteArrayOutputStream()
        writeVarintField(cfg, 1, code1.toLong())
        writeBytesField(cfg, 2, info.toByteArray())
        val msg = ByteArrayOutputStream()
        writeBytesField(msg, 1, cfg.toByteArray())
        return frameMessage(msg.toByteArray())
    }

    fun encodeRemotePingResponse(val1: Long): ByteArray {
        val pong = ByteArrayOutputStream()
        writeVarintField(pong, 1, val1)
        val msg = ByteArrayOutputStream()
        writeBytesField(msg, 9, pong.toByteArray())
        return frameMessage(msg.toByteArray())
    }

    /** Decodes nested `RemotePingRequest.val1` (field 1 inside top-level field 8). */
    fun extractRemotePingVal1(data: ByteArray): Long {
        val pingBody = extractLengthDelimitedField(data, 8) ?: return 0L
        var i = 0
        while (i < pingBody.size) {
            val tag = decodeVarintAt(pingBody, i) ?: return 0L
            i = tag.second
            val fieldNum = (tag.first ushr 3).toInt()
            val wireType = (tag.first and 0x07).toInt()
            when (wireType) {
                WIRE_VARINT -> {
                    val v = decodeVarintAt(pingBody, i) ?: return 0L
                    if (fieldNum == 1) return v.first
                    i = v.second
                }
                1 -> i += 8
                WIRE_LEN -> {
                    val len = decodeVarintAt(pingBody, i) ?: return 0L
                    val length = len.first
                    if (length < 0L || length > (pingBody.size - len.second).toLong()) return 0L
                    i = len.second + length.toInt()
                }
                5 -> i += 4
                else -> return 0L
            }
        }
        return 0L
    }

    fun encodeRemoteKeyInject(keyCode: Int, direction: Int = DIR_SHORT): ByteArray {
        val inject = ByteArrayOutputStream()
        writeVarintField(inject, 1, keyCode.toLong())
        writeVarintField(inject, 2, direction.toLong())
        val msg = ByteArrayOutputStream()
        writeBytesField(msg, 10, inject.toByteArray())
        return frameMessage(msg.toByteArray())
    }

    fun encodeRemoteAppLinkLaunch(uri: String): ByteArray {
        val link = ByteArrayOutputStream()
        writeString(link, 1, uri)
        val msg = ByteArrayOutputStream()
        writeBytesField(msg, 90, link.toByteArray())
        return frameMessage(msg.toByteArray())
    }

    /** Extracts top-level field number from a protobuf message (for ping/pairing ack detection). */
    fun extractFirstFieldNumber(data: ByteArray): Int {
        if (data.isEmpty()) return -1
        var shift = 0
        var value = 0L
        for (b in data) {
            value = value or ((b.toLong() and 0x7F) shl shift)
            if ((b.toInt() and 0x80) == 0) break
            shift += 7
            if (shift > 63) return -1
        }
        return (value ushr 3).toInt()
    }

    /** Extracts pairing status code (field 2 varint) if present. */
    fun extractStatus(data: ByteArray): Int? {
        var i = 0
        while (i < data.size) {
            val tag = decodeVarintAt(data, i) ?: return null
            i = tag.second
            val fieldNum = (tag.first ushr 3).toInt()
            val wireType = (tag.first and 0x07).toInt()
            when (wireType) {
                WIRE_VARINT -> {
                    val v = decodeVarintAt(data, i) ?: return null
                    if (fieldNum == 2) return v.first.toInt()
                    i = v.second
                }
                1 -> i += 8
                WIRE_LEN -> {
                    val len = decodeVarintAt(data, i) ?: return null
                    val length = len.first
                    if (length < 0L || length > (data.size - len.second).toLong()) return null
                    i = len.second + length.toInt()
                }
                5 -> i += 4
                else -> return null
            }
        }
        return null
    }

    private fun extractLengthDelimitedField(data: ByteArray, targetField: Int): ByteArray? {
        var i = 0
        while (i < data.size) {
            val tag = decodeVarintAt(data, i) ?: return null
            i = tag.second
            val fieldNum = (tag.first ushr 3).toInt()
            val wireType = (tag.first and 0x07).toInt()
            when (wireType) {
                WIRE_VARINT -> {
                    val v = decodeVarintAt(data, i) ?: return null
                    i = v.second
                }
                1 -> i += 8
                WIRE_LEN -> {
                    val len = decodeVarintAt(data, i) ?: return null
                    val start = len.second
                    val lengthLong = len.first
                    if (lengthLong < 0L || lengthLong > (data.size - start).toLong()) return null
                    val length = lengthLong.toInt()
                    if (fieldNum == targetField) return data.copyOfRange(start, start + length)
                    i = start + length
                }
                5 -> i += 4
                else -> return null
            }
        }
        return null
    }

    private fun stripLeadingZero(bytes: ByteArray): ByteArray {
        return if (bytes.size > 1 && bytes[0] == 0.toByte()) bytes.copyOfRange(1, bytes.size) else bytes
    }

    private fun writeVarintField(out: ByteArrayOutputStream, fieldNumber: Int, value: Long) {
        writeVarint(out, ((fieldNumber shl 3) or WIRE_VARINT).toLong())
        writeVarint(out, value)
    }

    private fun writeBytesField(out: ByteArrayOutputStream, fieldNumber: Int, value: ByteArray) {
        writeVarint(out, ((fieldNumber shl 3) or WIRE_LEN).toLong())
        writeVarint(out, value.size.toLong())
        out.write(value)
    }

    private fun writeString(out: ByteArrayOutputStream, fieldNumber: Int, value: String) {
        writeBytesField(out, fieldNumber, value.toByteArray(Charsets.UTF_8))
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while ((v and 0x7FL.inv()) != 0L) {
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
        out.write((v and 0x7F).toInt())
    }

    private fun readVarint(input: InputStream): Long? {
        var shift = 0
        var result = 0L
        while (shift < 64) {
            val b = input.read()
            if (b == -1) return null
            result = result or ((b.toLong() and 0x7F) shl shift)
            if ((b and 0x80) == 0) return result
            shift += 7
        }
        return null
    }

    private fun decodeVarintAt(data: ByteArray, start: Int): Pair<Long, Int>? {
        var i = start
        var shift = 0
        var result = 0L
        while (i < data.size && shift < 64) {
            val b = data[i++].toInt()
            result = result or ((b.toLong() and 0x7F) shl shift)
            if ((b and 0x80) == 0) return result to i
            shift += 7
        }
        return null
    }
}
