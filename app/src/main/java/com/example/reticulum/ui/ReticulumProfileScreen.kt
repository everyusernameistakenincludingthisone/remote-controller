package com.example.reticulum.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.reticulum.ReticulumManager
import com.example.reticulum.data.RnsIdentity
import com.example.reticulum.protocol.RnsIdentityCrypto
import com.example.util.QrDisplayDialog
import com.example.util.QrScannerDialog

@Composable
fun ReticulumProfileScreen(
    manager: ReticulumManager,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val store by manager.store.collectAsStateWithLifecycle()

    var showCreate by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<RnsIdentity?>(null) }
    var lockTarget by remember { mutableStateOf<RnsIdentity?>(null) }
    var qrPayload by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showQrScanner by remember { mutableStateOf(false) }
    var showBackupDialog by remember { mutableStateOf(false) }
    var includePrivateKeys by remember { mutableStateOf(false) }

    var nameInput by remember { mutableStateOf("") }
    var pinInput by remember { mutableStateOf("") }
    var lockEnabled by remember { mutableStateOf(false) }
    var lockBio by remember { mutableStateOf(true) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val json = manager.exportBackupJson(includePrivateKeys = includePrivateKeys)
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(json) }
            onMessage(if (includePrivateKeys) "Exported encrypted suite backup" else "Exported public-only backup")
        }.onFailure { onMessage("Export failed") }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            manager.importBackupJson(raw)
        }.onFailure { onMessage("Import failed") }
    }

    qrPayload?.let { (title, payload) ->
        QrDisplayDialog(title = title, subtitle = "Share this address with peers to message or call you.", content = payload, onDismiss = { qrPayload = null })
    }

    if (showQrScanner) {
        QrScannerDialog(
            title = "Scan Peer Address QR",
            onResult = { raw ->
                showQrScanner = false
                val clean = raw.trim()
                if (clean.isEmpty()) return@QrScannerDialog
                if (clean.startsWith("lxm://", ignoreCase = true)) {
                    manager.importPaperUri(clean)
                } else {
                    manager.upsertContact(RnsIdentityCrypto.shortAddress(clean), clean)
                }
            },
            onDismiss = { showQrScanner = false },
        )
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(onClick = { nameInput = ""; showCreate = true }, modifier = Modifier.weight(1f).height(48.dp)) {
                Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(4.dp)); Text("New Identity")
            }
            IconButton(onClick = { showQrScanner = true }) { Icon(Icons.Rounded.QrCodeScanner, "Scan peer QR") }
            IconButton(onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) }) { Icon(Icons.Rounded.FileUpload, "Import backup JSON") }
            IconButton(onClick = { includePrivateKeys = false; showBackupDialog = true }) { Icon(Icons.Rounded.FileDownload, "Export backup JSON") }
        }

        Text(
            "Keys are encrypted at rest with Android Keystore AES-256-GCM. Per-identity lock is separate from RC App Lock.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(store.identities, key = { it.id }) { id ->
                val active = id.id == store.activeIdentityId
                Card(
                    onClick = { manager.switchIdentity(id.id) },
                    colors = CardDefaults.cardColors(containerColor = if (active) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surfaceContainerLow),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(id.displayName, fontWeight = FontWeight.Bold)
                                    if (active) Icon(Icons.Rounded.CheckCircle, "Active", tint = MaterialTheme.colorScheme.primary)
                                }
                                Text(
                                    "${RnsIdentityCrypto.shortAddress(id.destinationAddress)} • ${if (id.lockEnabled) "Lock On" else "Unlocked"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("Reticulum Address", id.destinationAddress))
                                onMessage("Copied address")
                            }) { Icon(Icons.Rounded.ContentCopy, "Copy address") }
                            IconButton(onClick = { qrPayload = id.displayName to id.destinationAddress }) { Icon(Icons.Rounded.QrCode2, "Show QR") }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            if (id.lockEnabled) {
                                OutlinedButton(onClick = { manager.lockIdentity(id.id); onMessage("Locked ${id.displayName}") }) { Text("Lock Now") }
                                Spacer(Modifier.width(6.dp))
                            }
                            IconButton(onClick = { nameInput = id.displayName; renameTarget = id }) { Icon(Icons.Rounded.Edit, "Rename") }
                            IconButton(onClick = { lockEnabled = id.lockEnabled; lockBio = id.lockBiometric; pinInput = ""; lockTarget = id }) { Icon(Icons.Rounded.Lock, "Identity lock") }
                            IconButton(onClick = { manager.deleteIdentity(id.id) }) { Icon(Icons.Rounded.Delete, "Delete identity", tint = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        }
    }

    if (showBackupDialog) {
        AlertDialog(
            onDismissRequest = { showBackupDialog = false },
            title = { Text("Export Reticulum Backup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Include encrypted private keys")
                        Switch(includePrivateKeys, { includePrivateKeys = it })
                    }
                    Text(
                        if (includePrivateKeys) "Warning: private keys are Android Keystore–wrapped and only decrypt on this device."
                        else "Exports contacts, threads, hubs, rooms, stations, BBS, and public identity info.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(onClick = { showBackupDialog = false; exportLauncher.launch("reticulum_backup.json") }) { Text("Save JSON") }
            },
            dismissButton = { TextButton(onClick = { showBackupDialog = false }) { Text("Cancel") } },
        )
    }

    if (showCreate) {
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("Create Local Identity") },
            text = { OutlinedTextField(nameInput, { nameInput = it }, label = { Text("Display name") }, singleLine = true) },
            confirmButton = { Button(onClick = { manager.createIdentity(nameInput); showCreate = false }) { Text("Create") } },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Cancel") } },
        )
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename Identity") },
            text = { OutlinedTextField(nameInput, { nameInput = it }, label = { Text("Display name") }, singleLine = true) },
            confirmButton = { Button(onClick = { manager.renameIdentity(target.id, nameInput); renameTarget = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } },
        )
    }

    lockTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { lockTarget = null },
            title = { Text("Lock ${target.displayName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Require unlock")
                        Switch(lockEnabled, { lockEnabled = it })
                    }
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Allow biometrics")
                        Switch(lockBio, { lockBio = it })
                    }
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { pinInput = it.filter(Char::isDigit).take(8) },
                        label = { Text("New PIN (4–8 digits, optional)") },
                        singleLine = true,
                    )
                    if (target.lockPinHash != null) {
                        TextButton(onClick = {
                            manager.setIdentityLock(target.id, lockEnabled, lockBio, null, clearPin = true)
                            lockTarget = null
                            onMessage("Removed identity PIN")
                        }) { Text("Remove Existing PIN", color = MaterialTheme.colorScheme.error) }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    manager.setIdentityLock(target.id, lockEnabled, lockBio, pinInput.takeIf { it.length in 4..8 })
                    lockTarget = null
                    onMessage("Updated identity lock")
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { lockTarget = null }) { Text("Cancel") } },
        )
    }
}
