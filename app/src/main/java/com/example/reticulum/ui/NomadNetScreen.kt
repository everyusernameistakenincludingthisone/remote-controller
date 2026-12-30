package com.example.reticulum.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.reticulum.ReticulumManager
import com.example.reticulum.protocol.MicronParser
import com.example.reticulum.protocol.RnsIdentityCrypto

/**
 * Pure native Micron (`.mu`) browser for NomadNet.
 * Strictly zero HTML, zero JavaScript, zero WebView.
 */
@Composable
fun NomadNetScreen(
    manager: ReticulumManager,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val tabs by manager.nomadTabs.collectAsStateWithLifecycle()
    val activeTabId by manager.activeNomadTabId.collectAsStateWithLifecycle()
    val store by manager.store.collectAsStateWithLifecycle()
    val keyWarning by manager.nomadKeyWarning.collectAsStateWithLifecycle()
    val identityLogin by manager.nomadIdentityLogin.collectAsStateWithLifecycle()
    val identifiedNodes by manager.identifiedNodes.collectAsStateWithLifecycle()
    val transfers by manager.nomadTransfers.collectAsStateWithLifecycle()
    val activeTab = tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()
    val currentNodeKey = activeTab.address.trim().substringBefore('/')
    val isLocalPage = currentNodeKey.isEmpty() || currentNodeKey.startsWith("local:")
    val identifiedFp = identifiedNodes[currentNodeKey]

    var addressDraft by remember(activeTab.id, activeTab.address) { mutableStateOf(activeTab.address) }
    var findQuery by remember { mutableStateOf("") }
    var showFind by remember { mutableStateOf(false) }
    var activeMatchIdx by remember(findQuery, activeTab.micronSource) { mutableIntStateOf(0) }
    var openSheet by remember { mutableStateOf<NomadSheet?>(null) }
    var showIdentifyDialog by remember { mutableStateOf(false) }
    var showMicronStudio by remember { mutableStateOf(false) }
    var studioInitialTitle by remember { mutableStateOf<String?>(null) }
    var studioInitialPath by remember { mutableStateOf<String?>(null) }
    var studioInitialSource by remember { mutableStateOf<String?>(null) }

    // Interactive Micron form state scoped per tab + page address
    val formValues = remember(activeTab.id, activeTab.address) { mutableStateMapOf<String, String>() }

    val importMuLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            manager.openNomadAddress("local://imported.mu", content)
        }.onFailure { onMessage("Could not open .mu file") }
    }

    val exportMuLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(activeTab.micronSource) }
            onMessage("Exported .mu file")
        }.onFailure { onMessage("Could not export .mu file") }
    }

    val parsedNodes = remember(activeTab.micronSource) { MicronParser.parse(activeTab.micronSource) }
    val matchCount = remember(activeTab.micronSource, findQuery) { MicronParser.countMatches(activeTab.micronSource, findQuery) }

    openSheet?.let { sheet ->
        NomadManagerDialog(
            sheet = sheet,
            store = store,
            manager = manager,
            onEditSavedPage = { page ->
                studioInitialTitle = page.title
                studioInitialPath = page.address
                studioInitialSource = page.micronSource
                showMicronStudio = true
            },
            onDismiss = { openSheet = null },
        )
    }

    if (showMicronStudio) {
        NomadMicronEditorDialog(
            manager = manager,
            initialTitle = studioInitialTitle ?: activeTab.title.takeUnless { it == "Home" }.orEmpty(),
            initialPath = studioInitialPath ?: if (isLocalPage) activeTab.address else "local://my-node.mu",
            initialSource = studioInitialSource ?: activeTab.micronSource,
            onMessage = onMessage,
            onDismiss = {
                showMicronStudio = false
                studioInitialTitle = null
                studioInitialPath = null
                studioInitialSource = null
            },
        )
    }

    if (showIdentifyDialog) {
        val activeId = manager.activeIdentity
        val shortFp = RnsIdentityCrypto.shortAddress(activeId.destinationAddress)
        AlertDialog(
            onDismissRequest = { showIdentifyDialog = false },
            icon = { Icon(Icons.Rounded.Fingerprint, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("NomadNet Identity Hash") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (identifiedFp != null) "Identified on this node as $identifiedFp" else "Browsing anonymously",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (identifiedFp != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(activeId.displayName, fontWeight = FontWeight.Bold)
                            Text(
                                text = shortFp,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Auto-identify on request", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(
                            checked = identityLogin,
                            onCheckedChange = { manager.toggleNomadIdentityLogin() },
                            modifier = Modifier.testTag("nomad_auto_identify_switch"),
                        )
                    }
                    if (isLocalPage) {
                        Text(
                            text = "Open a remote NomadNet node to send your signed link-identify proof (CTX_LINKIDENTIFY 0xFB).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        manager.identifyOnNomadNode(activeTab.address)
                        showIdentifyDialog = false
                    },
                    enabled = !isLocalPage,
                    modifier = Modifier.testTag("nomad_send_identify_button"),
                ) {
                    Text(if (identifiedFp != null) "Re-identify" else "Identify on node")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (identifiedFp != null) {
                        OutlinedButton(
                            onClick = {
                                manager.clearNomadIdentify(activeTab.address)
                                showIdentifyDialog = false
                            },
                            modifier = Modifier.testTag("nomad_stay_anonymous_button"),
                        ) {
                            Text("Stay Anonymous")
                        }
                    }
                    TextButton(onClick = { showIdentifyDialog = false }) { Text("Close") }
                }
            },
        )
    }

    Column(
        modifier = Modifier.fillMaxSize().background(Color.Black).padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Tab strip
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEach { t ->
                FilterChip(
                    selected = t.id == activeTab.id,
                    onClick = { manager.selectNomadTab(t.id) },
                    label = { Text(if (t.isPrivate) "Private: ${t.title}" else t.title, maxLines = 1) },
                    trailingIcon = if (tabs.size > 1) {
                        {
                            IconButton(
                                onClick = { manager.closeNomadTab(t.id) },
                                modifier = Modifier.testTag("nomad_close_tab_${t.id}"),
                            ) {
                                Icon(Icons.Rounded.Close, "Close tab", Modifier.size(16.dp))
                            }
                        }
                    } else null,
                )
            }
            IconButton(onClick = { manager.newNomadTab(false) }, modifier = Modifier.testTag("nomad_new_tab_button")) {
                Icon(Icons.Rounded.Add, "New tab")
            }
            IconButton(onClick = { manager.newNomadTab(true) }, modifier = Modifier.testTag("nomad_new_private_tab_button")) {
                Icon(Icons.Rounded.VisibilityOff, "New private tab", tint = MaterialTheme.colorScheme.secondary)
            }
        }

        // Address bar
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = manager::navigateNomadBack, enabled = activeTab.historyBack.isNotEmpty(), modifier = Modifier.testTag("nomad_back_button")) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
            }
            IconButton(onClick = manager::navigateNomadForward, enabled = activeTab.historyForward.isNotEmpty(), modifier = Modifier.testTag("nomad_forward_button")) {
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Forward")
            }
            OutlinedTextField(
                value = addressDraft,
                onValueChange = { addressDraft = it },
                label = { Text("Node or .mu path") },
                singleLine = true,
                modifier = Modifier.weight(1f).testTag("nomad_address_input"),
            )
            IconButton(onClick = { manager.openNomadAddress(addressDraft) }, modifier = Modifier.testTag("nomad_go_button")) {
                Text("Go", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            }
        }

        // Compact browser toolbar
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            IconButton(onClick = { manager.openNomadAddress("local://welcome.mu") }) { Icon(Icons.Rounded.Home, "Home") }
            IconButton(onClick = manager::reloadNomadPage) { Icon(Icons.Rounded.Refresh, "Reload") }
            IconButton(onClick = { manager.bookmarkNomadPage(activeTab.title, activeTab.address) }) { Icon(Icons.Rounded.BookmarkAdd, "Bookmark") }
            IconButton(onClick = { openSheet = NomadSheet.BOOKMARKS }) { Icon(Icons.Rounded.Bookmarks, "Bookmarks") }
            IconButton(onClick = { openSheet = NomadSheet.HISTORY }) { Icon(Icons.Rounded.History, "History") }
            IconButton(onClick = { manager.saveNomadPageOffline(activeTab.title, activeTab.address, activeTab.micronSource) }) { Icon(Icons.Rounded.Download, "Save offline") }
            IconButton(onClick = { openSheet = NomadSheet.SAVED }) { Icon(Icons.Rounded.FolderOpen, "Saved pages") }
            IconButton(onClick = { manager.trustPinNomadPage(activeTab.address, activeTab.micronSource) }) { Icon(Icons.Rounded.Key, "Pin trust key") }
            IconButton(onClick = { openSheet = NomadSheet.PINS }) { Icon(Icons.Rounded.Shield, "Trust pins") }
            IconButton(
                onClick = { showIdentifyDialog = true },
                modifier = Modifier.testTag("nomad_fingerprint_button"),
            ) {
                Icon(
                    Icons.Rounded.Fingerprint,
                    contentDescription = "Identify fingerprint",
                    tint = if (identifiedFp != null || identityLogin) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = manager::toggleNomadSourceView) { Icon(Icons.Rounded.Code, "View source") }
            IconButton(onClick = { showFind = !showFind }) { Text("Aa", style = MaterialTheme.typography.labelLarge) }
            IconButton(onClick = { showMicronStudio = true }, modifier = Modifier.testTag("nomad_studio_button")) { Icon(Icons.Rounded.EditNote, "Create or edit .mu page") }
            IconButton(onClick = { manager.broadcastSelfAnnounce("nomadnetwork.node", manager.activeIdentity.displayName) }) { Icon(Icons.Rounded.Campaign, "Announce NomadNet node") }
            IconButton(onClick = { importMuLauncher.launch(arrayOf("text/*", "*/*")) }) { Icon(Icons.Rounded.FileUpload, "Import .mu") }
            IconButton(onClick = { exportMuLauncher.launch("${activeTab.title.ifBlank { "page" }}.mu") }) { Icon(Icons.Rounded.FileDownload, "Export .mu") }
        }

        if (identifiedFp != null) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .clickable { showIdentifyDialog = true }
                    .testTag("nomad_identified_badge"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Fingerprint, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = "Identified as $identifiedFp",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }

        // Persistent Trust Pin Key-Change Warning Banner
        keyWarning?.let { (addr, newFp) ->
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().testTag("nomad_key_warning_banner"),
            ) {
                Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Warning, null, tint = MaterialTheme.colorScheme.onErrorContainer)
                    Column(Modifier.weight(1f)) {
                        Text("Node key changed", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
                        Text("New FP: $newFp", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                    TextButton(onClick = { manager.acceptNomadKeyChange(addr, newFp) }) { Text("Accept") }
                    TextButton(onClick = manager::dismissNomadKeyWarning) { Text("Keep") }
                }
            }
        }

        if (showFind) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = findQuery,
                    onValueChange = { findQuery = it },
                    label = { Text("Find in page") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Text(if (matchCount > 0) "${(activeMatchIdx % matchCount) + 1}/$matchCount" else "0/0", style = MaterialTheme.typography.labelSmall)
                IconButton(onClick = { if (matchCount > 0) activeMatchIdx = (activeMatchIdx + matchCount - 1) % matchCount }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Previous match")
                }
                IconButton(onClick = { if (matchCount > 0) activeMatchIdx = (activeMatchIdx + 1) % matchCount }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Next match")
                }
            }
        }

        if (transfers.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().testTag("nomad_transfers_card"),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("File Transfers (${transfers.size})", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        TextButton(onClick = manager::clearFinishedNomadTransfers, modifier = Modifier.testTag("nomad_clear_transfers_button")) {
                            Text("Clear Done")
                        }
                    }
                    transfers.take(3).forEach { xfer ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(xfer.fileName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    val sizeLabel = if (xfer.totalBytes > 0) "${xfer.receivedBytes}/${xfer.totalBytes} B" else xfer.status.label
                                    Text("${xfer.status.label} • $sizeLabel", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (xfer.status == com.example.reticulum.data.NomadTransferStatus.FAILED ||
                                    xfer.status == com.example.reticulum.data.NomadTransferStatus.CANCELLED
                                ) {
                                    IconButton(onClick = { manager.retryNomadTransfer(xfer.id) }, modifier = Modifier.testTag("nomad_retry_xfer_${xfer.id}")) {
                                        Icon(Icons.Rounded.Refresh, "Retry transfer")
                                    }
                                } else if (xfer.status == com.example.reticulum.data.NomadTransferStatus.REQUESTED ||
                                    xfer.status == com.example.reticulum.data.NomadTransferStatus.RECEIVING
                                ) {
                                    IconButton(onClick = { manager.cancelNomadTransfer(xfer.id) }, modifier = Modifier.testTag("nomad_cancel_xfer_${xfer.id}")) {
                                        Icon(Icons.Rounded.Close, "Cancel transfer")
                                    }
                                }
                            }
                            if (xfer.status == com.example.reticulum.data.NomadTransferStatus.RECEIVING) {
                                LinearProgressIndicator(progress = { xfer.progress }, modifier = Modifier.fillMaxWidth())
                            } else if (xfer.status == com.example.reticulum.data.NomadTransferStatus.REQUESTED) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }
        }

        // Native Micron Viewport
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF0A0A0D)),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.weight(1f).fillMaxWidth().padding(bottom = 8.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (activeTab.viewSource) {
                    Text(
                        text = activeTab.micronSource,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFE0E0E0),
                    )
                } else {
                    parsedNodes.forEach { node ->
                        when (node) {
                            is MicronParser.Node.Divider -> HorizontalDivider(
                                thickness = if (node.heavy) 2.dp else 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )
                            is MicronParser.Node.LiteralBlock -> Surface(
                                color = Color(0xFF14141A),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = node.text,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFD0E8EE),
                                    modifier = Modifier.padding(10.dp).horizontalScroll(rememberScrollState()),
                                )
                            }
                            is MicronParser.Node.TableRow -> {
                                if (node.isHeaderDivider) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                                } else {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        node.cells.forEach { cell ->
                                            Text(cell, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f).padding(2.dp))
                                        }
                                    }
                                }
                            }
                            is MicronParser.Node.FormField -> {
                                val current = formValues.getOrPut(node.name) { node.defaultValue }
                                OutlinedTextField(
                                    value = current,
                                    onValueChange = { formValues[node.name] = it },
                                    label = { Text(node.name + (node.width?.let { " ($it)" } ?: "")) },
                                    visualTransformation = if (node.masked) PasswordVisualTransformation() else VisualTransformation.None,
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            is MicronParser.Node.Checkbox -> {
                                val checked = (formValues.getOrPut(node.name) { if (node.checkedByDefault) "true" else "false" }) == "true"
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().clickable { formValues[node.name] = (!checked).toString() },
                                ) {
                                    Checkbox(checked = checked, onCheckedChange = { formValues[node.name] = it.toString() })
                                    Text(node.label)
                                }
                            }
                            is MicronParser.Node.RadioOption -> {
                                val selectedVal = formValues.getOrPut(node.group) { if (node.selectedByDefault) node.value else "" }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().clickable { formValues[node.group] = node.value },
                                ) {
                                    RadioButton(selected = selectedVal == node.value, onClick = { formValues[node.group] = node.value })
                                    Text(node.label)
                                }
                            }
                            is MicronParser.Node.Heading -> RenderMicronSpans(
                                spans = node.spans,
                                isHeading = node.level,
                                align = node.align,
                                highlight = findQuery,
                                onLinkClick = { url, fields ->
                                    val submitted = fields.associateWith { formValues[it].orEmpty() }
                                    manager.openNomadAddress(url, submittedFields = submitted)
                                },
                            )
                            is MicronParser.Node.Paragraph -> RenderMicronSpans(
                                spans = node.spans,
                                isHeading = 0,
                                align = node.align,
                                highlight = findQuery,
                                onLinkClick = { url, fields ->
                                    val submitted = fields.associateWith { formValues[it].orEmpty() }
                                    manager.openNomadAddress(url, submittedFields = submitted)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RenderMicronSpans(
    spans: List<MicronParser.Span>,
    isHeading: Int,
    align: MicronParser.Align,
    highlight: String,
    onLinkClick: (String, List<String>) -> Unit,
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val text = remember(spans, highlight, primaryColor, isHeading) {
        buildAnnotatedString {
            spans.forEach { s ->
                val fg = MicronParser.micronHexToArgb(s.fgHex)?.let { Color(it) }
                    ?: if (s.linkUrl != null) primaryColor else Color.White
                val bg = MicronParser.micronHexToArgb(s.bgHex)?.let { Color(it) } ?: Color.Unspecified
                val baseStyle = SpanStyle(
                    color = fg,
                    background = bg,
                    fontWeight = if (s.bold || isHeading > 0) FontWeight.Bold else FontWeight.Normal,
                    fontStyle = if (s.italic) FontStyle.Italic else FontStyle.Normal,
                    textDecoration = if (s.underline || s.linkUrl != null) TextDecoration.Underline else TextDecoration.None,
                )

                val appendStyledText: androidx.compose.ui.text.AnnotatedString.Builder.() -> Unit = {
                    if (highlight.isBlank()) {
                        withStyle(baseStyle) { append(s.text) }
                    } else {
                        var idx = 0
                        while (idx < s.text.length) {
                            val found = s.text.indexOf(highlight, idx, ignoreCase = true)
                            if (found < 0) {
                                withStyle(baseStyle) { append(s.text.substring(idx)) }
                                break
                            }
                            if (found > idx) withStyle(baseStyle) { append(s.text.substring(idx, found)) }
                            withStyle(baseStyle.copy(background = Color(0xFFFFD54F), color = Color.Black)) {
                                append(s.text.substring(found, found + highlight.length))
                            }
                            idx = found + highlight.length
                        }
                    }
                }

                val targetUrl = s.linkUrl
                if (targetUrl != null) {
                    val link = LinkAnnotation.Clickable(
                        tag = targetUrl,
                        styles = TextLinkStyles(style = baseStyle),
                        linkInteractionListener = { onLinkClick(targetUrl, s.linkFields) },
                    )
                    withLink(link) { appendStyledText() }
                } else {
                    appendStyledText()
                }
            }
        }
    }
    val style = when (isHeading) {
        1 -> MaterialTheme.typography.titleLarge
        2 -> MaterialTheme.typography.titleMedium
        3 -> MaterialTheme.typography.titleSmall
        else -> MaterialTheme.typography.bodyMedium
    }
    Text(
        text = text,
        style = style,
        textAlign = when (align) {
            MicronParser.Align.CENTER -> TextAlign.Center
            MicronParser.Align.RIGHT -> TextAlign.End
            MicronParser.Align.LEFT -> TextAlign.Start
        },
        modifier = Modifier.fillMaxWidth(),
    )
}
