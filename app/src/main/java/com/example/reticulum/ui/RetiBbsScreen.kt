package com.example.reticulum.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
import androidx.compose.foundation.layout.size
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
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.reticulum.ReticulumManager
import com.example.reticulum.data.BbsBoard
import com.example.reticulum.data.BbsPost
import com.example.reticulum.data.BbsReply
import com.example.reticulum.data.BbsServer
import com.example.util.QrDisplayDialog

@Composable
fun RetiBbsScreen(
    manager: ReticulumManager,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val store by manager.store.collectAsStateWithLifecycle()
    val servers = store.bbsServers
    val prefillServerId by manager.prefillBbsServerId.collectAsStateWithLifecycle()

    var selectedServerId by remember { mutableStateOf<String?>(null) }
    var selectedBoardId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(prefillServerId) {
        val target = prefillServerId ?: return@LaunchedEffect
        selectedServerId = target
        selectedBoardId = null
        manager.consumePrefillBbsServer()
    }
    val activeServer = servers.firstOrNull { it.id == selectedServerId } ?: servers.firstOrNull()
    val activeBoard = activeServer?.boards?.firstOrNull { it.id == selectedBoardId } ?: activeServer?.boards?.firstOrNull()
    var qrServer by remember { mutableStateOf<BbsServer?>(null) }

    fun copyText(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        onMessage("Copied $label")
    }

    qrServer?.let { srv ->
        QrDisplayDialog(
            title = srv.name,
            subtitle = "RetiBBS Node Address",
            content = srv.address,
            onDismiss = { qrServer = null },
        )
    }

    var search by remember { mutableStateOf("") }
    var searchAllBoards by remember { mutableStateOf(false) }

    var editingServer by remember { mutableStateOf<BbsServer?>(null) }
    var showServerDialog by remember { mutableStateOf(false) }
    var editingBoard by remember { mutableStateOf<BbsBoard?>(null) }
    var showBoardDialog by remember { mutableStateOf(false) }
    var editingPost by remember { mutableStateOf<BbsPost?>(null) }
    var showPostDialog by remember { mutableStateOf(false) }
    var replyTarget by remember { mutableStateOf<Pair<String, String>?>(null) } // boardId to postId
    var editingReply by remember { mutableStateOf<Triple<String, String, BbsReply>?>(null) } // boardId, postId, reply

    var name by remember { mutableStateOf("") }
    var addr by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var hosted by remember { mutableStateOf(true) }
    var adminEnabled by remember { mutableStateOf(false) }

    val exportMuLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val srv = activeServer ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(manager.exportBbsToMicron(srv)) }
            onMessage("Saved BBS as .mu file")
        }.onFailure { onMessage("Save failed") }
    }
    val exportJsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(manager.exportBbsJson()) }
            onMessage("Exported RetiBBS JSON")
        }.onFailure { onMessage("Export failed") }
    }
    val importJsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            manager.importBbsJson(raw)
        }.onFailure { onMessage("Import failed") }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(
                onClick = { editingServer = null; name = ""; addr = ""; displayName = ""; hosted = true; adminEnabled = false; showServerDialog = true },
                modifier = Modifier.weight(1f).height(48.dp).testTag("bbs_add_server_button"),
            ) { Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(4.dp)); Text("Add / Host BBS") }
            if (activeServer != null) {
                TextButton(onClick = { exportMuLauncher.launch("${activeServer.name}.mu") }) { Text(".mu") }
            }
            IconButton(onClick = { importJsonLauncher.launch(arrayOf("application/json", "*/*")) }) { Icon(Icons.Rounded.FileUpload, "Import BBS JSON") }
            IconButton(onClick = { exportJsonLauncher.launch("retibbs.json") }) { Icon(Icons.Rounded.FileDownload, "Export BBS JSON") }
        }

        if (servers.isEmpty()) {
            EmptyHintCard("No RetiBBS servers", "Host a local BBS or add a remote node to browse boards, post, and reply.")
        } else {
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                servers.forEach { s ->
                    FilterChip(selected = s.id == activeServer?.id, onClick = { selectedServerId = s.id; selectedBoardId = null }, label = { Text(s.name + if (s.adminEnabled) " ★" else "") })
                }
                if (activeServer != null) {
                    IconButton(onClick = { manager.announceBbsServer(activeServer.id) }) { Icon(Icons.Rounded.Campaign, "Announce BBS", Modifier.size(18.dp)) }
                    IconButton(onClick = { copyText("BBS address", activeServer.address) }) { Icon(Icons.Rounded.ContentCopy, "Copy BBS address", Modifier.size(18.dp)) }
                    IconButton(onClick = { qrServer = activeServer }) { Icon(Icons.Rounded.QrCode2, "Share BBS QR", Modifier.size(18.dp)) }
                    IconButton(onClick = {
                        editingServer = activeServer; name = activeServer.name; addr = activeServer.address
                        displayName = activeServer.displayName; hosted = activeServer.hostedLocally; adminEnabled = activeServer.adminEnabled
                        showServerDialog = true
                    }) { Icon(Icons.Rounded.Edit, "Edit server", Modifier.size(18.dp)) }
                    IconButton(onClick = {
                        manager.deleteBbsServer(activeServer.id)
                        if (selectedServerId == activeServer.id) { selectedServerId = null; selectedBoardId = null }
                    }) { Icon(Icons.Rounded.Delete, "Delete server", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error) }
                }
            }
            if (activeServer != null) {
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    activeServer.boards.forEach { b ->
                        FilterChip(selected = b.id == activeBoard?.id, onClick = { selectedBoardId = b.id }, label = { Text(b.name) })
                    }
                    if (activeBoard != null) {
                        IconButton(onClick = { editingBoard = activeBoard; name = activeBoard.name; body = activeBoard.description; showBoardDialog = true }) {
                            Icon(Icons.Rounded.Edit, "Edit board", Modifier.size(18.dp))
                        }
                        IconButton(onClick = {
                            manager.deleteBbsBoard(activeServer.id, activeBoard.id)
                            if (selectedBoardId == activeBoard.id) selectedBoardId = null
                        }) {
                            Icon(Icons.Rounded.Delete, "Delete board", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                        }
                    }
                    TextButton(onClick = { editingBoard = null; name = ""; body = ""; showBoardDialog = true }) { Text("+ Board") }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(search, { search = it }, label = { Text("Search posts") }, singleLine = true, modifier = Modifier.weight(1f))
                FilterChip(selected = searchAllBoards, onClick = { searchAllBoards = !searchAllBoards }, label = { Text("All") })
                if (activeServer != null && activeBoard != null) {
                    Button(onClick = { editingPost = null; name = ""; body = ""; showPostDialog = true }, modifier = Modifier.height(52.dp).testTag("bbs_new_post_button")) { Text("Post") }
                }
            }

            if (activeServer != null && activeBoard != null) {
                val boardNames = remember(activeServer.boards) { activeServer.boards.associate { it.id to it.name } }
                val posts = remember(activeServer, activeBoard, searchAllBoards, search) {
                    val sourcePosts = if (searchAllBoards) {
                        activeServer.boards.flatMap { b -> b.posts.map { it.copy(boardId = it.boardId.ifBlank { b.id }) } }
                    } else {
                        activeBoard.posts.map { it.copy(boardId = it.boardId.ifBlank { activeBoard.id }) }
                    }
                    sourcePosts.filter {
                        search.isBlank() || it.title.contains(search, true) || it.body.contains(search, true)
                    }
                }
                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(posts, key = { it.id }) { p ->
                        val pBoardId = p.boardId.ifBlank { activeBoard.id }
                        val boardBadge = if (searchAllBoards) boardNames[pBoardId]?.let { " • #$it" }.orEmpty() else ""
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), shape = RoundedCornerShape(16.dp)) {
                            Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text((if (p.pinned) "📌 " else "") + p.title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    IconButton(onClick = { manager.toggleBbsPostPinned(activeServer.id, pBoardId, p.id) }) {
                                        Icon(Icons.Rounded.PushPin, "Pin post", tint = if (p.pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    IconButton(onClick = { editingPost = p; name = p.title; body = p.body; showPostDialog = true }) {
                                        Icon(Icons.Rounded.Edit, "Edit post", Modifier.size(18.dp))
                                    }
                                    IconButton(onClick = { manager.deleteBbsPost(activeServer.id, pBoardId, p.id) }) {
                                        Icon(Icons.Rounded.Delete, "Delete post", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                                Text(
                                    "By ${p.author}$boardBadge" + if (p.editedAtMs != null) " • Edited" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(p.body, style = MaterialTheme.typography.bodyMedium)
                                p.replies.forEach { rp ->
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            "↳ ${rp.author}: ${rp.body}" + if (rp.editedAtMs != null) " (edited)" else "",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.weight(1f),
                                        )
                                        IconButton(onClick = { editingReply = Triple(pBoardId, p.id, rp); body = rp.body }, modifier = Modifier.size(48.dp)) {
                                            Icon(Icons.Rounded.Edit, "Edit reply", Modifier.size(14.dp))
                                        }
                                        IconButton(onClick = { manager.deleteBbsReply(activeServer.id, pBoardId, p.id, rp.id) }, modifier = Modifier.size(48.dp)) {
                                            Icon(Icons.Rounded.Delete, "Delete reply", Modifier.size(14.dp))
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TextButton(onClick = { body = ""; replyTarget = pBoardId to p.id }) { Text("Reply") }
                                    Row {
                                        IconButton(onClick = { copyText("post", "${p.title}\n\n${p.body}") }) {
                                            Icon(Icons.Rounded.ContentCopy, "Copy post", Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = {
                                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_SUBJECT, p.title)
                                                putExtra(Intent.EXTRA_TEXT, "${p.title}\nBy ${p.author}\n\n${p.body}")
                                            }
                                            context.startActivity(Intent.createChooser(sendIntent, "Share BBS post"))
                                        }) {
                                            Icon(Icons.Rounded.Share, "Share post", Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showServerDialog) {
        AlertDialog(
            onDismissRequest = { showServerDialog = false },
            title = { Text(if (editingServer != null) "Edit RetiBBS Server" else "Add / Host RetiBBS Server") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Server name") }, singleLine = true)
                    OutlinedTextField(addr, { addr = it }, label = { Text("Address (optional)") }, singleLine = true)
                    OutlinedTextField(displayName, { displayName = it }, label = { Text("Display name on BBS") }, singleLine = true)
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Host locally")
                        Switch(hosted, { hosted = it })
                    }
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Admin permissions")
                        Switch(adminEnabled, { adminEnabled = it })
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val existing = editingServer
                    if (existing != null) manager.editBbsServer(existing.id, name, addr, displayName, adminEnabled)
                    else manager.addOrHostBbsServer(name, addr, hosted, displayName, adminEnabled)
                    editingServer = null; showServerDialog = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showServerDialog = false }) { Text("Cancel") } },
        )
    }

    if (showBoardDialog && activeServer != null) {
        AlertDialog(
            onDismissRequest = { showBoardDialog = false },
            title = { Text(if (editingBoard != null) "Edit Board" else "New Board") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Board name") }, singleLine = true)
                    OutlinedTextField(body, { body = it }, label = { Text("Description") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val b = editingBoard
                    if (b != null) manager.editBbsBoard(activeServer.id, b.id, name, body)
                    else manager.addBbsBoard(activeServer.id, name, body)
                    editingBoard = null; showBoardDialog = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showBoardDialog = false }) { Text("Cancel") } },
        )
    }

    if (showPostDialog && activeServer != null && activeBoard != null) {
        AlertDialog(
            onDismissRequest = { showPostDialog = false },
            title = { Text(if (editingPost != null) "Edit Post" else "New Post") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Title") }, singleLine = true)
                    OutlinedTextField(body, { body = it }, label = { Text("Message") }, minLines = 3)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val p = editingPost
                    manager.upsertBbsPost(activeServer.id, p?.boardId?.ifBlank { activeBoard.id } ?: activeBoard.id, p?.id, name, body, p?.pinned ?: false)
                    editingPost = null; showPostDialog = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showPostDialog = false }) { Text("Cancel") } },
        )
    }

    val currentReplyTarget = replyTarget
    if (currentReplyTarget != null && activeServer != null) {
        val (targetBoardId, targetPostId) = currentReplyTarget
        AlertDialog(
            onDismissRequest = { replyTarget = null },
            title = { Text("Reply to Post") },
            text = { OutlinedTextField(body, { body = it }, label = { Text("Reply") }, minLines = 2) },
            confirmButton = { Button(onClick = { manager.addBbsReply(activeServer.id, targetBoardId, targetPostId, body); replyTarget = null }) { Text("Send") } },
            dismissButton = { TextButton(onClick = { replyTarget = null }) { Text("Cancel") } },
        )
    }

    editingReply?.let { (replyBoardId, postId, rp) ->
        if (activeServer != null) {
            AlertDialog(
                onDismissRequest = { editingReply = null },
                title = { Text("Edit Reply") },
                text = { OutlinedTextField(body, { body = it }, label = { Text("Reply") }, minLines = 2) },
                confirmButton = { Button(onClick = { manager.editBbsReply(activeServer.id, replyBoardId, postId, rp.id, body); editingReply = null }) { Text("Save") } },
                dismissButton = { TextButton(onClick = { editingReply = null }) { Text("Cancel") } },
            )
        }
    }
}
