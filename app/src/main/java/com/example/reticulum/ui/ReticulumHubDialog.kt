package com.example.reticulum.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.MailOutline
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PhoneMissed
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.reticulum.ReticulumManager
import com.example.reticulum.data.ReticulumModule
import com.example.reticulum.protocol.RnsIdentityCrypto
import com.example.reticulum.protocol.RnsSharedInstanceClient

/**
 * All-in-One Reticulum Hub & Quick Create dialog:
 * live node telemetry, create/host launchers for every module (creator + consumer),
 * broadcast-all announce action, and suite data/settings tools.
 */
@Composable
fun ReticulumHubDialog(
    manager: ReticulumManager,
    connStatus: RnsSharedInstanceClient.Status,
    onOpenPaperStudio: () -> Unit,
    onOpenMicronStudio: () -> Unit,
    onOpenSettings: () -> Unit,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val store by manager.store.collectAsStateWithLifecycle()
    val announceStats by manager.announceStats.collectAsStateWithLifecycle()
    val outboxItems by manager.outboxItems.collectAsStateWithLifecycle()
    val vadEnabled by manager.vadEnabled.collectAsStateWithLifecycle()
    val agcEnabled by manager.agcEnabled.collectAsStateWithLifecycle()
    val cachedTickets by manager.cachedTicketCount.collectAsStateWithLifecycle()
    val verifiedPeers by manager.incomingPeerIdentities.collectAsStateWithLifecycle()
    val activeId = store.identities.firstOrNull { it.id == store.activeIdentityId } ?: manager.activeIdentity
    val activePn = store.propagationNodes.firstOrNull { it.active && it.enabled }

    val exportBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                it.write(manager.exportBackupJson(includePrivateKeys = false))
            }
            onMessage("Exported Reticulum backup")
        }.onFailure { onMessage("Export failed") }
    }
    val importBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            manager.importBackupJson(raw)
        }.onFailure { onMessage("Import failed") }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Hub, null, tint = MaterialTheme.colorScheme.primary)
                Text("Reticulum Hub")
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 500.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Live status card
                val (dotColor, statusText) = when (connStatus) {
                    is RnsSharedInstanceClient.Status.Connected -> Color(0xFF00E676) to "Live: ${connStatus.endpoint}"
                    is RnsSharedInstanceClient.Status.Connecting -> Color(0xFFFFD54F) to "Connecting to ${connStatus.endpoint}…"
                    is RnsSharedInstanceClient.Status.Unavailable -> MaterialTheme.colorScheme.error to connStatus.message
                    RnsSharedInstanceClient.Status.Disconnected -> MaterialTheme.colorScheme.outline to "Offline — Shared Instance not connected"
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                            Text(statusText, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "ID: ${activeId.displayName} (${RnsIdentityCrypto.shortAddress(activeId.destinationAddress)})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "Key: ${activeId.algorithm}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                )
                            }
                            IconButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("Reticulum Address", activeId.destinationAddress))
                                    onMessage("Copied self address")
                                },
                                modifier = Modifier.testTag("hub_copy_self_address_button"),
                            ) {
                                Icon(Icons.Rounded.ContentCopy, "Copy self address", modifier = Modifier.size(18.dp))
                            }
                        }
                        val rxTx = if (connStatus is RnsSharedInstanceClient.Status.Connected) {
                            "RX ${connStatus.rxFrames} • TX ${connStatus.txFrames} • "
                        } else ""
                        Text(
                            text = "${rxTx}Peers ${store.announces.size} • PN: ${activePn?.name ?: "None"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "Announce budget: ${announceStats.usedLastHour}/${announceStats.maxPerHour} hr • Auto-on-connect: ${if (store.autoAnnounceOnConnect) "On" else "Off"}" +
                                (if (store.blockedAddresses.isNotEmpty()) " • Muted: ${store.blockedAddresses.size}" else ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val pendingOutbox = outboxItems.count {
                            it.status != com.example.reticulum.protocol.ReticulumOutboxManager.OutboxStatus.SENT &&
                                it.status != com.example.reticulum.protocol.ReticulumOutboxManager.OutboxStatus.FAILED
                        }
                        val droppedHdlc = manager.sharedClient.droppedFramesCount()
                        Text(
                            text = "MTU ${com.example.reticulum.protocol.RnsPacketCodec.DEFAULT_MTU}B • MDU ${com.example.reticulum.protocol.RnsPacketCodec.ENCRYPTED_MDU}B • UDP ${RnsSharedInstanceClient.AUTO_INTERFACE_DISCOVERY_PORT}/${RnsSharedInstanceClient.AUTO_INTERFACE_DATA_PORT}" +
                                (if (pendingOutbox > 0) " • Outbox $pendingOutbox" else "") +
                                (if (cachedTickets > 0) " • Tickets $cachedTickets" else "") +
                                (if (droppedHdlc > 0) " • Drop $droppedHdlc" else ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            androidx.compose.material3.FilterChip(
                                selected = vadEnabled,
                                onClick = { manager.setVadEnabled(!vadEnabled) },
                                label = { Text(if (vadEnabled) "VAD On" else "VAD Off") },
                                modifier = Modifier.testTag("hub_vad_toggle"),
                            )
                            androidx.compose.material3.FilterChip(
                                selected = agcEnabled,
                                onClick = { manager.setAgcEnabled(!agcEnabled) },
                                label = { Text(if (agcEnabled) "AGC On" else "AGC Off") },
                                modifier = Modifier.testTag("hub_agc_toggle"),
                            )
                        }
                    }
                }

                Button(
                    onClick = { manager.broadcastAllHostedServices() },
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("hub_broadcast_all_button"),
                ) {
                    Icon(Icons.Rounded.Campaign, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Announce All Hosted Services")
                }

                Text("Create & Host", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    HubActionTile("Paper lxm://", Icons.Rounded.MailOutline, Modifier.weight(1f)) {
                        onDismiss(); onOpenPaperStudio()
                    }
                    HubActionTile("Nomad .mu", Icons.Rounded.EditNote, Modifier.weight(1f)) {
                        onDismiss(); onOpenMicronStudio()
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    HubActionTile("RRC Hub", Icons.Rounded.Groups, Modifier.weight(1f)) {
                        onDismiss(); manager.openModule(ReticulumModule.RRC)
                    }
                    HubActionTile("PartyLine", Icons.Rounded.RecordVoiceOver, Modifier.weight(1f)) {
                        onDismiss(); manager.openModule(ReticulumModule.PARTYLINE)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    HubActionTile("Radio-LXST", Icons.Rounded.Radio, Modifier.weight(1f)) {
                        onDismiss(); manager.openModule(ReticulumModule.RADIO)
                    }
                    HubActionTile("RetiBBS", Icons.Rounded.Forum, Modifier.weight(1f)) {
                        onDismiss(); manager.openModule(ReticulumModule.RETIBBS)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    HubActionTile("Prop. Node", Icons.Rounded.Router, Modifier.weight(1f)) {
                        onDismiss(); manager.openChatOnTab(3)
                    }
                    HubActionTile("New Identity", Icons.Rounded.PersonAdd, Modifier.weight(1f)) {
                        onDismiss(); manager.openModule(ReticulumModule.PROFILE)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    HubActionTile("Chat & Call", Icons.Rounded.Chat, Modifier.weight(1f)) {
                        onDismiss(); manager.openChatOnTab(0)
                    }
                    HubActionTile("Live Map", Icons.Rounded.Hub, Modifier.weight(1f)) {
                        onDismiss(); manager.openModule(ReticulumModule.NETWORK_MAP)
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text("Hub Stats", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                val verifiedNote = if (verifiedPeers.isNotEmpty()) " • Verified Links: ${verifiedPeers.size}" else ""
                Text(
                    "RRC Hubs: ${store.rrcHubs.size} • PartyLine: ${store.partyLineRooms.size} • Radio: ${store.radioStations.size} • RetiBBS: ${store.bbsServers.size} • Prop. Nodes: ${store.propagationNodes.size} • Saved .mu: ${store.savedPages.size}$verifiedNote",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text("Data & Tools", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { exportBackupLauncher.launch("reticulum_backup.json") }, modifier = Modifier.weight(1f).height(48.dp)) {
                        Icon(Icons.Rounded.FileDownload, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Export")
                    }
                    OutlinedButton(onClick = { importBackupLauncher.launch(arrayOf("application/json", "*/*")) }, modifier = Modifier.weight(1f).height(48.dp)) {
                        Icon(Icons.Rounded.FileUpload, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Import")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = manager::clearAnnounces, modifier = Modifier.weight(1f).height(48.dp)) {
                        Icon(Icons.Rounded.DeleteSweep, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Clear Peers")
                    }
                    OutlinedButton(onClick = manager::testRingtone, modifier = Modifier.weight(1f).height(48.dp)) {
                        Icon(Icons.Rounded.NotificationsActive, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Ringtone")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { manager.clearCallHistory(); onMessage("Cleared call history") },
                        modifier = Modifier.weight(1f).height(48.dp).testTag("hub_clear_calls_button"),
                    ) {
                        Icon(Icons.Rounded.PhoneMissed, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Clear Calls")
                    }
                    OutlinedButton(
                        onClick = { manager.clearMeshEvents(); onMessage("Cleared live events") },
                        modifier = Modifier.weight(1f).height(48.dp).testTag("hub_clear_events_button"),
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Clear Events")
                    }
                }
                OutlinedButton(
                    onClick = { onDismiss(); onOpenSettings() },
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("hub_open_settings_button"),
                ) {
                    Icon(Icons.Rounded.Settings, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Shared Instance & App Settings")
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun HubActionTile(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.height(52.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
