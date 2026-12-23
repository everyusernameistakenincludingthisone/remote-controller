package com.example.protocol

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Pure-Kotlin BitTorrent wire & tracker protocol codec implementing:
 * - BEP 3: 68-byte Peer Handshake + Peer Wire framing (ids 0..9, keep-alive)
 * - BEP 9: `ut_metadata` extension (`request`=0, `data`=1, `reject`=2) + 16 KiB reassembly & SHA-1 verify
 * - BEP 10: Extension Protocol (`id=20`, handshake `ext_id=0`, reserved bit byte 5 `0x10`)
 * - BEP 15: UDP Tracker Protocol (`connect`, `announce`, `error`, magic `0x41727101980`)
 */
object BitTorrentWireProtocol {

    const val PROTOCOL_NAME = "BitTorrent protocol"
    const val HANDSHAKE_LEN = 68
    const val MAX_FRAME_LEN = 2 * 1024 * 1024 // 2 MiB hard cap against OOM
    const val BLOCK_SIZE = 16 * 1024          // Standard 16 KiB request/metadata block
    const val MAX_METADATA_BYTES = 4 * 1024 * 1024

    // BEP 3 message IDs
    const val MSG_CHOKE = 0
    const val MSG_UNCHOKE = 1
    const val MSG_INTERESTED = 2
    const val MSG_NOT_INTERESTED = 3
    const val MSG_HAVE = 4
    const val MSG_BITFIELD = 5
    const val MSG_REQUEST = 6
    const val MSG_PIECE = 7
    const val MSG_CANCEL = 8
    const val MSG_PORT = 9
    const val MSG_EXTENDED = 20 // BEP 10

    // BEP 10 extended handshake & BEP 9 metadata IDs
    const val EXT_HANDSHAKE_ID = 0
    const val LOCAL_UT_METADATA_ID = 1
    const val UT_METADATA_REQUEST = 0L
    const val UT_METADATA_DATA = 1L
    const val UT_METADATA_REJECT = 2L

    // BEP 15 UDP tracker constants
    const val UDP_PROTOCOL_MAGIC = 0x41727101980L
    const val UDP_ACTION_CONNECT = 0
    const val UDP_ACTION_ANNOUNCE = 1
    const val UDP_ACTION_SCRAPE = 2
    const val UDP_ACTION_ERROR = 3

    // ==================== BEP 3 Handshake ====================

    data class Handshake(
        val reserved: ByteArray,
        val infoHash: ByteArray,
        val peerId: ByteArray,
    ) {
        val supportsExtensions: Boolean
            get() = reserved.size == 8 && (reserved[5].toInt() and 0x10) != 0
    }

    fun encodeHandshake(
        infoHash20: ByteArray,
        peerId20: ByteArray,
        enableExtensions: Boolean = true,
    ): ByteArray {
        require(infoHash20.size == 20) { "info_hash must be 20 bytes" }
        require(peerId20.size == 20) { "peer_id must be 20 bytes" }
        val reserved = ByteArray(8)
        if (enableExtensions) reserved[5] = 0x10 // BEP 10 Extension Protocol bit
        val buf = ByteBuffer.allocate(HANDSHAKE_LEN)
        buf.put(PROTOCOL_NAME.length.toByte())
        buf.put(PROTOCOL_NAME.toByteArray(Charsets.US_ASCII))
        buf.put(reserved)
        buf.put(infoHash20)
        buf.put(peerId20)
        return buf.array()
    }

    fun decodeHandshake(bytes: ByteArray): Handshake? {
        if (bytes.size != HANDSHAKE_LEN) return null
        if ((bytes[0].toInt() and 0xFF) != PROTOCOL_NAME.length) return null
        val proto = String(bytes, 1, PROTOCOL_NAME.length, Charsets.US_ASCII)
        if (proto != PROTOCOL_NAME) return null
        val reserved = bytes.copyOfRange(20, 28)
        val infoHash = bytes.copyOfRange(28, 48)
        val peerId = bytes.copyOfRange(48, 68)
        return Handshake(reserved, infoHash, peerId)
    }

    fun readHandshake(input: DataInputStream): Handshake? = runCatching {
        val buf = ByteArray(HANDSHAKE_LEN)
        input.readFully(buf)
        decodeHandshake(buf)
    }.getOrNull()

    // ==================== BEP 3 Peer Wire Framing ====================

    sealed interface PeerMessage {
        data object KeepAlive : PeerMessage
        data object Choke : PeerMessage
        data object Unchoke : PeerMessage
        data object Interested : PeerMessage
        data object NotInterested : PeerMessage
        data class Have(val pieceIndex: Int) : PeerMessage
        data class Bitfield(val bits: ByteArray) : PeerMessage
        data class Request(val index: Int, val begin: Int, val length: Int) : PeerMessage
        data class Piece(val index: Int, val begin: Int, val block: ByteArray) : PeerMessage
        data class Cancel(val index: Int, val begin: Int, val length: Int) : PeerMessage
        data class Port(val listenPort: Int) : PeerMessage
        data class Extended(val extId: Int, val payload: ByteArray) : PeerMessage
        data class Unknown(val id: Int, val payload: ByteArray) : PeerMessage
    }

    fun encodeKeepAlive(): ByteArray = byteArrayOf(0, 0, 0, 0)

    fun encodeSimple(id: Int): ByteArray = byteArrayOf(0, 0, 0, 1, (id and 0xFF).toByte())

    fun encodeHave(pieceIndex: Int): ByteArray {
        require(pieceIndex >= 0)
        return ByteBuffer.allocate(9).order(ByteOrder.BIG_ENDIAN)
            .putInt(5)
            .put(MSG_HAVE.toByte())
            .putInt(pieceIndex)
            .array()
    }

    fun encodeRequest(index: Int, begin: Int, length: Int): ByteArray {
        require(index >= 0 && begin >= 0 && length in 1..(128 * 1024))
        return ByteBuffer.allocate(17).order(ByteOrder.BIG_ENDIAN)
            .putInt(13)
            .put(MSG_REQUEST.toByte())
            .putInt(index)
            .putInt(begin)
            .putInt(length)
            .array()
    }

    fun encodeCancel(index: Int, begin: Int, length: Int): ByteArray {
        require(index >= 0 && begin >= 0 && length in 1..(128 * 1024))
        return ByteBuffer.allocate(17).order(ByteOrder.BIG_ENDIAN)
            .putInt(13)
            .put(MSG_CANCEL.toByte())
            .putInt(index)
            .putInt(begin)
            .putInt(length)
            .array()
    }

    fun encodePiece(index: Int, begin: Int, block: ByteArray): ByteArray {
        require(index >= 0 && begin >= 0 && block.size <= MAX_FRAME_LEN - 9)
        return ByteBuffer.allocate(13 + block.size).order(ByteOrder.BIG_ENDIAN)
            .putInt(9 + block.size)
            .put(MSG_PIECE.toByte())
            .putInt(index)
            .putInt(begin)
            .put(block)
            .array()
    }

    fun encodePort(listenPort: Int): ByteArray {
        require(listenPort in 1..65535)
        return ByteBuffer.allocate(7).order(ByteOrder.BIG_ENDIAN)
            .putInt(3)
            .put(MSG_PORT.toByte())
            .putShort(listenPort.toShort())
            .array()
    }

    fun encodeExtended(extId: Int, payload: ByteArray): ByteArray {
        require(extId in 0..255 && payload.size <= MAX_FRAME_LEN - 2)
        return ByteBuffer.allocate(6 + payload.size).order(ByteOrder.BIG_ENDIAN)
            .putInt(2 + payload.size)
            .put(MSG_EXTENDED.toByte())
            .put(extId.toByte())
            .put(payload)
            .array()
    }

    fun readPeerMessage(input: DataInputStream): PeerMessage? {
        val len = input.readInt()
        if (len == 0) return PeerMessage.KeepAlive
        if (len < 0 || len > MAX_FRAME_LEN) {
            throw IllegalArgumentException("Invalid peer wire frame length: $len")
        }
        val id = input.readUnsignedByte()
        val bodyLen = len - 1
        val body = if (bodyLen > 0) ByteArray(bodyLen).also { input.readFully(it) } else ByteArray(0)
        return decodePeerMessageBody(id, body)
    }

    fun decodePeerMessageBody(id: Int, body: ByteArray): PeerMessage? = when (id) {
        MSG_CHOKE -> if (body.isEmpty()) PeerMessage.Choke else null
        MSG_UNCHOKE -> if (body.isEmpty()) PeerMessage.Unchoke else null
        MSG_INTERESTED -> if (body.isEmpty()) PeerMessage.Interested else null
        MSG_NOT_INTERESTED -> if (body.isEmpty()) PeerMessage.NotInterested else null
        MSG_HAVE -> if (body.size == 4) {
            val idx = ByteBuffer.wrap(body).order(ByteOrder.BIG_ENDIAN).int
            if (idx >= 0) PeerMessage.Have(idx) else null
        } else null
        MSG_BITFIELD -> PeerMessage.Bitfield(body)
        MSG_REQUEST -> if (body.size == 12) {
            val bb = ByteBuffer.wrap(body).order(ByteOrder.BIG_ENDIAN)
            val idx = bb.int; val begin = bb.int; val length = bb.int
            if (idx >= 0 && begin >= 0 && length > 0) PeerMessage.Request(idx, begin, length) else null
        } else null
        MSG_PIECE -> if (body.size >= 8) {
            val bb = ByteBuffer.wrap(body).order(ByteOrder.BIG_ENDIAN)
            val idx = bb.int; val begin = bb.int
            if (idx >= 0 && begin >= 0) PeerMessage.Piece(idx, begin, body.copyOfRange(8, body.size)) else null
        } else null
        MSG_CANCEL -> if (body.size == 12) {
            val bb = ByteBuffer.wrap(body).order(ByteOrder.BIG_ENDIAN)
            val idx = bb.int; val begin = bb.int; val length = bb.int
            if (idx >= 0 && begin >= 0 && length > 0) PeerMessage.Cancel(idx, begin, length) else null
        } else null
        MSG_PORT -> if (body.size == 2) {
            PeerMessage.Port(ByteBuffer.wrap(body).order(ByteOrder.BIG_ENDIAN).short.toInt() and 0xFFFF)
        } else null
        MSG_EXTENDED -> if (body.isNotEmpty()) {
            PeerMessage.Extended(body[0].toInt() and 0xFF, body.copyOfRange(1, body.size))
        } else null
        else -> PeerMessage.Unknown(id, body)
    }

    // ==================== BEP 10 Extended Handshake & BEP 9 ut_metadata ====================

    data class ExtendedHandshakeInfo(
        val utMetadataId: Int?,
        val metadataSize: Int,
        val clientName: String,
    )

    fun encodeExtendedHandshake(
        utMetadataId: Int = LOCAL_UT_METADATA_ID,
        clientVersion: String = "RC-1.0",
        metadataSize: Int? = null,
    ): ByteArray {
        val mMap = linkedMapOf<String, BencodeAndTorrent.BValue>(
            "ut_metadata" to BencodeAndTorrent.BValue.BInt(utMetadataId.toLong())
        )
        val root = linkedMapOf<String, BencodeAndTorrent.BValue>(
            "m" to BencodeAndTorrent.BValue.BDict(mMap),
            "v" to BencodeAndTorrent.BValue.BBytes(clientVersion.toByteArray(Charsets.UTF_8)),
        )
        if (metadataSize != null && metadataSize in 1..MAX_METADATA_BYTES) {
            root["metadata_size"] = BencodeAndTorrent.BValue.BInt(metadataSize.toLong())
        }
        return encodeExtended(EXT_HANDSHAKE_ID, BencodeAndTorrent.encode(BencodeAndTorrent.BValue.BDict(root)))
    }

    fun decodeExtendedHandshake(payload: ByteArray): ExtendedHandshakeInfo? {
        val dict = runCatching {
            BencodeAndTorrent.decode(payload) as? BencodeAndTorrent.BValue.BDict
        }.getOrNull() ?: return null
        val mDict = dict.entries["m"] as? BencodeAndTorrent.BValue.BDict
        val utMeta = (mDict?.entries?.get("ut_metadata") as? BencodeAndTorrent.BValue.BInt)?.value?.toInt()
            ?.takeIf { it in 1..255 }
        val metaSize = (dict.entries["metadata_size"] as? BencodeAndTorrent.BValue.BInt)?.value?.toInt()
            ?.takeIf { it in 0..MAX_METADATA_BYTES } ?: 0
        val client = (dict.entries["v"] as? BencodeAndTorrent.BValue.BBytes)?.asUtf8().orEmpty()
        return ExtendedHandshakeInfo(utMeta, metaSize, client)
    }

    fun encodeUtMetadataRequest(peerUtMetadataId: Int, pieceIndex: Int): ByteArray {
        require(peerUtMetadataId in 1..255 && pieceIndex >= 0)
        val dict = BencodeAndTorrent.BValue.BDict(
            mapOf(
                "msg_type" to BencodeAndTorrent.BValue.BInt(UT_METADATA_REQUEST),
                "piece" to BencodeAndTorrent.BValue.BInt(pieceIndex.toLong()),
            )
        )
        return encodeExtended(peerUtMetadataId, BencodeAndTorrent.encode(dict))
    }

    fun encodeUtMetadataData(
        extId: Int,
        pieceIndex: Int,
        totalSize: Int,
        data: ByteArray,
    ): ByteArray {
        require(extId in 1..255 && pieceIndex >= 0 && totalSize in 1..MAX_METADATA_BYTES)
        val header = BencodeAndTorrent.encode(
            BencodeAndTorrent.BValue.BDict(
                mapOf(
                    "msg_type" to BencodeAndTorrent.BValue.BInt(UT_METADATA_DATA),
                    "piece" to BencodeAndTorrent.BValue.BInt(pieceIndex.toLong()),
                    "total_size" to BencodeAndTorrent.BValue.BInt(totalSize.toLong()),
                )
            )
        )
        return encodeExtended(extId, header + data)
    }

    sealed interface UtMetadataMessage {
        data class Request(val piece: Int) : UtMetadataMessage
        data class Data(val piece: Int, val totalSize: Int, val bytes: ByteArray) : UtMetadataMessage
        data class Reject(val piece: Int) : UtMetadataMessage
    }

    fun decodeUtMetadataMessage(payload: ByteArray): UtMetadataMessage? {
        val (value, consumed) = runCatching { BencodeAndTorrent.decodePrefix(payload) }.getOrNull() ?: return null
        val dict = value as? BencodeAndTorrent.BValue.BDict ?: return null
        val msgType = (dict.entries["msg_type"] as? BencodeAndTorrent.BValue.BInt)?.value ?: return null
        val piece = (dict.entries["piece"] as? BencodeAndTorrent.BValue.BInt)?.value?.toInt() ?: return null
        if (piece < 0) return null
        return when (msgType) {
            UT_METADATA_REQUEST -> UtMetadataMessage.Request(piece)
            UT_METADATA_REJECT -> UtMetadataMessage.Reject(piece)
            UT_METADATA_DATA -> {
                val totalSize = (dict.entries["total_size"] as? BencodeAndTorrent.BValue.BInt)?.value?.toInt()
                    ?: return null
                if (totalSize !in 1..MAX_METADATA_BYTES) return null
                val slice = payload.copyOfRange(consumed, payload.size)
                if (slice.size > BLOCK_SIZE) return null
                UtMetadataMessage.Data(piece, totalSize, slice)
            }
            else -> null
        }
    }

    /** Assembles BEP 9 16 KiB metadata pieces and validates SHA-1 against the expected info-hash. */
    class MetadataAssembler(private val expectedInfoHash20: ByteArray, val totalSize: Int) {
        init {
            require(expectedInfoHash20.size == 20)
            require(totalSize in 1..MAX_METADATA_BYTES)
        }
        val pieceCount: Int = (totalSize + BLOCK_SIZE - 1) / BLOCK_SIZE
        private val pieces = arrayOfNulls<ByteArray>(pieceCount)

        fun addPiece(index: Int, data: ByteArray): Boolean {
            if (index !in 0 until pieceCount) return false
            val expectedLen = if (index == pieceCount - 1) totalSize - index * BLOCK_SIZE else BLOCK_SIZE
            if (data.size != expectedLen) return false
            pieces[index] = data
            return true
        }

        fun isComplete(): Boolean = pieces.all { it != null }

        fun verifyAndBuild(): ByteArray? {
            if (!isComplete()) return null
            val out = ByteArrayOutputStream(totalSize)
            pieces.forEach { out.write(it ?: return null) }
            val raw = out.toByteArray()
            val sha1 = MessageDigest.getInstance("SHA-1").digest(raw)
            return if (sha1.contentEquals(expectedInfoHash20)) raw else null
        }
    }

    // ==================== BEP 15 UDP Tracker Protocol ====================

    data class UdpConnectReply(val transactionId: Int, val connectionId: Long)

    data class UdpAnnounceReply(
        val transactionId: Int,
        val intervalSec: Int,
        val leechers: Int,
        val seeders: Int,
        val peers: List<String>,
    )

    fun encodeUdpConnectRequest(transactionId: Int): ByteArray =
        ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
            .putLong(UDP_PROTOCOL_MAGIC)
            .putInt(UDP_ACTION_CONNECT)
            .putInt(transactionId)
            .array()

    fun decodeUdpConnectReply(bytes: ByteArray, expectedTxId: Int): UdpConnectReply? {
        if (bytes.size < 16) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val action = bb.int
        val txId = bb.int
        if (action != UDP_ACTION_CONNECT || txId != expectedTxId) return null
        return UdpConnectReply(txId, bb.long)
    }

    fun encodeUdpAnnounceRequest(
        connectionId: Long,
        transactionId: Int,
        infoHash20: ByteArray,
        peerId20: ByteArray,
        downloaded: Long = 0L,
        left: Long = 1L,
        uploaded: Long = 0L,
        event: Int = 2, // 0=none, 1=completed, 2=started, 3=stopped
        ipAddress: Int = 0,
        key: Int = 0,
        numWant: Int = 50,
        port: Int = 6881,
    ): ByteArray {
        require(infoHash20.size == 20 && peerId20.size == 20)
        return ByteBuffer.allocate(98).order(ByteOrder.BIG_ENDIAN)
            .putLong(connectionId)
            .putInt(UDP_ACTION_ANNOUNCE)
            .putInt(transactionId)
            .put(infoHash20)
            .put(peerId20)
            .putLong(downloaded)
            .putLong(left)
            .putLong(uploaded)
            .putInt(event)
            .putInt(ipAddress)
            .putInt(key)
            .putInt(numWant)
            .putShort(port.coerceIn(1, 65535).toShort())
            .array()
    }

    fun decodeUdpAnnounceReply(bytes: ByteArray, expectedTxId: Int): UdpAnnounceReply? {
        if (bytes.size < 20) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val action = bb.int
        val txId = bb.int
        if (action != UDP_ACTION_ANNOUNCE || txId != expectedTxId) return null
        val interval = bb.int
        val leechers = bb.int
        val seeders = bb.int
        val peerBytes = bytes.copyOfRange(20, bytes.size)
        return UdpAnnounceReply(
            transactionId = txId,
            intervalSec = interval,
            leechers = leechers,
            seeders = seeders,
            peers = BencodeAndTorrent.parseCompactIpv4Peers(peerBytes),
        )
    }

    fun decodeUdpErrorReply(bytes: ByteArray, expectedTxId: Int): String? {
        if (bytes.size < 8) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val action = bb.int
        val txId = bb.int
        if (action != UDP_ACTION_ERROR || txId != expectedTxId) return null
        return String(bytes, 8, bytes.size - 8, Charsets.UTF_8).trim()
    }

    // ==================== SHA-1 Piece & Bitfield Helpers ====================

    fun hasPieceInBitfield(bitfield: ByteArray, pieceIndex: Int): Boolean {
        if (pieceIndex < 0) return false
        val byteIdx = pieceIndex ushr 3
        if (byteIdx >= bitfield.size) return false
        val bitMask = 0x80 ushr (pieceIndex and 7)
        return (bitfield[byteIdx].toInt() and bitMask) != 0
    }

    fun verifyPieceSha1(pieceData: ByteArray, expectedSha120: ByteArray): Boolean {
        if (expectedSha120.size != 20) return false
        return MessageDigest.getInstance("SHA-1").digest(pieceData).contentEquals(expectedSha120)
    }
}
