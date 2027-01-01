package com.example.reticulum.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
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
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.HearingDisabled
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.QrCode2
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.reticulum.ReticulumManager
import com.example.reticulum.data.AudioOutputRoute
import com.example.reticulum.data.LxstVoiceProfile
import com.example.reticulum.data.PartyLineRoom
import com.example.util.QrDisplayDialog

@Composable
fun PartyLineScreen(
    manager: ReticulumManager,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val store by manager.store.collectAsStateWithLifecycle()
    val activeRoomId by manager.activePartyLineId.collectAsStateWithLifecycle()
    val muted by manager.partyMuted.collectAsStateWithLifecycle()
    val deafened by manager.partyDeafened.collectAsStateWithLifecycle()
    val ptt by manager.partyPttActive.collectAsStateWithLifecycle()
    val micLevel by manager.micLevel.collectAsStateWithLifecycle()
    val prefillRoomId by manager.prefillPartyLineId.collectAsStateWithLifecycle()
    val outputRoute by manager.radioOutputRoute.collectAsStateWithLifecycle()
    var highlightedRoomId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(prefillRoomId) {
        val target = prefillRoomId ?: return@LaunchedEffect
        highlightedRoomId = target
        manager.consumePrefillPartyLine()
    }

    var search by remember { mutableStateOf("") }
    var editingRoom by remember { mutableStateOf<PartyLineRoom?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var hosted by remember { mutableStateOf(true) }
    var profile by remember { mutableStateOf(LxstVoiceProfile.OPUS_VOICE) }
    var allowListOnly by remember { mutableStateOf(false) }
    var allowedCsv by remember { mutableStateOf("") }
    var qrRoom by remember { mutableStateOf<PartyLineRoom?>(null) }
    var pendingJoinId by remember { mutableStateOf<String?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(manager.exportPartyLineRoomsJson()) }
            onMessage("Exported PartyLine rooms JSON")
        }.onFailure { onMessage("Export failed") }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            manager.importPartyLineRoomsJson(raw)
        }.onFailure { onMessage("Import failed") }
    }

    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val id = pendingJoinId; pendingJoinId = null
        if (granted && id != null) manager.joinPartyLine(id)
        else if (!granted) onMessage("Microphone permission is needed to speak in PartyLine")
    }

    fun joinRoom(roomId: String) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            manager.joinPartyLine(roomId)
        } else { pendingJoinId = roomId; micPerm.launch(Manifest.permission.RECORD_AUDIO) }
    }

    qrRoom?.let { r ->
        QrDisplayDialog(
            title = r.name,
            subtitle = "PartyLine room address (${r.profile.label})",
            content = r.hostAddress,
            onDismiss = { qrRoom = null },
        )
    }

    val filtered = remember(store.partyLineRooms, search) {
        store.partyLineRooms.filter {
            search.isBlank() || it.name.contains(search, true) || it.description.contains(search, true)
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(search, { search = it }, label = { Text("Search rooms") }, singleLine = true, modifier = Modifier.weight(1f))
            IconButton(onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) }) {
                Icon(Icons.Rounded.FileUpload, "Import rooms JSON")
            }
            IconButton(onClick = { exportLauncher.launch("partyline_rooms.json") }) {
                Icon(Icons.Rounded.FileDownload, "Export rooms JSON")
            }
            FilledTonalButton(
                onClick = {
                    editingRoom = null; name = ""; desc = ""; hosted = true
                    profile = LxstVoiceProfile.OPUS_VOICE; allowListOnly = false; allowedCsv = ""; showEditor = true
                },
                modifier = Modifier.height(52.dp),
            ) { Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(4.dp)); Text("New") }
        }

        activeRoomId?.let { id ->
            val current = store.partyLineRooms.firstOrNull { it.id == id }
            if (current != null) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)), shape = RoundedCornerShape(18.dp)) {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Live: ${current.name} • ${current.participants.size} peer(s)", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        LinearProgressIndicator(progress = { if (muted) 0f else micLevel }, modifier = Modifier.fillMaxWidth().height(6.dp))
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = muted, onClick = manager::togglePartyMute, label = { Text(if (muted) "Muted" else "Mute") }, leadingIcon = { Icon(if (muted) Icons.Rounded.MicOff else Icons.Rounded.Mic, null) })
                            FilterChip(selected = deafened, onClick = manager::togglePartyDeafen, label = { Text(if (deafened) "Deafened" else "Deafen") }, leadingIcon = { Icon(Icons.Rounded.HearingDisabled, null) })
                            FilterChip(selected = ptt, onClick = { manager.setPartyPtt(!ptt) }, label = { Text(if (ptt) "Talking (PTT)" else "Push-to-Talk") })
                        }
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AudioOutputRoute.entries.forEach { route ->
                                FilterChip(selected = outputRoute == route, onClick = { manager.setAudioOutputRoute(route) }, label = { Text(route.label) })
                            }
                        }
                        if (current.participants.isNotEmpty()) {
                            Text("In room: ${current.participants.joinToString(", ")}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        OutlinedButton(onClick = manager::leavePartyLine, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Leave Room") }
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            EmptyHintCard("No voice rooms yet", "Create or host a group voice room to talk with people over the mesh.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filtered, key = { it.id }) { room ->
                    val isHighlighted = room.id == highlightedRoomId
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (isHighlighted) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(room.name + if (room.hostedLocally) " (Host)" else "", fontWeight = FontWeight.Bold)
                                    Text(
                                        "${room.profile.label} • ${if (room.allowListOnly) "Allow-list" else "Open"} • ${room.description.ifBlank { "Group voice room" }}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(onClick = { qrRoom = room }) { Icon(Icons.Rounded.QrCode2, "Room QR") }
                                IconButton(onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("PartyLine Address", room.hostAddress))
                                    onMessage("Copied room address")
                                }) { Icon(Icons.Rounded.ContentCopy, "Copy address") }
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                IconButton(onClick = {
                                    editingRoom = room; name = room.name; desc = room.description; hosted = room.hostedLocally
                                    profile = room.profile; allowListOnly = room.allowListOnly; allowedCsv = room.allowedAddresses.joinToString(", ")
                                    showEditor = true
                                }) { Icon(Icons.Rounded.Edit, "Edit room") }
                                IconButton(onClick = { manager.announcePartyLineRoom(room.id) }) { Icon(Icons.Rounded.Campaign, "Announce room") }
                                IconButton(onClick = { manager.deletePartyLineRoom(room.id) }) { Icon(Icons.Rounded.Delete, "Delete room", tint = MaterialTheme.colorScheme.error) }
                            }
                            if (activeRoomId != room.id) {
                                Button(onClick = { joinRoom(room.id) }, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Join Voice Room") }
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
            title = { Text(if (editingRoom != null) "Edit PartyLine Room" else "Create PartyLine Room") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Room name") }, singleLine = true)
                    OutlinedTextField(desc, { desc = it }, label = { Text("Description") }, singleLine = true)
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Host locally")
                        Switch(hosted, { hosted = it })
                    }
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Allow-list only")
                        Switch(allowListOnly, { allowListOnly = it })
                    }
                    if (allowListOnly) {
                        OutlinedTextField(allowedCsv, { allowedCsv = it }, label = { Text("Allowed addresses (comma-separated)") }, minLines = 2)
                        if (store.contacts.isNotEmpty()) {
                            val currentSet = allowedCsv.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                store.contacts.forEach { c ->
                                    val addrLower = c.address.trim().lowercase()
                                    val selected = addrLower in currentSet
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            val list = allowedCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
                                            if (selected) list.removeAll { it.equals(c.address.trim(), ignoreCase = true) }
                                            else list.add(c.address.trim())
                                            allowedCsv = list.joinToString(", ")
                                        },
                                        label = { Text(c.name) },
                                    )
                                }
                            }
                        }
                    }
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        LxstVoiceProfile.entries.forEach { p ->
                            FilterChip(selected = profile == p, onClick = { profile = p }, label = { Text(p.label) })
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val allowed = allowedCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    manager.upsertPartyLineRoom(editingRoom?.id, name, desc, hosted, profile, allowListOnly, allowed)
                    editingRoom = null; name = ""; desc = ""; showEditor = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showEditor = false }) { Text("Cancel") } },
        )
    }
}
