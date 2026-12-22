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
 * Implements standard bottom-up Google FlatBuffers little-endian wire layout matching `docs.fcast.org`
 * (`namespace FCast.V4`):
 *   - `table Packet { payload: Message; }` (slot 0 = uint8 union discriminator, slot 1 = uoffset table)
 *   - `table DeviceInfo { display_name: string; app_name: string; app_version: string; }`
 *   - `table SenderIntroduction { device_info: DeviceInfo (required); }`
 *   - `table ReceiverIntroduction { device_info: DeviceInfo (required); capabilities: ReceiverCapabilities; }`
 *   - `table Load { source: MediaSource (required); }` with `MediaItem`
 *   - `ProgressChanged`, `VolumeChanged`, `PlaybackStateChanged`, `SpeedChanged`, `StopPlayback`
 *
 * NOTE: Heartbeats in FCast v4 use raw opcodes `OP_PING` (12) and `OP_PONG` (13), NOT FlatBuffers packets.
 * Official docs: https://docs.fcast.org
 */
object FCastV4FlatBuf {

    // Official FCast.V4.Message union discriminators (docs.fcast.org)
    const val MSG_NONE: Int = 0
    const val MSG_LOAD: Int = 1
    const val MSG_PROGRESS_CHANGED: Int = 2
    const val MSG_VOLUME_CHANGED: Int = 3
    const val MSG_PLAYBACK_STATE_CHANGED: Int = 4
    const val MSG_SPEED_CHANGED: Int = 5
    const val MSG_SENDER_INTRO: Int = 6
    const val MSG_RECEIVER_INTRO: Int = 7
    const val MSG_STOP_PLAYBACK: Int = 8

    // Official FCast.V4.MediaSource union discriminators
    const val MEDIA_SOURCE_NONE: Int = 0
    const val MEDIA_SOURCE_SINGLE: Int = 1
    const val MEDIA_SOURCE_QUEUE: Int = 2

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

    // ==================== Spec-Aligned FCast.V4 FlatBuffers Encoders ====================

    /** Encodes `SenderIntroduction { device_info: DeviceInfo(display_name, app_name, app_version) }`. */
    fun encodeSenderIntroduction(
        displayName: String,
        appName: String = "RC",
        appVersion: String = "1.0",
    ): ByteArray {
        val b = FbBuilder()
        val devInfo = buildDeviceInfo(b, displayName, appName, appVersion)
        val intro = b.table(slotCount = 1) {
            addOffset(0, devInfo)
        }
        return finishPacket(b, MSG_SENDER_INTRO, intro)
    }

    /** Encodes `ReceiverIntroduction { device_info: DeviceInfo(...) }`. */
    fun encodeReceiverIntroduction(
        displayName: String,
        appName: String = "RC",
        appVersion: String = "1.0",
    ): ByteArray {
        val b = FbBuilder()
        val devInfo = buildDeviceInfo(b, displayName, appName, appVersion)
        val intro = b.table(slotCount = 2) {
            addOffset(0, devInfo)
        }
        return finishPacket(b, MSG_RECEIVER_INTRO, intro)
    }

    /**
     * Encodes `Load { source: MediaSource.Single(MediaItem { container, source_url, ... }) }`.
     */
    fun encodeLoad(req: FCastProtocol.PlayRequest): ByteArray {
        val b = FbBuilder()
        val containerOff = b.string(req.container.ifBlank { "video/mp4" })
        val urlOff = b.string(req.url ?: "")
        val titleOff = req.title?.takeIf { it.isNotBlank() }?.let { b.string(it) } ?: 0
        val startTimeOff = req.time?.let { sec ->
            b.table(slotCount = 1) { addDouble(0, sec.coerceAtLeast(0.0)) }
        } ?: 0

        // MediaItem:
        // 0: container (string, req), 1: source_url (string, req), 2: start_time (Time),
        // 3: volume (float32), 4: speed (float32), 5: headers, 6: title (string)
        val mediaItem = b.table(slotCount = 7) {
            addOffset(0, containerOff)
            addOffset(1, urlOff)
            if (startTimeOff != 0) addOffset(2, startTimeOff)
            req.volume?.let { addFloat(3, it.coerceIn(0.0, 1.0).toFloat()) }
            req.speed?.let { addFloat(4, it.coerceIn(0.25, 4.0).toFloat()) }
            if (titleOff != 0) addOffset(6, titleOff)
        }

        // Load { source_type: ubyte, source: uoffset }
        val load = b.table(slotCount = 2) {
            addByte(0, MEDIA_SOURCE_SINGLE)
            addOffset(1, mediaItem)
        }
        return finishPacket(b, MSG_LOAD, load)
    }

    /** Encodes `StopPlayback {}`. */
    fun encodeStopPlayback(): ByteArray {
        val b = FbBuilder()
        val stop = b.table(slotCount = 0) {}
        return finishPacket(b, MSG_STOP_PLAYBACK, stop)
    }

    /** Encodes `PlaybackStateChanged { state: ubyte }`. */
    fun encodePlaybackStateChanged(state: Int): ByteArray {
        val b = FbBuilder()
        val msg = b.table(slotCount = 1) {
            addByte(0, state.coerceIn(0, 2))
        }
        return finishPacket(b, MSG_PLAYBACK_STATE_CHANGED, msg)
    }

    /** Encodes `ProgressChanged { time: double, duration: double }`. */
    fun encodeProgressChanged(timeSeconds: Double, durationSeconds: Double = 0.0): ByteArray {
        val b = FbBuilder()
        val msg = b.table(slotCount = 2) {
            addDouble(0, timeSeconds.coerceAtLeast(0.0))
            if (durationSeconds > 0.0) addDouble(1, durationSeconds)
        }
        return finishPacket(b, MSG_PROGRESS_CHANGED, msg)
    }

    /** Encodes `VolumeChanged { volume: double }`. */
    fun encodeVolumeChanged(volume: Double): ByteArray {
        val b = FbBuilder()
        val msg = b.table(slotCount = 1) {
            addDouble(0, volume.coerceIn(0.0, 1.0))
        }
        return finishPacket(b, MSG_VOLUME_CHANGED, msg)
    }

    /** Encodes `SpeedChanged { speed: double }`. */
    fun encodeSpeedChanged(speed: Double): ByteArray {
        val b = FbBuilder()
        val msg = b.table(slotCount = 1) {
            addDouble(0, speed.coerceIn(0.25, 4.0))
        }
        return finishPacket(b, MSG_SPEED_CHANGED, msg)
    }

    /** Convenience wrapper for tests & generic message dispatch using the real FCast.V4 union layout. */
    fun encodeFlatBufMessage(msgType: Int, jsonPayload: String = "{}"): ByteArray {
        val obj = runCatching { JSONObject(jsonPayload) }.getOrElse { JSONObject() }
        return when (msgType) {
            MSG_SENDER_INTRO -> encodeSenderIntroduction(
                displayName = obj.optString("displayName", "RC"),
                appName = obj.optString("appName", "RC"),
            )
            MSG_RECEIVER_INTRO -> encodeReceiverIntroduction(
                displayName = obj.optString("displayName", "RC-Receiver"),
                appName = obj.optString("appName", "RC"),
            )
            MSG_LOAD -> encodeLoad(
                FCastProtocol.parsePlayRequest(jsonPayload)
                    ?: FCastProtocol.PlayRequest(container = "video/mp4", url = "")
            )
            MSG_PROGRESS_CHANGED -> encodeProgressChanged(
                timeSeconds = obj.optDouble("time", 0.0),
                durationSeconds = obj.optDouble("duration", 0.0),
            )
            MSG_VOLUME_CHANGED -> encodeVolumeChanged(obj.optDouble("volume", 1.0))
            MSG_PLAYBACK_STATE_CHANGED -> encodePlaybackStateChanged(obj.optInt("state", FCastProtocol.STATE_IDLE))
            MSG_SPEED_CHANGED -> encodeSpeedChanged(obj.optDouble("speed", 1.0))
            MSG_STOP_PLAYBACK -> encodeStopPlayback()
            else -> finishPacket(FbBuilder(), msgType, 0)
        }
    }

    private fun buildDeviceInfo(
        b: FbBuilder,
        displayName: String,
        appName: String,
        appVersion: String,
    ): Int {
        val dn = b.string(displayName.ifBlank { "RC" })
        val an = b.string(appName.ifBlank { "RC" })
        val av = b.string(appVersion.ifBlank { "1.0" })
        return b.table(slotCount = 3) {
            addOffset(0, dn)
            addOffset(1, an)
            addOffset(2, av)
        }
    }

    private fun finishPacket(b: FbBuilder, msgType: Int, payloadTableOff: Int): ByteArray {
        val packet = b.table(slotCount = 2) {
            addByte(0, msgType)
            if (payloadTableOff != 0) addOffset(1, payloadTableOff)
        }
        return b.finish(packet)
    }

    // ==================== Spec-Aligned FCast.V4 FlatBuffers Decoder ====================

    /**
     * Decodes a FlatBuffers `FCast.V4.Packet` binary payload into a typed [V4Message] with
     * JSON-normalized fields matching [FCastProtocol] parsers.
     */
    fun decodeFlatBufMessage(bytes: ByteArray): V4Message? {
        if (bytes.size < 12) return null
        return runCatching {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val rootPos = buf.getInt(0)
            if (rootPos < 4 || rootPos + 4 > bytes.size) return null
            val rootVt = vtableOf(buf, rootPos) ?: return null
            val msgType = readByteField(buf, rootPos, rootVt, 0) ?: return null
            val msgPos = readTableField(buf, rootPos, rootVt, 1)

            val json = if (msgPos == null) {
                "{}"
            } else when (msgType) {
                MSG_SENDER_INTRO, MSG_RECEIVER_INTRO -> {
                    val vt = vtableOf(buf, msgPos)
                    val devPos = if (vt != null) readTableField(buf, msgPos, vt, 0) else null
                    val dvt = devPos?.let { vtableOf(buf, it) }
                    val dn = if (devPos != null && dvt != null) readStringField(buf, devPos, dvt, 0) else null
                    val an = if (devPos != null && dvt != null) readStringField(buf, devPos, dvt, 1) else null
                    val av = if (devPos != null && dvt != null) readStringField(buf, devPos, dvt, 2) else null
                    JSONObject().apply {
                        if (dn != null) put("displayName", dn)
                        if (an != null) put("appName", an)
                        if (av != null) put("appVersion", av)
                    }.toString()
                }
                MSG_LOAD -> {
                    val vt = vtableOf(buf, msgPos)
                    val srcType = if (vt != null) readByteField(buf, msgPos, vt, 0) else null
                    val itemPos = if (vt != null && srcType == MEDIA_SOURCE_SINGLE) readTableField(buf, msgPos, vt, 1) else null
                    val ivt = itemPos?.let { vtableOf(buf, it) }
                    JSONObject().apply {
                        if (itemPos != null && ivt != null) {
                            readStringField(buf, itemPos, ivt, 0)?.let { put("container", it) }
                            readStringField(buf, itemPos, ivt, 1)?.let { put("url", it) }
                            val tPos = readTableField(buf, itemPos, ivt, 2)
                            val tvt = tPos?.let { vtableOf(buf, it) }
                            if (tPos != null && tvt != null) {
                                readDoubleField(buf, tPos, tvt, 0)?.let { put("time", it) }
                            }
                            readFloatField(buf, itemPos, ivt, 3)?.let { put("volume", it.toDouble()) }
                            readFloatField(buf, itemPos, ivt, 4)?.let { put("speed", it.toDouble()) }
                            readStringField(buf, itemPos, ivt, 6)?.let {
                                put("metadata", JSONObject().put("type", 0).put("title", it))
                            }
                        }
                    }.toString()
                }
                MSG_PROGRESS_CHANGED -> {
                    val vt = vtableOf(buf, msgPos)
                    JSONObject().apply {
                        if (vt != null) {
                            readDoubleField(buf, msgPos, vt, 0)?.let { put("time", it) }
                            readDoubleField(buf, msgPos, vt, 1)?.let { put("duration", it) }
                        }
                    }.toString()
                }
                MSG_VOLUME_CHANGED -> {
                    val vt = vtableOf(buf, msgPos)
                    JSONObject().apply {
                        if (vt != null) readDoubleField(buf, msgPos, vt, 0)?.let { put("volume", it) }
                    }.toString()
                }
                MSG_PLAYBACK_STATE_CHANGED -> {
                    val vt = vtableOf(buf, msgPos)
                    JSONObject().apply {
                        if (vt != null) readByteField(buf, msgPos, vt, 0)?.let { put("state", it) }
                    }.toString()
                }
                MSG_SPEED_CHANGED -> {
                    val vt = vtableOf(buf, msgPos)
                    JSONObject().apply {
                        if (vt != null) readDoubleField(buf, msgPos, vt, 0)?.let { put("speed", it) }
                    }.toString()
                }
                else -> "{}"
            }
            V4Message(type = msgType, jsonPayload = json)
        }.getOrNull()
    }

    private fun vtableOf(buf: ByteBuffer, tablePos: Int): Int? {
        if (tablePos < 4 || tablePos + 4 > buf.capacity()) return null
        val vtPos = tablePos - buf.getInt(tablePos)
        if (vtPos < 0 || vtPos + 4 > buf.capacity()) return null
        val vtLen = buf.getShort(vtPos).toInt() and 0xFFFF
        return if (vtLen >= 4 && vtPos + vtLen <= buf.capacity()) vtPos else null
    }

    private fun fieldOffset(buf: ByteBuffer, vtPos: Int, slot: Int): Int {
        val vtLen = buf.getShort(vtPos).toInt() and 0xFFFF
        val entryPos = vtPos + 4 + slot * 2
        if (entryPos + 2 > vtPos + vtLen) return 0
        return buf.getShort(entryPos).toInt() and 0xFFFF
    }

    private fun readByteField(buf: ByteBuffer, tablePos: Int, vtPos: Int, slot: Int): Int? {
        val off = fieldOffset(buf, vtPos, slot)
        if (off == 0 || tablePos + off >= buf.capacity()) return null
        return buf.get(tablePos + off).toInt() and 0xFF
    }

    private fun readFloatField(buf: ByteBuffer, tablePos: Int, vtPos: Int, slot: Int): Float? {
        val off = fieldOffset(buf, vtPos, slot)
        if (off == 0 || tablePos + off + 4 > buf.capacity()) return null
        return buf.getFloat(tablePos + off)
    }

    private fun readDoubleField(buf: ByteBuffer, tablePos: Int, vtPos: Int, slot: Int): Double? {
        val off = fieldOffset(buf, vtPos, slot)
        if (off == 0 || tablePos + off + 8 > buf.capacity()) return null
        return buf.getDouble(tablePos + off)
    }

    private fun readTableField(buf: ByteBuffer, tablePos: Int, vtPos: Int, slot: Int): Int? {
        val off = fieldOffset(buf, vtPos, slot)
        if (off == 0 || tablePos + off + 4 > buf.capacity()) return null
        val refPos = tablePos + off
        val target = refPos + buf.getInt(refPos)
        return if (target in 4 until buf.capacity()) target else null
    }

    private fun readStringField(buf: ByteBuffer, tablePos: Int, vtPos: Int, slot: Int): String? {
        val strPos = readTableField(buf, tablePos, vtPos, slot) ?: return null
        if (strPos + 4 > buf.capacity()) return null
        val len = buf.getInt(strPos)
        if (len < 0 || strPos + 4 + len > buf.capacity()) return null
        val dst = ByteArray(len)
        buf.duplicate().apply { position(strPos + 4); get(dst) }
        return String(dst, Charsets.UTF_8)
    }

    /**
     * Minimal, strict bottom-up FlatBuffers builder producing valid little-endian FlatBuffers
     * with aligned vtables, strings, scalars, and uoffset references.
     */
    private class FbBuilder(initialSize: Int = 256) {
        private var buf = ByteArray(initialSize)
        private var head = initialSize

        private fun ensureSpace(additional: Int) {
            if (head >= additional) return
            var newSize = buf.size
            while (newSize - (buf.size - head) < additional) {
                newSize *= 2
            }
            val next = ByteArray(newSize)
            val used = buf.size - head
            System.arraycopy(buf, head, next, newSize - used, used)
            buf = next
            head = newSize - used
        }

        private fun align(alignment: Int) {
            val used = buf.size - head
            val pad = (alignment - (used % alignment)) % alignment
            if (pad > 0) {
                ensureSpace(pad)
                head -= pad
                for (i in 0 until pad) buf[head + i] = 0
            }
        }

        private fun offset(): Int = buf.size - head

        private fun putByte(v: Int) {
            ensureSpace(1)
            buf[--head] = (v and 0xFF).toByte()
        }

        private fun putShort(v: Int) {
            align(2)
            ensureSpace(2)
            head -= 2
            buf[head] = (v and 0xFF).toByte()
            buf[head + 1] = ((v ushr 8) and 0xFF).toByte()
        }

        private fun putInt(v: Int) {
            align(4)
            ensureSpace(4)
            head -= 4
            buf[head] = (v and 0xFF).toByte()
            buf[head + 1] = ((v ushr 8) and 0xFF).toByte()
            buf[head + 2] = ((v ushr 16) and 0xFF).toByte()
            buf[head + 3] = ((v ushr 24) and 0xFF).toByte()
        }

        private fun putLong(v: Long) {
            align(8)
            ensureSpace(8)
            head -= 8
            for (i in 0 until 8) {
                buf[head + i] = ((v ushr (i * 8)) and 0xFFL).toByte()
            }
        }

        fun string(value: String): Int {
            val raw = value.toByteArray(Charsets.UTF_8)
            val pad = (4 - ((raw.size + 1) % 4)) % 4
            align(4)
            ensureSpace(4 + raw.size + 1 + pad)
            head -= pad
            for (i in 0 until pad) buf[head + i] = 0
            buf[--head] = 0
            head -= raw.size
            System.arraycopy(raw, 0, buf, head, raw.size)
            putInt(raw.size)
            return offset()
        }

        inner class TableScope(private val slotCount: Int) {
            private val entries = mutableListOf<Triple<Int, Int, () -> Unit>>() // (slot, align, writer)
            val offsets = IntArray(slotCount)

            fun addByte(slot: Int, value: Int) {
                entries.add(Triple(slot, 1) { putByte(value) })
            }

            fun addFloat(slot: Int, value: Float) {
                entries.add(Triple(slot, 4) { putInt(java.lang.Float.floatToRawIntBits(value)) })
            }

            fun addDouble(slot: Int, value: Double) {
                entries.add(Triple(slot, 8) { putLong(java.lang.Double.doubleToRawLongBits(value)) })
            }

            fun addOffset(slot: Int, targetOff: Int) {
                entries.add(Triple(slot, 4) {
                    align(4)
                    val uoff = offset() - targetOff + 4
                    putInt(uoff)
                })
            }

            fun build(): Int {
                // Sort largest alignment first for compact alignment inside table object
                val tableStart = offset()
                val sorted = entries.sortedByDescending { it.second }
                for ((slot, _, writeFn) in sorted) {
                    writeFn()
                    offsets[slot] = offset()
                }
                // Reserve soffset to vtable (4 bytes)
                align(4)
                val tableObjectPos = offset() + 4
                val tableSize = tableObjectPos - tableStart
                ensureSpace(4)
                head -= 4

                // Write vtable directly before the table object
                val vtLen = 4 + slotCount * 2
                for (s in slotCount - 1 downTo 0) {
                    val rel = if (offsets[s] == 0) 0 else tableObjectPos - offsets[s]
                    putShort(rel)
                }
                putShort(tableSize)
                putShort(vtLen)
                val vtOff = offset()

                // Patch soffset at tableObjectPos: vtPos = tablePos - soffset, so soffset = vtOff - tableObjectPos (positive)
                val soffsetPos = buf.size - tableObjectPos
                val soffsetVal = vtOff - tableObjectPos
                buf[soffsetPos] = (soffsetVal and 0xFF).toByte()
                buf[soffsetPos + 1] = ((soffsetVal ushr 8) and 0xFF).toByte()
                buf[soffsetPos + 2] = ((soffsetVal ushr 16) and 0xFF).toByte()
                buf[soffsetPos + 3] = ((soffsetVal ushr 24) and 0xFF).toByte()
                return tableObjectPos
            }
        }

        fun table(slotCount: Int, block: TableScope.() -> Unit): Int {
            return TableScope(slotCount).apply(block).build()
        }

        fun finish(rootTableOff: Int): ByteArray {
            align(4)
            val rootRef = offset() - rootTableOff + 4
            putInt(rootRef)
            return buf.copyOfRange(head, buf.size)
        }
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
