package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.TorrentEntry
import com.example.data.TorrentNetwork
import com.example.protocol.I2cpClient
import com.example.util.QrDisplayDialog
import com.example.util.QrScannerDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Strictly separated panel for either:
 * - Normal Clearnet BitTorrent (BEP 3 / BEP 9 / BEP 10 / BEP 52)
 * - Anonymous I2P Torrent via external `i2pd` / `I2P Java` router (I2CP 0x2A + HTTP proxy)
 *
 * Clearnet and I2P never mix storage, trackers, or announce paths.
 */
@Composable
fun TorrentsPanel(
    network: TorrentNetwork,
    torrents: List<TorrentEntry>,
    i2pOnlyMode: Boolean,
    i2cpHost: String,
    i2cpPort: Int,
    i2pProxyHost: String,
    i2pProxyPort: Int,
    routerStatus: I2cpClient.RouterProbeResult?,
    onProbeI2pRouter: () -> Unit,
    onAddMagnet: (String) -> Unit,
    onAddTorrentBytes: (ByteArray) -> Unit,
    onAnnounce: (TorrentEntry) -> Unit,
    onTogglePaused: (String) -> Unit,
    onToggleSequential: (String) -> Unit,
    onSendToLibrary: (TorrentEntry) -> Unit,
    onDelete: (String) -> Unit,
    onExportJson: () -> String,
    onImportJson: (String) -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isI2p = network == TorrentNetwork.I2P_ANONYMOUS
    val blockedClearnet = !isI2p && i2pOnlyMode

    var magnetInput by remember { mutableStateOf("") }
    var showQrScanner by remember { mutableStateOf(false) }
    var qrPayload by remember { mutableStateOf<Triple<String, String, String>?>(null) }

    val torrentFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }.getOrNull()
            }
            if (bytes != null) onAddTorrentBytes(bytes)
            else onMessage("Could not read .torrent file")
        }
    }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val json = onExportJson()
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                    }
                }
                onMessage(if (isI2p) "Exported I2P torrents JSON" else "Exported BitTorrent JSON")
            }.onFailure { onMessage("Export failed: ${it.message}") }
        }
    }

    val importJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val json = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
            }
            if (json != null) onImportJson(json)
            else onMessage("Could not read JSON file")
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Network isolation / router header
        if (blockedClearnet) {
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth().testTag("bt_blocked_banner"),
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Rounded.Security,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(28.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = "BitTorrent Blocked (I2P-Only Mode)",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Text(
                            text = "Normal clearnet internet and BitTorrent are hard-blocked so traffic cannot leak outside I2P. Disable I2P-Only Mode in Settings to re-enable.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.9f),
                        )
                    }
                }
            }
            return@Column
        }

        if (isI2p) {
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth().testTag("i2p_router_card"),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "External Private Router",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            )
                            Text(
                                "Control $i2cpHost:$i2cpPort • Proxy $i2pProxyHost:$i2pProxyPort • Uses your external app",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                            )
                        }
                    }
                    routerStatus?.let { st ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (st.connected) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = st.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (st.connected) MaterialTheme.colorScheme.onSecondaryContainer
                                else MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilledTonalButton(
                            onClick = onProbeI2pRouter,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("i2p_probe_button"),
                        ) {
                            Icon(Icons.Rounded.Router, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Test Router", maxLines = 1)
                        }
                    }
                    Text(
                        text = "Only private .i2p trackers are allowed here. Standard web trackers are blocked.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Standard Torrents",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    )
                    Text(
                        "Kept separate from private torrents. Supports .torrent files, magnet links, QR sharing, tracker updates, and library handoff.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Add magnet / file / import / export bar
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = magnetInput,
                    onValueChange = { magnetInput = it },
                    label = { Text(if (isI2p) "I2P Magnet URI (.b32.i2p)" else "Magnet URI (v1 / v2 / hybrid)") },
                    placeholder = { Text("magnet:?xt=urn:btih:…") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().testTag(if (isI2p) "i2p_magnet_input" else "bt_magnet_input"),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = {
                            onAddMagnet(magnetInput)
                            magnetInput = ""
                        },
                        enabled = magnetInput.isNotBlank(),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(if (isI2p) "i2p_add_button" else "bt_add_button"),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add Magnet", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                    FilledTonalButton(
                        onClick = { torrentFilePicker.launch(arrayOf("application/x-bittorrent", "*/*")) },
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(if (isI2p) "i2p_import_file" else "bt_import_file"),
                    ) {
                        Icon(Icons.Rounded.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(".torrent", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = { showQrScanner = true },
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(if (isI2p) "i2p_scan_qr" else "bt_scan_qr"),
                    ) {
                        Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Scan QR", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = { exportJsonLauncher.launch(if (isI2p) "rc-i2p-torrents.json" else "rc-bt-torrents.json") },
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.Rounded.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Export", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = { importJsonLauncher.launch(arrayOf("application/json", "*/*")) },
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Import", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        // List
        if (torrents.isEmpty()) {
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp).fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = if (isI2p) Icons.Rounded.Shield else Icons.Rounded.Download,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(30.dp),
                    )
                    Text(
                        if (isI2p) "No I2P torrents yet" else "No BitTorrent items yet",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        if (isI2p) "Paste a magnet with .b32.i2p tracker, scan a QR, or import a .torrent file."
                        else "Paste a magnet link, scan a QR code, or import a .torrent file.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            torrents.forEach { entry ->
                val specBadge = when {
                    entry.isHybrid -> "Hybrid"
                    entry.infoHashV2Hex != null -> "v2"
                    else -> "v1"
                }
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = if (isI2p) Icons.Rounded.Shield else Icons.Rounded.Download,
                                contentDescription = null,
                                tint = if (entry.paused) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.name,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = buildString {
                                        append(specBadge)
                                        if (entry.totalSizeBytes > 0L) append(" • ${formatBytes(entry.totalSizeBytes)}")
                                        append(" • ${entry.trackers.size} tracker(s)")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            IconButton(
                                onClick = {
                                    qrPayload = Triple(
                                        if (isI2p) "I2P Magnet QR" else "BitTorrent Magnet QR",
                                        entry.name,
                                        entry.magnetUri,
                                    )
                                },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(Icons.Rounded.QrCode2, contentDescription = "Show magnet QR")
                            }
                            IconButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("Magnet URI", entry.magnetUri))
                                    onMessage("Copied magnet URI")
                                },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy magnet URI")
                            }
                        }
                        Text(
                            text = "${entry.lastStatus} • Peers: ${entry.lastPeersCount} • Seeds: ${entry.lastSeedersCount}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            FilterChip(
                                selected = entry.streamSequential,
                                onClick = { onToggleSequential(entry.id) },
                                label = { Text("In order", maxLines = 1) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                            Spacer(Modifier.weight(1f))
                            IconButton(
                                onClick = { onAnnounce(entry) },
                                enabled = !entry.paused,
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(Icons.Rounded.Sync, contentDescription = "Announce tracker")
                            }
                            IconButton(
                                onClick = { onSendToLibrary(entry) },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(Icons.Rounded.VideoLibrary, contentDescription = "Send to Library")
                            }
                            IconButton(
                                onClick = { onTogglePaused(entry.id) },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    if (entry.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                    contentDescription = if (entry.paused) "Resume" else "Pause",
                                )
                            }
                            IconButton(
                                onClick = { onDelete(entry.id) },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete torrent")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showQrScanner) {
        QrScannerDialog(
            title = if (isI2p) "Scan Private Magnet QR" else "Scan Magnet QR",
            subtitle = if (isI2p) "Must use a private .i2p tracker." else "Scan a magnet link QR code.",
            onResult = { scanned ->
                showQrScanner = false
                onAddMagnet(scanned)
            },
            onDismiss = { showQrScanner = false },
        )
    }

    qrPayload?.let { (title, subtitle, payload) ->
        QrDisplayDialog(
            title = title,
            subtitle = subtitle,
            content = payload,
            onDismiss = { qrPayload = null },
        )
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> "%.2f GB".format(gb)
        mb >= 1.0 -> "%.1f MB".format(mb)
        kb >= 1.0 -> "%.0f KB".format(kb)
        else -> "$bytes B"
    }
}
