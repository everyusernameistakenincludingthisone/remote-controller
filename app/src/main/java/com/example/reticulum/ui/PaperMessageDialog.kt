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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.reticulum.ReticulumManager
import com.example.reticulum.protocol.RnsIdentityCrypto
import com.example.util.QrDisplayDialog
import com.example.util.QrScannerDialog

private val PAPER_FILE_SLUG_REGEX = Regex("""[^a-z0-9_\-]""")

/**
 * Standalone LXMF Paper Message (`lxm://`) Studio for creating, signing, sharing,
 * exporting (`.lxm` / QR / Share Sheet), and importing paper messages.
 */
@Composable
fun PaperMessageDialog(
    manager: ReticulumManager,
    initialRecipientAddress: String = "",
    initialTabImport: Boolean = false,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val store by manager.store.collectAsStateWithLifecycle()

    var importTab by remember { mutableStateOf(initialTabImport) }
    var recipient by remember { mutableStateOf(initialRecipientAddress.ifBlank { store.contacts.firstOrNull()?.address.orEmpty() }) }
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var signMessage by remember { mutableStateOf(true) }
    var generatedUri by remember { mutableStateOf<String?>(null) }
    var importUriDraft by remember { mutableStateOf("") }
    var showQrDisplay by remember { mutableStateOf(false) }
    var showScanner by remember { mutableStateOf(false) }

    val exportLxmLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val content = generatedUri ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(content) }
            onMessage("Exported .lxm paper message")
        }.onFailure { onMessage("Export failed") }
    }

    val importLxmLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty().trim()
            if (manager.importPaperUri(raw)) onDismiss()
        }.onFailure { onMessage("Could not read .lxm file") }
    }

    val activeUri = generatedUri
    if (showQrDisplay && activeUri != null) {
        QrDisplayDialog(
            title = title.ifBlank { "Paper Message" },
            subtitle = "LXMF Paper Message (lxm://) • ${activeUri.length} chars",
            content = activeUri,
            onDismiss = { showQrDisplay = false },
        )
    }

    if (showScanner) {
        QrScannerDialog(
            title = "Scan lxm:// Paper Message",
            onResult = { raw ->
                showScanner = false
                if (manager.importPaperUri(raw)) onDismiss()
                else importUriDraft = raw.trim()
            },
            onDismiss = { showScanner = false },
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Paper Message Studio (lxm://)") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !importTab,
                        onClick = { importTab = false },
                        label = { Text("Create") },
                        modifier = Modifier.testTag("paper_tab_create"),
                    )
                    FilterChip(
                        selected = importTab,
                        onClick = { importTab = true },
                        label = { Text("Import") },
                        modifier = Modifier.testTag("paper_tab_import"),
                    )
                }

                if (!importTab) {
                    OutlinedTextField(
                        value = recipient,
                        onValueChange = { recipient = it },
                        label = { Text("Recipient hash (optional = self)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("paper_recipient_input"),
                    )
                    if (store.contacts.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            store.contacts.take(12).forEach { c ->
                                FilterChip(
                                    selected = recipient.equals(c.address, ignoreCase = true),
                                    onClick = { recipient = c.address },
                                    label = { Text(c.name, maxLines = 1) },
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Title (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("paper_title_input"),
                    )
                    OutlinedTextField(
                        value = body,
                        onValueChange = { body = it },
                        label = { Text("Message content") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth().testTag("paper_body_input"),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Sign with ${manager.activeIdentity.displayName}", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                RnsIdentityCrypto.shortAddress(manager.activeIdentity.destinationAddress),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = signMessage, onCheckedChange = { signMessage = it })
                    }

                    Button(
                        onClick = {
                            if (body.isBlank() && title.isBlank()) {
                                onMessage("Enter a title or message body")
                                return@Button
                            }
                            generatedUri = manager.createPaperMessageUri(
                                recipientAddress = recipient,
                                title = title,
                                body = body,
                                sign = signMessage,
                            )
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("paper_generate_button"),
                    ) {
                        Text("Generate lxm:// URI")
                    }

                    generatedUri?.let { uri ->
                        val fitsQr = uri.length <= 2900
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "${uri.length} chars • " + if (fitsQr) "Fits in QR code" else "Too large for QR (share/export file)",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (fitsQr) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                )
                                Text(
                                    text = uri,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (fitsQr) {
                                        FilledTonalButton(onClick = { showQrDisplay = true }, modifier = Modifier.height(48.dp)) {
                                            Icon(Icons.Rounded.QrCode2, null, Modifier.size(18.dp))
                                            Spacer(Modifier.width(4.dp)); Text("QR")
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            cm?.setPrimaryClip(ClipData.newPlainText("LXMF Paper Message", uri))
                                            onMessage("Copied lxm:// URI")
                                        },
                                        modifier = Modifier.height(48.dp),
                                    ) {
                                        Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp)); Text("Copy")
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_SUBJECT, title.ifBlank { "LXMF Paper Message" })
                                                putExtra(Intent.EXTRA_TEXT, uri)
                                            }
                                            runCatching { context.startActivity(Intent.createChooser(sendIntent, "Share Paper Message")) }
                                        },
                                        modifier = Modifier.height(48.dp),
                                    ) {
                                        Icon(Icons.Rounded.Share, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp)); Text("Share")
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val name = title.ifBlank { "message" }.lowercase().replace(PAPER_FILE_SLUG_REGEX, "_").take(32)
                                            exportLxmLauncher.launch("$name.lxm")
                                        },
                                        modifier = Modifier.height(48.dp),
                                    ) {
                                        Icon(Icons.Rounded.FileDownload, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp)); Text(".lxm")
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            manager.savePaperMessageToThread(
                                                recipientAddress = recipient.ifBlank { manager.activeIdentity.destinationAddress },
                                                title = title,
                                                body = body,
                                            )
                                        },
                                        modifier = Modifier.height(48.dp),
                                    ) {
                                        Icon(Icons.Rounded.Save, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp)); Text("Save")
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Text(
                        text = "Paste an lxm:// URI, scan a QR code, or load a saved .lxm file to decrypt/import it into your chat threads.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = importUriDraft,
                        onValueChange = { importUriDraft = it },
                        label = { Text("lxm:// URI") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth().testTag("paper_import_input"),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { showScanner = true },
                            modifier = Modifier.weight(1f).height(48.dp),
                        ) {
                            Icon(Icons.Rounded.QrCodeScanner, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp)); Text("Scan QR")
                        }
                        OutlinedButton(
                            onClick = { importLxmLauncher.launch(arrayOf("text/*", "*/*")) },
                            modifier = Modifier.weight(1f).height(48.dp),
                        ) {
                            Icon(Icons.Rounded.FileUpload, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp)); Text("Load .lxm")
                        }
                    }
                    Button(
                        onClick = {
                            if (manager.importPaperUri(importUriDraft)) onDismiss()
                        },
                        enabled = importUriDraft.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("paper_import_submit"),
                    ) {
                        Text("Import Paper Message")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}
