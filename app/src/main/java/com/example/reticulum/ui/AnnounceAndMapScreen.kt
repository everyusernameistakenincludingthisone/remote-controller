package com.example.reticulum.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.reticulum.ReticulumManager
import com.example.reticulum.data.MeshNode
import com.example.reticulum.data.ReticulumModule
import com.example.reticulum.protocol.RnsIdentityCrypto
import com.example.reticulum.protocol.RnsSharedInstanceClient
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private enum class AnnounceSort(val label: String) { RECENT("Recent"), HOPS("Hops"), NAME("Name") }

@Composable
fun AnnounceScreen(
    manager: ReticulumManager,
    connStatus: RnsSharedInstanceClient.Status,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val store by manager.store.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var aspectFilter by remember { mutableStateOf("All") }
    var sort by remember { mutableStateOf(AnnounceSort.RECENT) }
    var showSelfDialog by remember { mutableStateOf(false) }
    var customName by remember { mutableStateOf("") }
    var customAspect by remember { mutableStateOf("lxmf.delivery") }
    var menuForId by remember { mutableStateOf<String?>(null) }

    val aspects = remember { listOf("All", "lxmf.delivery", "lxmf.propagation", "lxst.telephony", "nomadnetwork.node", "rrc.hub", "partyline", "radio.lxst", "retibbs") }
    val filtered = remember(store.announces, aspectFilter, query, sort) {
        store.announces
            .filter { (aspectFilter == "All" || it.aspect == aspectFilter) && (query.isBlank() || it.name.contains(query, true) || it.address.contains(query, true)) }
            .let { list ->
                when (sort) {
                    AnnounceSort.RECENT -> list.sortedByDescending { it.lastSeenMs }
                    AnnounceSort.HOPS -> list.sortedBy { it.hops }
                    AnnounceSort.NAME -> list.sortedBy { it.name.lowercase() }
                }
            }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { customName = manager.activeIdentity.displayName; showSelfDialog = true }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Icon(Icons.Rounded.Campaign, null); Spacer(Modifier.width(6.dp)); Text("Broadcast Self-Announce")
        }
        OutlinedTextField(query, { query = it }, label = { Text("Search peers or addresses") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AnnounceSort.entries.forEach { s ->
                FilterChip(selected = sort == s, onClick = { sort = s }, label = { Text(s.label) })
            }
        }
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            aspects.forEach { a ->
                FilterChip(selected = aspectFilter == a, onClick = { aspectFilter = a }, label = { Text(a.substringBefore('.')) })
            }
        }
        if (filtered.isEmpty()) {
            val hint = if (connStatus is RnsSharedInstanceClient.Status.Connected) "Waiting for live network announces." else "Connect an external Shared Instance in Settings to see live peers."
            EmptyHintCard("No announces yet", hint)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filtered, key = { it.id }) { a ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), shape = RoundedCornerShape(16.dp)) {
                        Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(a.name, fontWeight = FontWeight.Bold)
                                Text("${a.aspect} • ${a.hops} hop(s) • ${RnsIdentityCrypto.shortAddress(a.address)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { manager.upsertContact(a.name, a.address) }) {
                                Icon(Icons.Rounded.PersonAdd, "Save contact")
                            }
                            IconButton(onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("Reticulum Address", a.address))
                                onMessage("Copied address")
                            }) { Icon(Icons.Rounded.ContentCopy, "Copy address") }
                            Box {
                                IconButton(onClick = { menuForId = a.id }) { Icon(Icons.Rounded.MoreVert, "Open in module") }
                                DropdownMenu(expanded = menuForId == a.id, onDismissRequest = { menuForId = null }) {
                                    DropdownMenuItem(text = { Text("Chat / Call") }, onClick = { menuForId = null; manager.prefillPeerAndOpenChat(a.name, a.address) })
                                    DropdownMenuItem(text = { Text("Open in NomadNet") }, onClick = { menuForId = null; manager.openNomadAddress(a.address); manager.openModule(ReticulumModule.NOMADNET) })
                                    DropdownMenuItem(text = { Text("Open RRC") }, onClick = { menuForId = null; manager.openModule(ReticulumModule.RRC) })
                                    DropdownMenuItem(text = { Text("Open PartyLine") }, onClick = { menuForId = null; manager.openModule(ReticulumModule.PARTYLINE) })
                                    DropdownMenuItem(text = { Text("Open Radio") }, onClick = { menuForId = null; manager.openModule(ReticulumModule.RADIO) })
                                    DropdownMenuItem(text = { Text("Open RetiBBS") }, onClick = { menuForId = null; manager.openModule(ReticulumModule.RETIBBS) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSelfDialog) {
        AlertDialog(
            onDismissRequest = { showSelfDialog = false },
            title = { Text("Custom Self-Announce") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(customName, { customName = it }, label = { Text("Display name") }, singleLine = true)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        aspects.filterNot { it == "All" }.forEach { a ->
                            FilterChip(selected = customAspect == a, onClick = { customAspect = a }, label = { Text(a.substringBefore('.')) })
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { manager.broadcastSelfAnnounce(customAspect, customName); showSelfDialog = false }) { Text("Broadcast") }
            },
            dismissButton = { TextButton(onClick = { showSelfDialog = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun NetworkMapScreen(
    manager: ReticulumManager,
    connStatus: RnsSharedInstanceClient.Status,
) {
    val store by manager.store.collectAsStateWithLifecycle()
    val (allNodes, allLinks) = remember(store.announces, store.activeIdentityId, store.propagationNodes) { manager.buildMeshGraph() }
    var aspectFilter by remember { mutableStateOf("All") }
    var showListView by remember { mutableStateOf(false) }
    var selectedNode by remember { mutableStateOf<MeshNode?>(null) }
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    val nodes = remember(allNodes, aspectFilter) {
        allNodes.filter { it.isSelf || aspectFilter == "All" || it.aspect == aspectFilter }
    }
    val links = remember(allLinks, nodes) {
        val nodeAddrs = nodes.map { it.address }.toSet()
        allLinks.filter { it.fromAddress in nodeAddrs && it.toAddress in nodeAddrs }
    }

    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val propColor = Color(0xFFFFD54F)

    fun computePositions(w: Float, h: Float): Map<String, Offset> {
        val cx = w / 2f + pan.x
        val cy = h / 2f + pan.y
        val maxR = minOf(w, h) * 0.38f * scale
        val map = mutableMapOf<String, Offset>()
        nodes.forEachIndexed { idx, n ->
            if (n.isSelf) {
                map[n.address] = Offset(cx, cy)
            } else {
                val angle = (2.0 * PI * (idx - 1)) / maxOf(1, nodes.size - 1)
                val dist = (0.45f + (n.hops.coerceIn(1, 4) * 0.14f)) * maxR
                map[n.address] = Offset((cx + cos(angle) * dist).toFloat(), (cy + sin(angle) * dist).toFloat())
            }
        }
        return map
    }

    Column(modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = !showListView, onClick = { showListView = false }, label = { Text("Graph") })
            FilterChip(selected = showListView, onClick = { showListView = true }, label = { Text("Links & Paths") })
            listOf("All", "propagation.node", "lxmf.delivery", "nomadnetwork.node", "rrc.hub").forEach { a ->
                FilterChip(selected = aspectFilter == a, onClick = { aspectFilter = a }, label = { Text(a.substringBefore('.')) })
            }
        }

        if (showListView) {
            LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(nodes, key = { it.address }) { n ->
                    Card(onClick = { selectedNode = n }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), shape = RoundedCornerShape(14.dp)) {
                        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(n.label, fontWeight = FontWeight.Bold)
                                Text("${n.aspect} • ${RnsIdentityCrypto.shortAddress(n.address)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("${n.hops} hop", color = if (n.aspect == "propagation.node") propColor else primary)
                        }
                    }
                }
            }
        } else {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF0A0A0D)), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth().weight(1f)) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF060608))
                        .onSizeChanged { canvasSize = it }
                        .pointerInput(Unit) {
                            detectTransformGestures { _, panChange, zoom, _ ->
                                scale = (scale * zoom).coerceIn(0.6f, 2.8f)
                                pan += panChange
                            }
                        }
                        .pointerInput(nodes, scale, pan, canvasSize) {
                            detectTapGestures { tapOffset ->
                                val positions = computePositions(canvasSize.width.toFloat(), canvasSize.height.toFloat())
                                selectedNode = nodes.firstOrNull { n ->
                                    val p = positions[n.address] ?: return@firstOrNull false
                                    hypot(tapOffset.x - p.x, tapOffset.y - p.y) <= 44f
                                }
                            }
                        },
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val cx = size.width / 2f + pan.x
                        val cy = size.height / 2f + pan.y
                        val maxR = minOf(size.width, size.height) * 0.38f * scale
                        val positions = computePositions(size.width, size.height)

                        for (r in listOf(0.35f, 0.7f, 1.0f)) {
                            drawCircle(color = Color.White.copy(alpha = 0.08f), radius = maxR * r, center = Offset(cx, cy), style = Stroke(1.5f))
                        }
                        links.forEach { link ->
                            val from = positions[link.fromAddress]
                            val to = positions[link.toAddress]
                            if (from != null && to != null) {
                                drawLine(color = primary.copy(alpha = 0.55f), start = from, end = to, strokeWidth = 3f)
                            }
                        }
                        nodes.forEach { n ->
                            val pos = positions[n.address] ?: return@forEach
                            val color = when {
                                n.isSelf -> primary
                                n.aspect == "propagation.node" -> propColor
                                else -> secondary
                            }
                            if (n.isSelf || n.aspect == "propagation.node") {
                                drawCircle(color = color.copy(alpha = 0.22f), radius = if (n.isSelf) 34f else 25f, center = pos)
                            }
                            drawCircle(color = color, radius = if (n.isSelf) 20f else 14f, center = pos)
                        }
                    }
                    if (scale != 1f || pan != Offset.Zero) {
                        IconButton(
                            onClick = { scale = 1f; pan = Offset.Zero },
                            modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                        ) {
                            Icon(Icons.Rounded.MyLocation, contentDescription = "Reset map view", tint = primary)
                        }
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), shape = RoundedCornerShape(16.dp)) {
            Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Observed Mesh: ${nodes.size} node(s) • ${links.size} link(s)", fontWeight = FontWeight.Bold)
                Text(
                    when (connStatus) {
                        is RnsSharedInstanceClient.Status.Connected -> "Live feed from ${connStatus.endpoint} • Pinch to zoom, tap node to inspect"
                        else -> "Offline — showing locally observed nodes, self & active propagation node."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    selectedNode?.let { n ->
        AlertDialog(
            onDismissRequest = { selectedNode = null },
            title = { Text(n.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Aspect: ${n.aspect}")
                    Text("Hops: ${n.hops}")
                    Text("Address: ${n.address}", style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!n.isSelf) {
                        TextButton(onClick = { manager.upsertContact(n.label, n.address); selectedNode = null }) { Text("Save") }
                        TextButton(onClick = { manager.openNomadAddress(n.address); manager.openModule(ReticulumModule.NOMADNET); selectedNode = null }) { Text("NomadNet") }
                        Button(onClick = { manager.prefillPeerAndOpenChat(n.label, n.address); selectedNode = null }) { Icon(Icons.Rounded.Chat, null); Text("Chat") }
                    } else {
                        TextButton(onClick = { selectedNode = null }) { Text("Close") }
                    }
                }
            },
        )
    }
}
