package com.example.reticulum.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.reticulum.ReticulumManager
import com.example.reticulum.data.RrcHub
import com.example.reticulum.data.RrcMessage
import com.example.reticulum.data.normalizeRoomName
import com.example.util.QrDisplayDialog

private data class RrcQuickAction(
    val label: String,
    val command: String,
    val immediate: Boolean,
)

private val RRC_QUICK_ACTIONS = listOf(
    RrcQuickAction("Who's here", "/who", immediate = true),
    RrcQuickAction("Room list", "/list", immediate = true),
    RrcQuickAction("Check ping", "/ping", immediate = true),
    RrcQuickAction("Hub info", "/stats", immediate = true),
    RrcQuickAction("Action", "/me ", immediate = false),
    RrcQuickAction("Nickname", "/nick ", immediate = false),
    RrcQuickAction("Set topic", "/topic ", immediate = false),
    RrcQuickAction("Join room", "/join ", immediate = false),
    RrcQuickAction("Direct msg", "/msg ", immediate = false),
    RrcQuickAction("Notice", "/notice ", immediate = false),
    RrcQuickAction("Leave room", "/part", immediate = true),
    RrcQuickAction("Clear chat", "/clear", immediate = true),
    RrcQuickAction("Help", "/help", immediate = true),
)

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
            subtitle = "Chat Hub Address",
            content = h.address,
            onDismiss = { qrHub = null },
        )
    }

    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showCommands by remember { mutableStateOf(false) }
    var showHubMenu by remember { mutableStateOf(false) }
    var showRoomMenu by remember { mutableStateOf(false) }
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
            onMessage("Exported chat hubs")
        }.onFailure { onMessage("Export failed") }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            manager.importRrcHubsJson(raw)
        }.onFailure { onMessage("Import failed") }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (hubs.isEmpty()) {
            // Friendly onboarding empty state for everyday users
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            ) {
                Column(
                    modifier = Modifier.padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Forum,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(44.dp),
                    )
                    Text("Group Chat Rooms", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        text = "Join a community chat hub to talk in channels like #general, or start your own hub right on this device.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = {
                            editingHub = null
                            hubName = ""
                            hubAddr = ""
                            hostLocally = true
                            showHubDialog = true
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("rrc_add_hub_button"),
                    ) {
                        Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Start My Own Hub")
                    }
                    OutlinedButton(
                        onClick = {
                            editingHub = null
                            hubName = ""
                            hubAddr = ""
                            hostLocally = false
                            showHubDialog = true
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("rrc_join_hub_button"),
                    ) {
                        Text("Join a Hub with Address")
                    }
                    TextButton(
                        onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) },
                        modifier = Modifier.height(48.dp),
                    ) {
                        Icon(Icons.Rounded.FileUpload, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import Saved Hubs")
                    }
                }
            }
            Spacer(Modifier.weight(1f))
        } else {
            // Simple Hub Picker Row + Clean Overflow Menu
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    hubs.forEach { h ->
                        val label = if (h.hostedLocally) "${h.name} (Local)" else h.name
                        FilterChip(
                            selected = h.id == activeHub?.id,
                            onClick = { selectedHubId = h.id; selectedRoomId = null },
                            label = { Text(label, maxLines = 1) },
                        )
                    }
                }
                IconButton(
                    onClick = {
                        editingHub = null
                        hubName = ""
                        hubAddr = ""
                        hostLocally = false
                        showHubDialog = true
                    },
                    modifier = Modifier.testTag("rrc_add_hub_button"),
                ) {
                    Icon(Icons.Rounded.Add, "Join or start hub")
                }
                Box {
                    IconButton(
                        onClick = { showHubMenu = true },
                        modifier = Modifier.testTag("rrc_hub_menu_button"),
                    ) {
                        Icon(Icons.Rounded.MoreVert, "Hub options")
                    }
                    DropdownMenu(expanded = showHubMenu, onDismissRequest = { showHubMenu = false }) {
                        if (activeHub != null) {
                            DropdownMenuItem(
                                text = { Text("Announce Hub") },
                                leadingIcon = { Icon(Icons.Rounded.Campaign, null) },
                                onClick = { showHubMenu = false; manager.announceRrcHub(activeHub.id) },
                            )
                            DropdownMenuItem(
                                text = { Text("Share Hub QR") },
                                leadingIcon = { Icon(Icons.Rounded.QrCode2, null) },
                                onClick = { showHubMenu = false; qrHub = activeHub },
                            )
                            DropdownMenuItem(
                                text = { Text("Edit Hub") },
                                leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                                onClick = {
                                    showHubMenu = false
                                    editingHub = activeHub
                                    hubName = activeHub.name
                                    hubAddr = activeHub.address
                                    hostLocally = activeHub.hostedLocally
                                    showHubDialog = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Delete Hub", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                onClick = { showHubMenu = false; manager.deleteRrcHub(activeHub.id) },
                            )
                            HorizontalDivider()
                        }
                        DropdownMenuItem(
                            text = { Text("Import Hubs") },
                            leadingIcon = { Icon(Icons.Rounded.FileUpload, null) },
                            onClick = { showHubMenu = false; importLauncher.launch(arrayOf("application/json", "*/*")) },
                        )
                        DropdownMenuItem(
                            text = { Text("Export Hubs") },
                            leadingIcon = { Icon(Icons.Rounded.FileDownload, null) },
                            onClick = { showHubMenu = false; exportLauncher.launch("rrc_hubs.json") },
                        )
                    }
                }
            }

            // Room selector pills + quick "+ Room" chip
            if (activeHub != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    activeHub.rooms.forEach { r ->
                        val roomLabel = normalizeRoomName(r.name) + if (!r.joined) " (left)" else ""
                        FilterChip(
                            selected = r.id == activeRoom?.id,
                            onClick = { selectedRoomId = r.id },
                            label = { Text(roomLabel, maxLines = 1) },
                        )
                    }
                    FilterChip(
                        selected = false,
                        onClick = { roomName = ""; roomTopic = ""; showAddRoom = true },
                        label = { Text("+ Room") },
                        modifier = Modifier.testTag("rrc_add_room_button"),
                    )
                }
            }

            if (activeHub != null && activeRoom != null) {
                // Clean Room Header Card
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            val rttSuffix = activeHub.lastRttMs?.let { " • ${it}ms" }.orEmpty()
                            Text(
                                text = normalizeRoomName(activeRoom.name) + rttSuffix,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${activeRoom.participants.size} people" +
                                    if (activeRoom.topic.isNotBlank()) " • ${activeRoom.topic}" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = { showSearch = !showSearch; if (!showSearch) searchQuery = "" }) {
                            Icon(if (showSearch) Icons.Rounded.Close else Icons.Rounded.Search, "Search messages")
                        }
                        IconButton(onClick = { showParticipants = true }) {
                            Icon(Icons.Rounded.Group, "People in room")
                        }
                        Box {
                            IconButton(
                                onClick = { showRoomMenu = true },
                                modifier = Modifier.testTag("rrc_room_menu_button"),
                            ) {
                                Icon(Icons.Rounded.MoreVert, "Room options")
                            }
                            DropdownMenu(expanded = showRoomMenu, onDismissRequest = { showRoomMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text(if (activeRoom.joined) "Leave Room" else "Rejoin Room") },
                                    leadingIcon = { Icon(Icons.Rounded.Logout, null) },
                                    onClick = { showRoomMenu = false; manager.togglePartRrcRoom(activeHub.id, activeRoom.id) },
                                )
                                DropdownMenuItem(
                                    text = { Text("Edit Room Name / Topic") },
                                    leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                                    onClick = {
                                        showRoomMenu = false
                                        roomName = activeRoom.name
                                        roomTopic = activeRoom.topic
                                        showRenameRoom = true
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Clear Chat History") },
                                    leadingIcon = { Icon(Icons.Rounded.DeleteSweep, null) },
                                    onClick = { showRoomMenu = false; manager.clearRrcRoomMessages(activeHub.id, activeRoom.id) },
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete Room", color = MaterialTheme.colorScheme.error) },
                                    leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                    onClick = { showRoomMenu = false; manager.deleteRrcRoom(activeHub.id, activeRoom.id) },
                                )
                            }
                        }
                    }
                }

                if (showSearch) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("Search messages in ${normalizeRoomName(activeRoom.name)}") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                val filtered = remember(activeRoom.messages, searchQuery) {
                    activeRoom.messages.filter {
                        searchQuery.isBlank() || it.text.contains(searchQuery, ignoreCase = true) || it.author.contains(searchQuery, ignoreCase = true)
                    }
                }

                if (filtered.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(24.dp),
                        ) {
                            Icon(Icons.Rounded.Chat, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(32.dp))
                            Text(
                                text = if (searchQuery.isBlank()) "No messages yet" else "No matching messages",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = if (searchQuery.isBlank()) "Say hello in ${normalizeRoomName(activeRoom.name)}!" else "Try a different search word.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(filtered, key = { it.id }) { m ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = m.author + if (m.editedAtMs != null) " • edited" else "",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        Text(
                                            text = if (m.isAction) "* ${m.text}" else m.text,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontStyle = if (m.isAction) FontStyle.Italic else FontStyle.Normal,
                                        )
                                    }
                                    IconButton(onClick = { editingMessage = m; editMsgDraft = m.text }) {
                                        Icon(Icons.Rounded.Edit, "Edit message", Modifier.size(18.dp))
                                    }
                                    IconButton(onClick = { manager.deleteRrcMessage(activeHub.id, activeRoom.id, m.id) }) {
                                        Icon(Icons.Rounded.Delete, "Delete message", Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                // Optional quick-actions / slash-command strip (collapsed by default so chat stays simple)
                if (showCommands) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        RRC_QUICK_ACTIONS.forEach { action ->
                            val cmdKey = action.command.trim().removePrefix("/")
                            FilterChip(
                                selected = false,
                                onClick = {
                                    if (action.immediate) {
                                        manager.sendRrcMessage(activeHub.id, activeRoom.id, action.command.trim())
                                    } else {
                                        draftMsg = action.command
                                    }
                                    showCommands = false
                                },
                                label = { Text("${action.label} (${action.command.trim()})") },
                                modifier = Modifier.testTag("rrc_cmd_$cmdKey"),
                            )
                        }
                    }
                }

                // Friendly Chat Composer
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalButton(
                        onClick = { showCommands = !showCommands },
                        modifier = Modifier.height(48.dp).testTag("rrc_commands_toggle"),
                    ) {
                        Icon(Icons.Rounded.Terminal, "Quick actions and commands", Modifier.size(18.dp))
                    }
                    OutlinedTextField(
                        value = draftMsg,
                        onValueChange = { draftMsg = it },
                        placeholder = { Text("Message ${normalizeRoomName(activeRoom.name)}…") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("rrc_message_input"),
                    )
                    FilledIconButton(
                        onClick = {
                            if (draftMsg.isNotBlank()) {
                                manager.sendRrcMessage(activeHub.id, activeRoom.id, draftMsg)
                                draftMsg = ""
                            }
                        },
                        modifier = Modifier.size(52.dp).testTag("rrc_send_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Send, "Send message")
                    }
                }
            } else {
                Spacer(Modifier.weight(1f))
            }
        }
    }

    if (showHubDialog) {
        AlertDialog(
            onDismissRequest = { showHubDialog = false },
            title = { Text(if (editingHub != null) "Edit Chat Hub" else if (hostLocally) "Start a Local Hub" else "Join a Chat Hub") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (hostLocally) {
                            "Creates a chat hub on your phone that others on the mesh can join."
                        } else {
                            "Paste a hub's address from Announces or a friend."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = hubName,
                        onValueChange = { hubName = it },
                        label = { Text("Hub name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (!hostLocally || editingHub != null) {
                        OutlinedTextField(
                            value = hubAddr,
                            onValueChange = { hubAddr = it },
                            label = { Text("Hub address") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Host on this device")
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
                }) { Text(if (editingHub != null) "Save" else if (hostLocally) "Create" else "Join") }
            },
            dismissButton = { TextButton(onClick = { showHubDialog = false }) { Text("Cancel") } },
        )
    }

    if (showAddRoom && activeHub != null) {
        AlertDialog(
            onDismissRequest = { showAddRoom = false },
            title = { Text("Join or Create Room") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = roomName,
                        onValueChange = { roomName = it },
                        label = { Text("Room name (e.g. general)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "Channel: ${normalizeRoomName(roomName)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    OutlinedTextField(
                        value = roomTopic,
                        onValueChange = { roomTopic = it },
                        label = { Text("Description (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    manager.addOrJoinRrcRoom(activeHub.id, roomName, roomTopic)
                    roomName = ""; roomTopic = ""; showAddRoom = false
                }) { Text("Join") }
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
                    OutlinedTextField(roomName, { roomName = it }, label = { Text("Room name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text("Channel: ${normalizeRoomName(roomName)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    OutlinedTextField(roomTopic, { roomTopic = it }, label = { Text("Description") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = { manager.renameRrcRoom(activeHub.id, activeRoom.id, roomName, roomTopic); showRenameRoom = false }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showRenameRoom = false }) { Text("Cancel") } },
        )
    }

    if (showParticipants && activeHub != null && activeRoom != null) {
        AlertDialog(
            onDismissRequest = { showParticipants = false },
            title = { Text("People in ${normalizeRoomName(activeRoom.name)} (${activeRoom.participants.size})") },
            text = {
                if (activeRoom.participants.isEmpty()) {
                    Text("Just you for now.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                        items(activeRoom.participants, key = { it }) { peer ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(peer, modifier = Modifier.weight(1f))
                                IconButton(onClick = { showParticipants = false; manager.prefillPeerAndOpenChat(peer, peer) }) {
                                    Icon(Icons.Rounded.Chat, "Message peer", tint = MaterialTheme.colorScheme.primary)
                                }
                                if (activeHub.hostedLocally) {
                                    IconButton(onClick = { manager.kickRrcParticipant(activeHub.id, activeRoom.id, peer) }) {
                                        Icon(Icons.Rounded.PersonRemove, "Remove from room", tint = MaterialTheme.colorScheme.error)
                                    }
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
                confirmButton = {
                    Button(onClick = { manager.editRrcMessage(activeHub.id, activeRoom.id, msg.id, editMsgDraft); editingMessage = null }) { Text("Save") }
                },
                dismissButton = { TextButton(onClick = { editingMessage = null }) { Text("Cancel") } },
            )
        }
    }
}
