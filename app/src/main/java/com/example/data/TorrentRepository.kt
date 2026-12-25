package com.example.data

import android.content.Context
import com.example.protocol.BencodeAndTorrent
import com.example.security.AppSecurityManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class TorrentNetwork {
    BITTORRENT_CLEARNET,
    I2P_ANONYMOUS,
}

data class TorrentEntry(
    val id: String,
    val network: TorrentNetwork,
    val name: String,
    val infoHashV1Hex: String? = null,
    val infoHashV2Hex: String? = null,
    val magnetUri: String,
    val trackers: List<String> = emptyList(),
    val totalSizeBytes: Long = 0L,
    val fileNames: List<String> = emptyList(),
    val streamSequential: Boolean = true,
    val paused: Boolean = false,
    val lastPeersCount: Int = 0,
    val lastSeedersCount: Int = 0,
    val lastStatus: String = "Queued",
    val addedAtMs: Long = System.currentTimeMillis(),
) {
    val primaryHash: String get() = infoHashV1Hex ?: infoHashV2Hex ?: id
    val isHybrid: Boolean get() = infoHashV1Hex != null && infoHashV2Hex != null
}

/**
 * Strictly separated persistence repository for:
 * - Normal clearnet BitTorrent (`bt_torrents_v1.json`)
 * - Anonymous I2P Torrent via external i2pd / I2P Java (`i2p_torrents_v1.json`)
 *
 * Clearnet and I2P torrents never share storage, trackers, or announce paths.
 */
class TorrentRepository(
    context: Context,
    private val btFile: File = File(context.filesDir, "bt_torrents_v1.json"),
    private val i2pFile: File = File(context.filesDir, "i2p_torrents_v1.json"),
) {
    private val lock = Any()

    private val _btTorrents = MutableStateFlow<List<TorrentEntry>>(emptyList())
    val btTorrents: StateFlow<List<TorrentEntry>> = _btTorrents.asStateFlow()

    private val _i2pTorrents = MutableStateFlow<List<TorrentEntry>>(emptyList())
    val i2pTorrents: StateFlow<List<TorrentEntry>> = _i2pTorrents.asStateFlow()

    init {
        loadAll()
    }

    private fun loadAll() {
        synchronized(lock) {
            _btTorrents.value = readFile(btFile, TorrentNetwork.BITTORRENT_CLEARNET)
            _i2pTorrents.value = readFile(i2pFile, TorrentNetwork.I2P_ANONYMOUS)
        }
    }

    private fun readFile(file: File, network: TorrentNetwork): List<TorrentEntry> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            parseArray(root.optJSONArray("torrents"), network)
        }.getOrDefault(emptyList())
    }

    private fun writeFileLocked(file: File, list: List<TorrentEntry>) {
        runCatching {
            val root = JSONObject()
                .put("version", SCHEMA_VERSION)
                .put("torrents", toJsonArray(list))
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    fun addMagnet(
        rawMagnet: String,
        network: TorrentNetwork,
        i2pOnlyMode: Boolean,
    ): Result<TorrentEntry> = runCatching {
        if (network == TorrentNetwork.BITTORRENT_CLEARNET && i2pOnlyMode) {
            throw SecurityException("BitTorrent is completely disabled while I2P-Only Mode is ON.")
        }
        val parsed = BencodeAndTorrent.parseMagnetUri(rawMagnet).getOrThrow()
        val filteredTrackers = filterTrackersForNetwork(
            trackers = parsed.trackers,
            network = network,
            rejectMessage = "Rejected: I2P Torrent only allows .i2p / .b32.i2p trackers.",
        )
        val entry = TorrentEntry(
            id = UUID.randomUUID().toString().take(12),
            network = network,
            name = parsed.displayName,
            infoHashV1Hex = parsed.infoHashV1Hex,
            infoHashV2Hex = parsed.infoHashV2Hex,
            magnetUri = BencodeAndTorrent.buildMagnetUri(
                parsed.infoHashV1Hex,
                parsed.infoHashV2Hex,
                parsed.displayName,
                filteredTrackers,
            ),
            trackers = filteredTrackers,
            totalSizeBytes = parsed.exactLengthBytes,
            lastStatus = if (network == TorrentNetwork.I2P_ANONYMOUS) "Ready (I2CP/Proxy)" else "Ready (BEP 3/52)",
        )
        upsert(entry)
        entry
    }

    fun addTorrentBytes(
        bytes: ByteArray,
        network: TorrentNetwork,
        i2pOnlyMode: Boolean,
    ): Result<TorrentEntry> = runCatching {
        if (network == TorrentNetwork.BITTORRENT_CLEARNET && i2pOnlyMode) {
            throw SecurityException("BitTorrent is completely disabled while I2P-Only Mode is ON.")
        }
        val meta = BencodeAndTorrent.parseTorrentBytes(bytes).getOrThrow()
        val filteredTrackers = filterTrackersForNetwork(
            trackers = meta.trackers,
            network = network,
            rejectMessage = "Rejected: .torrent contains only clearnet trackers; I2P requires .i2p / .b32.i2p.",
        )
        val entry = TorrentEntry(
            id = UUID.randomUUID().toString().take(12),
            network = network,
            name = meta.name,
            infoHashV1Hex = meta.infoHashV1Hex,
            infoHashV2Hex = meta.infoHashV2Hex,
            magnetUri = BencodeAndTorrent.buildMagnetUri(
                meta.infoHashV1Hex,
                meta.infoHashV2Hex,
                meta.name,
                filteredTrackers,
            ),
            trackers = filteredTrackers,
            totalSizeBytes = meta.totalSizeBytes,
            fileNames = meta.files.take(50).map { it.path },
            lastStatus = buildString {
                append(if (meta.isHybrid) "Hybrid v1+v2" else if (meta.metaVersion >= 2) "BEP 52 v2" else "BEP 3 v1")
                if (meta.pieceCount > 0) append(" • ${meta.pieceCount} pieces")
            },
        )
        upsert(entry)
        entry
    }

    private fun filterTrackersForNetwork(
        trackers: List<String>,
        network: TorrentNetwork,
        rejectMessage: String?,
    ): List<String> = if (network == TorrentNetwork.I2P_ANONYMOUS) {
        val onlyI2p = trackers.filter { AppSecurityManager.isI2pTrackerUrl(it) }
        if (rejectMessage != null && trackers.isNotEmpty() && onlyI2p.isEmpty()) {
            throw SecurityException(rejectMessage)
        }
        onlyI2p
    } else {
        trackers.filter { !AppSecurityManager.isI2pTrackerUrl(it) }
    }

    fun upsert(entry: TorrentEntry) {
        synchronized(lock) {
            val targetFlow = if (entry.network == TorrentNetwork.I2P_ANONYMOUS) _i2pTorrents else _btTorrents
            val targetFile = if (entry.network == TorrentNetwork.I2P_ANONYMOUS) i2pFile else btFile
            val current = targetFlow.value.toMutableList()
            val idx = current.indexOfFirst {
                it.id == entry.id || (it.primaryHash.isNotBlank() && it.primaryHash == entry.primaryHash)
            }
            if (idx >= 0) current[idx] = entry else current.add(0, entry)
            targetFlow.value = current
            writeFileLocked(targetFile, current)
        }
    }

    fun updateStatus(
        network: TorrentNetwork,
        id: String,
        status: String,
        peersCount: Int? = null,
        seedersCount: Int? = null,
    ) {
        synchronized(lock) {
            val targetFlow = if (network == TorrentNetwork.I2P_ANONYMOUS) _i2pTorrents else _btTorrents
            val targetFile = if (network == TorrentNetwork.I2P_ANONYMOUS) i2pFile else btFile
            val updated = targetFlow.value.map { item ->
                if (item.id == id) {
                    item.copy(
                        lastStatus = status.take(180),
                        lastPeersCount = peersCount ?: item.lastPeersCount,
                        lastSeedersCount = seedersCount ?: item.lastSeedersCount,
                    )
                } else item
            }
            targetFlow.value = updated
            writeFileLocked(targetFile, updated)
        }
    }

    fun togglePaused(network: TorrentNetwork, id: String) {
        synchronized(lock) {
            val targetFlow = if (network == TorrentNetwork.I2P_ANONYMOUS) _i2pTorrents else _btTorrents
            val targetFile = if (network == TorrentNetwork.I2P_ANONYMOUS) i2pFile else btFile
            val updated = targetFlow.value.map {
                if (it.id == id) it.copy(paused = !it.paused, lastStatus = if (!it.paused) "Paused" else "Active") else it
            }
            targetFlow.value = updated
            writeFileLocked(targetFile, updated)
        }
    }

    fun toggleSequential(network: TorrentNetwork, id: String) {
        synchronized(lock) {
            val targetFlow = if (network == TorrentNetwork.I2P_ANONYMOUS) _i2pTorrents else _btTorrents
            val targetFile = if (network == TorrentNetwork.I2P_ANONYMOUS) i2pFile else btFile
            val updated = targetFlow.value.map {
                if (it.id == id) it.copy(streamSequential = !it.streamSequential) else it
            }
            targetFlow.value = updated
            writeFileLocked(targetFile, updated)
        }
    }

    fun pauseAll() {
        synchronized(lock) {
            _btTorrents.value = _btTorrents.value.map { it.copy(paused = true, lastStatus = "Killed / Paused") }
            _i2pTorrents.value = _i2pTorrents.value.map { it.copy(paused = true, lastStatus = "Killed / Paused") }
            writeFileLocked(btFile, _btTorrents.value)
            writeFileLocked(i2pFile, _i2pTorrents.value)
        }
    }

    fun delete(network: TorrentNetwork, id: String) {
        synchronized(lock) {
            val targetFlow = if (network == TorrentNetwork.I2P_ANONYMOUS) _i2pTorrents else _btTorrents
            val targetFile = if (network == TorrentNetwork.I2P_ANONYMOUS) i2pFile else btFile
            val updated = targetFlow.value.filterNot { it.id == id }
            targetFlow.value = updated
            writeFileLocked(targetFile, updated)
        }
    }

    fun exportJson(network: TorrentNetwork): String = synchronized(lock) {
        val list = if (network == TorrentNetwork.I2P_ANONYMOUS) _i2pTorrents.value else _btTorrents.value
        JSONObject()
            .put("version", SCHEMA_VERSION)
            .put("network", network.name)
            .put("torrents", toJsonArray(list))
            .toString(2)
    }

    fun importJson(raw: String, network: TorrentNetwork, i2pOnlyMode: Boolean): Result<Int> = runCatching {
        if (network == TorrentNetwork.BITTORRENT_CLEARNET && i2pOnlyMode) {
            throw SecurityException("BitTorrent import blocked while I2P-Only Mode is ON.")
        }
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_IMPORT_BYTES) { "Import exceeds 2 MiB limit" }
        val root = JSONObject(raw)
        val parsed = parseArray(root.optJSONArray("torrents"), network)
        if (parsed.isEmpty()) return@runCatching 0
        synchronized(lock) {
            val targetFlow = if (network == TorrentNetwork.I2P_ANONYMOUS) _i2pTorrents else _btTorrents
            val targetFile = if (network == TorrentNetwork.I2P_ANONYMOUS) i2pFile else btFile
            val current = targetFlow.value.toMutableList()
            parsed.forEach { entry ->
                val safeTrackers = filterTrackersForNetwork(entry.trackers, network, rejectMessage = null)
                val cleanEntry = entry.copy(trackers = safeTrackers)
                val idx = current.indexOfFirst {
                    it.id == cleanEntry.id || (it.primaryHash.isNotBlank() && it.primaryHash == cleanEntry.primaryHash)
                }
                if (idx >= 0) current[idx] = cleanEntry else current.add(0, cleanEntry)
            }
            targetFlow.value = current
            writeFileLocked(targetFile, current)
        }
        parsed.size
    }

    private fun toJsonArray(list: List<TorrentEntry>): JSONArray = JSONArray().apply {
        list.forEach { e ->
            put(
                JSONObject()
                    .put("id", e.id)
                    .put("name", e.name)
                    .put("v1", e.infoHashV1Hex ?: "")
                    .put("v2", e.infoHashV2Hex ?: "")
                    .put("magnet", e.magnetUri)
                    .put("trackers", JSONArray(e.trackers))
                    .put("size", e.totalSizeBytes)
                    .put("files", JSONArray(e.fileNames))
                    .put("seq", e.streamSequential)
                    .put("paused", e.paused)
                    .put("peers", e.lastPeersCount)
                    .put("seeders", e.lastSeedersCount)
                    .put("status", e.lastStatus)
                    .put("added", e.addedAtMs)
            )
        }
    }

    private fun parseArray(arr: JSONArray?, network: TorrentNetwork): List<TorrentEntry> {
        if (arr == null) return emptyList()
        val out = mutableListOf<TorrentEntry>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val trackersArr = o.optJSONArray("trackers")
            val trackers = buildList {
                if (trackersArr != null) {
                    for (j in 0 until trackersArr.length()) {
                        trackersArr.optString(j).takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                }
            }
            val filesArr = o.optJSONArray("files")
            val files = buildList {
                if (filesArr != null) {
                    for (j in 0 until filesArr.length()) {
                        filesArr.optString(j).takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                }
            }
            out.add(
                TorrentEntry(
                    id = o.optString("id").ifBlank { UUID.randomUUID().toString().take(12) },
                    network = network,
                    name = o.optString("name", "Torrent").take(200),
                    infoHashV1Hex = o.optString("v1").takeIf { it.length == 40 },
                    infoHashV2Hex = o.optString("v2").takeIf { it.length == 64 },
                    magnetUri = o.optString("magnet"),
                    trackers = trackers,
                    totalSizeBytes = o.optLong("size", 0L).coerceAtLeast(0L),
                    fileNames = files,
                    streamSequential = o.optBoolean("seq", true),
                    paused = o.optBoolean("paused", false),
                    lastPeersCount = o.optInt("peers", 0),
                    lastSeedersCount = o.optInt("seeders", 0),
                    lastStatus = o.optString("status", "Queued").take(180),
                    addedAtMs = o.optLong("added", System.currentTimeMillis()),
                )
            )
        }
        return out
    }

    companion object {
        private const val SCHEMA_VERSION = 1
        private const val MAX_IMPORT_BYTES = 2 * 1024 * 1024
    }
}
