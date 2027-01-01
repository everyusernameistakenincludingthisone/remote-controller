package com.example.reticulum.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.reticulum.ReticulumManager
import com.example.reticulum.data.NomadSavedPage
import com.example.reticulum.data.ReticulumStoreSnapshot
import com.example.reticulum.protocol.RnsIdentityCrypto
import com.example.util.QrDisplayDialog

enum class NomadSheet { BOOKMARKS, HISTORY, SAVED, PINS }

@Composable
internal fun NomadManagerDialog(
    sheet: NomadSheet,
    store: ReticulumStoreSnapshot,
    manager: ReticulumManager,
    onEditSavedPage: (NomadSavedPage) -> Unit = {},
    onDismiss: () -> Unit,
) {
    var qrPayload by remember { mutableStateOf<Pair<String, String>?>(null) }
    qrPayload?.let { (title, addr) ->
        QrDisplayDialog(title = title, subtitle = "NomadNet address", content = addr, onDismiss = { qrPayload = null })
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when (sheet) {
                    NomadSheet.BOOKMARKS -> "Bookmarks"
                    NomadSheet.HISTORY -> "Browsing History"
                    NomadSheet.SAVED -> "Saved Offline Pages"
                    NomadSheet.PINS -> "Saved Site Keys"
                },
            )
        },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                when (sheet) {
                    NomadSheet.BOOKMARKS -> {
                        if (store.bookmarks.isEmpty()) item { Text("No bookmarks yet.") }
                        items(store.bookmarks, key = { it.id }) { b ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                TextButton(
                                    onClick = { manager.openNomadAddress(b.address); onDismiss() },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Column(Modifier.fillMaxWidth()) {
                                        Text(b.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                                        Text(RnsIdentityCrypto.shortAddress(b.address), style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                IconButton(onClick = { qrPayload = b.title to b.address }) {
                                    Icon(Icons.Rounded.QrCode2, "Share bookmark QR")
                                }
                                IconButton(onClick = { manager.deleteNomadBookmark(b.id) }) {
                                    Icon(Icons.Rounded.Delete, "Delete bookmark", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                    NomadSheet.HISTORY -> {
                        if (store.nomadHistory.isEmpty()) item { Text("No history logged.") }
                        items(store.nomadHistory, key = { it }) { addr ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                TextButton(
                                    onClick = { manager.openNomadAddress(addr); onDismiss() },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(addr, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
                                }
                                IconButton(onClick = { manager.deleteNomadHistoryEntry(addr) }) {
                                    Icon(Icons.Rounded.Delete, "Remove history item", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                    NomadSheet.SAVED -> {
                        if (store.savedPages.isEmpty()) item { Text("No saved pages yet.") }
                        items(store.savedPages, key = { it.id }) { p ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                TextButton(
                                    onClick = { manager.openNomadAddress(p.address, p.micronSource); onDismiss() },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Column(Modifier.fillMaxWidth()) {
                                        Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                                        Text(RnsIdentityCrypto.shortAddress(p.address), style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                IconButton(onClick = { onDismiss(); onEditSavedPage(p) }) {
                                    Icon(Icons.Rounded.EditNote, "Edit in Micron Studio")
                                }
                                IconButton(onClick = { qrPayload = p.title to p.address }) {
                                    Icon(Icons.Rounded.QrCode2, "Share page QR")
                                }
                                IconButton(onClick = { manager.deleteNomadSavedPage(p.id) }) {
                                    Icon(Icons.Rounded.Delete, "Delete saved page", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                    NomadSheet.PINS -> {
                        if (store.trustPins.isEmpty()) item { Text("No saved site keys yet.") }
                        items(store.trustPins, key = { it.nodeAddress }) { pin ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(RnsIdentityCrypto.shortAddress(pin.nodeAddress), fontWeight = FontWeight.SemiBold)
                                    Text("Key: ${pin.publicKeyFingerprint}", style = MaterialTheme.typography.labelSmall)
                                }
                                IconButton(onClick = { manager.deleteNomadTrustPin(pin.nodeAddress) }) {
                                    Icon(Icons.Rounded.Delete, "Delete pin", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (sheet == NomadSheet.HISTORY && store.nomadHistory.isNotEmpty()) {
                TextButton(onClick = { manager.clearNomadHistory() }) { Text("Clear All") }
            } else {
                TextButton(onClick = onDismiss) { Text("Done") }
            }
        },
        dismissButton = {
            if (sheet == NomadSheet.HISTORY && store.nomadHistory.isNotEmpty()) {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
    )
}
