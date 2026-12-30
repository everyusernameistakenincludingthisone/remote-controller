package com.example.reticulum.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddReaction
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MailOutline
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.reticulum.ReticulumManager
import com.example.reticulum.data.AudioOutputRoute
import com.example.reticulum.data.ChatAttachmentMeta
import com.example.reticulum.data.ChatMessage
import com.example.reticulum.data.LxmfDeliveryMethod
import com.example.reticulum.data.LxstVoiceProfile
import com.example.reticulum.data.PropagationNode
import com.example.reticulum.data.RnsContact
import com.example.reticulum.data.aspectDisplayLabel
import com.example.reticulum.protocol.LxmfCodec
import com.example.reticulum.protocol.RnsIdentityCrypto
import com.example.util.QrDisplayDialog
import com.example.util.QrScannerDialog

private enum class ChatTab(val label: String) {
    CHATS("Chats"),
    CALLS("Calls"),
    CONTACTS("Contacts"),
    NODES("Nodes"),
}

private fun readDisplayNameAndBytes(context: Context, uri: Uri, maxBytes: Int = 512 * 1024): Pair<String, ByteArray>? {
    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    } ?: uri.lastPathSegment ?: "attachment.bin"
    val safeName = LxmfCodec.sanitizeFileName(name)
    val bytes = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
            val buf = ByteArray(8 * 1024)
            var remaining = maxBytes
            while (remaining > 0) {
                val read = input.read(buf, 0, minOf(buf.size, remaining))
                if (read <= 0) break
                out.write(buf, 0, read)
                remaining -= read
            }
            out.toByteArray()
        }
    }.getOrNull() ?: return null
    return safeName to bytes
}

@Composable
fun ReticulumChatCallScreen(
    manager: ReticulumManager,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val store by manager.store.collectAsStateWithLifecycle()
    val activeCall by manager.activeCall.collectAsStateWithLifecycle()
    val incomingCall by manager.incomingCall.collectAsStateWithLifecycle()
    val callSec by manager.callElapsedSec.collectAsStateWithLifecycle()
    val micLevel by manager.micLevel.collectAsStateWithLifecycle()
    val testingRing by manager.ringtone.isTesting.collectAsStateWithLifecycle()
    val prefillAddr by manager.prefillPeerAddress.collectAsStateWithLifecycle()
    val prefillName by manager.prefillPeerName.collectAsStateWithLifecycle()
    val prefillChatTab by manager.prefillChatTab.collectAsStateWithLifecycle()
    val radioOutputRoute by manager.radioOutputRoute.collectAsStateWithLifecycle()

    var tab by remember { mutableStateOf(ChatTab.CHATS) }
    var openThreadPeerAddr by remember { mutableStateOf<String?>(null) }
    var openThreadPeerName by remember { mutableStateOf("") }
    var threadSearch by remember { mutableStateOf("") }
    var msgSearch by remember { mutableStateOf("") }
    var draftTitle by remember { mutableStateOf("") }
    var showTitleInput by remember { mutableStateOf(false) }
    var draftMessage by remember { mutableStateOf("") }
    var deliveryMethod by remember { mutableStateOf(LxmfDeliveryMethod.DIRECT) }
    var voiceProfile by remember { mutableStateOf(LxstVoiceProfile.OPUS_VOICE) }
    var dialAddr by remember { mutableStateOf("") }
    var editingMsg by remember { mutableStateOf<ChatMessage?>(null) }
    var editDraft by remember { mutableStateOf("") }
    var reactingToMsgId by remember { mutableStateOf<String?>(null) }
    var showNewChat by remember { mutableStateOf(false) }
    var newPeerName by remember { mutableStateOf("") }
    var newPeerAddr by remember { mutableStateOf("") }
    var editingNode by remember { mutableStateOf<PropagationNode?>(null) }
    var showNodeDialog by remember { mutableStateOf(false) }
    var nodeName by remember { mutableStateOf("") }
    var nodeAddr by remember { mutableStateOf("") }
    var nodeStampCost by remember { mutableStateOf("0") }
    var nodeLimitKb by remember { mutableStateOf("256") }
    var paperQr by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showPaperScanner by remember { mutableStateOf(false) }
    var showPaperStudio by remember { mutableStateOf(false) }
    var paperInitialImport by remember { mutableStateOf(false) }
    var paperInitialRecipient by remember { mutableStateOf("") }
    var showBrowseAnnouncedNodes by remember { mutableStateOf(false) }
    var contactQr by remember { mutableStateOf<Pair<String, String>?>(null) }
    var editingContact by remember { mutableStateOf<RnsContact?>(null) }
    var editContactName by remember { mutableStateOf("") }
    var editContactAddr by remember { mutableStateOf("") }
    var editContactNotes by remember { mutableStateOf("") }

    val pendingAttachments = remember { mutableStateListOf<ChatAttachmentMeta>() }
    val pendingFilePayloads = remember { mutableStateListOf<LxmfCodec.FileAttachment>() }
    var pendingImage by remember { mutableStateOf<LxmfCodec.ImageAttachment?>(null) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val (name, bytes) = readDisplayNameAndBytes(context, uri) ?: return@rememberLauncherForActivityResult
        pendingAttachments += ChatAttachmentMeta(kind = "file", fileName = name, sizeBytes = bytes.size.toLong(), uriString = uri.toString())
        pendingFilePayloads += LxmfCodec.FileAttachment(name, bytes)
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val (name, bytes) = readDisplayNameAndBytes(context, uri) ?: return@rememberLauncherForActivityResult
        val ext = name.substringAfterLast('.', "jpg").lowercase()
        pendingAttachments += ChatAttachmentMeta(kind = "image", fileName = name, sizeBytes = bytes.size.toLong(), uriString = uri.toString())
        pendingImage = LxmfCodec.ImageAttachment(ext, bytes)
    }

    val exportNodesLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(manager.exportPropagationNodesJson()) }
            onMessage("Exported propagation nodes JSON")
        }.onFailure { onMessage("Export failed") }
    }

    val importNodesLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            manager.importPropagationNodesJson(raw)
        }.onFailure { onMessage("Import failed") }
    }

    var pendingCall by remember { mutableStateOf<Pair<String, String>?>(null) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val req = pendingCall; pendingCall = null
        if (granted && req != null) manager.startOutgoingCall(req.first, req.second, voiceProfile)
        else if (!granted) onMessage("Microphone permission is needed for voice calls")
    }

    fun placeCall(name: String, addr: String) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) manager.startOutgoingCall(name, addr, voiceProfile)
        else { pendingCall = name to addr; micPermission.launch(Manifest.permission.RECORD_AUDIO) }
    }

    fun copyText(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        onMessage("Copied $label")
    }

    LaunchedEffect(prefillAddr) {
        val addr = prefillAddr ?: return@LaunchedEffect
        val resolvedName = prefillName?.ifBlank { null } ?: manager.resolvePeerName(addr)
        openThreadPeerAddr = addr
        openThreadPeerName = resolvedName
        tab = ChatTab.CHATS
        val startCallNow = manager.consumePrefillStartCall()
        manager.consumePrefillDraftText()?.let { draftMessage = it }
        manager.consumePrefillPeer()
        if (startCallNow) placeCall(resolvedName, addr)
    }

    LaunchedEffect(prefillChatTab) {
        val idx = prefillChatTab ?: return@LaunchedEffect
        tab = ChatTab.entries.getOrElse(idx) { ChatTab.CHATS }
        openThreadPeerAddr = null
        manager.consumePrefillChatTab()
    }

    BackHandler(enabled = openThreadPeerAddr != null) { openThreadPeerAddr = null }

    paperQr?.let { (title, uri) ->
        QrDisplayDialog(title = title, subtitle = "LXMF Paper Message (lxm://)", content = uri, onDismiss = { paperQr = null })
    }
    contactQr?.let { (title, addr) ->
        QrDisplayDialog(title = title, subtitle = "Reticulum Peer Address", content = addr, onDismiss = { contactQr = null })
    }
    if (showPaperStudio) {
        PaperMessageDialog(
            manager = manager,
            initialRecipientAddress = paperInitialRecipient,
            initialTabImport = paperInitialImport,
            onMessage = onMessage,
            onDismiss = { showPaperStudio = false },
        )
    }
    if (showPaperScanner) {
        QrScannerDialog(
            title = "Scan lxm:// Paper Message",
            onResult = { raw ->
                showPaperScanner = false
                if (raw.startsWith("lxm://", ignoreCase = true)) {
                    manager.importPaperUri(raw)
                } else {
                    newPeerAddr = raw.trim()
                    showNewChat = true
                }
            },
            onDismiss = { showPaperScanner = false },
        )
    }

    val activeId = store.activeIdentityId
    val myThreads = remember(store.threads, activeId, threadSearch) {
        store.threads.filter { it.ownerIdentityId == activeId }
            .filter {
                threadSearch.isBlank() ||
                    it.peerName.contains(threadSearch, true) ||
                    it.peerAddress.contains(threadSearch, true) ||
                    it.messages.any { m -> m.body.contains(threadSearch, true) || m.title.contains(threadSearch, true) }
            }
            .sortedByDescending { it.updatedAtMs }
    }
    val myCalls = remember(store.callHistory, activeId) { store.callHistory.filter { it.ownerIdentityId == activeId } }

    // Active Call View with live mic RMS level
    activeCall?.let { call ->
        val mm = callSec / 60; val ss = callSec % 60
        Column(
            modifier = Modifier.fillMaxSize().background(Color.Black).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (call.incoming) "Incoming Call Connected" else "Voice Call", color = MaterialTheme.colorScheme.primary)
                Text(call.peerName, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text("${"%02d:%02d".format(mm, ss)} • ${call.voiceProfile.label}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { if (call.muted) 0f else micLevel },
                    modifier = Modifier.fillMaxWidth(0.7f).height(6.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledIconButton(
                    onClick = manager::toggleCallMute,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = if (call.muted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.surfaceContainerHigh),
                    modifier = Modifier.size(60.dp).testTag("call_mute_button"),
                ) { Icon(if (call.muted) Icons.Rounded.MicOff else Icons.Rounded.Mic, "Toggle mute") }
                FilledIconButton(
                    onClick = manager::toggleCallSpeaker,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = if (call.speakerOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh),
                    modifier = Modifier.size(60.dp).testTag("call_speaker_button"),
                ) { Icon(Icons.Rounded.VolumeUp, "Toggle speaker", tint = if (call.speakerOn) Color.Black else Color.White) }
                FilledIconButton(
                    onClick = { manager.endActiveCall() },
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.size(64.dp).testTag("call_hangup_button"),
                ) { Icon(Icons.Rounded.CallEnd, "Hang up", tint = Color.White) }
            }
            OutlinedButton(
                onClick = { openThreadPeerAddr = call.peerAddress; openThreadPeerName = call.peerName; manager.endActiveCall() },
                modifier = Modifier.height(48.dp),
            ) { Text("Switch to Chat") }
        }
        return
    }

    // Incoming Call Banner inside screen
    incomingCall?.let { offer ->
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF0E161A)), shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Column(modifier = Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Rounded.PhoneInTalk, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
                Text("Incoming Call", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(offer.callerName, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(offer.voiceProfile.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Button(onClick = manager::declineIncomingCall, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error), modifier = Modifier.height(48.dp).testTag("decline_call_button")) {
                        Icon(Icons.Rounded.CallEnd, null); Spacer(Modifier.width(6.dp)); Text("Decline")
                    }
                    Button(onClick = manager::answerIncomingCall, modifier = Modifier.height(48.dp).testTag("answer_call_button")) {
                        Icon(Icons.Rounded.Call, null); Spacer(Modifier.width(6.dp)); Text("Answer")
                    }
                }
            }
        }
    }

    // Active Chat Thread View
    val currentPeer = openThreadPeerAddr
    if (currentPeer != null) {
        val thread = myThreads.firstOrNull { it.peerAddress == currentPeer }
            ?: store.threads.firstOrNull { it.ownerIdentityId == activeId && it.peerAddress == currentPeer }
        val messages = thread?.messages.orEmpty().filter {
            msgSearch.isBlank() || it.body.contains(msgSearch, true) || it.title.contains(msgSearch, true)
        }
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { openThreadPeerAddr = null }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back to chats") }
                Column(modifier = Modifier.weight(1f)) {
                    Text(openThreadPeerName.ifBlank { RnsIdentityCrypto.shortAddress(currentPeer) }, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(deliveryMethod.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
                IconButton(
                    onClick = { contactQr = openThreadPeerName.ifBlank { RnsIdentityCrypto.shortAddress(currentPeer) } to currentPeer },
                    modifier = Modifier.testTag("thread_peer_qr_button"),
                ) {
                    Icon(Icons.Rounded.QrCode2, "Peer QR & address")
                }
                IconButton(onClick = {
                    paperInitialRecipient = currentPeer
                    paperInitialImport = false
                    showPaperStudio = true
                }, modifier = Modifier.testTag("thread_paper_button")) {
                    Icon(Icons.Rounded.MailOutline, "Create paper message", tint = MaterialTheme.colorScheme.secondary)
                }
                IconButton(onClick = { placeCall(openThreadPeerName, currentPeer) }, modifier = Modifier.testTag("thread_call_button")) {
                    Icon(Icons.Rounded.Call, "Call peer", tint = MaterialTheme.colorScheme.primary)
                }
                if (thread != null) {
                    IconButton(onClick = { manager.deleteChatThread(thread.id); openThreadPeerAddr = null }) {
                        Icon(Icons.Rounded.Delete, "Delete conversation", tint = MaterialTheme.colorScheme.error)
                    }
                }
            }

            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                LxmfDeliveryMethod.entries.forEach { m ->
                    FilterChip(selected = deliveryMethod == m, onClick = { deliveryMethod = m }, label = { Text(m.label) })
                }
                FilterChip(selected = showTitleInput, onClick = { showTitleInput = !showTitleInput }, label = { Text("Title") })
                FilterChip(
                    selected = false,
                    onClick = { manager.sendTelemetryRequestCommand(openThreadPeerName, currentPeer) },
                    label = { Text("Req Telemetry") },
                    modifier = Modifier.testTag("chat_req_telemetry_chip"),
                )
            }

            OutlinedTextField(msgSearch, { msgSearch = it }, label = { Text("Search in thread") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))

            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(messages, key = { it.id }) { msg ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = if (msg.outgoing) Arrangement.End else Arrangement.Start) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (msg.outgoing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth(0.88f),
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (msg.title.isNotBlank()) {
                                    Text(msg.title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                                }
                                if (msg.body.isNotBlank()) {
                                    Text(msg.body, color = if (msg.outgoing) MaterialTheme.colorScheme.onPrimaryContainer else Color.White)
                                }
                                msg.attachments.forEach { att ->
                                    val label = when (att.kind) {
                                        "telemetry" -> "Telemetry: ${att.fileName}"
                                        "embedded" -> "Embedded: ${att.fileName}"
                                        "result" -> "Result: ${att.fileName}"
                                        else -> "📎 ${att.fileName} (${att.sizeBytes / 1024} KB)"
                                    }
                                    val clickableTelemetry = att.kind == "telemetry"
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary,
                                        modifier = if (clickableTelemetry) {
                                            Modifier
                                                .minimumInteractiveComponentSize()
                                                .clickable { copyText("telemetry", att.fileName) }
                                                .testTag("telemetry_copy_${msg.id}")
                                        } else Modifier,
                                    )
                                }
                                if (msg.reactions.isNotEmpty()) {
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        msg.reactions.forEach { (emoji, count) ->
                                            Surface(
                                                shape = RoundedCornerShape(12.dp),
                                                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .clickable { manager.sendLxmfReaction(currentPeer, msg, emoji) }
                                                    .testTag("reaction_pill_${msg.id}_$emoji"),
                                            ) {
                                                Text(
                                                    text = "$emoji $count",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                                if (reactingToMsgId == msg.id) {
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        listOf("👍", "❤️", "😂", "🔥", "✅").forEach { emoji ->
                                            IconButton(
                                                onClick = {
                                                    manager.sendLxmfReaction(currentPeer, msg, emoji)
                                                    reactingToMsgId = null
                                                },
                                                modifier = Modifier.size(48.dp).testTag("react_pick_${msg.id}_$emoji"),
                                            ) {
                                                Text(emoji, style = MaterialTheme.typography.titleMedium)
                                            }
                                        }
                                    }
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = msg.status + if (msg.editedAtMs != null) " • Edited" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Row {
                                        IconButton(
                                            onClick = { reactingToMsgId = if (reactingToMsgId == msg.id) null else msg.id },
                                            modifier = Modifier.size(48.dp).testTag("msg_react_button_${msg.id}"),
                                        ) {
                                            Icon(Icons.Rounded.AddReaction, "React", Modifier.size(16.dp))
                                        }
                                        IconButton(onClick = { copyText("message", msg.body) }, modifier = Modifier.size(48.dp)) {
                                            Icon(Icons.Rounded.ContentCopy, "Copy", Modifier.size(16.dp))
                                        }
                                        if (msg.body.isNotBlank()) {
                                            IconButton(
                                                onClick = {
                                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                                        type = "text/plain"
                                                        putExtra(Intent.EXTRA_SUBJECT, msg.title.ifBlank { "LXMF Message" })
                                                        putExtra(Intent.EXTRA_TEXT, msg.body)
                                                    }
                                                    context.startActivity(Intent.createChooser(sendIntent, "Share message"))
                                                },
                                                modifier = Modifier.size(48.dp),
                                            ) {
                                                Icon(Icons.Rounded.Share, "Share message", Modifier.size(16.dp))
                                            }
                                        }
                                        IconButton(onClick = {
                                            val uri = manager.exportMessageAsPaperUri(currentPeer, msg)
                                            if (uri.length <= 2900) paperQr = (msg.title.ifBlank { "Paper Message" }) to uri
                                            else copyText("lxm:// URI", uri)
                                        }, modifier = Modifier.size(48.dp)) {
                                            Icon(Icons.Rounded.QrCode2, "Paper URI QR", Modifier.size(16.dp))
                                        }
                                        if (msg.outgoing && msg.status.startsWith("Queued")) {
                                            IconButton(onClick = { manager.retryChatMessage(currentPeer, msg) }, modifier = Modifier.size(48.dp)) {
                                                Icon(Icons.Rounded.Refresh, "Retry send", Modifier.size(16.dp))
                                            }
                                        }
                                        if (msg.outgoing) {
                                            IconButton(onClick = { editingMsg = msg; editDraft = msg.body }, modifier = Modifier.size(48.dp)) {
                                                Icon(Icons.Rounded.Edit, "Edit", Modifier.size(16.dp))
                                            }
                                        }
                                        IconButton(onClick = { manager.deleteChatMessage(msg.threadId, msg.id) }, modifier = Modifier.size(48.dp)) {
                                            Icon(Icons.Rounded.Delete, "Delete", Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (pendingAttachments.isNotEmpty()) {
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    pendingAttachments.toList().forEach { att ->
                        FilterChip(
                            selected = true,
                            onClick = {
                                pendingAttachments.remove(att)
                                pendingFilePayloads.removeAll { it.fileName == att.fileName }
                                if (att.kind == "image") pendingImage = null
                            },
                            label = { Text(att.fileName, maxLines = 1) },
                            trailingIcon = { Icon(Icons.Rounded.Close, "Remove", Modifier.size(14.dp)) },
                        )
                    }
                }
            }

            if (showTitleInput) {
                OutlinedTextField(draftTitle, { draftTitle = it }, label = { Text("LXMF Title") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp))
            }

            Row(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = { filePicker.launch(arrayOf("*/*")) }) { Icon(Icons.Rounded.AttachFile, "Attach file") }
                IconButton(onClick = { imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Icon(Icons.Rounded.Image, "Attach image") }
                OutlinedTextField(
                    value = draftMessage,
                    onValueChange = { draftMessage = it },
                    placeholder = { Text("Message…") },
                    singleLine = true,
                    modifier = Modifier.weight(1f).testTag("chat_message_input"),
                )
                FilledIconButton(
                    onClick = {
                        if (draftMessage.isNotBlank() || pendingAttachments.isNotEmpty()) {
                            manager.sendChatMessage(
                                peerName = openThreadPeerName,
                                peerAddress = currentPeer,
                                body = draftMessage,
                                method = deliveryMethod,
                                title = draftTitle,
                                attachments = pendingAttachments.toList(),
                                filePayloads = pendingFilePayloads.toList(),
                                imagePayload = pendingImage,
                            )
                            draftMessage = ""; draftTitle = ""; pendingAttachments.clear(); pendingFilePayloads.clear(); pendingImage = null
                        }
                    },
                    modifier = Modifier.size(52.dp).testTag("chat_send_button"),
                ) { Icon(Icons.AutoMirrored.Rounded.Send, "Send") }
            }
        }
    } else {
        // Tabbed Chats / Calls / Contacts / Propagation Nodes
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChatTab.entries.forEach { t ->
                    FilterChip(selected = tab == t, onClick = { tab = t }, label = { Text(t.label) })
                }
            }

            when (tab) {
                ChatTab.CHATS -> {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalButton(onClick = { showNewChat = true }, modifier = Modifier.weight(1f).height(48.dp).testTag("chat_new_button")) {
                            Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("New")
                        }
                        OutlinedButton(
                            onClick = {
                                paperInitialRecipient = ""
                                paperInitialImport = false
                                showPaperStudio = true
                            },
                            modifier = Modifier.height(48.dp).testTag("chat_paper_button"),
                        ) {
                            Icon(Icons.Rounded.MailOutline, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Paper")
                        }
                        IconButton(onClick = { showPaperScanner = true }, modifier = Modifier.testTag("chat_scan_qr_button")) {
                            Icon(Icons.Rounded.QrCodeScanner, "Scan lxm:// paper message")
                        }
                        IconButton(onClick = { manager.testRingtone() }, modifier = Modifier.testTag("test_ringtone_button")) {
                            Icon(if (testingRing) Icons.Rounded.Stop else Icons.Rounded.NotificationsActive, if (testingRing) "Stop ringtone" else "Test ringtone")
                        }
                    }
                    OutlinedTextField(threadSearch, { threadSearch = it }, label = { Text("Search chats & messages") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (myThreads.isEmpty()) {
                        EmptyHintCard("No conversations yet", "Tap New, create a Paper Message (lxm://), or scan a QR code.")
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(myThreads, key = { it.id }) { t ->
                                val displayName = manager.resolvePeerName(t.peerAddress, t.peerName)
                                Card(
                                    onClick = { openThreadPeerAddr = t.peerAddress; openThreadPeerName = displayName },
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(displayName, fontWeight = FontWeight.Bold)
                                            Text(t.messages.lastOrNull()?.body ?: "No messages", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        IconButton(onClick = { placeCall(displayName, t.peerAddress) }) {
                                            Icon(Icons.Rounded.Call, "Call", tint = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                ChatTab.CALLS -> {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), shape = RoundedCornerShape(18.dp)) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Voice Dialer", style = MaterialTheme.typography.titleSmall)
                            OutlinedTextField(dialAddr, { dialAddr = it }, label = { Text("Peer address") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                LxstVoiceProfile.entries.forEach { p ->
                                    FilterChip(selected = voiceProfile == p, onClick = { voiceProfile = p }, label = { Text(p.label) })
                                }
                            }
                            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                AudioOutputRoute.entries.forEach { route ->
                                    FilterChip(selected = radioOutputRoute == route, onClick = { manager.setAudioOutputRoute(route) }, label = { Text(route.label) })
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { placeCall(manager.resolvePeerName(dialAddr), dialAddr) }, modifier = Modifier.weight(1f).height(48.dp)) {
                                    Icon(Icons.Rounded.Call, null); Spacer(Modifier.width(6.dp)); Text("Call")
                                }
                                OutlinedButton(onClick = { manager.testRingtone() }, modifier = Modifier.height(48.dp)) {
                                    Icon(if (testingRing) Icons.Rounded.Stop else Icons.Rounded.NotificationsActive, null)
                                    Spacer(Modifier.width(4.dp)); Text(if (testingRing) "Stop" else "Ringtone")
                                }
                            }
                        }
                    }
                    if (myCalls.isEmpty()) {
                        EmptyHintCard("No calls yet", "Outgoing, incoming, and missed calls appear here.")
                    } else {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Recent (${myCalls.size})", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            TextButton(onClick = manager::clearCallHistory) { Text("Clear History") }
                        }
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(myCalls, key = { it.id }) { c ->
                                val callName = manager.resolvePeerName(c.peerAddress, c.peerName)
                                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), shape = RoundedCornerShape(16.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(callName, fontWeight = FontWeight.SemiBold)
                                            Text("${c.direction.name.lowercase().replaceFirstChar(Char::uppercase)} • ${c.durationSec}s • ${c.voiceProfile.label}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        IconButton(onClick = { placeCall(callName, c.peerAddress) }) { Icon(Icons.Rounded.Call, "Redial", tint = MaterialTheme.colorScheme.primary) }
                                    }
                                }
                            }
                        }
                    }
                }

                ChatTab.CONTACTS -> {
                    FilledTonalButton(onClick = { showNewChat = true }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                        Icon(Icons.Rounded.PersonAdd, null); Spacer(Modifier.width(6.dp)); Text("Add Contact")
                    }
                    if (store.contacts.isEmpty()) {
                        EmptyHintCard("No contacts saved", "Save friends or peers for one-tap chat and voice calls.")
                    } else {
                        val sortedContacts = remember(store.contacts) {
                            store.contacts.sortedWith(compareByDescending<RnsContact> { it.pinned }.thenBy { it.name.lowercase() })
                        }
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(sortedContacts, key = { it.id }) { c ->
                                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), shape = RoundedCornerShape(16.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f).clickable { openThreadPeerAddr = c.address; openThreadPeerName = c.name; tab = ChatTab.CHATS }) {
                                            Text(c.name, fontWeight = FontWeight.Bold)
                                            Text(RnsIdentityCrypto.shortAddress(c.address), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            if (c.notes.isNotBlank()) {
                                                Text(c.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                        IconButton(onClick = { manager.toggleContactPinned(c.id) }) {
                                            Icon(
                                                if (c.pinned) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                                if (c.pinned) "Unpin contact" else "Pin contact",
                                                tint = if (c.pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        IconButton(onClick = {
                                            editingContact = c
                                            editContactName = c.name
                                            editContactAddr = c.address
                                            editContactNotes = c.notes
                                        }) { Icon(Icons.Rounded.Edit, "Edit contact") }
                                        IconButton(onClick = { contactQr = c.name to c.address }) { Icon(Icons.Rounded.QrCode2, "Share contact QR") }
                                        IconButton(onClick = { placeCall(c.name, c.address) }) { Icon(Icons.Rounded.Call, "Call", tint = MaterialTheme.colorScheme.primary) }
                                        IconButton(onClick = { manager.deleteContact(c.id) }) { Icon(Icons.Rounded.Delete, "Delete contact", tint = MaterialTheme.colorScheme.error) }
                                    }
                                }
                            }
                        }
                    }
                }

                ChatTab.NODES -> {
                    val sortedNodes = remember(store.propagationNodes) { store.propagationNodes.sortedBy { it.priority } }
                    val outboxItems by manager.outboxItems.collectAsStateWithLifecycle()
                    val syncState by manager.syncState.collectAsStateWithLifecycle()
                    val pendingCount = outboxItems.count {
                        it.status != com.example.reticulum.protocol.ReticulumOutboxManager.OutboxStatus.SENT &&
                            it.status != com.example.reticulum.protocol.ReticulumOutboxManager.OutboxStatus.FAILED
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Auto-Failover Pool", fontWeight = FontWeight.SemiBold)
                                    val syncStatusText = when (val st = syncState) {
                                        com.example.reticulum.protocol.ReticulumOutboxManager.SyncState.Idle -> "Falls through enabled active nodes by priority"
                                        is com.example.reticulum.protocol.ReticulumOutboxManager.SyncState.RequestSent -> "Sync requested from ${st.nodeName}…"
                                        is com.example.reticulum.protocol.ReticulumOutboxManager.SyncState.Receiving -> "Receiving ${st.receivedCount} from ${st.nodeName}…"
                                        is com.example.reticulum.protocol.ReticulumOutboxManager.SyncState.TimedOut -> "Sync timed out (${st.nodeName}) — safe to retry"
                                        is com.example.reticulum.protocol.ReticulumOutboxManager.SyncState.Completed -> "Last sync request: ${st.nodeName}"
                                    }
                                    Text(
                                        text = syncStatusText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (syncState is com.example.reticulum.protocol.ReticulumOutboxManager.SyncState.TimedOut) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Switch(
                                    checked = store.autoFailoverPropagation,
                                    onCheckedChange = { manager.toggleAutoFailoverPropagation() },
                                    modifier = Modifier.testTag("prop_auto_failover_switch"),
                                )
                            }
                            if (pendingCount > 0) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "Outbox: $pendingCount queued message(s) (backoff active)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = manager::retryOutboxNow,
                                        modifier = Modifier.testTag("prop_outbox_retry_button"),
                                    ) {
                                        Text("Retry Now")
                                    }
                                }
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalButton(
                            onClick = {
                                editingNode = null
                                nodeName = ""
                                nodeAddr = ""
                                nodeStampCost = "0"
                                nodeLimitKb = "256"
                                showNodeDialog = true
                            },
                            modifier = Modifier.weight(1f).height(48.dp).testTag("prop_add_node_button"),
                        ) {
                            Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(4.dp)); Text("Add Node")
                        }
                        OutlinedButton(
                            onClick = manager::syncAllPropagationNodes,
                            modifier = Modifier.height(48.dp).testTag("prop_sync_all_button"),
                        ) {
                            Icon(Icons.Rounded.Sync, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Sync All")
                        }
                        IconButton(onClick = { showBrowseAnnouncedNodes = true }, modifier = Modifier.testTag("prop_browse_announced_button")) { Icon(Icons.Rounded.Router, "Browse announced nodes") }
                        IconButton(onClick = { importNodesLauncher.launch(arrayOf("application/json", "*/*")) }) { Icon(Icons.Rounded.FileUpload, "Import nodes JSON") }
                        IconButton(onClick = { exportNodesLauncher.launch("propagation_nodes.json") }) { Icon(Icons.Rounded.FileDownload, "Export nodes JSON") }
                    }
                    if (sortedNodes.isEmpty()) {
                        EmptyHintCard("No propagation nodes", "Add store-and-forward nodes to reach offline friends with automatic failover.")
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(sortedNodes, key = { it.id }) { n ->
                                val idx = sortedNodes.indexOfFirst { it.id == n.id }
                                val syncLabel = n.lastSyncMs?.let { ts ->
                                    val mins = ((System.currentTimeMillis() - ts) / 60_000L).coerceAtLeast(0L)
                                    if (mins == 0L) "Synced just now" else "Synced ${mins}m ago"
                                } ?: "Never synced"
                                Card(
                                    onClick = { manager.switchPropagationNode(n.id) },
                                    colors = CardDefaults.cardColors(
                                        containerColor = when {
                                            n.active && n.enabled -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                                            !n.enabled -> MaterialTheme.colorScheme.surfaceContainerLowest
                                            else -> MaterialTheme.colorScheme.surfaceContainerLow
                                        },
                                    ),
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth().testTag("prop_node_card_${idx}"),
                                ) {
                                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                val resolvedLabel = manager.resolvePeerName(n.address, n.name)
                                                Text(
                                                    text = "#${idx + 1} $resolvedLabel" +
                                                        (if (n.active) " (Primary)" else "") +
                                                        (if (!n.enabled) " • Off" else ""),
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (n.enabled) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                                Text(
                                                    text = RnsIdentityCrypto.shortAddress(n.address),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                                val statusTags = buildList {
                                                    if (!n.nodeState) add("Paused")
                                                    if (n.stampCost >= 16) add("High Stamp")
                                                    n.version?.let { add("v$it") }
                                                    n.syncStratum?.let { add("S$it") }
                                                    n.utilPressure?.let { if (it >= 0.8f) add("Load ${(it * 100).toInt()}%") }
                                                }.joinToString(" • ")
                                                val metaColor = when {
                                                    !n.nodeState || (n.utilPressure ?: 0f) >= 0.9f -> MaterialTheme.colorScheme.error
                                                    n.stampCost >= 16 || (n.utilPressure ?: 0f) >= 0.8f -> Color(0xFFFFD54F)
                                                    else -> MaterialTheme.colorScheme.secondary
                                                }
                                                Text(
                                                    text = "Stamp: ${n.stampCost}b • Limit: ${n.perTransferLimitKb} KB • $syncLabel" +
                                                        (if (statusTags.isNotEmpty()) " • $statusTags" else ""),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = metaColor,
                                                )
                                            }
                                            Switch(
                                                checked = n.enabled,
                                                onCheckedChange = { manager.togglePropagationNodeEnabled(n.id) },
                                                modifier = Modifier.testTag("prop_node_enabled_${idx}"),
                                            )
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Row {
                                                IconButton(
                                                    onClick = { manager.movePropagationNodePriority(n.id, -1) },
                                                    enabled = idx > 0,
                                                    modifier = Modifier.testTag("prop_node_up_${idx}"),
                                                ) { Icon(Icons.Rounded.ArrowUpward, "Move priority up") }
                                                IconButton(
                                                    onClick = { manager.movePropagationNodePriority(n.id, 1) },
                                                    enabled = idx < sortedNodes.lastIndex,
                                                    modifier = Modifier.testTag("prop_node_down_${idx}"),
                                                ) { Icon(Icons.Rounded.ArrowDownward, "Move priority down") }
                                            }
                                            Row {
                                                IconButton(onClick = {
                                                    editingNode = n
                                                    nodeName = n.name
                                                    nodeAddr = n.address
                                                    nodeStampCost = n.stampCost.toString()
                                                    nodeLimitKb = n.perTransferLimitKb.toString()
                                                    showNodeDialog = true
                                                }) { Icon(Icons.Rounded.Edit, "Edit node") }
                                                IconButton(onClick = { manager.deletePropagationNode(n.id) }) {
                                                    Icon(Icons.Rounded.Delete, "Delete node", tint = MaterialTheme.colorScheme.error)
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
        }
    }

    if (showNewChat) {
        AlertDialog(
            onDismissRequest = { showNewChat = false },
            title = { Text("Start Chat / Save Contact") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(newPeerName, { newPeerName = it }, label = { Text("Name") }, singleLine = true)
                    OutlinedTextField(newPeerAddr, { newPeerAddr = it }, label = { Text("Peer address") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val addr = newPeerAddr.trim()
                    if (addr.isNotEmpty()) {
                        manager.upsertContact(newPeerName, addr)
                        openThreadPeerName = newPeerName.ifBlank { RnsIdentityCrypto.shortAddress(addr) }
                        openThreadPeerAddr = addr; tab = ChatTab.CHATS
                    }
                    newPeerName = ""; newPeerAddr = ""; showNewChat = false
                }) { Text("Save & Open") }
            },
            dismissButton = { TextButton(onClick = { showNewChat = false }) { Text("Cancel") } },
        )
    }

    if (showNodeDialog) {
        AlertDialog(
            onDismissRequest = { showNodeDialog = false },
            title = { Text(if (editingNode != null) "Edit Propagation Node" else "Add Propagation Node") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(nodeName, { nodeName = it }, label = { Text("Label") }, singleLine = true)
                    OutlinedTextField(nodeAddr, { nodeAddr = it }, label = { Text("Node address") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = nodeStampCost,
                            onValueChange = { nodeStampCost = it.filter(Char::isDigit).take(2) },
                            label = { Text("Stamp (0–16)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = nodeLimitKb,
                            onValueChange = { nodeLimitKb = it.filter(Char::isDigit).take(6) },
                            label = { Text("Limit (KB)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val cost = (nodeStampCost.toIntOrNull() ?: 0).coerceIn(0, LxmfCodec.STAMP_COST_DISPLAY_MAX)
                    val limitKb = (nodeLimitKb.toIntOrNull() ?: 256).coerceAtLeast(1)
                    manager.upsertPropagationNode(
                        id = editingNode?.id,
                        name = nodeName,
                        address = nodeAddr,
                        makeActive = editingNode?.active ?: store.propagationNodes.isEmpty(),
                        stampCost = cost,
                        perTransferLimitKb = limitKb,
                        enabled = editingNode?.enabled ?: true,
                    )
                    nodeName = ""; nodeAddr = ""; nodeStampCost = "0"; nodeLimitKb = "256"; editingNode = null; showNodeDialog = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showNodeDialog = false }) { Text("Cancel") } },
        )
    }

    editingMsg?.let { msg ->
        AlertDialog(
            onDismissRequest = { editingMsg = null },
            title = { Text("Edit Message") },
            text = { OutlinedTextField(editDraft, { editDraft = it }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { Button(onClick = { manager.editChatMessage(msg.threadId, msg.id, editDraft); editingMsg = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editingMsg = null }) { Text("Cancel") } },
        )
    }

    if (showBrowseAnnouncedNodes) {
        val candidates = remember(store.announces) {
            store.announces
                .sortedWith(compareByDescending<com.example.reticulum.data.AnnounceEntry> { it.aspect == LxmfCodec.PROP_ANNOUNCE_ASPECT }.thenBy { it.hops })
                .distinctBy { it.address }
        }
        AlertDialog(
            onDismissRequest = { showBrowseAnnouncedNodes = false },
            title = { Text("Add from Announced Peers") },
            text = {
                if (candidates.isEmpty()) {
                    Text("No announced nodes yet. Connect to a Shared Instance or broadcast peers in Announcement.", style = MaterialTheme.typography.bodySmall)
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(candidates, key = { it.id }) { a ->
                            Surface(
                                onClick = {
                                    manager.upsertPropagationNode(
                                        id = store.propagationNodes.firstOrNull { it.address == a.address }?.id,
                                        name = manager.resolvePeerName(a.address, a.name),
                                        address = a.address,
                                        makeActive = store.propagationNodes.isEmpty(),
                                    )
                                    onMessage("Added node ${manager.resolvePeerName(a.address, a.name)}")
                                    showBrowseAnnouncedNodes = false
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(manager.resolvePeerName(a.address, a.name), fontWeight = FontWeight.Bold)
                                    Text(
                                        "${aspectDisplayLabel(a.aspect)} • ${a.hops}h • ${RnsIdentityCrypto.shortAddress(a.address)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showBrowseAnnouncedNodes = false }) { Text("Close") } },
        )
    }

    editingContact?.let { c ->
        AlertDialog(
            onDismissRequest = { editingContact = null },
            title = { Text("Edit Contact") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(editContactName, { editContactName = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(editContactAddr, { editContactAddr = it }, label = { Text("Address") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(editContactNotes, { editContactNotes = it }, label = { Text("Notes (optional)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    manager.updateContact(c.id, editContactName, editContactAddr, editContactNotes)
                    editingContact = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editingContact = null }) { Text("Cancel") } },
        )
    }
}

@Composable
internal fun EmptyHintCard(title: String, subtitle: String) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
