package com.example.reticulum.ui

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.reticulum.ReticulumManager
import com.example.reticulum.data.RrcHub
import com.example.reticulum.data.RrcMessage
import com.example.reticulum.data.normalizeRoomName
import com.example.util.QrDisplayDialog

@Composable
fun RrcScreen(
    manager: ReticulumManager,
    onMessage: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val store by manager.store.collectAsStateWithLifecycle()
    val hubs = store.rrcHubs
    val prefillHubId by manager.prefillRrcHubId.collectAsStateWithLifecycle()

    var selectedHubId by remember { mutableStateOf<String?>(null) }
    var selectedRoomId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(prefillHubId) {
        val target = prefillHubId ?: return@LaunchedEffect
        selectedHubId = target
        selectedRoomId = null
        manager.consumePrefillRrcHub()
    }
    val activeHub = hubs.firstOrNull { it.id == selectedHubId } ?: hubs.firstOrNull()
    val activeRoom = activeHub?.rooms?.firstOrNull { it.id == selectedRoomId } ?: activeHub?.rooms?.firstOrNull()
    var qrHub by remember { mutableStateOf<RrcHub?>(null) }

    qrHub?.let { h ->
        QrDisplayDialog(
            title = h.name,
            subtitle = "RRC Hub address",
            content = h.address,
            onDismiss = { qrHub = null },
        )
    }

    var searchQuery by remember { mutableStateOf("") }
    var draftMsg by remember { mutableStateOf("") }
    var editingHub by remember { mutableStateOf<RrcHub?>(null) }
    var showHubDialog by remember { mutableStateOf(false) }
    var hubName by remember { mutableStateOf("") }
    var hubAddr by remember { mutableStateOf("") }
    var hostLocally by remember { mutableStateOf(true) }
    var showAddRoom by remember { mutableStateOf(false) }
    var roomName by remember { mutableStateOf("") }
    var roomTopic by remember { mutableStateOf("") }
    var showRenameRoom by remember { mutableStateOf(false) }
    var showParticipants by remember { mutableStateOf(false) }
    var editingMessage by remember { mutableStateOf<RrcMessage?>(null) }
    var editMsgDraft by remember { mutableStateOf("") }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(manager.exportRrcHubsJson()) }
            onMessage("Exported RRC hubs JSON")
        }.onFailure { onMessage("Export failed") }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            manager.importRrcHubsJson(raw)
        }.onFailure { onMessage("Import failed") }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(onClick = { editingHub = null; hubName = ""; hubAddr = ""; hostLocally = true; showHubDialog = true }, modifier = Modifier.weight(1f).height(48.dp).testTag("rrc_add_hub_button")) {
                Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Add / Host Hub")
            }
            if (activeHub != null) {
                OutlinedButton(onClick = { roomName = ""; roomTopic = ""; showAddRoom = true }, modifier = Modifier.height(48.dp).testTag("rrc_add_room_button")) {
                    Text("+ Room")
                }
            }
            IconButton(onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) }) { Icon(Icons.Rounded.FileUpload, "Import hubs JSON") }
            IconButton(onClick = { exportLauncher.launch("rrc_hubs.json") }) { Icon(Icons.Rounded.FileDownload, "Export hubs JSON") }
        }

        if (hubs.isEmpty()) {
            EmptyHintCard("No RRC hubs yet", "Host a local CBOR hub or add a remote hub address. Supports /join, /part, /nick, /topic, /me, /msg, /clear, /help.")
            Spacer(Modifier.weight(1f))
        } else {
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                hubs.forEach { h ->
                    FilterChip(selected = h.id == activeHub?.id, onClick = { selectedHubId = h.id }, label = { Text(h.name + if (h.hostedLocally) " (Host)" else "") })
                }
                if (activeHub != null) {
                    IconButton(onClick = { manager.announceRrcHub(activeHub.id) }) {
                        Icon(Icons.Rounded.Campaign, "Announce hub", Modifier.size(18.dp))
                    }
                    IconButton(onClick = { qrHub = activeHub }) {
                        Icon(Icons.Rounded.QrCode2, "Share hub QR", Modifier.size(18.dp))
                    }
                    IconButton(onClick = { editingHub = activeHub; hubName = activeHub.name; hubAddr = activeHub.address; hostLocally = activeHub.hostedLocally; showHubDialog = true }) {
                        Icon(Icons.Rounded.Edit, "Edit hub", Modifier.size(18.dp))
                    }
                    IconButton(onClick = { manager.deleteRrcHub(activeHub.id) }) {
                        Icon(Icons.Rounded.Delete, "Delete hub", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
            if (activeHub != null) {
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    activeHub.rooms.forEach { r ->
                        FilterChip(selected = r.id == activeRoom?.id, onClick = { selectedRoomId = r.id }, label = { Text(normalizeRoomName(r.name) + if (!r.joined) " (left)" else "") })
                    }
                }
            }
            OutlinedTextField(value = searchQuery, onValueChange = { searchQuery = it }, label = { Text("Search messages") }, singleLine = true, modifier = Modifier.fillMaxWidth())

            if (activeHub != null && activeRoom != null) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        val rttSuffix = activeHub.lastRttMs?.let { " • ${it}ms" }.orEmpty()
                        Text(normalizeRoomName(activeRoom.name) + rttSuffix, fontWeight = FontWeight.Bold)
                        Text("${activeRoom.participants.size} online • ${activeRoom.topic.ifBlank { "No topic" }}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row {
                        IconButton(onClick = { showParticipants = true }) { Icon(Icons.Rounded.Group, "Participants") }
                        IconButton(onClick = { manager.togglePartRrcRoom(activeHub.id, activeRoom.id) }) { Icon(Icons.Rounded.Logout, if (activeRoom.joined) "Leave room" else "Rejoin room") }
                        IconButton(onClick = { roomName = activeRoom.name; roomTopic = activeRoom.topic; showRenameRoom = true }) { Icon(Icons.Rounded.Edit, "Edit room") }
                        IconButton(onClick = { manager.clearRrcRoomMessages(activeHub.id, activeRoom.id) }) { Icon(Icons.Rounded.DeleteSweep, "Clear messages") }
                        IconButton(onClick = { manager.deleteRrcRoom(activeHub.id, activeRoom.id) }) { Icon(Icons.Rounded.Delete, "Delete room", tint = MaterialTheme.colorScheme.error) }
                    }
                }

                val filtered = remember(activeRoom.messages, searchQuery) {
                    activeRoom.messages.filter {
                        searchQuery.isBlank() || it.text.contains(searchQuery, ignoreCase = true) || it.author.contains(searchQuery, ignoreCase = true)
                    }
                }
                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(filtered, key = { it.id }) { m ->
                        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                            Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(m.author + if (m.editedAtMs != null) " • Edited" else "", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    Text(
                                        text = if (m.isAction) "* ${m.text}" else m.text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontStyle = if (m.isAction) FontStyle.Italic else FontStyle.Normal,
                                    )
                                }
                                IconButton(onClick = { editingMessage = m; editMsgDraft = m.text }) { Icon(Icons.Rounded.Edit, "Edit message", Modifier.size(18.dp)) }
                                IconButton(onClick = { manager.deleteRrcMessage(activeHub.id, activeRoom.id, m.id) }) { Icon(Icons.Rounded.Delete, "Delete message", Modifier.size(18.dp)) }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val immediateCmds = setOf("/who", "/list", "/stats", "/ping", "/part", "/clear", "/help")
                    listOf("/who", "/list", "/stats", "/ping", "/me ", "/notice ", "/join ", "/part", "/nick ", "/topic ", "/msg ", "/clear", "/help").forEach { cmd ->
                        val trimmedCmd = cmd.trim()
                        FilterChip(
                            selected = false,
                            onClick = {
                                if (trimmedCmd in immediateCmds) {
                                    manager.sendRrcMessage(activeHub.id, activeRoom.id, trimmedCmd)
                                } else {
                                    draftMsg = cmd
                                }
                            },
                            label = { Text(trimmedCmd) },
                            modifier = Modifier.testTag("rrc_cmd_${trimmedCmd.removePrefix("/")}"),
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = draftMsg,
                        onValueChange = { draftMsg = it },
                        placeholder = { Text("Message or /command…") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    FilledIconButton(
                        onClick = { if (draftMsg.isNotBlank()) { manager.sendRrcMessage(activeHub.id, activeRoom.id, draftMsg); draftMsg = "" } },
                        modifier = Modifier.size(52.dp),
                    ) { Icon(Icons.AutoMirrored.Rounded.Send, "Send message") }
                }
            }
        }
    }

    if (showHubDialog) {
        AlertDialog(
            onDismissRequest = { showHubDialog = false },
            title = { Text(if (editingHub != null) "Edit RRC Hub" else "Add or Host RRC Hub") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(hubName, { hubName = it }, label = { Text("Hub name") }, singleLine = true)
                    OutlinedTextField(hubAddr, { hubAddr = it }, label = { Text("Address (optional for local)") }, singleLine = true)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Host locally")
                        Switch(checked = hostLocally, onCheckedChange = { hostLocally = it })
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val existing = editingHub
                    if (existing != null) manager.editRrcHub(existing.id, hubName, hubAddr, hostLocally)
                    else manager.addOrHostRrcHub(hubName, hubAddr, hostLocally)
                    editingHub = null; hubName = ""; hubAddr = ""; showHubDialog = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showHubDialog = false }) { Text("Cancel") } },
        )
    }

    if (showAddRoom && activeHub != null) {
        AlertDialog(
            onDismissRequest = { showAddRoom = false },
            title = { Text("Create or Join Room") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(roomName, { roomName = it }, label = { Text("Room name") }, singleLine = true)
                    Text("Normalized: ${normalizeRoomName(roomName)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    OutlinedTextField(roomTopic, { roomTopic = it }, label = { Text("Topic") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = { manager.addOrJoinRrcRoom(activeHub.id, roomName, roomTopic); roomName = ""; roomTopic = ""; showAddRoom = false }) { Text("Join") }
            },
            dismissButton = { TextButton(onClick = { showAddRoom = false }) { Text("Cancel") } },
        )
    }

    if (showRenameRoom && activeHub != null && activeRoom != null) {
        AlertDialog(
            onDismissRequest = { showRenameRoom = false },
            title = { Text("Edit Room") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(roomName, { roomName = it }, label = { Text("Room name") }, singleLine = true)
                    Text("Normalized: ${normalizeRoomName(roomName)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    OutlinedTextField(roomTopic, { roomTopic = it }, label = { Text("Topic") }, singleLine = true)
                }
            },
            confirmButton = { Button(onClick = { manager.renameRrcRoom(activeHub.id, activeRoom.id, roomName, roomTopic); showRenameRoom = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { showRenameRoom = false }) { Text("Cancel") } },
        )
    }

    if (showParticipants && activeHub != null && activeRoom != null) {
        AlertDialog(
            onDismissRequest = { showParticipants = false },
            title = { Text("Participants (${activeRoom.participants.size})") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                    items(activeRoom.participants) { peer ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(peer, modifier = Modifier.weight(1f))
                            IconButton(onClick = { showParticipants = false; manager.prefillPeerAndOpenChat(peer, peer) }) {
                                Icon(Icons.Rounded.Chat, "Message peer", tint = MaterialTheme.colorScheme.primary)
                            }
                            if (activeHub.hostedLocally) {
                                IconButton(onClick = { manager.kickRrcParticipant(activeHub.id, activeRoom.id, peer) }) {
                                    Icon(Icons.Rounded.PersonRemove, "Kick participant", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showParticipants = false }) { Text("Close") } },
        )
    }

    editingMessage?.let { msg ->
        if (activeHub != null && activeRoom != null) {
            AlertDialog(
                onDismissRequest = { editingMessage = null },
                title = { Text("Edit Message") },
                text = { OutlinedTextField(editMsgDraft, { editMsgDraft = it }, modifier = Modifier.fillMaxWidth()) },
                confirmButton = { Button(onClick = { manager.editRrcMessage(activeHub.id, activeRoom.id, msg.id, editMsgDraft); editingMessage = null }) { Text("Save") } },
                dismissButton = { TextButton(onClick = { editingMessage = null }) { Text("Cancel") } },
            )
        }
    }
}
