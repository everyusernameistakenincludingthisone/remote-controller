package com.example.transport

import android.content.Context
import com.example.protocol.BencodeAndTorrent
import com.example.protocol.BitTorrentWireProtocol
import com.example.protocol.I2cpClient
import com.example.security.AppSecurityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.SecureRandom
import java.util.Locale

/**
 * Pure-Kotlin clearnet BitTorrent transport client implementing:
 * - BEP 15 UDP tracker `connect` -> `announce`
 * - BEP 3 + BEP 10 + BEP 9 TCP peer metadata fetch (`ut_metadata`) with SHA-1 verification
 * - Sequential BEP 3 piece download with per-piece SHA-1 checks and strict storage containment
 *
 * SECURITY: Every network entrypoint checks [i2pOnlyMode] and rejects `.i2p` hosts so clearnet
 * BitTorrent can NEVER leak traffic when I2P-Only Mode is active or touch I2P trackers.
 */
object BitTorrentClient {

    private val rng = SecureRandom()

    fun generatePeerId(): ByteArray {
        val out = ByteArray(20)
        val prefix = "-RC0100-".toByteArray(Charsets.US_ASCII)
        System.arraycopy(prefix, 0, out, 0, prefix.size)
        val suffix = ByteArray(20 - prefix.size)
        rng.nextBytes(suffix)
        System.arraycopy(suffix, 0, out, prefix.size, suffix.size)
        return out
    }

    /**
     * Performs a real BEP 15 UDP tracker `connect` -> `announce`.
     * Hard-blocked if [i2pOnlyMode] is true or tracker host is `.i2p`.
     */
    suspend fun announceUdpTracker(
        trackerUrl: String,
        infoHashHex: String,
        peerId20: ByteArray = generatePeerId(),
        i2pOnlyMode: Boolean,
        timeoutMs: Int = 5_000,
    ): I2cpClient.TrackerAnnounceResult = withContext(Dispatchers.IO) {
        if (i2pOnlyMode) {
            return@withContext I2cpClient.TrackerAnnounceResult(
                ok = false,
                trackerUrl = trackerUrl,
                peers = emptyList(),
                error = "Blocked: Clearnet UDP BitTorrent is disabled in I2P-Only Mode.",
            )
        }
        val uri = runCatching { URI(trackerUrl.trim()) }.getOrNull()
        val scheme = uri?.scheme?.lowercase(Locale.US)
        val host = uri?.host?.takeIf { it.isNotBlank() }
        val port = uri?.port?.takeIf { it in 1..65535 } ?: 80
        if (scheme != "udp" || host == null) {
            return@withContext I2cpClient.TrackerAnnounceResult(
                ok = false,
                trackerUrl = trackerUrl,
                peers = emptyList(),
                error = "Invalid BEP 15 UDP tracker URL",
            )
        }
        if (AppSecurityManager.isI2pHost(host)) {
            return@withContext I2cpClient.TrackerAnnounceResult(
                ok = false,
                trackerUrl = trackerUrl,
                peers = emptyList(),
                error = "Use the I2P Torrent tab for .i2p trackers.",
            )
        }
        val cleanHash = infoHashHex.trim().lowercase(Locale.US)
        if (cleanHash.length != 40 || !cleanHash.all { it in '0'..'9' || it in 'a'..'f' }) {
            return@withContext I2cpClient.TrackerAnnounceResult(
                ok = false,
                trackerUrl = trackerUrl,
                peers = emptyList(),
                error = "Invalid 40-char SHA-1 info-hash",
            )
        }
        val infoHash = BencodeAndTorrent.hexToBytes(cleanHash)

        runCatching {
            DatagramSocket().use { sock ->
                sock.soTimeout = timeoutMs
                val remote = InetSocketAddress(host, port)

                // Step 1: BEP 15 connect
                val txConnect = rng.nextInt()
                val connectReq = BitTorrentWireProtocol.encodeUdpConnectRequest(txConnect)
                sock.send(DatagramPacket(connectReq, connectReq.size, remote))

                val replyBuf = ByteArray(2048)
                val connectPkt = DatagramPacket(replyBuf, replyBuf.size)
                sock.receive(connectPkt)
                val connectBytes = connectPkt.data.copyOfRange(connectPkt.offset, connectPkt.offset + connectPkt.length)
                BitTorrentWireProtocol.decodeUdpErrorReply(connectBytes, txConnect)?.let { err ->
                    return@runCatching I2cpClient.TrackerAnnounceResult(false, trackerUrl, emptyList(), error = err)
                }
                val connReply = BitTorrentWireProtocol.decodeUdpConnectReply(connectBytes, txConnect)
                    ?: return@runCatching I2cpClient.TrackerAnnounceResult(
                        false, trackerUrl, emptyList(), error = "Invalid BEP 15 connect reply",
                    )

                // Step 2: BEP 15 announce
                val txAnnounce = rng.nextInt()
                val announceReq = BitTorrentWireProtocol.encodeUdpAnnounceRequest(
                    connectionId = connReply.connectionId,
                    transactionId = txAnnounce,
                    infoHash20 = infoHash,
                    peerId20 = peerId20,
                    key = rng.nextInt(),
                )
                sock.send(DatagramPacket(announceReq, announceReq.size, remote))

                val announcePkt = DatagramPacket(replyBuf, replyBuf.size)
                sock.receive(announcePkt)
                val announceBytes = announcePkt.data.copyOfRange(
                    announcePkt.offset,
                    announcePkt.offset + announcePkt.length,
                )
                BitTorrentWireProtocol.decodeUdpErrorReply(announceBytes, txAnnounce)?.let { err ->
                    return@runCatching I2cpClient.TrackerAnnounceResult(false, trackerUrl, emptyList(), error = err)
                }
                val ann = BitTorrentWireProtocol.decodeUdpAnnounceReply(announceBytes, txAnnounce)
                    ?: return@runCatching I2cpClient.TrackerAnnounceResult(
                        false, trackerUrl, emptyList(), error = "Invalid BEP 15 announce reply",
                    )

                I2cpClient.TrackerAnnounceResult(
                    ok = true,
                    trackerUrl = trackerUrl,
                    peers = ann.peers.distinct(),
                    intervalSec = ann.intervalSec,
                    completeSeeders = ann.seeders,
                    incompleteLeechers = ann.leechers,
                )
            }
        }.getOrElse { err ->
            I2cpClient.TrackerAnnounceResult(
                ok = false,
                trackerUrl = trackerUrl,
                peers = emptyList(),
                error = "UDP tracker error: ${err.message ?: "timeout"}",
            )
        }
    }

    /**
     * Fetches the raw bencoded `info` dictionary from a clearnet peer using BEP 3 + BEP 10 + BEP 9
     * (`ut_metadata`) and verifies its SHA-1 equals [infoHashHex].
     */
    suspend fun fetchMetadataFromPeer(
        peerHost: String,
        peerPort: Int,
        infoHashHex: String,
        i2pOnlyMode: Boolean,
        timeoutMs: Int = 8_000,
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            require(!i2pOnlyMode) { "Blocked: Clearnet BitTorrent disabled in I2P-Only Mode." }
            require(!AppSecurityManager.isI2pHost(peerHost)) { "Refusing clearnet TCP to .i2p host" }
            require(peerPort in 1..65535) { "Invalid peer port" }
            val infoHash = BencodeAndTorrent.hexToBytes(infoHashHex)
            require(infoHash.size == 20) { "Expected 20-byte SHA-1 info-hash" }
            val peerId = generatePeerId()

            Socket().use { sock ->
                sock.connect(InetSocketAddress(peerHost, peerPort), timeoutMs)
                sock.soTimeout = timeoutMs
                val out = sock.getOutputStream()
                val input = DataInputStream(sock.getInputStream())

                out.write(BitTorrentWireProtocol.encodeHandshake(infoHash, peerId, enableExtensions = true))
                out.flush()

                val remoteHs = BitTorrentWireProtocol.readHandshake(input)
                    ?: error("Peer closed or sent invalid BEP 3 handshake")
                require(remoteHs.infoHash.contentEquals(infoHash)) { "Peer info_hash mismatch" }
                require(remoteHs.supportsExtensions) { "Peer does not support BEP 10 extensions" }

                out.write(BitTorrentWireProtocol.encodeExtendedHandshake())
                out.flush()

                var assembler: BitTorrentWireProtocol.MetadataAssembler? = null
                var remoteUtMetaId = -1
                val deadline = System.currentTimeMillis() + timeoutMs * 2

                while (System.currentTimeMillis() < deadline) {
                    val msg = BitTorrentWireProtocol.readPeerMessage(input) ?: break
                    if (msg is BitTorrentWireProtocol.PeerMessage.Extended) {
                        if (msg.extId == BitTorrentWireProtocol.EXT_HANDSHAKE_ID) {
                            val ext = BitTorrentWireProtocol.decodeExtendedHandshake(msg.payload)
                                ?: error("Invalid BEP 10 extended handshake")
                            remoteUtMetaId = ext.utMetadataId ?: error("Peer lacks ut_metadata")
                            require(ext.metadataSize > 0) { "Peer reported empty metadata_size" }
                            assembler = BitTorrentWireProtocol.MetadataAssembler(infoHash, ext.metadataSize)
                            for (p in 0 until assembler.pieceCount) {
                                out.write(BitTorrentWireProtocol.encodeUtMetadataRequest(remoteUtMetaId, p))
                            }
                            out.flush()
                        } else if (msg.extId == BitTorrentWireProtocol.LOCAL_UT_METADATA_ID && assembler != null) {
                            when (val um = BitTorrentWireProtocol.decodeUtMetadataMessage(msg.payload)) {
                                is BitTorrentWireProtocol.UtMetadataMessage.Data -> {
                                    assembler.addPiece(um.piece, um.bytes)
                                    val built = assembler.verifyAndBuild()
                                    if (built != null) return@runCatching built
                                    if (assembler.isComplete()) error("Metadata SHA-1 verification failed")
                                }
                                is BitTorrentWireProtocol.UtMetadataMessage.Reject -> {
                                    error("Peer rejected metadata piece ${um.piece}")
                                }
                                else -> Unit
                            }
                        }
                    }
                }
                error("Timed out waiting for BEP 9 ut_metadata")
            }
        }
    }

    /**
     * Downloads a single piece from a clearnet peer using sequential 16 KiB BEP 3 requests and
     * verifies the SHA-1 hash before returning bytes.
     */
    suspend fun fetchVerifiedPieceFromPeer(
        peerHost: String,
        peerPort: Int,
        infoHashHex: String,
        pieceIndex: Int,
        pieceLength: Int,
        expectedSha120: ByteArray,
        i2pOnlyMode: Boolean,
        timeoutMs: Int = 10_000,
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            require(!i2pOnlyMode) { "Blocked: Clearnet BitTorrent disabled in I2P-Only Mode." }
            require(!AppSecurityManager.isI2pHost(peerHost)) { "Refusing clearnet TCP to .i2p host" }
            require(pieceIndex >= 0 && pieceLength in 1..BitTorrentWireProtocol.MAX_FRAME_LEN)
            require(expectedSha120.size == 20)
            val infoHash = BencodeAndTorrent.hexToBytes(infoHashHex)
            require(infoHash.size == 20)

            Socket().use { sock ->
                sock.connect(InetSocketAddress(peerHost, peerPort), timeoutMs)
                sock.soTimeout = timeoutMs
                val out = sock.getOutputStream()
                val input = DataInputStream(sock.getInputStream())

                out.write(BitTorrentWireProtocol.encodeHandshake(infoHash, generatePeerId(), enableExtensions = true))
                out.write(BitTorrentWireProtocol.encodeSimple(BitTorrentWireProtocol.MSG_INTERESTED))
                out.flush()

                val hs = BitTorrentWireProtocol.readHandshake(input) ?: error("Invalid handshake")
                require(hs.infoHash.contentEquals(infoHash)) { "Peer info_hash mismatch" }

                val pieceBuf = ByteArray(pieceLength)
                val received = BooleanArray(pieceLength)
                var requested = false
                var receivedBytes = 0
                val deadline = System.currentTimeMillis() + timeoutMs * 3

                while (System.currentTimeMillis() < deadline && receivedBytes < pieceLength) {
                    val msg = BitTorrentWireProtocol.readPeerMessage(input) ?: break
                    when (msg) {
                        is BitTorrentWireProtocol.PeerMessage.Bitfield -> {
                            if (!BitTorrentWireProtocol.hasPieceInBitfield(msg.bits, pieceIndex)) {
                                error("Peer does not advertise piece $pieceIndex")
                            }
                        }
                        is BitTorrentWireProtocol.PeerMessage.Unchoke -> {
                            if (!requested) {
                                var offset = 0
                                while (offset < pieceLength) {
                                    val len = minOf(BitTorrentWireProtocol.BLOCK_SIZE, pieceLength - offset)
                                    out.write(BitTorrentWireProtocol.encodeRequest(pieceIndex, offset, len))
                                    offset += len
                                }
                                out.flush()
                                requested = true
                            }
                        }
                        is BitTorrentWireProtocol.PeerMessage.Piece -> {
                            if (msg.index == pieceIndex && msg.begin >= 0 && msg.begin <= pieceLength && msg.block.size <= pieceLength - msg.begin) {
                                System.arraycopy(msg.block, 0, pieceBuf, msg.begin, msg.block.size)
                                for (i in msg.begin until (msg.begin + msg.block.size)) {
                                    if (!received[i]) {
                                        received[i] = true
                                        receivedBytes++
                                    }
                                }
                            }
                        }
                        is BitTorrentWireProtocol.PeerMessage.Choke -> requested = false
                        else -> Unit
                    }
                }
                require(receivedBytes == pieceLength) { "Incomplete piece ($receivedBytes/$pieceLength)" }
                require(BitTorrentWireProtocol.verifyPieceSha1(pieceBuf, expectedSha120)) {
                    "Piece $pieceIndex SHA-1 verification failed"
                }
                pieceBuf
            }
        }
    }

    /**
     * Resolves a torrent output file strictly inside `context.filesDir/bt_downloads/<hash>/`
     * with canonical-path containment verification so malicious names can never escape.
     */
    fun safeOutputFile(context: Context, infoHashHex: String, relativePath: String): File {
        val cleanHash = infoHashHex.lowercase(Locale.US).filter { it in '0'..'9' || it in 'a'..'f' }.take(64)
            .ifBlank { error("Invalid torrent hash for storage directory") }
        val baseDir = File(context.filesDir, "bt_downloads/$cleanHash").apply { mkdirs() }
        val segments = relativePath.split('/').filter { it.isNotBlank() }.map {
            BencodeAndTorrent.sanitizePathSegment(it)
        }
        require(segments.isNotEmpty()) { "Empty relative output path" }
        val target = File(baseDir, segments.joinToString(File.separator))
        val canonicalBase = baseDir.canonicalPath + File.separator
        require(target.canonicalPath.startsWith(canonicalBase)) {
            "Path traversal blocked for '$relativePath'"
        }
        target.parentFile?.mkdirs()
        return target
    }
}
