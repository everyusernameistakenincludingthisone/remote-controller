package com.example.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.webkit.WebView
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.StopScreenShare
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.example.data.TorrentEntry
import com.example.data.TorrentNetwork
import com.example.model.DiscoveredDevice
import com.example.model.MediaCategory
import com.example.model.MediaItemEntry
import com.example.model.PreferredMediaPlayer
import com.example.protocol.FCastProtocol
import com.example.protocol.I2cpClient
import com.example.transport.FCastTransport
import com.example.transport.ScreenMirrorService
import com.example.util.QrDisplayDialog
import com.example.util.QrScannerDialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun CastScreen(
    localIp: String,
    lastFCastHost: String,
    lastCastLabel: String?,
    preferredMediaPlayer: PreferredMediaPlayer = PreferredMediaPlayer.MPV_BUILT_IN,
    onSelectPreferredPlayer: (PreferredMediaPlayer) -> Unit = {},
    senderStatus: FCastTransport.SenderStatus,
    discoveredReceivers: List<DiscoveredDevice>,
    senderPlayback: FCastProtocol.PlaybackStateUpdate,
    senderVolume: Double,
    senderError: String?,
    mirrorActive: Boolean,
    mirrorViewerUrl: String,
    receiverRunning: Boolean,
    receiverPort: Int = FCastProtocol.DEFAULT_PORT,
    receiverError: String? = null,
    receiverClientCount: Int,
    receiverMedia: FCastTransport.ReceiverMediaState,
    receiverQrUrlProvider: suspend () -> String,
    libraryItems: List<MediaItemEntry>,
    castQueue: List<MediaItemEntry>,
    castQueueIndex: Int,
    onStartDiscovery: () -> Unit,
    onConnectReceiver: (host: String, port: Int, name: String) -> Unit,
    onConnectFromQr: (String) -> Unit,
    onDisconnectSender: () -> Unit,
    onCastLocalUri: (uri: Uri, fallbackMime: String, title: String?) -> Unit,
    onCastUrl: (url: String, title: String?) -> Unit,
    onCastLibraryItem: (item: MediaItemEntry, queue: List<MediaItemEntry>, startSecOverride: Double?) -> Unit,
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
    onAddLocalLibraryUris: (List<Uri>, MediaCategory?) -> Unit,
    onScanMediaFolder: (Uri) -> Unit,
    onAddLibraryUrl: (url: String, title: String, category: MediaCategory, seriesName: String, season: Int, episode: Int, artist: String) -> Unit,
    onUpdateLibraryItem: (MediaItemEntry) -> Unit,
    onToggleLibraryWatched: (id: String, watched: Boolean) -> Unit,
    onDeleteLibraryItem: (String) -> Unit,
    onSaveLibraryProgress: (id: String, posSec: Double, durSec: Double) -> Unit,
    onExportLibraryJson: () -> String,
    onImportLibraryJson: (String) -> Unit,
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
    extraCastingSlot: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var activeSubTab by remember { mutableStateOf(0) } // 0=Cast, 1=Library, 2=BT, 3=I2P
    var manualHost by remember(lastFCastHost) { mutableStateOf(lastFCastHost) }
    var manualPort by remember { mutableStateOf(FCastProtocol.DEFAULT_PORT.toString()) }
    var streamUrl by remember { mutableStateOf("") }
    var showUrlBox by remember { mutableStateOf(false) }
    var showScanDialog by remember { mutableStateOf(false) }
    var qrDisplayPayload by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var localPlayerItem by remember { mutableStateOf<MediaItemEntry?>(null) }
    var localPlayerQueue by remember { mutableStateOf<List<MediaItemEntry>>(emptyList()) }
    val isCastConnected = senderStatus is FCastTransport.SenderStatus.Connected
    val hasQueuePrev = castQueue.isNotEmpty() && castQueueIndex > 0
    val hasQueueNext = castQueue.isNotEmpty() && castQueueIndex in 0 until castQueue.lastIndex

    // Zero-permission Android Photo Picker for Videos and Photos
    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) onCastLocalUri(uri, "video/mp4", "Local Video")
    }
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) onCastLocalUri(uri, "image/jpeg", "Local Photo")
    }
    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) onCastLocalUri(uri, "audio/mpeg", "Local Audio")
    }

    // MediaProjection launcher for live screen mirroring
    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val intent = Intent(context, ScreenMirrorService::class.java).apply {
                action = ScreenMirrorService.ACTION_START
                putExtra(ScreenMirrorService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenMirrorService.EXTRA_RESULT_DATA, result.data)
                putExtra(ScreenMirrorService.EXTRA_BATTERY_SAVER, batterySaver)
            }
            ContextCompat.startForegroundService(context, intent)
            onMirrorStarted()
        }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager ?: return@rememberLauncherForActivityResult
        runCatching { projectionLauncher.launch(mpm.createScreenCaptureIntent()) }
    }

    fun launchScreenMirror() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager ?: return
        runCatching { projectionLauncher.launch(mpm.createScreenCaptureIntent()) }
    }

    LaunchedEffect(Unit) {
        onStartDiscovery()
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val wide = maxWidth >= 700.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val contentModifier = Modifier.widthIn(max = if (wide) 960.dp else 680.dp)

            SingleChoiceSegmentedButtonRow(
                modifier = contentModifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                SegmentedButton(
                    selected = activeSubTab == 0,
                    onClick = { activeSubTab = 0 },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 4),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("cast_mode_cast"),
                ) {
                    Text("Cast", maxLines = 1)
                }
                SegmentedButton(
                    selected = activeSubTab == 1,
                    onClick = { activeSubTab = 1 },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 4),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("cast_mode_library"),
                ) {
                    Text("Library", maxLines = 1)
                }
                SegmentedButton(
                    selected = activeSubTab == 2,
                    onClick = { activeSubTab = 2 },
                    shape = SegmentedButtonDefaults.itemShape(index = 2, count = 4),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("cast_mode_bt"),
                ) {
                    Text("Torrents", maxLines = 1)
                }
                SegmentedButton(
                    selected = activeSubTab == 3,
                    onClick = { activeSubTab = 3 },
                    shape = SegmentedButtonDefaults.itemShape(index = 3, count = 4),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("cast_mode_i2p"),
                ) {
                    Text("Private", maxLines = 1)
                }
            }

            if (activeSubTab == 2) {
                Column(modifier = contentModifier.fillMaxWidth()) {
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
            } else if (activeSubTab == 3) {
                Column(modifier = contentModifier.fillMaxWidth()) {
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
            } else if (activeSubTab == 1) {
                Column(
                    modifier = contentModifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (isCastConnected && (senderPlayback.state != FCastProtocol.STATE_IDLE || lastCastLabel != null)) {
                        val isPlaying = senderPlayback.state == FCastProtocol.STATE_PLAYING
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Rounded.CastConnected, contentDescription = null, modifier = Modifier.size(18.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = lastCastLabel ?: "Connected",
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = if (senderPlayback.duration > 0.0) {
                                            "${formatSec(senderPlayback.time)} / ${formatSec(senderPlayback.duration)}"
                                        } else {
                                            formatSec(senderPlayback.time)
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.78f),
                                    )
                                }
                                IconButton(
                                    onClick = { onSendPlayPause(isPlaying) },
                                    modifier = Modifier.testTag("mini_cast_play_pause"),
                                ) {
                                    Icon(
                                        if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = if (isPlaying) "Pause cast" else "Resume cast",
                                    )
                                }
                                IconButton(
                                    onClick = { activeSubTab = 0 },
                                    modifier = Modifier.testTag("mini_cast_expand"),
                                ) {
                                    Icon(Icons.Rounded.Cast, contentDescription = "Open Cast controls")
                                }
                            }
                        }
                    }

                    MediaLibraryView(
                        items = libraryItems,
                        isCastConnected = isCastConnected,
                        onAddLocalUris = onAddLocalLibraryUris,
                        onScanFolder = onScanMediaFolder,
                        onAddUrl = onAddLibraryUrl,
                        onPlayLocal = { item, queue ->
                            localPlayerItem = item
                            localPlayerQueue = queue
                        },
                        onCastItem = { item, queue ->
                            onCastLibraryItem(item, queue, null)
                            activeSubTab = 0
                        },
                        onUpdateItem = onUpdateLibraryItem,
                        onToggleWatched = onToggleLibraryWatched,
                        onDeleteItem = onDeleteLibraryItem,
                        onExportLibraryJson = onExportLibraryJson,
                        onImportLibraryJson = onImportLibraryJson,
                    )
                }
            } else if (wide) {
                Row(
                    modifier = contentModifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        SenderConnectionCard(
                            status = senderStatus,
                            discovered = discoveredReceivers,
                            manualHost = manualHost,
                            manualPort = manualPort,
                            onManualHostChange = { manualHost = it },
                            onManualPortChange = { manualPort = it.filter { ch -> ch.isDigit() }.take(5) },
                            onRefresh = onStartDiscovery,
                            onScanQr = { showScanDialog = true },
                            onConnect = onConnectReceiver,
                            onDisconnect = onDisconnectSender,
                        )
                        MediaActionsCard(
                            mirrorActive = mirrorActive,
                            mirrorViewerUrl = mirrorViewerUrl,
                            showUrlBox = showUrlBox,
                            streamUrl = streamUrl,
                            onStreamUrlChange = { streamUrl = it },
                            onToggleUrlBox = { showUrlBox = !showUrlBox },
                            onPickVideo = {
                                videoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                )
                            },
                            onPickAudio = { audioPicker.launch(arrayOf("audio/*")) },
                            onPickPhoto = {
                                photoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            onSendUrl = {
                                onCastUrl(streamUrl, null)
                                streamUrl = ""
                                showUrlBox = false
                            },
                            onToggleMirror = {
                                if (mirrorActive) onMirrorStop(context) else launchScreenMirror()
                            },
                            onCopyUrl = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("RC Mirror URL", mirrorViewerUrl))
                            },
                            onShowMirrorQr = {
                                qrDisplayPayload = Triple(
                                    "Live H.264 Stream QR",
                                    "Open this /mirror.ts URL in VLC, mpv, or any FCast v4 player on the same Wi-Fi.",
                                    mirrorViewerUrl,
                                )
                            },
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        if (isCastConnected) {
                            NowPlayingSenderCard(
                                title = lastCastLabel ?: "Connected • Ready to cast",
                                playback = senderPlayback,
                                volume = senderVolume,
                                error = senderError,
                                queuePositionLabel = if (castQueue.size > 1) "${castQueueIndex + 1} / ${castQueue.size}" else null,
                                hasPrev = hasQueuePrev,
                                hasNext = hasQueueNext,
                                onPrev = onCastQueuePrev,
                                onNext = onCastQueueNext,
                                onPlayPause = onSendPlayPause,
                                onStop = onSendStop,
                                onSeek = onSendSeek,
                                onVolume = onSendVolume,
                                onSpeed = onSendSpeed,
                            )
                        }
                        ReceiverCard(
                            localIp = localIp,
                            running = receiverRunning,
                            port = receiverPort,
                            error = receiverError,
                            clientCount = receiverClientCount,
                            media = receiverMedia,
                            preferredPlayer = preferredMediaPlayer,
                            onSelectPreferredPlayer = onSelectPreferredPlayer,
                            onMessage = onMessage,
                            onToggle = onToggleReceiver,
                            onSaveToLibrary = onSaveReceivedToLibrary,
                            onShowQr = {
                                scope.launch {
                                    val url = receiverQrUrlProvider()
                                    qrDisplayPayload = Triple(
                                        "Cast Receiver QR",
                                        "Scan from another RC phone to pair securely.",
                                        url,
                                    )
                                }
                            },
                            onBroadcastState = onReceiverBroadcastState,
                            onSeekConsumed = onReceiverSeekConsumed,
                        )
                    }
                }
            } else {
                Column(
                    modifier = contentModifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    SenderConnectionCard(
                        status = senderStatus,
                        discovered = discoveredReceivers,
                        manualHost = manualHost,
                        manualPort = manualPort,
                        onManualHostChange = { manualHost = it },
                        onManualPortChange = { manualPort = it.filter { ch -> ch.isDigit() }.take(5) },
                        onRefresh = onStartDiscovery,
                        onScanQr = { showScanDialog = true },
                        onConnect = onConnectReceiver,
                        onDisconnect = onDisconnectSender,
                    )

                    if (isCastConnected) {
                        NowPlayingSenderCard(
                            title = lastCastLabel ?: "Connected • Ready to cast",
                            playback = senderPlayback,
                            volume = senderVolume,
                            error = senderError,
                            queuePositionLabel = if (castQueue.size > 1) "${castQueueIndex + 1} / ${castQueue.size}" else null,
                            hasPrev = hasQueuePrev,
                            hasNext = hasQueueNext,
                            onPrev = onCastQueuePrev,
                            onNext = onCastQueueNext,
                            onPlayPause = onSendPlayPause,
                            onStop = onSendStop,
                            onSeek = onSendSeek,
                            onVolume = onSendVolume,
                            onSpeed = onSendSpeed,
                        )
                    }

                    MediaActionsCard(
                        mirrorActive = mirrorActive,
                        mirrorViewerUrl = mirrorViewerUrl,
                        showUrlBox = showUrlBox,
                        streamUrl = streamUrl,
                        onStreamUrlChange = { streamUrl = it },
                        onToggleUrlBox = { showUrlBox = !showUrlBox },
                        onPickVideo = {
                            videoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                            )
                        },
                        onPickAudio = { audioPicker.launch(arrayOf("audio/*")) },
                        onPickPhoto = {
                            photoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        onSendUrl = {
                            onCastUrl(streamUrl, null)
                            streamUrl = ""
                            showUrlBox = false
                        },
                        onToggleMirror = {
                            if (mirrorActive) onMirrorStop(context) else launchScreenMirror()
                        },
                        onCopyUrl = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("RC Mirror URL", mirrorViewerUrl))
                        },
                        onShowMirrorQr = {
                            qrDisplayPayload = Triple(
                                "Live H.264 Stream QR",
                                "Open this /mirror.ts URL in VLC, mpv, or any FCast v4 player on the same Wi-Fi.",
                                mirrorViewerUrl,
                            )
                        },
                    )

                    ReceiverCard(
                        localIp = localIp,
                        running = receiverRunning,
                        port = receiverPort,
                        error = receiverError,
                        clientCount = receiverClientCount,
                        media = receiverMedia,
                        preferredPlayer = preferredMediaPlayer,
                        onSelectPreferredPlayer = onSelectPreferredPlayer,
                        onMessage = onMessage,
                        onToggle = onToggleReceiver,
                        onSaveToLibrary = onSaveReceivedToLibrary,
                        onShowQr = {
                            scope.launch {
                                val url = receiverQrUrlProvider()
                                qrDisplayPayload = Triple(
                                    "Cast Receiver QR",
                                    "Scan from another RC phone to pair securely.",
                                    url,
                                )
                            }
                        },
                        onBroadcastState = onReceiverBroadcastState,
                        onSeekConsumed = onReceiverSeekConsumed,
                    )

                    extraCastingSlot()
                }
            }
        }
    }

    localPlayerItem?.let { current ->
        val idx = localPlayerQueue.indexOfFirst { it.id == current.id }
        val hasLocalPrev = idx > 0
        val hasLocalNext = idx >= 0 && idx < localPlayerQueue.lastIndex
        LocalMediaPlayerDialog(
            item = current,
            canCast = isCastConnected,
            hasPrev = hasLocalPrev,
            hasNext = hasLocalNext,
            preferredPlayer = preferredMediaPlayer,
            i2pOnlyMode = i2pOnlyMode,
            onPrev = {
                if (hasLocalPrev) localPlayerItem = localPlayerQueue[idx - 1]
            },
            onNext = {
                if (hasLocalNext) localPlayerItem = localPlayerQueue[idx + 1]
            },
            onCastItem = { itemToCast, startSec ->
                val queueToSend = localPlayerQueue
                localPlayerItem = null
                activeSubTab = 0
                onCastLibraryItem(itemToCast, queueToSend, startSec)
            },
            onSaveProgress = onSaveLibraryProgress,
            onMessage = onMessage,
            onDismiss = { localPlayerItem = null },
        )
    }

    if (showScanDialog) {
        QrScannerDialog(
            title = "Scan Receiver QR",
            subtitle = "Scan a pairing QR from another receiver on your network.",
            onResult = { text ->
                showScanDialog = false
                onConnectFromQr(text)
            },
            onDismiss = { showScanDialog = false },
        )
    }

    qrDisplayPayload?.let { (title, subtitle, payload) ->
        QrDisplayDialog(
            title = title,
            subtitle = subtitle,
            content = payload,
            onDismiss = { qrDisplayPayload = null },
        )
    }
}

@Composable
private fun SenderConnectionCard(
    status: FCastTransport.SenderStatus,
    discovered: List<DiscoveredDevice>,
    manualHost: String,
    manualPort: String,
    onManualHostChange: (String) -> Unit,
    onManualPortChange: (String) -> Unit,
    onRefresh: () -> Unit,
    onScanQr: () -> Unit,
    onConnect: (String, Int, String) -> Unit,
    onDisconnect: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = if (status is FCastTransport.SenderStatus.Connected)
                            MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (status is FCastTransport.SenderStatus.Connected)
                                    Icons.Rounded.CastConnected else Icons.Rounded.Cast,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Cast Sender", style = MaterialTheme.typography.titleMedium)
                        val subtitle = when (status) {
                            FCastTransport.SenderStatus.Idle -> "Scan QR, pick, or enter IP"
                            is FCastTransport.SenderStatus.Connecting -> "Connecting to ${status.host}…"
                            is FCastTransport.SenderStatus.Connected -> buildString {
                                append("Connected • ${status.name}")
                                if (status.encryptedTls13) append(" • Encrypted")
                            }
                            is FCastTransport.SenderStatus.Error -> status.message
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (status is FCastTransport.SenderStatus.Error)
                                MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                        )
                    }
                }
                Row {
                    IconButton(
                        onClick = onScanQr,
                        modifier = Modifier.testTag("fcast_scan_qr_button"),
                    ) {
                        Icon(Icons.Rounded.QrCodeScanner, contentDescription = "Scan FCast QR")
                    }
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.testTag("fcast_refresh_button"),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Scan FCast receivers")
                    }
                }
            }

            if (status is FCastTransport.SenderStatus.Connected) {
                if (status.encryptedTls13 && status.fingerprint.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                Icons.Rounded.Shield,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "Encrypted link • Key ${status.fingerprint.take(10)}…",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = onDisconnect,
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("fcast_disconnect_button"),
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Disconnect ${status.name}")
                }
            } else {
                if (discovered.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        discovered.forEach { dev ->
                            Surface(
                                onClick = { onConnect(dev.address, dev.port, dev.name) },
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(Icons.Rounded.Tv, null, tint = MaterialTheme.colorScheme.primary)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(dev.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${dev.address}:${dev.port}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text("Connect", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                } else {
                    Text(
                        text = "Searching… or enter IP below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val isConnecting = status is FCastTransport.SenderStatus.Connecting
                    OutlinedTextField(
                        value = manualHost,
                        onValueChange = onManualHostChange,
                        placeholder = { Text("192.168.43.10") },
                        label = { Text("Receiver IP") },
                        singleLine = true,
                        enabled = !isConnecting,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1.6f).testTag("fcast_ip_input"),
                    )
                    OutlinedTextField(
                        value = manualPort,
                        onValueChange = onManualPortChange,
                        placeholder = { Text("46899") },
                        label = { Text("Port") },
                        singleLine = true,
                        enabled = !isConnecting,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(0.9f).testTag("fcast_port_input"),
                    )
                    Button(
                        onClick = {
                            val (parsedHost, parsedPort) = FCastProtocol.parseHostAndPort(manualHost, manualPort)
                            onConnect(parsedHost, parsedPort, parsedHost)
                        },
                        enabled = !isConnecting,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.height(56.dp).testTag("fcast_connect_button"),
                    ) {
                        if (isConnecting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Text("Connect")
                        }
                    }
                }
                if (status is FCastTransport.SenderStatus.Error) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = status.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaActionsCard(
    mirrorActive: Boolean,
    mirrorViewerUrl: String,
    showUrlBox: Boolean,
    streamUrl: String,
    onStreamUrlChange: (String) -> Unit,
    onToggleUrlBox: () -> Unit,
    onPickVideo: () -> Unit,
    onPickAudio: () -> Unit,
    onPickPhoto: () -> Unit,
    onSendUrl: () -> Unit,
    onToggleMirror: () -> Unit,
    onCopyUrl: () -> Unit,
    onShowMirrorQr: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Cast to Screen", style = MaterialTheme.typography.titleMedium)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CastTileButton(
                    icon = Icons.Rounded.VideoFile,
                    label = "Video",
                    onClick = onPickVideo,
                    modifier = Modifier.weight(1f),
                    testTag = "fcast_pick_video",
                )
                CastTileButton(
                    icon = Icons.Rounded.AudioFile,
                    label = "Audio",
                    onClick = onPickAudio,
                    modifier = Modifier.weight(1f),
                    testTag = "fcast_pick_audio",
                )
                CastTileButton(
                    icon = Icons.Rounded.Image,
                    label = "Photo",
                    onClick = onPickPhoto,
                    modifier = Modifier.weight(1f),
                    testTag = "fcast_pick_photo",
                )
                CastTileButton(
                    icon = Icons.Rounded.Link,
                    label = "URL",
                    onClick = onToggleUrlBox,
                    modifier = Modifier.weight(1f),
                    testTag = "fcast_url_toggle",
                )
            }

            if (showUrlBox) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = streamUrl,
                        onValueChange = onStreamUrlChange,
                        placeholder = { Text("https://… (.mp4, .m3u8, .mpd, .mp3)") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f).testTag("fcast_url_input"),
                    )
                    Button(
                        onClick = onSendUrl,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.height(54.dp).testTag("fcast_send_url_button"),
                    ) {
                        Text("Play")
                    }
                }
            }

            Button(
                onClick = onToggleMirror,
                shape = RoundedCornerShape(18.dp),
                colors = if (mirrorActive)
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                else ButtonDefaults.buttonColors(),
                modifier = Modifier.fillMaxWidth().height(54.dp).testTag("fcast_mirror_button"),
            ) {
                Icon(
                    imageVector = if (mirrorActive) Icons.Rounded.StopScreenShare else Icons.Rounded.ScreenShare,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(if (mirrorActive) "Stop Screen Mirroring" else "Mirror This Screen")
            }

            if (mirrorActive) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Live H.264 Stream (FCast / VLC / mpv)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text(mirrorViewerUrl, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = onShowMirrorQr, modifier = Modifier.testTag("fcast_mirror_qr_button")) {
                            Icon(Icons.Rounded.QrCode2, contentDescription = "Show mirror QR")
                        }
                        IconButton(onClick = onCopyUrl) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy mirror URL")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CastTileButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.height(74.dp).testTag(testTag),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
            Spacer(Modifier.height(6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

@Composable
private fun NowPlayingSenderCard(
    title: String,
    playback: FCastProtocol.PlaybackStateUpdate,
    volume: Double,
    error: String?,
    queuePositionLabel: String?,
    hasPrev: Boolean,
    hasNext: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onPlayPause: (isPlaying: Boolean) -> Unit,
    onStop: () -> Unit,
    onSeek: (Double) -> Unit,
    onVolume: (Double) -> Unit,
    onSpeed: (Double) -> Unit,
) {
    val isPlaying = playback.state == FCastProtocol.STATE_PLAYING
    val duration = playback.duration.coerceAtLeast(0.0)
    var sliderDrag by remember(playback.time) { mutableDoubleStateOf(playback.time) }
    var draggingSeek by remember { mutableStateOf(false) }
    var localVol by remember(volume) { mutableFloatStateOf(volume.toFloat().coerceIn(0f, 1f)) }
    var lastNonZeroVol by remember { mutableFloatStateOf(if (volume > 0.01) volume.toFloat() else 0.7f) }

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (queuePositionLabel != null) "Now Casting • $queuePositionLabel" else "Now Casting",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.72f),
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = when (playback.state) {
                        FCastProtocol.STATE_PLAYING -> "Playing"
                        FCastProtocol.STATE_PAUSED -> "Paused"
                        else -> "Idle"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Column {
                if (duration > 0.0) {
                    Slider(
                        value = (if (draggingSeek) sliderDrag else playback.time).toFloat().coerceIn(0f, duration.toFloat()),
                        onValueChange = {
                            draggingSeek = true
                            sliderDrag = it.toDouble()
                        },
                        onValueChangeFinished = {
                            draggingSeek = false
                            onSeek(sliderDrag)
                        },
                        valueRange = 0f..duration.toFloat(),
                        modifier = Modifier.testTag("fcast_seek_slider"),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        formatSec(if (draggingSeek) sliderDrag else playback.time),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Text(
                        if (duration > 0.0) formatSec(duration) else "Live",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onPrev,
                    enabled = hasPrev,
                    modifier = Modifier.size(48.dp).testTag("fcast_prev_button"),
                ) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous in queue")
                }
                IconButton(
                    onClick = {
                        val target = (playback.time - 10.0).coerceAtLeast(0.0)
                        onSeek(target)
                    },
                    modifier = Modifier.size(48.dp).testTag("fcast_back10_button"),
                ) {
                    Icon(Icons.Rounded.Replay10, contentDescription = "Rewind 10 seconds")
                }
                FilledIconButton(
                    onClick = { onPlayPause(isPlaying) },
                    modifier = Modifier.size(52.dp).testTag("fcast_play_pause_button"),
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Resume",
                    )
                }
                IconButton(
                    onClick = {
                        val raw = playback.time + 10.0
                        val target = if (duration > 0.0) raw.coerceAtMost(duration) else raw
                        onSeek(target)
                    },
                    modifier = Modifier.size(48.dp).testTag("fcast_fwd10_button"),
                ) {
                    Icon(Icons.Rounded.Forward10, contentDescription = "Forward 10 seconds")
                }
                IconButton(
                    onClick = onNext,
                    enabled = hasNext,
                    modifier = Modifier.size(48.dp).testTag("fcast_next_button"),
                ) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next in queue")
                }
                FilledTonalIconButton(
                    onClick = onStop,
                    modifier = Modifier.size(48.dp).testTag("fcast_stop_button"),
                ) {
                    Icon(Icons.Rounded.Stop, contentDescription = "Stop")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                IconButton(
                    onClick = {
                        if (localVol > 0.01f) {
                            lastNonZeroVol = localVol
                            localVol = 0f
                            onVolume(0.0)
                        } else {
                            val restored = lastNonZeroVol.coerceIn(0.1f, 1f)
                            localVol = restored
                            onVolume(restored.toDouble())
                        }
                    },
                    modifier = Modifier.size(48.dp).testTag("fcast_mute_button"),
                ) {
                    Icon(
                        imageVector = if (localVol <= 0.01f) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                        contentDescription = if (localVol <= 0.01f) "Unmute" else "Mute",
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = {
                        val next = (localVol - 0.1f).coerceIn(0f, 1f)
                        localVol = next
                        if (next > 0.01f) lastNonZeroVol = next
                        onVolume(next.toDouble())
                    },
                    modifier = Modifier.size(48.dp).testTag("fcast_vol_down_button"),
                ) {
                    Icon(Icons.Rounded.Remove, contentDescription = "Volume down 10%", modifier = Modifier.size(18.dp))
                }
                Slider(
                    value = localVol,
                    onValueChange = {
                        localVol = it
                        if (it > 0.01f) lastNonZeroVol = it
                    },
                    onValueChangeFinished = { onVolume(localVol.toDouble()) },
                    valueRange = 0f..1f,
                    modifier = Modifier.weight(1f).testTag("fcast_volume_slider"),
                )
                IconButton(
                    onClick = {
                        val next = (localVol + 0.1f).coerceIn(0f, 1f)
                        localVol = next
                        lastNonZeroVol = next
                        onVolume(next.toDouble())
                    },
                    modifier = Modifier.size(48.dp).testTag("fcast_vol_up_button"),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "Volume up 10%", modifier = Modifier.size(18.dp))
                }
                Text(
                    "${(localVol * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.width(34.dp),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                listOf(0.5, 1.0, 1.25, 1.5, 2.0).forEach { spd ->
                    FilterChip(
                        selected = kotlin.math.abs(playback.speed - spd) < 0.05,
                        onClick = { onSpeed(spd) },
                        label = { Text("${if (spd % 1.0 == 0.0) spd.toInt() else spd}x", maxLines = 1) },
                    )
                }
            }

            if (!error.isNullOrBlank()) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ReceiverCard(
    localIp: String,
    running: Boolean,
    port: Int,
    error: String?,
    clientCount: Int,
    media: FCastTransport.ReceiverMediaState,
    preferredPlayer: PreferredMediaPlayer = PreferredMediaPlayer.MPV_BUILT_IN,
    onSelectPreferredPlayer: (PreferredMediaPlayer) -> Unit = {},
    onMessage: (String) -> Unit = {},
    onToggle: (Boolean) -> Unit,
    onSaveToLibrary: () -> Unit,
    onShowQr: () -> Unit,
    onBroadcastState: (state: Int, timeSec: Double, durationSec: Double) -> Unit,
    onSeekConsumed: () -> Unit,
) {
    val context = LocalContext.current
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("This Device as Receiver", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = if (running)
                            "Encrypted • $localIp:$port ($clientCount connected)"
                        else "Receive streams on this device",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (running) {
                    IconButton(
                        onClick = onShowQr,
                        modifier = Modifier.testTag("fcast_receiver_qr_button"),
                    ) {
                        Icon(Icons.Rounded.QrCode2, contentDescription = "Show receiver QR")
                    }
                }
                Switch(
                    checked = running,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag("fcast_receiver_switch"),
                )
            }
            if (!error.isNullOrBlank()) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            // Player Engine Choice (Built-in vs Android vs External mpv)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PreferredMediaPlayer.entries.forEach { engine ->
                    FilterChip(
                        selected = preferredPlayer == engine,
                        onClick = { onSelectPreferredPlayer(engine) },
                        label = { Text(engine.label, maxLines = 1) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("cast_player_${engine.name.lowercase()}"),
                    )
                }
            }

            if (media.active && !media.url.isNullOrBlank()) {
                val url = media.url
                val isImageStream = media.container.startsWith("image/")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = media.title ?: url,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (!isImageStream) {
                        OutlinedButton(
                            onClick = {
                                if (!launchExternalMpv(context, url, media.title, media.container.ifBlank { "video/*" }, fallbackToChooser = true)) {
                                    onMessage("No external player found.")
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("receiver_open_mpv_button"),
                        ) {
                            Text("External", maxLines = 1)
                        }
                    }
                    IconButton(
                        onClick = onSaveToLibrary,
                        modifier = Modifier.size(48.dp).testTag("fcast_receiver_save_button"),
                    ) {
                        Icon(
                            Icons.Rounded.BookmarkAdd,
                            contentDescription = "Save received item to Library",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(16.dp)),
                ) {
                    if (isImageStream) {
                        AndroidView(
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    settings.javaScriptEnabled = false
                                    settings.allowFileAccess = false
                                    settings.allowContentAccess = false
                                    settings.loadWithOverviewMode = true
                                    settings.useWideViewPort = true
                                    loadUrl(url)
                                }
                            },
                            update = { wv ->
                                if (wv.url != url) wv.loadUrl(url)
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else if (preferredPlayer == PreferredMediaPlayer.MPV_BUILT_IN) {
                        val rxMpv = remember(url) { com.example.player.MpvNativeEngine(context) }
                        var rxMpvReady by remember(url) { mutableStateOf(rxMpv.init(audioOnly = media.container.startsWith("audio/"))) }
                        var rxSurfaceReady by remember(url) { mutableStateOf(false) }

                        DisposableEffect(url) {
                            onDispose { rxMpv.destroy() }
                        }

                        LaunchedEffect(url, rxMpvReady, rxSurfaceReady) {
                            if (!rxMpvReady) return@LaunchedEffect
                            if (!media.container.startsWith("audio/") && !rxSurfaceReady) return@LaunchedEffect
                            val initialSeek = media.seekRequestSeconds
                            rxMpv.loadFile(url, initialSeek)
                            if (initialSeek != null) onSeekConsumed()
                            rxMpv.setPaused(media.playbackState == FCastProtocol.STATE_PAUSED)
                            rxMpv.setVolume(media.volume * 100.0)
                            rxMpv.setSpeed(media.speed)
                        }

                        LaunchedEffect(media.playbackState, media.seekRequestSeconds, media.volume, media.speed, rxMpvReady, rxSurfaceReady) {
                            if (!rxMpvReady) return@LaunchedEffect
                            val isAudio = media.container.startsWith("audio/")
                            if (!isAudio && !rxSurfaceReady) return@LaunchedEffect
                            media.seekRequestSeconds?.let { sec ->
                                rxMpv.seekAbsolute(sec)
                                onSeekConsumed()
                            }
                            rxMpv.setVolume(media.volume * 100.0)
                            rxMpv.setSpeed(media.speed)
                            when (media.playbackState) {
                                FCastProtocol.STATE_PAUSED -> rxMpv.setPaused(true)
                                FCastProtocol.STATE_PLAYING -> rxMpv.setPaused(false)
                                FCastProtocol.STATE_IDLE -> rxMpv.command("stop")
                            }
                        }

                        LaunchedEffect(url, media.playbackState, rxMpvReady) {
                            if (!rxMpvReady) return@LaunchedEffect
                            while (true) {
                                delay(500)
                                val pos = rxMpv.getPositionSec()
                                val dur = rxMpv.getDurationSec()
                                onBroadcastState(media.playbackState, pos, dur)
                            }
                        }

                        if (rxMpvReady) {
                            AndroidView(
                                factory = { ctx ->
                                    android.view.SurfaceView(ctx).apply {
                                        holder.addCallback(object : android.view.SurfaceHolder.Callback {
                                            override fun surfaceCreated(holder: android.view.SurfaceHolder) {
                                                rxMpv.attachSurface(holder.surface)
                                                rxSurfaceReady = true
                                            }
                                            override fun surfaceChanged(holder: android.view.SurfaceHolder, f: Int, w: Int, h: Int) {
                                                rxMpv.setSurfaceSize(w, h)
                                            }
                                            override fun surfaceDestroyed(holder: android.view.SurfaceHolder) {
                                                rxSurfaceReady = false
                                                rxMpv.detachSurface()
                                            }
                                        })
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            var playerError by remember(url) { mutableStateOf(false) }
                            var fallbackVv by remember { mutableStateOf<VideoView?>(null) }
                            DisposableEffect(url) {
                                onDispose {
                                    runCatching { fallbackVv?.stopPlayback() }
                                    fallbackVv = null
                                }
                            }
                            AndroidView(
                                factory = { ctx ->
                                    VideoView(ctx).apply {
                                        fallbackVv = this
                                        tag = url
                                        setOnPreparedListener { start() }
                                        setOnErrorListener { _, _, _ -> playerError = true; true }
                                        setVideoURI(Uri.parse(url))
                                    }
                                },
                                update = { vv ->
                                    if (vv.tag != url) {
                                        vv.tag = url
                                        playerError = false
                                        vv.setVideoURI(Uri.parse(url))
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (playerError) {
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.92f),
                                    modifier = Modifier.align(Alignment.Center).padding(12.dp),
                                    shape = RoundedCornerShape(12.dp),
                                ) {
                                    Text(
                                        text = "Could not play stream — tap External to open in another player.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    )
                                }
                            }
                        }
                    } else {
                        var playerRef by remember { mutableStateOf<VideoView?>(null) }
                        var mpRef by remember { mutableStateOf<MediaPlayer?>(null) }
                        var isPrepared by remember(url) { mutableStateOf(false) }
                        var pendingSeekSec by remember(url) { mutableStateOf<Double?>(media.seekRequestSeconds) }
                        var playerError by remember(url) { mutableStateOf(false) }

                        LaunchedEffect(media.playbackState, media.seekRequestSeconds, media.volume, media.speed, isPrepared) {
                            val vv = playerRef ?: return@LaunchedEffect
                            media.seekRequestSeconds?.let { sec ->
                                if (isPrepared) {
                                    runCatching { vv.seekTo((sec * 1000).toInt()) }
                                    pendingSeekSec = null
                                    onSeekConsumed()
                                } else {
                                    pendingSeekSec = sec
                                }
                            }
                            if (!isPrepared) return@LaunchedEffect
                            mpRef?.let { mp ->
                                val v = media.volume.toFloat().coerceIn(0f, 1f)
                                runCatching { mp.setVolume(v, v) }
                                if (media.playbackState == FCastProtocol.STATE_PLAYING) {
                                    runCatching {
                                        mp.playbackParams = mp.playbackParams.setSpeed(media.speed.toFloat().coerceIn(0.25f, 4f))
                                    }
                                }
                            }
                            runCatching {
                                when (media.playbackState) {
                                    FCastProtocol.STATE_PAUSED -> if (vv.isPlaying) vv.pause()
                                    FCastProtocol.STATE_PLAYING -> if (!vv.isPlaying) vv.start()
                                    FCastProtocol.STATE_IDLE -> vv.stopPlayback()
                                }
                            }
                        }

                        LaunchedEffect(url, media.playbackState, isPrepared, playerError) {
                            if (!isPrepared || playerError) return@LaunchedEffect
                            while (true) {
                                delay(500)
                                val vv = playerRef ?: continue
                                runCatching {
                                    val pos = vv.currentPosition / 1000.0
                                    val dur = vv.duration.coerceAtLeast(0) / 1000.0
                                    onBroadcastState(media.playbackState, pos, dur)
                                }
                            }
                        }

                        DisposableEffect(Unit) {
                            onDispose {
                                runCatching { playerRef?.stopPlayback() }
                                playerRef = null
                                mpRef = null
                            }
                        }

                        Box(modifier = Modifier.fillMaxSize()) {
                            AndroidView(
                                factory = { ctx ->
                                    VideoView(ctx).apply {
                                        playerRef = this
                                        tag = url
                                        setOnPreparedListener { mp ->
                                            playerError = false
                                            isPrepared = true
                                            mpRef = mp
                                            val v = media.volume.toFloat().coerceIn(0f, 1f)
                                            runCatching { mp.setVolume(v, v) }
                                            runCatching {
                                                mp.playbackParams = mp.playbackParams.setSpeed(
                                                    media.speed.toFloat().coerceIn(0.25f, 4f)
                                                )
                                            }
                                            pendingSeekSec?.let { targetSec ->
                                                runCatching { seekTo((targetSec * 1000).toInt()) }
                                                pendingSeekSec = null
                                                onSeekConsumed()
                                            }
                                            if (media.playbackState == FCastProtocol.STATE_PLAYING) {
                                                start()
                                            }
                                        }
                                        setOnErrorListener { _, _, _ ->
                                            isPrepared = false
                                            playerError = true
                                            true
                                        }
                                        setVideoURI(Uri.parse(url))
                                    }
                                },
                                update = { vv ->
                                    if (vv.tag != url) {
                                        vv.tag = url
                                        isPrepared = false
                                        playerError = false
                                        pendingSeekSec = media.seekRequestSeconds
                                        vv.setVideoURI(Uri.parse(url))
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (playerError) {
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.92f),
                                    modifier = Modifier.align(Alignment.Center).padding(12.dp),
                                    shape = RoundedCornerShape(12.dp),
                                ) {
                                    Text(
                                        text = "Codec/stream not supported by Android player — try External.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            } else if (running) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Tv, null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = "Waiting for incoming FCast stream…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

private fun formatSec(sec: Double): String {
    val total = sec.coerceAtLeast(0.0).toInt()
    val m = total / 60
    val s = total % 60
    return "%d:%02d".format(m, s)
}
