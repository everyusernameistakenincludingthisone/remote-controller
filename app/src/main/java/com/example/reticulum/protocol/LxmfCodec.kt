package com.example.reticulum.protocol

import com.example.util.Base64Codec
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
    const val FIELD_TELEMETRY_STREAM = 0x03
    const val FIELD_ICON_APPEARANCE = 0x04
    const val FIELD_FILE_ATTACHMENTS = 0x05
    const val FIELD_IMAGE = 0x06
    const val FIELD_AUDIO = 0x07
    const val FIELD_THREAD = 0x08
    const val FIELD_COMMANDS = 0x09
    const val FIELD_GROUP = 0x0B
    const val FIELD_RESULTS = 0x0A
    const val FIELD_TICKET = 0x0C
    const val FIELD_EVENT = 0x0D
    const val FIELD_RNR_REFS = 0x0E
    const val FIELD_RENDERER = 0x0F
    const val FIELD_REACTION = 0x40
    const val FIELD_NON_SPECIFIC = 0xFE
    const val FIELD_DEBUG = 0xFF

    // LXMF `FIELD_REACTION` (`0x40`) integer map keys
    const val REACTION_TO = 0x00
    const val REACTION_CONTENT = 0x01

    // Sideband/LXMF canonical `FIELD_COMMANDS` (`0x09`) command IDs
    const val CMD_TELEMETRY_REQUEST = 0x01

    // LXMF `FIELD_AUDIO` (`0x07`) mode bytes
    const val AM_CODEC2_450PWB = 0x01
    const val AM_CODEC2_450 = 0x02
    const val AM_CODEC2_700C = 0x03
    const val AM_CODEC2_1200 = 0x04
    const val AM_CODEC2_1300 = 0x05
    const val AM_CODEC2_1400 = 0x06
    const val AM_CODEC2_1600 = 0x07
    const val AM_CODEC2_2400 = 0x08
    const val AM_CODEC2_3200 = 0x09
    const val AM_OPUS_OGG = 0x10
    const val AM_OPUS_LBW = 0x11
    const val AM_OPUS_MBW = 0x12
    const val AM_OPUS_PTT = 0x13
    const val AM_OPUS_RT_HDX = 0x14
    const val AM_OPUS_RT_FDX = 0x15

    // LXMF 0.9+ Propagation Node announce metadata keys (`PN_META_*`)
    const val PN_META_VERSION = 0x00
    const val PN_META_NAME = 0x01
    const val PN_META_SYNC_STRATUM = 0x02
    const val PN_META_SYNC_THROTTLE = 0x03
    const val PN_META_AUTH_BAND = 0x04
    const val PN_META_UTIL_PRESSURE = 0x05
    const val PN_META_CUSTOM = 0xFF

    // LXMF Propagation Node `/get` and `/offer` error codes (`LXMPeer.py`)
    const val PN_ERROR_NO_IDENTITY = 0xF0
    const val PN_ERROR_NO_ACCESS = 0xF1
    const val PN_ERROR_INVALID_KEY = 0xF3
    const val PN_ERROR_INVALID_DATA = 0xF4
    const val PN_ERROR_INVALID_STAMP = 0xF5
    const val PN_ERROR_THROTTLED = 0xF6
    const val PN_ERROR_NOT_FOUND = 0xFD
    const val PN_ERROR_TIMEOUT = 0xFE

    const val RENDERER_PLAIN = 0x00
    const val RENDERER_MICRON = 0x01
    const val RENDERER_MARKDOWN = 0x02
    const val RENDERER_BBCODE = 0x03

    data class PropagationNodeMeta(
        val name: String? = null,
        val version: String? = null,
        val syncStratum: Int? = null,
        val utilPressure: Float? = null,
        val syncThrottle: Long? = null,
        val authBand: Int? = null,
    )

    const val PROP_ANNOUNCE_ASPECT = "lxmf.propagation"
    const val STAMP_COST_CAP_MOBILE = 16
    const val STAMP_COST_DISPLAY_MAX = 32
    const val PAPER_URI_PREFIX = "lxm://"
    private const val HASH_LEN = 16
    private const val SIG_LEN = 64
    private val FILE_NAME_SANITIZE_REGEX = Regex("""[^A-Za-z0-9._\- ]""")

    data class PropagationStampCosts(
        val targetCost: Int = 0,
        val flexibility: Int = 0,
        val peeringCost: Int = 0,
    ) {
        val exceedsMobileCap: Boolean get() = targetCost > STAMP_COST_CAP_MOBILE
    }

    data class PropagationNodeAnnounce(
        val legacySupport: Boolean = false,
        val timestampSec: Long = System.currentTimeMillis() / 1000L,
        val nodeState: Boolean = true,
        val perTransferLimitKb: Int = 256,
        val perSyncLimitKb: Int = 1024,
        val stampCost: Int = 0,
        val metadata: Map<Any?, Any?> = emptyMap(),
        val stampFlexibility: Int = 0,
        val peeringCost: Int = 0,
    ) {
        val exceedsMobileCap: Boolean get() = stampCost > STAMP_COST_CAP_MOBILE
    }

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

    data class IconAppearance(
        val iconName: String,
        val fgColor: ByteArray,
        val bgColor: ByteArray,
    )

    data class LxmfReaction(
        val targetMessageHash: ByteArray,
        val content: String,
    )

    data class RawTelemetryStreamEntry(
        val peerHash: ByteArray,
        val timestampSec: Long,
        val telemetryBytes: ByteArray,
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
        val structuredCommands: List<Map<Any?, Any?>> = emptyList(),
        val resultsCount: Int = 0,
        val results: List<String> = emptyList(),
        val hasEvent: Boolean = false,
        val embeddedCount: Int = 0,
        val telemetryBytes: ByteArray? = null,
        val telemetryStreamCount: Int = 0,
        val telemetryStreamEntries: List<RawTelemetryStreamEntry> = emptyList(),
        val iconAppearance: IconAppearance? = null,
        val reaction: LxmfReaction? = null,
        val stamp: ByteArray? = null,
        val threadId: ByteArray? = null,
        val groupId: ByteArray? = null,
        val ticketExpiresAtSec: Long? = null,
        val ticketBytes: ByteArray? = null,
        val renderer: Int? = null,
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
        message.iconAppearance?.let { icon ->
            if (icon.iconName.isNotBlank()) {
                fields[FIELD_ICON_APPEARANCE] = listOf(
                    icon.iconName.take(32),
                    fitFixed(icon.fgColor, 3),
                    fitFixed(icon.bgColor, 3),
                )
            }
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
        if (message.structuredCommands.isNotEmpty() || message.commands.isNotEmpty()) {
            val encodedCmds = mutableListOf<Any?>()
            encodedCmds.addAll(message.structuredCommands)
            encodedCmds.addAll(message.commands.map { it.toByteArray(StandardCharsets.UTF_8) })
            fields[FIELD_COMMANDS] = encodedCmds
        }
        message.threadId?.takeIf { it.isNotEmpty() }?.let { fields[FIELD_THREAD] = it }
        message.groupId?.takeIf { it.isNotEmpty() }?.let { fields[FIELD_GROUP] = it }
        if (message.ticketExpiresAtSec != null && message.ticketBytes != null && message.ticketBytes.isNotEmpty()) {
            fields[FIELD_TICKET] = listOf(message.ticketExpiresAtSec, message.ticketBytes)
        }
        message.reaction?.let { rx ->
            if (rx.targetMessageHash.size == 32 && rx.content.isNotBlank()) {
                fields[FIELD_REACTION] = linkedMapOf<Any?, Any?>(
                    REACTION_TO to rx.targetMessageHash,
                    REACTION_CONTENT to rx.content.trim().take(32).toByteArray(StandardCharsets.UTF_8),
                )
            }
        }
        message.renderer?.let { fields[FIELD_RENDERER] = it and 0xFF }

        val payloadList = buildList<Any?> {
            add(message.timestampSec)
            add(message.title.toByteArray(StandardCharsets.UTF_8))
            add(message.content.toByteArray(StandardCharsets.UTF_8))
            add(fields)
            message.stamp?.takeIf { it.isNotEmpty() }?.let { add(it) }
        }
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

        val rawCmds = rawFields[FIELD_COMMANDS] as? List<*>
        val cmds = rawCmds?.mapNotNull { entry ->
            when (entry) {
                is ByteArray, is String -> asUtf8String(entry).takeIf { it.isNotBlank() }
                else -> null
            }
        }.orEmpty()
        val structuredCmds = rawCmds?.mapNotNull { entry ->
            (entry as? Map<*, *>)?.entries?.associate { it.key to it.value }
        }.orEmpty()
        val rawResults = rawFields[FIELD_RESULTS] as? List<*>
        val resultsCount = rawResults?.size ?: 0
        val results = rawResults?.take(32)?.mapNotNull { entry ->
            when (entry) {
                is ByteArray, is String -> asUtf8String(entry).trim().takeIf { it.isNotEmpty() }
                is Map<*, *> -> entry.entries.joinToString(", ") { (k, v) -> "${k}:${formatResultAtom(v)}" }.takeIf { it.isNotEmpty() }
                is Number, is Boolean -> entry.toString()
                else -> null
            }
        }.orEmpty()
        val hasEvent = rawFields.containsKey(FIELD_EVENT)
        val embeddedCount = (rawFields[FIELD_EMBEDDED_LXMS] as? List<*>)?.size ?: 0
        val telemetry = rawFields[FIELD_TELEMETRY] as? ByteArray
        val rawStream = rawFields[FIELD_TELEMETRY_STREAM] as? List<*>
        val telemetryStreamCount = rawStream?.size ?: 0
        val telemetryStreamEntries = rawStream?.take(64)?.mapNotNull { item ->
            val tuple = item as? List<*> ?: return@mapNotNull null
            val peer = tuple.getOrNull(0) as? ByteArray ?: return@mapNotNull null
            val entryTs = (tuple.getOrNull(1) as? Number)?.toLong() ?: 0L
            val bytes = tuple.getOrNull(2) as? ByteArray ?: return@mapNotNull null
            if (peer.size == HASH_LEN && bytes.isNotEmpty()) {
                RawTelemetryStreamEntry(peer, entryTs, bytes)
            } else null
        }.orEmpty()
        val iconAppearance = (rawFields[FIELD_ICON_APPEARANCE] as? List<*>)?.let { ic ->
            if (ic.size >= 3) {
                val iconName = asUtf8String(ic[0]).trim().take(32)
                val fg = ic[1] as? ByteArray
                val bg = ic[2] as? ByteArray
                if (iconName.isNotEmpty() && fg != null && bg != null && fg.size == 3 && bg.size == 3) {
                    IconAppearance(iconName, fg, bg)
                } else null
            } else null
        }
        val reaction = (rawFields[FIELD_REACTION] as? Map<*, *>)?.let { rx ->
            val target = (rx[REACTION_TO] ?: rx[REACTION_TO.toLong()]) as? ByteArray
            val body = asUtf8String(rx[REACTION_CONTENT] ?: rx[REACTION_CONTENT.toLong()]).trim().take(32)
            if (target != null && target.size == 32 && body.isNotEmpty()) {
                LxmfReaction(target, body)
            } else null
        }

        val stamp = list.getOrNull(4) as? ByteArray
        val threadId = rawFields[FIELD_THREAD] as? ByteArray
        val groupId = rawFields[FIELD_GROUP] as? ByteArray
        val ticketList = rawFields[FIELD_TICKET] as? List<*>
        val ticketExpires = (ticketList?.getOrNull(0) as? Number)?.toLong()
        val ticketBytes = ticketList?.getOrNull(1) as? ByteArray
        val renderer = (rawFields[FIELD_RENDERER] as? Number)?.toInt()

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
            structuredCommands = structuredCmds,
            resultsCount = resultsCount,
            results = results,
            hasEvent = hasEvent,
            embeddedCount = embeddedCount,
            telemetryBytes = telemetry,
            telemetryStreamCount = telemetryStreamCount,
            telemetryStreamEntries = telemetryStreamEntries,
            iconAppearance = iconAppearance,
            reaction = reaction,
            stamp = stamp,
            threadId = threadId,
            groupId = groupId,
            ticketExpiresAtSec = ticketExpires,
            ticketBytes = ticketBytes,
            renderer = renderer,
        )
    }.getOrNull()

    fun encodePaperUri(message: LxmfMessage, signer: ((ByteArray) -> ByteArray?)? = null): String {
        val wire = encode(message, signer)
        return "$PAPER_URI_PREFIX${Base64Codec.encodeUrlNoPadding(wire)}"
    }

    fun decodePaperUri(uri: String): LxmfMessage? {
        val trimmed = uri.trim()
        if (!trimmed.startsWith(PAPER_URI_PREFIX, ignoreCase = true)) return null
        val b64 = trimmed.substring(PAPER_URI_PREFIX.length)
        if (b64.isBlank()) return null
        val bytes = runCatching { Base64Codec.decodeUrl(b64) }.getOrNull() ?: return null
        return decode(bytes)
    }

    /** Encodes canonical 7-element LXMF propagation node announce_data (`[cost, flexibility, peering_cost]`). */
    fun encodePropagationAnnounce(ann: PropagationNodeAnnounce): ByteArray =
        MsgPackCodec.encode(
            listOf<Any?>(
                ann.legacySupport,
                ann.timestampSec,
                ann.nodeState,
                ann.perTransferLimitKb,
                ann.perSyncLimitKb,
                listOf(
                    ann.stampCost.coerceIn(0, STAMP_COST_DISPLAY_MAX),
                    ann.stampFlexibility.coerceIn(0, STAMP_COST_DISPLAY_MAX),
                    ann.peeringCost.coerceIn(0, STAMP_COST_DISPLAY_MAX),
                ),
                ann.metadata,
            ),
        )

    /** Decodes canonical 7-element LXMF propagation node announce_data without hiding costs > mobile cap. */
    fun decodePropagationAnnounce(appData: ByteArray): PropagationNodeAnnounce? = runCatching {
        val list = MsgPackCodec.decode(appData) as? List<*> ?: return null
        if (list.size < 6) return null
        val legacy = list[0] as? Boolean ?: return null
        val ts = (list[1] as? Number)?.toLong() ?: (System.currentTimeMillis() / 1000L)
        val state = list[2] as? Boolean ?: false
        val perTransfer = ((list[3] as? Number)?.toInt() ?: 256).coerceAtLeast(1)
        val perSync = ((list[4] as? Number)?.toInt() ?: 1024).coerceAtLeast(perTransfer)
        val costRaw = list[5]
        val costs = when (costRaw) {
            is Number -> PropagationStampCosts(costRaw.toInt().coerceIn(0, STAMP_COST_DISPLAY_MAX))
            is List<*> -> PropagationStampCosts(
                targetCost = ((costRaw.getOrNull(0) as? Number)?.toInt() ?: 0).coerceIn(0, STAMP_COST_DISPLAY_MAX),
                flexibility = ((costRaw.getOrNull(1) as? Number)?.toInt() ?: 0).coerceIn(0, STAMP_COST_DISPLAY_MAX),
                peeringCost = ((costRaw.getOrNull(2) as? Number)?.toInt() ?: 0).coerceIn(0, STAMP_COST_DISPLAY_MAX),
            )
            else -> PropagationStampCosts()
        }
        val meta = (list.getOrNull(6) as? Map<*, *>)?.entries?.associate { it.key to it.value }.orEmpty()
        PropagationNodeAnnounce(
            legacySupport = legacy,
            timestampSec = ts,
            nodeState = state,
            perTransferLimitKb = perTransfer,
            perSyncLimitKb = perSync,
            stampCost = costs.targetCost,
            metadata = meta,
            stampFlexibility = costs.flexibility,
            peeringCost = costs.peeringCost,
        )
    }.getOrNull()

    /**
     * Extracts a human-readable node name from canonical LXMF propagation announce metadata
     * (`PN_META_NAME = 0x01`, or string keys `"name"`, `"display_name"`, `"n"`).
     */
    fun extractPropagationNodeName(ann: PropagationNodeAnnounce): String? {
        val meta = ann.metadata
        if (meta.isEmpty()) return null
        val candidates = listOf<Any?>(
            meta[PN_META_NAME],
            meta[PN_META_NAME.toLong()],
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

    /** Extracts LXMF 0.9+ `PN_META_*` version, sync stratum, utilization pressure, throttle, and auth band. */
    fun extractPropagationNodeMeta(ann: PropagationNodeAnnounce): PropagationNodeMeta {
        val meta = ann.metadata
        if (meta.isEmpty()) return PropagationNodeMeta()
        val versionRaw = meta[PN_META_VERSION] ?: meta[PN_META_VERSION.toLong()] ?: meta["version"]
        val version = asUtf8String(versionRaw).trim().takeIf { it.isNotEmpty() }?.take(32)
        val stratum = ((meta[PN_META_SYNC_STRATUM] ?: meta[PN_META_SYNC_STRATUM.toLong()]) as? Number)?.toInt()
        val throttle = ((meta[PN_META_SYNC_THROTTLE] ?: meta[PN_META_SYNC_THROTTLE.toLong()]) as? Number)?.toLong()
        val authBand = ((meta[PN_META_AUTH_BAND] ?: meta[PN_META_AUTH_BAND.toLong()]) as? Number)?.toInt()
        val pressure = ((meta[PN_META_UTIL_PRESSURE] ?: meta[PN_META_UTIL_PRESSURE.toLong()]) as? Number)?.toFloat()
        return PropagationNodeMeta(
            name = extractPropagationNodeName(ann),
            version = version,
            syncStratum = stratum,
            utilPressure = pressure,
            syncThrottle = throttle,
            authBand = authBand,
        )
    }

    /** Returns `(label, extension)` for canonical LXMF `FIELD_AUDIO` (`0x07`) mode bytes. */
    fun audioModeInfo(mode: Int): Pair<String, String> = when (mode and 0xFF) {
        AM_CODEC2_450PWB -> "codec2_450pwb" to "c2"
        AM_CODEC2_450 -> "codec2_450" to "c2"
        AM_CODEC2_700C -> "codec2_700c" to "c2"
        AM_CODEC2_1200 -> "codec2_1200" to "c2"
        AM_CODEC2_1300 -> "codec2_1300" to "c2"
        AM_CODEC2_1400 -> "codec2_1400" to "c2"
        AM_CODEC2_1600 -> "codec2_1600" to "c2"
        AM_CODEC2_2400 -> "codec2_2400" to "c2"
        AM_CODEC2_3200 -> "codec2_3200" to "c2"
        AM_OPUS_OGG -> "opus_ogg" to "ogg"
        AM_OPUS_LBW -> "opus_lbw" to "opus"
        AM_OPUS_MBW -> "opus_mbw" to "opus"
        AM_OPUS_PTT -> "opus_ptt" to "opus"
        AM_OPUS_RT_HDX -> "opus_hdx" to "opus"
        AM_OPUS_RT_FDX -> "opus_fdx" to "opus"
        else -> "audio" to "bin"
    }

    /** Human-readable explanation for canonical LXMF Propagation Node (`LXMPeer.py`) error codes. */
    fun describePropagationError(code: Int): String? = when (code and 0xFF) {
        PN_ERROR_NO_IDENTITY -> "Identity required on link"
        PN_ERROR_NO_ACCESS -> "Access denied by node"
        PN_ERROR_INVALID_KEY -> "Invalid peering key"
        PN_ERROR_INVALID_DATA -> "Malformed request payload"
        PN_ERROR_INVALID_STAMP -> "Invalid or insufficient stamp"
        PN_ERROR_THROTTLED -> "Node throttled — retry later"
        PN_ERROR_NOT_FOUND -> "Requested item not found"
        PN_ERROR_TIMEOUT -> "Propagation request timed out"
        else -> null
    }

    /** Per LXMF spec, unknown `FIELD_RENDERER` bytes fall back to `RENDERER_PLAIN` (`0x00`). */
    fun normalizeRenderer(raw: Int?): Int = when (raw) {
        RENDERER_MICRON, RENDERER_MARKDOWN, RENDERER_BBCODE -> raw
        else -> RENDERER_PLAIN
    }

    fun rendererLabel(raw: Int?): String? = when (normalizeRenderer(raw)) {
        RENDERER_MICRON -> "Micron"
        RENDERER_MARKDOWN -> "Markdown"
        RENDERER_BBCODE -> "BBCode"
        else -> null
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

    /** Verifies whether `SHA-256(messageBytes || nonce)` meets the required leading zero bits. */
    fun validateStampNonce(messageBytes: ByteArray, nonce: ByteArray, requiredBits: Int): Boolean {
        val target = requiredBits.coerceIn(0, STAMP_COST_DISPLAY_MAX)
        if (target == 0) return true
        val md = java.security.MessageDigest.getInstance("SHA-256")
        md.update(messageBytes)
        return hasLeadingZeroBits(md.digest(nonce), target)
    }

    /** Computes the canonical LXMF message ID: `SHA-256(destination_hash + source_hash + packed_payload)`. */
    fun computeMessageId(destHash: ByteArray, sourceHash: ByteArray, packedPayload: ByteArray): ByteArray {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        md.update(fitFixed(destHash, HASH_LEN))
        md.update(fitFixed(sourceHash, HASH_LEN))
        md.update(packedPayload)
        return md.digest()
    }

    /** Computes canonical LXMF message ID directly from encoded wire bytes, or `null` if truncated. */
    fun computeMessageIdFromWire(wireBytes: ByteArray): ByteArray? {
        val payloadStart = HASH_LEN * 2 + SIG_LEN
        if (wireBytes.size <= payloadStart) return null
        val md = java.security.MessageDigest.getInstance("SHA-256")
        md.update(wireBytes, 0, HASH_LEN * 2)
        md.update(wireBytes, payloadStart, wireBytes.size - payloadStart)
        return md.digest()
    }

    /** Returns true when encoded wire bytes exceed a single Reticulum encrypted packet MDU (383B). */
    fun exceedsSinglePacketMdu(wireBytes: ByteArray): Boolean = wireBytes.size > RnsPacketCodec.ENCRYPTED_MDU

    /** Prevents path-traversal attacks from incoming `FIELD_FILE_ATTACHMENTS` filenames. */
    fun sanitizeFileName(raw: String): String {
        val base = raw.replace('\\', '/').substringAfterLast('/').trim()
        val cleaned = base.replace(FILE_NAME_SANITIZE_REGEX, "_").trim('.', ' ')
        return cleaned.ifBlank { "attachment.bin" }.take(120)
    }

    /** Canonical Sideband/LXMF telemetry request command entry for `FIELD_COMMANDS` (`0x09`). */
    fun buildTelemetryRequestCommand(
        timebaseSec: Long = 0L,
        isCollectorRequest: Boolean = true,
    ): Map<Any?, Any?> = linkedMapOf<Any?, Any?>(
        CMD_TELEMETRY_REQUEST to listOf(timebaseSec.coerceAtLeast(0L), isCollectorRequest),
    )

    private fun formatResultAtom(value: Any?): String = when (value) {
        is ByteArray -> String(value, StandardCharsets.UTF_8).take(48)
        is String -> value.take(48)
        is Number, is Boolean -> value.toString()
        else -> ""
    }

    private fun asUtf8String(value: Any?): String = when (value) {
        is ByteArray -> String(value, StandardCharsets.UTF_8)
        is String -> value
        else -> ""
    }

    private fun fitFixed(src: ByteArray, size: Int): ByteArray =
        if (src.size == size) src else if (src.size > size) src.copyOfRange(0, size) else ByteArray(size).also { src.copyInto(it) }
}
