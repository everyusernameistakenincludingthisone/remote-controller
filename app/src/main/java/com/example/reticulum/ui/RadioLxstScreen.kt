package com.example.reticulum.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.reticulum.ReticulumManager
import com.example.reticulum.data.AudioOutputRoute
import com.example.reticulum.data.RadioSourceType
import com.example.reticulum.data.RadioStation
import com.example.util.QrDisplayDialog

private fun listAudioUrisInTree(context: Context, treeUri: Uri): List<String> = runCatching {
    val docId = DocumentsContract.getTreeDocumentId(treeUri)
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
    val out = mutableListOf<String>()
    context.contentResolver.query(
        childrenUri,
        arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_MIME_TYPE),
        null, null, null,
    )?.use { c ->
        while (c.moveToNext() && out.size < 200) {
            val id = c.getString(0) ?: continue
            val mime = c.getString(1).orEmpty()
            if (mime.startsWith("audio/")) {
                out += DocumentsContract.buildDocumentUriUsingTree(treeUri, id).toString()
            }
        }
    }
    out
}.getOrDefault(emptyList())

@Composable
fun RadioLxstScreen(
    manager: ReticulumManager,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val store by manager.store.collectAsStateWithLifecycle()
    val activeId by manager.activeRadioStationId.collectAsStateWithLifecycle()
    val broadcasting by manager.radioBroadcasting.collectAsStateWithLifecycle()
    val volume by manager.radioVolume.collectAsStateWithLifecycle()
    val outputRoute by manager.radioOutputRoute.collectAsStateWithLifecycle()
    val trackLabel by manager.radioCurrentTrackLabel.collectAsStateWithLifecycle()
    val micLevel by manager.micLevel.collectAsStateWithLifecycle()
    val prefillStationId by manager.prefillRadioStationId.collectAsStateWithLifecycle()

    var editingStation by remember { mutableStateOf<RadioStation?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var sourceUrl by remember { mutableStateOf("") }
    var sourceType by remember { mutableStateOf(RadioSourceType.STREAM_URL) }

    LaunchedEffect(prefillStationId) {
        val target = prefillStationId ?: return@LaunchedEffect
        manager.store.value.radioStations.firstOrNull { it.id == target }?.let {
            onMessage("Loaded station ${it.name}")
        }
        manager.consumePrefillRadioStation()
    }
    var bitrate by remember { mutableIntStateOf(28) }
    var bufferMs by remember { mutableIntStateOf(3000) }
    var maxListeners by remember { mutableIntStateOf(5) }
    var shuffle by remember { mutableStateOf(false) }
    var hosted by remember { mutableStateOf(false) }
    var favoritesOnly by remember { mutableStateOf(false) }
    var qrStation by remember { mutableStateOf<RadioStation?>(null) }
    val pickedQueue = remember { mutableStateListOf<String>() }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(manager.exportRadioStationsJson()) }
            onMessage("Exported Radio stations JSON")
        }.onFailure { onMessage("Export failed") }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            manager.importRadioStationsJson(raw)
        }.onFailure { onMessage("Import failed") }
    }

    val scope = rememberCoroutineScope()
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        sourceUrl = treeUri.toString()
        scope.launch {
            val tracks = withContext(Dispatchers.IO) { listAudioUrisInTree(context, treeUri) }
            pickedQueue.clear()
            pickedQueue.addAll(tracks)
            onMessage("Loaded ${tracks.size} audio track(s) from folder")
        }
    }

    qrStation?.let { st ->
        QrDisplayDialog(
            title = st.name,
            subtitle = "Radio-LXST station (${st.bitrateKbps} kbps • ${st.bufferMs}ms buffer)",
            content = "radio-lxst://${manager.activeIdentity.destinationAddress}/${st.name}",
            onDismiss = { qrStation = null },
        )
    }

    val stations = remember(store.radioStations, favoritesOnly) {
        store.radioStations.filter { !favoritesOnly || it.favorite }
    }
    val activeStation = remember(store.radioStations, activeId) {
        store.radioStations.firstOrNull { it.id == activeId }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(
                onClick = {
                    editingStation = null; name = ""; description = ""; sourceUrl = ""; sourceType = RadioSourceType.STREAM_URL
                    bitrate = 28; bufferMs = 3000; maxListeners = 5; shuffle = false; hosted = false; pickedQueue.clear()
                    showEditor = true
                },
                modifier = Modifier.weight(1f).height(48.dp),
            ) { Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(4.dp)); Text("Add / Broadcast") }
            FilterChip(selected = favoritesOnly, onClick = { favoritesOnly = !favoritesOnly }, label = { Text("Favs") })
            IconButton(onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) }) {
                Icon(Icons.Rounded.FileUpload, "Import stations JSON")
            }
            IconButton(onClick = { exportLauncher.launch("radio_stations.json") }) {
                Icon(Icons.Rounded.FileDownload, "Export stations JSON")
            }
        }

        // Now Playing / Routing / Slot Meter
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), shape = RoundedCornerShape(18.dp)) {
            Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = if (activeStation != null) "${if (broadcasting) "Live" else "Playing"}: ${activeStation.name}" else "Radio Ready (~3s jitter buffer)",
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text("${(volume * 100).toInt()}%", color = MaterialTheme.colorScheme.primary)
                }
                if (trackLabel.isNotBlank()) {
                    Text(trackLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (broadcasting && activeStation?.sourceType == RadioSourceType.LIVE_MIC) {
                    LinearProgressIndicator(progress = { micLevel }, modifier = Modifier.fillMaxWidth().height(6.dp))
                }
                Slider(value = volume, onValueChange = manager::setRadioVolume, valueRange = 0f..1f)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AudioOutputRoute.entries.forEach { route ->
                        FilterChip(selected = outputRoute == route, onClick = { manager.setRadioOutputRoute(route) }, label = { Text(route.label) })
                    }
                }
                if (activeStation != null) {
                    val estUploadKbps = activeStation.bitrateKbps * maxOf(1, activeStation.activeListeners)
                    Text(
                        "Buffer ${activeStation.bufferMs}ms • Slots ${activeStation.activeListeners}/${activeStation.maxListeners} • ~$estUploadKbps kbps upload",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("/radio next", "/radio prev", "/radio stop", "/radio status").forEach { cmd ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    when (cmd) {
                                        "/radio next" -> manager.radioSkipTrack(1)
                                        "/radio prev" -> manager.radioSkipTrack(-1)
                                        "/radio stop" -> manager.stopRadio()
                                        else -> onMessage("Playing: ${activeStation.name}")
                                    }
                                },
                                label = { Text(cmd) },
                            )
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        if (activeStation.queueUris.isNotEmpty()) {
                            Row {
                                IconButton(onClick = { manager.radioSkipTrack(-1) }) { Icon(Icons.Rounded.SkipPrevious, "Previous track") }
                                IconButton(onClick = {
                                    manager.upsertRadioStation(activeStation.copy(shuffle = !activeStation.shuffle))
                                }) {
                                    Icon(Icons.Rounded.Shuffle, "Toggle shuffle", tint = if (activeStation.shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { manager.radioSkipTrack(1) }) { Icon(Icons.Rounded.SkipNext, "Next track") }
                            }
                        } else {
                            Spacer(Modifier.width(1.dp))
                        }
                        OutlinedButton(onClick = manager::stopRadio) { Icon(Icons.Rounded.Stop, null); Text("Stop") }
                    }
                }
            }
        }

        if (stations.isEmpty()) {
            EmptyHintCard("No stations yet", "Add a Radio-LXST stream URL, SAF local music folder, or live mic broadcast.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(stations, key = { it.id }) { st ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), shape = RoundedCornerShape(18.dp)) {
                        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(st.name + if (st.hostedLocally) " (Host)" else "", fontWeight = FontWeight.Bold)
                                    if (st.description.isNotBlank()) {
                                        Text(st.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Text(
                                        "${st.sourceType.label} • ${st.bitrateKbps} kbps • ${st.bufferMs}ms • ${st.activeListeners}/${st.maxListeners} slots",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(onClick = { manager.toggleRadioFavorite(st.id) }) {
                                    Icon(if (st.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Favorite", tint = if (st.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { if (activeId == st.id) manager.stopRadio() else manager.playRadioStation(st) }) {
                                    Icon(if (activeId == st.id) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, "Play or stop", tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                IconButton(onClick = {
                                    val uri = "radio-lxst://${manager.activeIdentity.destinationAddress}/${st.name}"
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("Radio-LXST URI", uri))
                                    onMessage("Copied station URI")
                                }) { Icon(Icons.Rounded.ContentCopy, "Copy station URI") }
                                IconButton(onClick = { qrStation = st }) { Icon(Icons.Rounded.QrCode2, "Share QR") }
                                IconButton(onClick = { manager.announceRadioStation(st) }) { Icon(Icons.Rounded.Campaign, "Announce station") }
                                IconButton(onClick = {
                                    editingStation = st; name = st.name; description = st.description; sourceUrl = st.sourceUriOrUrl; sourceType = st.sourceType
                                    bitrate = st.bitrateKbps; bufferMs = st.bufferMs; maxListeners = st.maxListeners
                                    shuffle = st.shuffle; hosted = st.hostedLocally
                                    pickedQueue.clear(); pickedQueue.addAll(st.queueUris); showEditor = true
                                }) { Icon(Icons.Rounded.Edit, "Edit station") }
                                IconButton(onClick = { manager.deleteRadioStation(st.id) }) { Icon(Icons.Rounded.Delete, "Delete station", tint = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        AlertDialog(
            onDismissRequest = { showEditor = false },
            title = { Text(if (editingStation != null) "Edit Radio-LXST Station" else "Add Radio-LXST Station") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Station name") }, singleLine = true)
                    OutlinedTextField(description, { description = it }, label = { Text("Description (optional)") }, singleLine = true)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        RadioSourceType.entries.forEach { t ->
                            FilterChip(selected = sourceType == t, onClick = { sourceType = t }, label = { Text(t.label) })
                        }
                    }
                    if (sourceType == RadioSourceType.STREAM_URL) {
                        OutlinedTextField(sourceUrl, { sourceUrl = it }, label = { Text("Stream URL") }, singleLine = true)
                    } else if (sourceType == RadioSourceType.LOCAL_FOLDER) {
                        OutlinedButton(onClick = { folderPicker.launch(null) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Rounded.FolderOpen, null); Spacer(Modifier.width(6.dp))
                            Text(if (pickedQueue.isEmpty()) "Pick Music Folder" else "${pickedQueue.size} track(s) loaded")
                        }
                    }
                    Text(
                        "Bitrate: $bitrate kbps • Buffer: ${bufferMs}ms • Slots: $maxListeners (peak ~${bitrate * maxListeners} kbps)",
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Slider(value = bitrate.toFloat(), onValueChange = { bitrate = it.toInt() }, valueRange = 8f..128f)
                    Slider(value = bufferMs.toFloat(), onValueChange = { bufferMs = it.toInt() }, valueRange = 500f..6000f)
                    Slider(value = maxListeners.toFloat(), onValueChange = { maxListeners = it.toInt() }, valueRange = 1f..20f)
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Broadcast as host")
                        Switch(hosted, { hosted = it })
                    }
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Shuffle folder queue")
                        Switch(shuffle, { shuffle = it })
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val clean = name.trim()
                    if (clean.isNotEmpty()) {
                        val existing = editingStation
                        manager.upsertRadioStation(
                            RadioStation(
                                id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                                name = clean,
                                description = description.trim(),
                                sourceType = sourceType,
                                sourceUriOrUrl = sourceUrl.trim(),
                                bitrateKbps = bitrate,
                                bufferMs = bufferMs,
                                favorite = existing?.favorite ?: false,
                                hostedLocally = hosted,
                                maxListeners = maxListeners,
                                activeListeners = existing?.activeListeners ?: 0,
                                shuffle = shuffle,
                                queueUris = pickedQueue.toList(),
                            ),
                        )
                    } else onMessage("Enter a station name")
                    editingStation = null; name = ""; description = ""; sourceUrl = ""; showEditor = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showEditor = false }) { Text("Cancel") } },
        )
    }
}
