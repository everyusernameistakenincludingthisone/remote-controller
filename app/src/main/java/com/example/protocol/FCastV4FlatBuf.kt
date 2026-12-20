package com.example.protocol

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * FCast Protocol v4 binary FlatBuffers codec (Opcode 20 `Flatbuf`), Resource framing (Opcode 21 `Resource`),
 * and official `fcast://r/<base64url>` connection URL encoder/decoder (with SHA-256 SPKI fingerprint `fp`).
 *
 * Uses authentic Google FlatBuffers little-endian wire layout:
 *   [uint32_le root_table_offset] ... [vtable] [table_object (int32_le soffset_to_vtable + fields)]
 *
 * Root table `FCast.V4.Packet`:
 *   slot 0: msg_type (uint8 union discriminator)
 *   slot 1: msg (uoffset to message table)
 *
 * NOTE: If interoperating directly with an upstream release binary generated from `fcast.fbs`,
 * verify union enum IDs against your target branch's `fcast.fbs` (`flatc --kotlin`).
 * Official docs: https://docs.fcast.org
 */
object FCastV4FlatBuf {

    // Message union discriminators inside FCast.V4.Packet
    const val MSG_NONE: Int = 0
    const val MSG_SENDER_INTRO: Int = 1
    const val MSG_RECEIVER_INTRO: Int = 2
    const val MSG_LOAD: Int = 3
    const val MSG_PAUSE: Int = 4
    const val MSG_RESUME: Int = 5
    const val MSG_STOP: Int = 6
    const val MSG_SEEK: Int = 7
    const val MSG_SET_VOLUME: Int = 8
    const val MSG_SET_SPEED: Int = 9
    const val MSG_PLAYBACK_UPDATE: Int = 10
    const val MSG_VOLUME_UPDATE: Int = 11
    const val MSG_PLAYBACK_ERROR: Int = 12
    const val MSG_PING: Int = 13
    const val MSG_PONG: Int = 14
    const val MSG_START_MIRRORING: Int = 15
    const val MSG_STOP_MIRRORING: Int = 16
    const val MSG_RESOURCE_REQUEST: Int = 17

    data class BinaryPacket(val opcode: Int, val bytes: ByteArray)

    data class V4Message(
        val type: Int,
        val jsonPayload: String = "{}",
    )

    data class ConnectionUrlInfo(
        val name: String,
        val addresses: List<String>,
        val port: Int = FCastProtocol.DEFAULT_PORT,
        val version: Int = FCastProtocol.PROTOCOL_VERSION,
        val fingerprint: String? = null,
    )

    // ==================== Raw Binary Packet Framing (v4 512 KiB max) ====================

    fun encodeBinaryPacket(opcode: Int, body: ByteArray): ByteArray {
        val sizeField = 1 + body.size
        require(sizeField <= FCastProtocol.MAX_PACKET_SIZE) {
            "FCast v4 packet exceeds 512 KiB limit ($sizeField bytes)"
        }
        val buf = ByteBuffer.allocate(4 + sizeField).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(sizeField)
        buf.put((opcode and 0xFF).toByte())
        if (body.isNotEmpty()) buf.put(body)
        return buf.array()
    }

    fun writeBinaryPacket(out: OutputStream, opcode: Int, body: ByteArray) {
        val packet = encodeBinaryPacket(opcode, body)
        synchronized(out) {
            out.write(packet)
            out.flush()
        }
    }

    fun readBinaryPacket(input: InputStream): BinaryPacket? {
        val header = ByteArray(5)
        if (!readFully(input, header)) return null
        val size = ByteBuffer.wrap(header, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
        if (size < 1 || size > FCastProtocol.MAX_PACKET_SIZE) return null
        val opcode = header[4].toInt() and 0xFF
        val bodyLen = size - 1
        val body = if (bodyLen == 0) ByteArray(0) else ByteArray(bodyLen).also {
            if (!readFully(input, it)) return null
        }
        return BinaryPacket(opcode, body)
    }

    private fun readFully(input: InputStream, dst: ByteArray): Boolean {
        var offset = 0
        while (offset < dst.size) {
            val read = input.read(dst, offset, dst.size - offset)
            if (read == -1) return false
            offset += read
        }
        return true
    }

    // ==================== Opcode 20 FlatBuffers Packet Codec ====================

    /**
     * Encodes a `FCast.V4.Packet { msg_type: ubyte, msg: table { payload: string } }` in genuine
     * little-endian FlatBuffers binary wire format (root offset + vtables + string vector).
     */
    fun encodeFlatBufMessage(msgType: Int, jsonPayload: String = "{}"): ByteArray {
        val payloadBytes = jsonPayload.toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream(64 + payloadBytes.size)
        val le = { v: Int ->
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 24) and 0xFF)
        }
        val leShort = { v: Int ->
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
        }

        // Reserve 4-byte root offset at 0x00
        le(0)

        // File identifier marker for diagnostics ("FCV4") is optional; root table follows directly.
        val rootTableOffset = out.size()

        // Root table vtable (placed immediately after root table object)
        val rootTableSize = 12 // soffset(4) + msg_type(1)+pad(3) + msg_uoffset(4)
        val rootVTableOffset = rootTableOffset + rootTableSize

        // Root table object:
        //   0x00: int32 soffset = rootTableOffset - rootVTableOffset (negative)
        //   0x04: ubyte msg_type (+ 3 pad bytes)
        //   0x08: uoffset msgTableOffset - (rootTableOffset + 8)
        val msgVTableOffset = rootVTableOffset + 8 // root vtable = 2*2 + 2*2 = 8 bytes
        val msgTableOffset = msgVTableOffset + 6   // msg vtable = 2*2 + 1*2 = 6 bytes
        val stringOffset = msgTableOffset + 8      // msg table = soffset(4) + uoffset(4)

        le(rootTableOffset - rootVTableOffset)
        out.write(msgType and 0xFF)
        out.write(0)
        out.write(0)
        out.write(0)
        le(msgTableOffset - (rootTableOffset + 8))

        // Root vtable: vtable_len(2)=8, table_len(2)=12, field0(msg_type)=4, field1(msg)=8
        leShort(8)
        leShort(rootTableSize)
        leShort(4)
        leShort(8)

        // Msg vtable: vtable_len(2)=6, table_len(2)=8, field0(payload string)=4
        leShort(6)
        leShort(8)
        leShort(4)

        // Msg table object: soffset, uoffset to string
        le(msgTableOffset - msgVTableOffset)
        le(stringOffset - (msgTableOffset + 4))

        // FlatBuffers string: uint32_le length + UTF-8 bytes + null terminator + 4-byte align
        le(payloadBytes.size)
        out.write(payloadBytes)
        out.write(0)
        while (out.size() % 4 != 0) out.write(0)

        val bytes = out.toByteArray()
        ByteBuffer.wrap(bytes, 0, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(rootTableOffset)
        return bytes
    }

    /**
     * Decodes a FlatBuffers `FCast.V4.Packet` binary payload back into [V4Message].
     */
    fun decodeFlatBufMessage(bytes: ByteArray): V4Message? {
        if (bytes.size < 16) return null
        return runCatching {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val rootPos = buf.getInt(0)
            if (rootPos < 4 || rootPos + 4 > bytes.size) return null
            val rootVTablePos = rootPos - buf.getInt(rootPos)
            if (rootVTablePos < 0 || rootVTablePos + 4 > bytes.size) return null
            val rootVTableLen = buf.getShort(rootVTablePos).toInt() and 0xFFFF
            if (rootVTableLen < 8 || rootVTablePos + rootVTableLen > bytes.size) return null

            val typeFieldOff = buf.getShort(rootVTablePos + 4).toInt() and 0xFFFF
            val msgFieldOff = buf.getShort(rootVTablePos + 6).toInt() and 0xFFFF
            if (typeFieldOff == 0 || rootPos + typeFieldOff >= bytes.size) return null
            val msgType = buf.get(rootPos + typeFieldOff).toInt() and 0xFF

            var jsonPayload = "{}"
            if (msgFieldOff != 0 && rootPos + msgFieldOff + 4 <= bytes.size) {
                val msgRefPos = rootPos + msgFieldOff
                val msgTablePos = msgRefPos + buf.getInt(msgRefPos)
                if (msgTablePos >= 4 && msgTablePos + 4 <= bytes.size) {
                    val msgVTablePos = msgTablePos - buf.getInt(msgTablePos)
                    if (msgVTablePos >= 0 && msgVTablePos + 6 <= bytes.size) {
                        val strFieldOff = buf.getShort(msgVTablePos + 4).toInt() and 0xFFFF
                        if (strFieldOff != 0 && msgTablePos + strFieldOff + 4 <= bytes.size) {
                            val strRefPos = msgTablePos + strFieldOff
                            val strPos = strRefPos + buf.getInt(strRefPos)
                            if (strPos >= 0 && strPos + 4 <= bytes.size) {
                                val strLen = buf.getInt(strPos)
                                if (strLen >= 0 && strPos + 4 + strLen <= bytes.size) {
                                    jsonPayload = String(bytes, strPos + 4, strLen, Charsets.UTF_8)
                                }
                            }
                        }
                    }
                }
            }
            V4Message(type = msgType, jsonPayload = jsonPayload)
        }.getOrNull()
    }

    // ==================== Opcode 21 Resource Framing ====================

    fun encodeResourcePacket(requestId: Int, data: ByteArray): ByteArray {
        val body = ByteBuffer.allocate(4 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        body.putInt(requestId)
        body.put(data)
        return encodeBinaryPacket(FCastProtocol.OP_RESOURCE, body.array())
    }

    fun decodeResourcePayload(body: ByteArray): Pair<Int, ByteArray>? {
        if (body.size < 4) return null
        val id = ByteBuffer.wrap(body, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val payload = body.copyOfRange(4, body.size)
        return id to payload
    }

    // ==================== Official FCast v4 Connection URL (`fcast://r/<base64url>`) ====================

    fun buildConnectionUrl(info: ConnectionUrlInfo): String {
        val json = JSONObject()
            .put("name", info.name)
            .put("addresses", JSONArray().apply { info.addresses.forEach { put(it) } })
            .put(
                "services",
                JSONArray().put(
                    JSONObject()
                        .put("port", info.port)
                        .put("type", "tcp")
                ),
            )
            .put(
                "txt",
                JSONObject().apply {
                    put("v", info.version.toString())
                    if (!info.fingerprint.isNullOrBlank()) {
                        put("fp", info.fingerprint)
                    }
                },
            )
        val encoded = Base64.encodeToString(
            json.toString().toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )
        return "fcast://r/$encoded"
    }

    fun parseConnectionUrl(rawUrl: String): ConnectionUrlInfo? {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("fcast://r/")) return null
        val b64 = trimmed.removePrefix("fcast://r/").substringBefore('?').substringBefore('#')
        if (b64.isBlank() || b64.length > 8192) return null
        return runCatching {
            val decodedBytes = Base64.decode(b64, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val obj = JSONObject(String(decodedBytes, Charsets.UTF_8))
            val name = obj.optString("name", "FCast Receiver").take(80)
            val addrsArr = obj.optJSONArray("addresses") ?: return null
            val addresses = (0 until minOf(addrsArr.length(), 16))
                .mapNotNull {
                    addrsArr.optString(it)
                        .trim()
                        .filter { ch -> ch.isLetterOrDigit() || ch == '.' || ch == ':' || ch == '-' }
                        .takeIf { s -> s.isNotBlank() && s.length <= 128 }
                }
            if (addresses.isEmpty()) return null
            var port = FCastProtocol.DEFAULT_PORT
            val services = obj.optJSONArray("services")
            if (services != null && services.length() > 0) {
                val svc = services.optJSONObject(0)
                if (svc != null && svc.optInt("port", 0) in 1..65535) {
                    port = svc.getInt("port")
                }
            }
            val txt = obj.optJSONObject("txt")
            val version = txt?.optString("v")?.toIntOrNull() ?: FCastProtocol.PROTOCOL_VERSION
            val fp = txt?.optString("fp")?.takeIf { it.isNotBlank() }
            ConnectionUrlInfo(
                name = name,
                addresses = addresses,
                port = port,
                version = version,
                fingerprint = fp,
            )
        }.getOrNull()
    }
}
