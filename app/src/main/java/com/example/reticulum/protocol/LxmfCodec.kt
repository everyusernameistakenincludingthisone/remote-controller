package com.example.reticulum.protocol

import android.util.Base64
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * Official LXMF (Lightweight Extensible Message Format) binary wire codec.
 *
 * Wire format:
 *   destination_hash (16B) + source_hash (16B) + signature (64B) +
 *   msgpack([timestamp: Float64, title: Bytes, content: Bytes, fields: Map<Int, Any?>])
 *
 * Paper message URI format: `lxm://<base64url(wireBytes)>`
 */
object LxmfCodec {

    const val FIELD_EMBEDDED_LXMS = 0x01
    const val FIELD_TELEMETRY = 0x02
    const val FIELD_FILE_ATTACHMENTS = 0x05
    const val FIELD_IMAGE = 0x06
    const val FIELD_AUDIO = 0x07
    const val FIELD_COMMANDS = 0x09

    const val PROP_ANNOUNCE_ASPECT = "lxmf.propagation"
    const val STAMP_COST_CAP_MOBILE = 16
    const val PAPER_URI_PREFIX = "lxm://"
    private const val HASH_LEN = 16
    private const val SIG_LEN = 64

    data class PropagationNodeAnnounce(
        val legacySupport: Boolean = false,
        val timestampSec: Long = System.currentTimeMillis() / 1000L,
        val nodeState: Boolean = true,
        val perTransferLimitKb: Int = 256,
        val perSyncLimitKb: Int = 1024,
        val stampCost: Int = 0,
        val metadata: Map<Any?, Any?> = emptyMap(),
    )

    data class FileAttachment(
        val fileName: String,
        val bytes: ByteArray,
    )

    data class ImageAttachment(
        val extension: String,
        val bytes: ByteArray,
    )

    data class AudioAttachment(
        val mode: Int,
        val bytes: ByteArray,
    )

    data class LxmfMessage(
        val destinationHash: ByteArray,
        val sourceHash: ByteArray,
        val signature: ByteArray = ByteArray(SIG_LEN),
        val timestampSec: Double = System.currentTimeMillis() / 1000.0,
        val title: String = "",
        val content: String = "",
        val fileAttachments: List<FileAttachment> = emptyList(),
        val image: ImageAttachment? = null,
        val audio: AudioAttachment? = null,
        val commands: List<String> = emptyList(),
        val embeddedCount: Int = 0,
        val telemetryBytes: ByteArray? = null,
    )

    fun encode(
        message: LxmfMessage,
        signer: ((ByteArray) -> ByteArray?)? = null,
    ): ByteArray {
        val dest = fitFixed(message.destinationHash, HASH_LEN)
        val src = fitFixed(message.sourceHash, HASH_LEN)

        val fields = linkedMapOf<Any?, Any?>()
        if (message.telemetryBytes != null) {
            fields[FIELD_TELEMETRY] = message.telemetryBytes
        }
        if (message.fileAttachments.isNotEmpty()) {
            fields[FIELD_FILE_ATTACHMENTS] = message.fileAttachments.map { att ->
                listOf(sanitizeFileName(att.fileName), att.bytes)
            }
        }
        message.image?.let { img ->
            val ext = img.extension.lowercase().filter(Char::isLetterOrDigit).ifBlank { "png" }
            fields[FIELD_IMAGE] = listOf(ext, img.bytes)
        }
        message.audio?.let { aud ->
            fields[FIELD_AUDIO] = listOf(aud.mode and 0xFF, aud.bytes)
        }
        if (message.commands.isNotEmpty()) {
            fields[FIELD_COMMANDS] = message.commands.map { it.toByteArray(StandardCharsets.UTF_8) }
        }

        val payloadList = listOf<Any?>(
            message.timestampSec,
            message.title.toByteArray(StandardCharsets.UTF_8),
            message.content.toByteArray(StandardCharsets.UTF_8),
            fields,
        )
        val packedPayload = MsgPackCodec.encode(payloadList)

        val signable = ByteArrayOutputStream(HASH_LEN * 2 + packedPayload.size).apply {
            write(dest)
            write(src)
            write(packedPayload)
        }.toByteArray()

        val sig = fitFixed(signer?.invoke(signable) ?: message.signature, SIG_LEN)
        return ByteArrayOutputStream(HASH_LEN * 2 + SIG_LEN + packedPayload.size).apply {
            write(dest)
            write(src)
            write(sig)
            write(packedPayload)
        }.toByteArray()
    }

    fun decode(raw: ByteArray): LxmfMessage? = runCatching {
        if (raw.size < HASH_LEN * 2 + SIG_LEN + 2) return null
        val dest = raw.copyOfRange(0, HASH_LEN)
        val src = raw.copyOfRange(HASH_LEN, HASH_LEN * 2)
        val sig = raw.copyOfRange(HASH_LEN * 2, HASH_LEN * 2 + SIG_LEN)
        val packedPayload = raw.copyOfRange(HASH_LEN * 2 + SIG_LEN, raw.size)

        val list = MsgPackCodec.decode(packedPayload) as? List<*> ?: return null
        if (list.size < 4) return null

        val ts = (list[0] as? Number)?.toDouble() ?: (System.currentTimeMillis() / 1000.0)
        val title = asUtf8String(list[1])
        val content = asUtf8String(list[2])
        val rawFields = list[3] as? Map<*, *> ?: emptyMap<Any?, Any?>()

        val files = mutableListOf<FileAttachment>()
        (rawFields[FIELD_FILE_ATTACHMENTS] as? List<*>)?.forEach { entry ->
            val pair = entry as? List<*>
            if (pair != null && pair.size >= 2) {
                val safeName = sanitizeFileName(asUtf8String(pair[0]))
                val bytes = pair[1] as? ByteArray
                if (bytes != null) files += FileAttachment(safeName, bytes)
            }
        }

        val img = (rawFields[FIELD_IMAGE] as? List<*>)?.let { pair ->
            if (pair.size >= 2 && pair[1] is ByteArray) {
                ImageAttachment(asUtf8String(pair[0]).ifBlank { "png" }, pair[1] as ByteArray)
            } else null
        }

        val aud = (rawFields[FIELD_AUDIO] as? List<*>)?.let { pair ->
            if (pair.size >= 2 && pair[1] is ByteArray) {
                AudioAttachment((pair[0] as? Number)?.toInt() ?: 0, pair[1] as ByteArray)
            } else null
        }

        val cmds = (rawFields[FIELD_COMMANDS] as? List<*>)?.map { asUtf8String(it) }?.filter { it.isNotBlank() }.orEmpty()
        val embeddedCount = (rawFields[FIELD_EMBEDDED_LXMS] as? List<*>)?.size ?: 0
        val telemetry = rawFields[FIELD_TELEMETRY] as? ByteArray

        LxmfMessage(
            destinationHash = dest,
            sourceHash = src,
            signature = sig,
            timestampSec = ts,
            title = title,
            content = content,
            fileAttachments = files,
            image = img,
            audio = aud,
            commands = cmds,
            embeddedCount = embeddedCount,
            telemetryBytes = telemetry,
        )
    }.getOrNull()

    fun encodePaperUri(message: LxmfMessage, signer: ((ByteArray) -> ByteArray?)? = null): String {
        val wire = encode(message, signer)
        val b64 = Base64.encodeToString(wire, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        return "$PAPER_URI_PREFIX$b64"
    }

    fun decodePaperUri(uri: String): LxmfMessage? {
        val trimmed = uri.trim()
        if (!trimmed.startsWith(PAPER_URI_PREFIX, ignoreCase = true)) return null
        val b64 = trimmed.substring(PAPER_URI_PREFIX.length).trim()
        if (b64.isEmpty()) return null
        val bytes = runCatching {
            Base64.decode(b64, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        }.getOrNull() ?: return null
        return decode(bytes)
    }

    /** Encodes canonical 7-element LXMF propagation node announce_data. */
    fun encodePropagationAnnounce(ann: PropagationNodeAnnounce): ByteArray =
        MsgPackCodec.encode(
            listOf<Any?>(
                ann.legacySupport,
                ann.timestampSec,
                ann.nodeState,
                ann.perTransferLimitKb,
                ann.perSyncLimitKb,
                listOf(ann.stampCost.coerceIn(0, STAMP_COST_CAP_MOBILE), 0, 0),
                ann.metadata,
            ),
        )

    /** Decodes canonical 7-element LXMF propagation node announce_data. */
    fun decodePropagationAnnounce(appData: ByteArray): PropagationNodeAnnounce? = runCatching {
        val list = MsgPackCodec.decode(appData) as? List<*> ?: return null
        if (list.size < 6) return null
        val legacy = list[0] as? Boolean ?: return null
        val ts = (list[1] as? Number)?.toLong() ?: (System.currentTimeMillis() / 1000L)
        val state = list[2] as? Boolean ?: false
        val perTransfer = ((list[3] as? Number)?.toInt() ?: 256).coerceAtLeast(1)
        val perSync = ((list[4] as? Number)?.toInt() ?: 1024).coerceAtLeast(perTransfer)
        val costRaw = list[5]
        val stampCost = when (costRaw) {
            is Number -> costRaw.toInt()
            is List<*> -> (costRaw.firstOrNull() as? Number)?.toInt() ?: 0
            else -> 0
        }.coerceIn(0, STAMP_COST_CAP_MOBILE)
        val meta = (list.getOrNull(6) as? Map<*, *>)?.entries?.associate { it.key to it.value }.orEmpty()
        PropagationNodeAnnounce(legacy, ts, state, perTransfer, perSync, stampCost, meta)
    }.getOrNull()

    /**
     * Extracts a human-readable node name from canonical LXMF propagation announce metadata
     * (`PN_META_NAME = 0x01`, or string keys `"name"`, `"display_name"`, `"n"`).
     */
    fun extractPropagationNodeName(ann: PropagationNodeAnnounce): String? {
        val meta = ann.metadata
        if (meta.isEmpty()) return null
        val candidates = listOf<Any?>(
            meta[1],
            meta[1L],
            meta["name"],
            meta["display_name"],
            meta["n"],
            meta.entries.firstOrNull { (k, _) ->
                val ks = asUtf8String(k).lowercase()
                ks == "name" || ks == "display_name" || ks == "n"
            }?.value,
        )
        return candidates.asSequence()
            .map { asUtf8String(it).trim() }
            .firstOrNull { it.isNotEmpty() }
            ?.take(64)
    }

    /** Computes a lightweight bounded SHA-256 leading-zero-bit LXMF propagation stamp nonce. */
    fun generateStampNonce(messageBytes: ByteArray, requiredBits: Int, maxIterations: Int = 100_000): ByteArray? {
        val target = requiredBits.coerceIn(0, STAMP_COST_CAP_MOBILE)
        if (target == 0) return ByteArray(0)
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val nonce = ByteArray(8)
        for (i in 0 until maxIterations) {
            for (b in 0..3) nonce[b] = ((i ushr (b * 8)) and 0xFF).toByte()
            md.reset()
            md.update(messageBytes)
            val digest = md.digest(nonce)
            if (hasLeadingZeroBits(digest, target)) return nonce.copyOf()
        }
        return null
    }

    fun hasLeadingZeroBits(digest: ByteArray, bits: Int): Boolean {
        var remaining = bits
        for (byte in digest) {
            val u = byte.toInt() and 0xFF
            if (remaining >= 8) {
                if (u != 0) return false
                remaining -= 8
            } else {
                val mask = (0xFF shl (8 - remaining)) and 0xFF
                return (u and mask) == 0
            }
        }
        return true
    }

    /** Prevents path-traversal attacks from incoming `FIELD_FILE_ATTACHMENTS` filenames. */
    fun sanitizeFileName(raw: String): String {
        val base = raw.replace('\\', '/').substringAfterLast('/').trim()
        val cleaned = base.replace(Regex("""[^A-Za-z0-9._\- ]"""), "_").trim('.', ' ')
        return cleaned.ifBlank { "attachment.bin" }.take(120)
    }

    private fun asUtf8String(value: Any?): String = when (value) {
        is ByteArray -> String(value, StandardCharsets.UTF_8)
        is String -> value
        else -> ""
    }

    private fun fitFixed(src: ByteArray, size: Int): ByteArray =
        if (src.size == size) src else if (src.size > size) src.copyOfRange(0, size) else ByteArray(size).also { src.copyInto(it) }
}
