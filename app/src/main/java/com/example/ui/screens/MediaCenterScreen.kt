package com.example.ui.screens

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.TorrentEntry
import com.example.data.TorrentNetwork
import com.example.model.DiscoveredDevice
import com.example.model.MediaCategory
import com.example.model.MediaCenterSection
import com.example.model.MediaItemEntry
import com.example.model.PreferredMediaPlayer
import com.example.protocol.FCastProtocol
import com.example.protocol.I2cpClient
import com.example.transport.FCastTransport
import java.io.File

/**
 * Unified AMOLED Multimedia Center combining:
 * - **Hub**: mixed stream combining live Cast controls, Continue Watching / Library shelf,
 *   strictly separated BitTorrent & Private I2P cards, Quick Tools, Device Storage, Categories, and Starred files.
 * - **Files**: full Files-by-Google-style device storage explorer with inline Library badges,
 *   resume progress bars, Play in `mpv`, Cast Now, Add to Library, text editor, split-ZIP & checksums.
 * - **Library**: organized Movies, Series, Songs, Albums, Videos, Photos, Streams, and Received items.
 * - **Cast**: FCast v4 sender/receiver, H.264/HLS screen mirroring, DLNA/UPnP, and DIAL TV apps.
 * - **Torrents**: Clearnet BitTorrent ONLY (strictly isolated; hard-blocked in I2P-Only Mode).
 * - **Private**: Anonymous I2P Torrents ONLY (strictly isolated; external router, `.i2p` trackers only).
 */
@Composable
fun MediaCenterScreen(
    section: MediaCenterSection,
    onSelectSection: (MediaCenterSection) -> Unit,
    // Files & Library
    libraryItems: List<MediaItemEntry>,
    onPlayMediaFile: (File) -> Unit,
    onPlayMediaUri: (uri: Uri, displayName: String, mimeType: String) -> Unit,
    onCastFile: (File) -> Unit,
    onAddFileToLibrary: (File) -> Unit,
    onAddLocalLibraryUris: (List<Uri>, MediaCategory?) -> Unit,
    onScanMediaFolder: (Uri) -> Unit,
    onAddLibraryUrl: (url: String, title: String, category: MediaCategory, seriesName: String, season: Int, episode: Int, artist: String) -> Unit,
    onPlayLibraryItem: (item: MediaItemEntry, queue: List<MediaItemEntry>) -> Unit,
    onCastLibraryItem: (item: MediaItemEntry, queue: List<MediaItemEntry>) -> Unit,
    onUpdateLibraryItem: (MediaItemEntry) -> Unit,
    onToggleLibraryWatched: (id: String, watched: Boolean) -> Unit,
    onDeleteLibraryItem: (String) -> Unit,
    onExportLibraryJson: () -> String,
    onImportLibraryJson: (String) -> Unit,
    // Cast
    localIp: String,
    lastFCastHost: String,
    lastCastLabel: String?,
    preferredMediaPlayer: PreferredMediaPlayer,
    onSelectPreferredPlayer: (PreferredMediaPlayer) -> Unit,
    senderStatus: FCastTransport.SenderStatus,
    discoveredReceivers: List<DiscoveredDevice>,
    senderPlayback: FCastProtocol.PlaybackStateUpdate,
    senderVolume: Double,
    senderError: String?,
    mirrorActive: Boolean,
    mirrorViewerUrl: String,
    receiverRunning: Boolean,
    receiverPort: Int,
    receiverError: String?,
    receiverClientCount: Int,
    receiverMedia: FCastTransport.ReceiverMediaState,
    receiverQrUrlProvider: suspend () -> String,
    castQueue: List<MediaItemEntry>,
    castQueueIndex: Int,
    onStartDiscovery: () -> Unit,
    onConnectReceiver: (host: String, port: Int, name: String) -> Unit,
    onConnectFromQr: (String) -> Unit,
    onDisconnectSender: () -> Unit,
    onCastLocalUri: (uri: Uri, fallbackMime: String, title: String?) -> Unit,
    onCastUrl: (url: String, title: String?) -> Unit,
    onCastQueuePrev: () -> Unit,
    onCastQueueNext: () -> Unit,
    onSendPlayPause: (isPlaying: Boolean) -> Unit,
    onSendStop: () -> Unit,
    onSendSeek: (Double) -> Unit,
    onSendVolume: (Double) -> Unit,
    onSendSpeed: (Double) -> Unit,
    onMirrorStarted: () -> Unit,
    onMirrorStop: (Context) -> Unit,
    onToggleReceiver: (Boolean) -> Unit,
    onReceiverBroadcastState: (state: Int, timeSec: Double, durationSec: Double) -> Unit,
    onReceiverSeekConsumed: () -> Unit,
    onSaveReceivedToLibrary: () -> Unit,
    extraCastingSlot: @Composable () -> Unit = {},
    // Strictly separated Torrents
    i2pOnlyMode: Boolean,
    batterySaver: Boolean,
    i2cpHost: String,
    i2cpPort: Int,
    i2pProxyHost: String,
    i2pProxyPort: Int,
    i2pRouterStatus: I2cpClient.RouterProbeResult?,
    btTorrents: List<TorrentEntry>,
    i2pTorrents: List<TorrentEntry>,
    onProbeI2pRouter: () -> Unit,
    onAddTorrentMagnet: (String, TorrentNetwork) -> Unit,
    onAddTorrentBytes: (ByteArray, TorrentNetwork) -> Unit,
    onAnnounceTorrent: (TorrentEntry) -> Unit,
    onToggleTorrentPaused: (TorrentNetwork, String) -> Unit,
    onToggleTorrentSequential: (TorrentNetwork, String) -> Unit,
    onSendTorrentToLibrary: (TorrentEntry) -> Unit,
    onDeleteTorrent: (TorrentNetwork, String) -> Unit,
    onExportTorrentsJson: (TorrentNetwork) -> String,
    onImportTorrentsJson: (String, TorrentNetwork) -> Unit,
    onMessage: (String) -> Unit,
    mediaSectionOrder: List<String> = com.example.model.DEFAULT_MEDIA_SECTION_ORDER,
) {
    val isCastConnected = senderStatus is FCastTransport.SenderStatus.Connected
    var cleanTrigger by remember { mutableIntStateOf(0) }

    BackHandler(enabled = section != MediaCenterSection.HUB) {
        onSelectSection(MediaCenterSection.HUB)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Unified Media Center header + mode switcher
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 960.dp)
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Media Center",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildString {
                            append("${libraryItems.size} library")
                            append(" • ${if (i2pOnlyMode) "BT blocked" else "${btTorrents.size} BT"}")
                            append(" • ${i2pTorrents.size} I2P")
                            if (mirrorActive) append(" • Mirroring")
                            else if (isCastConnected) append(" • Cast live")
                            else if (receiverRunning) append(" • Receiver on")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val orderedSections = remember(mediaSectionOrder) {
                    val parsed = mediaSectionOrder.mapNotNull { name ->
                        MediaCenterSection.entries.firstOrNull { it.name == name }
                    }.distinct().toMutableList()
                    MediaCenterSection.entries.forEach { if (it !in parsed) parsed.add(it) }
                    parsed
                }
                orderedSections.forEach { s ->
                    when (s) {
                        MediaCenterSection.HUB -> MediaNavChip(
                            selected = section == MediaCenterSection.HUB,
                            icon = Icons.Rounded.Dashboard,
                            label = "Hub",
                            tag = "media_tab_hub",
                            onClick = { onSelectSection(MediaCenterSection.HUB) },
                        )
                        MediaCenterSection.FILES -> MediaNavChip(
                            selected = section == MediaCenterSection.FILES,
                            icon = Icons.Rounded.Folder,
                            label = "Files",
                            tag = "media_tab_files",
                            onClick = { onSelectSection(MediaCenterSection.FILES) },
                        )
                        MediaCenterSection.LIBRARY -> MediaNavChip(
                            selected = section == MediaCenterSection.LIBRARY,
                            icon = Icons.Rounded.VideoLibrary,
                            label = if (libraryItems.isNotEmpty()) "Library (${libraryItems.size})" else "Library",
                            tag = "media_tab_library",
                            onClick = { onSelectSection(MediaCenterSection.LIBRARY) },
                        )
                        MediaCenterSection.CAST -> MediaNavChip(
                            selected = section == MediaCenterSection.CAST,
                            icon = Icons.Rounded.Cast,
                            label = if (isCastConnected || mirrorActive) "Cast •" else "Cast",
                            tag = "media_tab_cast",
                            onClick = { onSelectSection(MediaCenterSection.CAST) },
                        )
                        MediaCenterSection.TORRENTS_BT -> MediaNavChip(
                            selected = section == MediaCenterSection.TORRENTS_BT,
                            icon = Icons.Rounded.Download,
                            label = when {
                                i2pOnlyMode -> "Torrents (Off)"
                                btTorrents.isNotEmpty() -> "Torrents (${btTorrents.size})"
                                else -> "Torrents"
                            },
                            tag = "media_tab_bt",
                            onClick = { onSelectSection(MediaCenterSection.TORRENTS_BT) },
                        )
                        MediaCenterSection.TORRENTS_I2P -> MediaNavChip(
                            selected = section == MediaCenterSection.TORRENTS_I2P,
                            icon = Icons.Rounded.Shield,
                            label = if (i2pTorrents.isNotEmpty()) "Private (${i2pTorrents.size})" else "Private",
                            tag = "media_tab_i2p",
                            onClick = { onSelectSection(MediaCenterSection.TORRENTS_I2P) },
                        )
                    }
                }
            }
        }

        // Content area
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AnimatedContent(
                targetState = section,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "mediaCenterSection",
            ) { current ->
                when (current) {
                    MediaCenterSection.HUB, MediaCenterSection.FILES -> FileManagerScreen(
                        onPlayMedia = onPlayMediaFile,
                        onPlayMediaUri = onPlayMediaUri,
                        onImportTorrentFile = { bytes, _, isI2p ->
                            onAddTorrentBytes(
                                bytes,
                                if (isI2p) TorrentNetwork.I2P_ANONYMOUS else TorrentNetwork.BITTORRENT_CLEARNET,
                            )
                        },
                        onMessage = onMessage,
                        libraryItems = libraryItems,
                        isCastConnected = isCastConnected,
                        onAddLocalLibraryUris = onAddLocalLibraryUris,
                        onScanMediaFolder = onScanMediaFolder,
                        onAddLibraryUrl = onAddLibraryUrl,
                        onPlayLibraryItem = onPlayLibraryItem,
                        onCastLibraryItem = onCastLibraryItem,
                        onUpdateLibraryItem = onUpdateLibraryItem,
                        onToggleLibraryWatched = onToggleLibraryWatched,
                        onDeleteLibraryItem = onDeleteLibraryItem,
                        onExportLibraryJson = onExportLibraryJson,
                        onImportLibraryJson = onImportLibraryJson,
                        onAddFileToLibrary = onAddFileToLibrary,
                        onCastFile = onCastFile,
                        embeddedInMediaCenter = true,
                        showHubHome = current == MediaCenterSection.HUB,
                        openCleanerTrigger = cleanTrigger,
                        onEnteredFilesBrowser = { onSelectSection(MediaCenterSection.FILES) },
                        hubTopSlot = {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                MediaCenterLiveCastStrip(
                                    senderStatus = senderStatus,
                                    senderPlayback = senderPlayback,
                                    lastCastLabel = lastCastLabel,
                                    mirrorActive = mirrorActive,
                                    receiverRunning = receiverRunning,
                                    receiverClientCount = receiverClientCount,
                                    onPlayPause = onSendPlayPause,
                                    onStop = onSendStop,
                                    onOpenCast = { onSelectSection(MediaCenterSection.CAST) },
                                )
                                MediaCenterContinueShelf(
                                    items = libraryItems,
                                    isCastConnected = isCastConnected,
                                    onPlayItem = onPlayLibraryItem,
                                    onCastItem = onCastLibraryItem,
                                    onOpenLibrary = { onSelectSection(MediaCenterSection.LIBRARY) },
                                )
                                MediaCenterTorrentsSplitRow(
                                    btCount = btTorrents.size,
                                    i2pCount = i2pTorrents.size,
                                    i2pOnlyMode = i2pOnlyMode,
                                    i2pRouterStatus = i2pRouterStatus,
                                    onOpenBitTorrent = { onSelectSection(MediaCenterSection.TORRENTS_BT) },
                                    onOpenPrivateI2p = { onSelectSection(MediaCenterSection.TORRENTS_I2P) },
                                )
                                MediaCenterQuickActionsRow(
                                    onOpenFiles = { onSelectSection(MediaCenterSection.FILES) },
                                    onAddLibrary = { onSelectSection(MediaCenterSection.LIBRARY) },
                                    onOpenCast = { onSelectSection(MediaCenterSection.CAST) },
                                    onCleanStorage = { cleanTrigger++ },
                                )
                            }
                        },
                    )

                    MediaCenterSection.LIBRARY -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(modifier = Modifier.widthIn(max = 960.dp).fillMaxWidth()) {
                            MediaLibraryView(
                                items = libraryItems,
                                isCastConnected = isCastConnected,
                                onAddLocalUris = onAddLocalLibraryUris,
                                onScanFolder = onScanMediaFolder,
                                onAddUrl = onAddLibraryUrl,
                                onPlayLocal = onPlayLibraryItem,
                                onCastItem = onCastLibraryItem,
                                onUpdateItem = onUpdateLibraryItem,
                                onToggleWatched = onToggleLibraryWatched,
                                onDeleteItem = onDeleteLibraryItem,
                                onExportLibraryJson = onExportLibraryJson,
                                onImportLibraryJson = onImportLibraryJson,
                            )
                        }
                    }

                    MediaCenterSection.CAST -> CastScreen(
                        localIp = localIp,
                        lastFCastHost = lastFCastHost,
                        lastCastLabel = lastCastLabel,
                        preferredMediaPlayer = preferredMediaPlayer,
                        onSelectPreferredPlayer = onSelectPreferredPlayer,
                        senderStatus = senderStatus,
                        discoveredReceivers = discoveredReceivers,
                        senderPlayback = senderPlayback,
                        senderVolume = senderVolume,
                        senderError = senderError,
                        mirrorActive = mirrorActive,
                        mirrorViewerUrl = mirrorViewerUrl,
                        receiverRunning = receiverRunning,
                        receiverPort = receiverPort,
                        receiverError = receiverError,
                        receiverClientCount = receiverClientCount,
                        receiverMedia = receiverMedia,
                        receiverQrUrlProvider = receiverQrUrlProvider,
                        castQueue = castQueue,
                        castQueueIndex = castQueueIndex,
                        onStartDiscovery = onStartDiscovery,
                        onConnectReceiver = onConnectReceiver,
                        onConnectFromQr = onConnectFromQr,
                        onDisconnectSender = onDisconnectSender,
                        onCastLocalUri = onCastLocalUri,
                        onCastUrl = onCastUrl,
                        onCastQueuePrev = onCastQueuePrev,
                        onCastQueueNext = onCastQueueNext,
                        onSendPlayPause = onSendPlayPause,
                        onSendStop = onSendStop,
                        onSendSeek = onSendSeek,
                        onSendVolume = onSendVolume,
                        onSendSpeed = onSendSpeed,
                        onMirrorStarted = onMirrorStarted,
                        onMirrorStop = onMirrorStop,
                        onToggleReceiver = onToggleReceiver,
                        onReceiverBroadcastState = onReceiverBroadcastState,
                        onReceiverSeekConsumed = onReceiverSeekConsumed,
                        onSaveReceivedToLibrary = onSaveReceivedToLibrary,
                        onOpenLibrary = { onSelectSection(MediaCenterSection.LIBRARY) },
                        i2pOnlyMode = i2pOnlyMode,
                        batterySaver = batterySaver,
                        i2cpHost = i2cpHost,
                        i2cpPort = i2cpPort,
                        i2pProxyHost = i2pProxyHost,
                        i2pProxyPort = i2pProxyPort,
                        i2pRouterStatus = i2pRouterStatus,
                        btTorrents = btTorrents,
                        i2pTorrents = i2pTorrents,
                        onProbeI2pRouter = onProbeI2pRouter,
                        onAddTorrentMagnet = onAddTorrentMagnet,
                        onAddTorrentBytes = onAddTorrentBytes,
                        onAnnounceTorrent = onAnnounceTorrent,
                        onToggleTorrentPaused = onToggleTorrentPaused,
                        onToggleTorrentSequential = onToggleTorrentSequential,
                        onSendTorrentToLibrary = onSendTorrentToLibrary,
                        onDeleteTorrent = onDeleteTorrent,
                        onExportTorrentsJson = onExportTorrentsJson,
                        onImportTorrentsJson = onImportTorrentsJson,
                        onMessage = onMessage,
                        extraCastingSlot = extraCastingSlot,
                        embeddedInMediaCenter = true,
                    )

                    MediaCenterSection.TORRENTS_BT -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(modifier = Modifier.widthIn(max = 960.dp).fillMaxWidth()) {
                            TorrentsPanel(
                                network = TorrentNetwork.BITTORRENT_CLEARNET,
                                torrents = btTorrents,
                                i2pOnlyMode = i2pOnlyMode,
                                i2cpHost = i2cpHost,
                                i2cpPort = i2cpPort,
                                i2pProxyHost = i2pProxyHost,
                                i2pProxyPort = i2pProxyPort,
                                routerStatus = i2pRouterStatus,
                                onProbeI2pRouter = onProbeI2pRouter,
                                onAddMagnet = { onAddTorrentMagnet(it, TorrentNetwork.BITTORRENT_CLEARNET) },
                                onAddTorrentBytes = { onAddTorrentBytes(it, TorrentNetwork.BITTORRENT_CLEARNET) },
                                onAnnounce = onAnnounceTorrent,
                                onTogglePaused = { onToggleTorrentPaused(TorrentNetwork.BITTORRENT_CLEARNET, it) },
                                onToggleSequential = { onToggleTorrentSequential(TorrentNetwork.BITTORRENT_CLEARNET, it) },
                                onSendToLibrary = onSendTorrentToLibrary,
                                onDelete = { onDeleteTorrent(TorrentNetwork.BITTORRENT_CLEARNET, it) },
                                onExportJson = { onExportTorrentsJson(TorrentNetwork.BITTORRENT_CLEARNET) },
                                onImportJson = { onImportTorrentsJson(it, TorrentNetwork.BITTORRENT_CLEARNET) },
                                onMessage = onMessage,
                            )
                        }
                    }

                    MediaCenterSection.TORRENTS_I2P -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(modifier = Modifier.widthIn(max = 960.dp).fillMaxWidth()) {
                            TorrentsPanel(
                                network = TorrentNetwork.I2P_ANONYMOUS,
                                torrents = i2pTorrents,
                                i2pOnlyMode = i2pOnlyMode,
                                i2cpHost = i2cpHost,
                                i2cpPort = i2cpPort,
                                i2pProxyHost = i2pProxyHost,
                                i2pProxyPort = i2pProxyPort,
                                routerStatus = i2pRouterStatus,
                                onProbeI2pRouter = onProbeI2pRouter,
                                onAddMagnet = { onAddTorrentMagnet(it, TorrentNetwork.I2P_ANONYMOUS) },
                                onAddTorrentBytes = { onAddTorrentBytes(it, TorrentNetwork.I2P_ANONYMOUS) },
                                onAnnounce = onAnnounceTorrent,
                                onTogglePaused = { onToggleTorrentPaused(TorrentNetwork.I2P_ANONYMOUS, it) },
                                onToggleSequential = { onToggleTorrentSequential(TorrentNetwork.I2P_ANONYMOUS, it) },
                                onSendToLibrary = onSendTorrentToLibrary,
                                onDelete = { onDeleteTorrent(TorrentNetwork.I2P_ANONYMOUS, it) },
                                onExportJson = { onExportTorrentsJson(TorrentNetwork.I2P_ANONYMOUS) },
                                onImportJson = { onImportTorrentsJson(it, TorrentNetwork.I2P_ANONYMOUS) },
                                onMessage = onMessage,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaNavChip(
    selected: Boolean,
    icon: ImageVector,
    label: String,
    tag: String,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp)) },
        label = { Text(label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
        modifier = Modifier.testTag(tag),
    )
}
