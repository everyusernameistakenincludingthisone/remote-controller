package com.example.reticulum.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.reticulum.ReticulumManager
import com.example.reticulum.data.AnnounceEntry
import com.example.reticulum.data.MeshLink
import com.example.reticulum.data.MeshNode
import com.example.reticulum.data.RETICULUM_ASPECTS
import com.example.reticulum.data.ReticulumModule
import com.example.reticulum.data.aspectDisplayLabel
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Switch
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.example.reticulum.protocol.AnnouncePolicy
import com.example.reticulum.protocol.RnsIdentityCrypto
import com.example.reticulum.protocol.RnsSharedInstanceClient
import com.example.util.QrDisplayDialog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private enum class AnnounceSort(val label: String) { RECENT("Recent"), HOPS("Hops"), NAME("Name") }
private enum class MapTab(val label: String) { GRAPH("Live Graph"), LIST("Links & Paths"), EVENTS("Live Events") }

private fun aspectColor(aspect: String, primary: Color, secondary: Color): Color = when (aspect.trim().lowercase()) {
    "self" -> primary
    "lxmf.delivery" -> Color(0xFF00E5FF)
    "lxmf.propagation", "propagation.node" -> Color(0xFFFFD54F)
    "lxst.telephony" -> Color(0xFF00E676)
    "nomadnetwork.node" -> Color(0xFFBB86FC)
    "rrc.hub" -> Color(0xFFFF6E40)
    "partyline" -> Color(0xFFFF4081)
    "radio.lxst" -> Color(0xFF40C4FF)
    "retibbs" -> Color(0xFFB2FF59)
    else -> secondary
}

private fun aspectActionLabel(aspect: String): String = when (aspect.trim().lowercase()) {
    "lxmf.delivery" -> "Open Chat (LXMF)"
    "lxmf.propagation", "propagation.node" -> "Use as Relay Node"
    "lxst.telephony" -> "Call Peer (LXST)"
    "nomadnetwork.node" -> "Open Website (NomadNet)"
    "rrc.hub" -> "Join Chat Hub (RRC)"
    "partyline" -> "Join Voice Room (PartyLine)"
    "radio.lxst" -> "Listen (Radio-LXST)"
    "retibbs" -> "Open Board (RetiBBS)"
    else -> "Open"
}

private fun aspectLegendLabel(aspect: String): String = when (aspect.trim().lowercase()) {
    "self" -> "You"
    "lxmf.delivery" -> "Chat"
    "lxmf.propagation", "propagation.node" -> "Relay"
    "lxst.telephony" -> "Calls"
    "nomadnetwork.node" -> "Website"
    "rrc.hub" -> "RRC Hub"
    "partyline" -> "PartyLine"
    "radio.lxst" -> "Radio"
    "retibbs" -> "BBS"
    else -> aspectDisplayLabel(aspect)
}

@Composable
fun AnnounceScreen(
    manager: ReticulumManager,
    connStatus: RnsSharedInstanceClient.Status,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val store by manager.store.collectAsStateWithLifecycle()
    val announceStats by manager.announceStats.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var aspectFilter by remember { mutableStateOf("All") }
    var sort by remember { mutableStateOf(AnnounceSort.RECENT) }
    var showSelfDialog by remember { mutableStateOf(false) }
    var showEtiquetteCard by remember { mutableStateOf(false) }
    var customName by remember { mutableStateOf("") }
    var customAspect by remember { mutableStateOf("lxmf.delivery") }
    var menuForId by remember { mutableStateOf<String?>(null) }
    var qrEntry by remember { mutableStateOf<AnnounceEntry?>(null) }

    val aspects = remember { listOf("All") + RETICULUM_ASPECTS }
    val countByAspect = remember(store.announces) {
        store.announces.groupingBy { it.aspect }.eachCount()
    }
    val filtered = remember(store.announces, aspectFilter, query, sort) {
        store.announces
            .filter {
                (aspectFilter == "All" || it.aspect == aspectFilter) &&
                    (query.isBlank() || it.name.contains(query, true) || it.address.contains(query, true) || aspectDisplayLabel(it.aspect).contains(query, true))
            }
            .let { list ->
                when (sort) {
                    AnnounceSort.RECENT -> list.sortedByDescending { it.lastSeenMs }
                    AnnounceSort.HOPS -> list.sortedBy { it.hops }
                    AnnounceSort.NAME -> list.sortedBy { it.name.lowercase() }
                }
            }
    }

    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary

    qrEntry?.let { entry ->
        QrDisplayDialog(
            title = entry.name,
            subtitle = "${aspectDisplayLabel(entry.aspect)} • ${entry.hops} hop(s)",
            content = entry.address,
            onDismiss = { qrEntry = null },
        )
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { customName = manager.activeIdentity.displayName; showSelfDialog = true },
                modifier = Modifier.weight(1f).height(48.dp).testTag("announce_self_button"),
            ) {
                Icon(Icons.Rounded.Campaign, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Self-Announce")
            }
            OutlinedButton(
                onClick = manager::broadcastAllHostedServices,
                modifier = Modifier.height(48.dp).testTag("announce_all_hosted_button"),
            ) {
                Icon(Icons.Rounded.Sensors, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("All Hosted")
            }
            IconButton(onClick = manager::clearAnnounces, modifier = Modifier.testTag("announce_clear_button")) {
                Icon(Icons.Rounded.DeleteSweep, "Clear announce cache")
            }
        }
        // Collapsible Mesh Etiquette Guard (protects community nodes from announce spam)
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Rounded.Shield, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                        Text(
                            text = "Guard: ${announceStats.usedLastHour}/${announceStats.maxPerHour} hr • ${store.announcePolicy.label}" +
                                (if (announceStats.suppressedInbound > 0) " • ${announceStats.suppressedInbound} dupes" else "") +
                                (if (store.blockedAddresses.isNotEmpty()) " • ${store.blockedAddresses.size} muted" else ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(
                        onClick = { showEtiquetteCard = !showEtiquetteCard },
                        modifier = Modifier.testTag("announce_etiquette_toggle"),
                    ) {
                        Icon(
                            if (showEtiquetteCard) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            if (showEtiquetteCard) "Collapse etiquette settings" else "Expand etiquette settings",
                        )
                    }
                }
                if (showEtiquetteCard) {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AnnouncePolicy.entries.forEach { policy ->
                            FilterChip(
                                selected = store.announcePolicy == policy,
                                onClick = { manager.setAnnouncePolicy(policy) },
                                label = { Text("${policy.label} (${policy.maxPerHour}/h)") },
                                modifier = Modifier.testTag("announce_policy_${policy.name.lowercase()}"),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-announce on connect", style = MaterialTheme.typography.labelMedium)
                            Text(
                                text = "Off by default to prevent reconnect storms on shared meshes",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = store.autoAnnounceOnConnect,
                            onCheckedChange = { manager.setAutoAnnounceOnConnect(it) },
                            modifier = Modifier.testTag("announce_auto_connect_switch"),
                        )
                    }
                    if (store.blockedAddresses.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text("Muted nodes (tap to unmute):", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            store.blockedAddresses.forEach { addr ->
                                FilterChip(
                                    selected = true,
                                    onClick = { manager.toggleBlockedAddress(addr) },
                                    label = { Text(RnsIdentityCrypto.shortAddress(addr)) },
                                    leadingIcon = { Icon(Icons.Rounded.Block, null, Modifier.size(14.dp)) },
                                )
                            }
                        }
                    }
                }
            }
        }
        OutlinedTextField(query, { query = it }, label = { Text("Search peers, aspects, or addresses") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AnnounceSort.entries.forEach { s ->
                FilterChip(selected = sort == s, onClick = { sort = s }, label = { Text(s.label) })
            }
        }
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            aspects.forEach { a ->
                val count = if (a == "All") store.announces.size else (countByAspect[a] ?: 0)
                val labelText = aspectDisplayLabel(a) + if (count > 0) " ($count)" else ""
                FilterChip(
                    selected = aspectFilter == a,
                    onClick = { aspectFilter = a },
                    label = { Text(labelText) },
                    modifier = Modifier.testTag("announce_filter_${a.replace('.', '_')}"),
                )
            }
        }
        if (filtered.isEmpty()) {
            val hint = when {
                aspectFilter != "All" -> "No ${aspectDisplayLabel(aspectFilter)} announces yet. Host one in ${aspectDisplayLabel(aspectFilter)} or tap All Hosted to register your services."
                connStatus is RnsSharedInstanceClient.Status.Connected -> "Waiting for live network announces."
                else -> "Connect an external Shared Instance in Settings, or host local services (RRC, PartyLine, Radio, RetiBBS, NomadNet) to populate this directory."
            }
            EmptyHintCard("No announces yet", hint)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filtered, key = { it.id }) { a ->
                    val badgeColor = aspectColor(a.aspect, primary, secondary)
                    Card(
                        onClick = { manager.openPeerByAspect(a.name, a.address, a.aspect) },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(badgeColor),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(a.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val metaSuffix = buildString {
                                    if (a.hasRatchet) append(" • Ratchet")
                                    a.stampCost?.let { append(" • Stamp ${it}b") }
                                }
                                Text(
                                    text = "${aspectDisplayLabel(a.aspect)} • ${if (a.hops == 0) "Local" else "${a.hops} hop(s)"} • ${RnsIdentityCrypto.shortAddress(a.address)}$metaSuffix",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = badgeColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = { qrEntry = a }) {
                                Icon(Icons.Rounded.QrCode2, "Show peer QR")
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
                                IconButton(onClick = { menuForId = a.id }) { Icon(Icons.Rounded.MoreVert, "Node options") }
                                DropdownMenu(expanded = menuForId == a.id, onDismissRequest = { menuForId = null }) {
                                    DropdownMenuItem(
                                        text = { Text(aspectActionLabel(a.aspect), fontWeight = FontWeight.SemiBold) },
                                        onClick = {
                                            menuForId = null
                                            manager.openPeerByAspect(a.name, a.address, a.aspect)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Save Contact") },
                                        leadingIcon = { Icon(Icons.Rounded.PersonAdd, null) },
                                        onClick = { menuForId = null; manager.upsertContact(a.name, a.address) },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Show QR Code") },
                                        leadingIcon = { Icon(Icons.Rounded.QrCode2, null) },
                                        onClick = { menuForId = null; qrEntry = a },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Request Path") },
                                        leadingIcon = { Icon(Icons.Rounded.Route, null) },
                                        onClick = { menuForId = null; manager.requestPathTo(a.address) },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Mute / Block Node", color = MaterialTheme.colorScheme.error) },
                                        leadingIcon = { Icon(Icons.Rounded.Block, null, tint = MaterialTheme.colorScheme.error) },
                                        onClick = { menuForId = null; manager.toggleBlockedAddress(a.address) },
                                    )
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
                    OutlinedTextField(customName, { customName = it }, label = { Text("Display name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        RETICULUM_ASPECTS.forEach { a ->
                            FilterChip(selected = customAspect == a, onClick = { customAspect = a }, label = { Text(aspectDisplayLabel(a)) })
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
    val events by manager.meshEvents.collectAsStateWithLifecycle()
    val (allNodes, allLinks) = remember(store.announces, store.activeIdentityId, store.propagationNodes) { manager.buildMeshGraph() }
    var aspectFilter by remember { mutableStateOf("All") }
    var eventDirFilter by remember { mutableStateOf("All") }
    var search by remember { mutableStateOf("") }
    var activeTab by remember { mutableStateOf(MapTab.GRAPH) }
    var liveEnabled by remember { mutableStateOf(true) }
    var showLegend by remember { mutableStateOf(true) }
    var clusterLayout by remember { mutableStateOf(true) }
    var selectedNode by remember { mutableStateOf<MeshNode?>(null) }
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    val nodes = remember(allNodes, aspectFilter, search) {
        allNodes.filter { n ->
            n.isSelf || (
                (aspectFilter == "All" || n.aspect == aspectFilter || (aspectFilter == "lxmf.propagation" && n.aspect == "propagation.node")) &&
                    (search.isBlank() || n.label.contains(search, true) || n.address.contains(search, true))
                )
        }
    }
    val links = remember(allLinks, nodes) {
        val nodeAddrs = nodes.map { it.address }.toSet()
        allLinks.filter { it.fromAddress in nodeAddrs && it.toAddress in nodeAddrs }
    }

    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = remember { TextStyle(color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold) }
    val ringStyle = remember { TextStyle(color = Color.White.copy(alpha = 0.35f), fontSize = 9.sp, fontFamily = FontFamily.Monospace) }
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    val infinite = rememberInfiniteTransition(label = "mesh_live")
    val pulseProgress by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(animation = tween(2600, easing = LinearEasing), repeatMode = RepeatMode.Restart),
        label = "pulse",
    )
    val packetProgress by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(animation = tween(3200, easing = LinearEasing), repeatMode = RepeatMode.Restart),
        label = "packet",
    )

    data class ClusterRing(val center: Offset, val radius: Float, val color: Color, val count: Int)
    data class GraphLayout(val positions: Map<String, Offset>, val clusterRings: List<ClusterRing>, val renderedLinks: List<MeshLink>)

    fun computeLayout(w: Float, h: Float): GraphLayout {
        val cx = w / 2f + pan.x
        val cy = h / 2f + pan.y
        val maxR = minOf(w, h) * 0.39f * scale
        val positions = mutableMapOf<String, Offset>()
        val clusterRings = mutableListOf<ClusterRing>()
        val renderedLinks = mutableListOf<MeshLink>()
        val selfNode = nodes.firstOrNull { it.isSelf } ?: return GraphLayout(positions, clusterRings, renderedLinks)
        positions[selfNode.address] = Offset(cx, cy)

        val remotes = nodes.filterNot { it.isSelf }
        if (remotes.isEmpty()) return GraphLayout(positions, clusterRings, renderedLinks)

        if (!clusterLayout) {
            remotes.forEachIndexed { idx, n ->
                val angle = (2.0 * PI * idx) / maxOf(1, remotes.size) - PI / 2.0
                val ringFactor = when {
                    n.hops <= 1 -> 0.44f
                    n.hops == 2 -> 0.68f
                    else -> 0.92f
                }
                val dist = ringFactor * maxR
                positions[n.address] = Offset((cx + cos(angle) * dist).toFloat(), (cy + sin(angle) * dist).toFloat())
            }
            return GraphLayout(positions, clusterRings, links)
        }

        val nodeByAddr = nodes.associateBy { it.address.lowercase() }
        val childrenMap = mutableMapOf<String, MutableList<MeshNode>>()
        remotes.forEach { n ->
            val parentKey = n.parentAddress?.lowercase()
            val resolvedParent = if (parentKey != null && parentKey != selfNode.address.lowercase() && nodeByAddr.containsKey(parentKey)) {
                nodeByAddr.getValue(parentKey).address
            } else {
                selfNode.address
            }
            childrenMap.getOrPut(resolvedParent) { mutableListOf() }.add(n)
            renderedLinks += MeshLink(resolvedParent, n.address, n.hops)
        }
        // Sort each child group deterministically by hubs-first then address
        childrenMap.values.forEach { list ->
            list.sortWith(compareByDescending<MeshNode> { (childrenMap[it.address]?.size ?: 0) > 0 }.thenBy { it.address.lowercase() })
        }

        val topChildren = childrenMap[selfNode.address].orEmpty()
        val hasAnyCluster = topChildren.any { (childrenMap[it.address]?.size ?: 0) > 0 }
        val baseOrbitR = minOf(w, h) * (if (hasAnyCluster) 0.12f else 0.09f) * scale

        fun placeSubtree(parent: MeshNode, center: Offset, outwardAngle: Double, depth: Int, visited: MutableSet<String>) {
            val kids = childrenMap[parent.address].orEmpty().filter { visited.add(it.address.lowercase()) }
            if (kids.isEmpty()) return
            val orbitScale = if (depth <= 1) 1f else 0.72f
            val orbitR = (baseOrbitR * orbitScale * (1f + (kids.size - 1).coerceAtLeast(0) * 0.06f)).coerceAtLeast(38f * scale)
            clusterRings += ClusterRing(
                center = center,
                radius = orbitR,
                color = aspectColor(parent.aspect, primary, secondary),
                count = kids.size,
            )
            // Fan satellites evenly around the hub starting outward away from its parent
            val step = (2.0 * PI) / kids.size
            val startAngle = if (kids.size == 1) outwardAngle else outwardAngle - PI + step * 0.5
            kids.forEachIndexed { i, child ->
                val a = startAngle + step * i
                val pos = Offset((center.x + cos(a) * orbitR).toFloat(), (center.y + sin(a) * orbitR).toFloat())
                positions[child.address] = pos
                placeSubtree(child, pos, a, depth + 1, visited)
            }
        }

        val visited = mutableSetOf(selfNode.address.lowercase())
        topChildren.forEach { visited.add(it.address.lowercase()) }
        val weights = topChildren.map { child ->
            val kidCount = childrenMap[child.address]?.size ?: 0
            when {
                kidCount > 0 -> 1.8 + minOf(kidCount, 10) * 0.25
                child.isHub -> 1.2
                else -> 1.0
            }
        }
        val totalWeight = weights.sum().coerceAtLeast(1.0)
        var cursorAngle = -PI / 2.0

        topChildren.forEachIndexed { idx, hub ->
            val slice = (2.0 * PI) * (weights[idx] / totalWeight)
            val angle = cursorAngle + slice / 2.0
            cursorAngle += slice
            val kidCount = childrenMap[hub.address]?.size ?: 0
            val dist = when {
                kidCount > 0 -> maxR * 0.64f
                topChildren.size <= 3 -> maxR * 0.56f
                idx % 2 == 0 -> maxR * 0.50f
                else -> maxR * 0.72f
            }
            val pos = Offset((cx + cos(angle) * dist).toFloat(), (cy + sin(angle) * dist).toFloat())
            positions[hub.address] = pos
            placeSubtree(hub, pos, angle, 1, visited)
        }

        return GraphLayout(positions, clusterRings, renderedLinks.distinctBy { it.fromAddress.lowercase() to it.toAddress.lowercase() })
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Live Stats Header
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val liveDot = when {
                        !liveEnabled -> MaterialTheme.colorScheme.outline
                        connStatus is RnsSharedInstanceClient.Status.Connected -> Color(0xFF00E676)
                        else -> primary
                    }
                    Box(Modifier.size(8.dp).clip(CircleShape).background(liveDot))
                    val rxTx = if (connStatus is RnsSharedInstanceClient.Status.Connected) {
                        " • RX ${connStatus.rxFrames} / TX ${connStatus.txFrames}"
                    } else ""
                    Text(
                        text = "${nodes.size} nodes • ${links.size} links$rxTx",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
                FilterChip(
                    selected = liveEnabled,
                    onClick = { liveEnabled = !liveEnabled },
                    label = { Text(if (liveEnabled) "Live" else "Paused") },
                    leadingIcon = { Icon(if (liveEnabled) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("map_live_toggle"),
                )
            }
        }

        // Tabs + Aspect Filters + Legend Toggle
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MapTab.entries.forEach { t ->
                FilterChip(selected = activeTab == t, onClick = { activeTab = t }, label = { Text(t.label) })
            }
            if (activeTab == MapTab.GRAPH) {
                FilterChip(
                    selected = clusterLayout,
                    onClick = { clusterLayout = !clusterLayout },
                    label = { Text(if (clusterLayout) "Clusters" else "Hop Rings") },
                    modifier = Modifier.testTag("map_layout_toggle"),
                )
                FilterChip(
                    selected = showLegend,
                    onClick = { showLegend = !showLegend },
                    label = { Text("Legend") },
                    modifier = Modifier.testTag("map_legend_toggle"),
                )
            }
            (listOf("All") + RETICULUM_ASPECTS).forEach { a ->
                FilterChip(
                    selected = aspectFilter == a,
                    onClick = { aspectFilter = a },
                    label = { Text(aspectLegendLabel(a)) },
                )
            }
        }

        if (activeTab == MapTab.GRAPH && showLegend) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().testTag("map_legend_bar"),
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        (listOf("self") + RETICULUM_ASPECTS).forEach { a ->
                            val c = aspectColor(a, primary, secondary)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(c))
                                Text(aspectLegendLabel(a), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Text(
                        text = if (clusterLayout) {
                            "Hubs sit around You • Orbiting circles group each hub's clients & services • Tap any dot"
                        } else {
                            "Rings = hop distance from You • Solid = direct • Dashed = relayed • Tap any dot"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        when (activeTab) {
            MapTab.LIST -> {
                OutlinedTextField(search, { search = it }, label = { Text("Filter nodes") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(nodes, key = { it.address }) { n ->
                        val c = aspectColor(n.aspect, primary, secondary)
                        Card(
                            onClick = { selectedNode = n },
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(Modifier.size(10.dp).clip(CircleShape).background(c))
                                Column(Modifier.weight(1f)) {
                                    Text(n.label, fontWeight = FontWeight.Bold)
                                    Text(
                                        "${aspectDisplayLabel(n.aspect)} • ${RnsIdentityCrypto.shortAddress(n.address)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = c,
                                    )
                                }
                                Text(if (n.isSelf) "Local" else "${n.hops}h", style = MaterialTheme.typography.labelMedium, color = c)
                            }
                        }
                    }
                }
            }

            MapTab.EVENTS -> {
                val filteredEvents = remember(events, eventDirFilter, aspectFilter) {
                    events.filter {
                        (eventDirFilter == "All" || it.direction.equals(eventDirFilter, ignoreCase = true)) &&
                            (aspectFilter == "All" || it.aspect == aspectFilter)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf("All", "RX", "TX", "LOCAL").forEach { dir ->
                            FilterChip(
                                selected = eventDirFilter == dir,
                                onClick = { eventDirFilter = dir },
                                label = { Text(dir) },
                                modifier = Modifier.testTag("map_event_filter_${dir.lowercase()}"),
                            )
                        }
                    }
                    if (events.isNotEmpty()) {
                        IconButton(
                            onClick = manager::clearMeshEvents,
                            modifier = Modifier.testTag("map_clear_events_button"),
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, "Clear events")
                        }
                    }
                }
                if (filteredEvents.isEmpty()) {
                    EmptyHintCard(
                        if (events.isEmpty()) "No live events yet" else "No matching events",
                        if (events.isEmpty()) "Announces, RX/TX frames, messages, and service registrations appear here in real time." else "Try changing the direction or aspect filter.",
                    )
                    Spacer(Modifier.weight(1f))
                } else {
                    LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(filteredEvents, key = { it.id }) { e ->
                            val c = aspectColor(e.aspect, primary, secondary)
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Surface(color = c.copy(alpha = 0.18f), shape = RoundedCornerShape(6.dp)) {
                                        Text(e.direction, style = MaterialTheme.typography.labelSmall, color = c, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp), fontWeight = FontWeight.Bold)
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(e.summary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "${aspectDisplayLabel(e.aspect)} • ${timeFmt.format(Date(e.timestampMs))}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            MapTab.GRAPH -> {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF060609)),
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF050508))
                            .onSizeChanged { canvasSize = it }
                            .pointerInput(Unit) {
                                detectTransformGestures { _, panChange, zoom, _ ->
                                    scale = (scale * zoom).coerceIn(0.6f, 3.0f)
                                    pan += panChange
                                }
                            }
                            .pointerInput(nodes, scale, pan, canvasSize, clusterLayout) {
                                detectTapGestures { tapOffset ->
                                    val positions = computeLayout(canvasSize.width.toFloat(), canvasSize.height.toFloat()).positions
                                    selectedNode = nodes.firstOrNull { n ->
                                        val p = positions[n.address] ?: return@firstOrNull false
                                        hypot(tapOffset.x - p.x, tapOffset.y - p.y) <= 48f
                                    }
                                }
                            },
                    ) {
                        val pulse = if (liveEnabled) pulseProgress else 0f
                        val pktT = if (liveEnabled) packetProgress else 0f
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .semantics {
                                    contentDescription = "Reticulum live mesh map showing ${nodes.size} nodes and ${links.size} links in ${if (clusterLayout) "hub cluster" else "hop ring"} layout. ${if (liveEnabled) "Live view active." else "Live view paused."}"
                                },
                        ) {
                            val cx = size.width / 2f + pan.x
                            val cy = size.height / 2f + pan.y
                            val maxR = minOf(size.width, size.height) * 0.39f * scale
                            val layout = computeLayout(size.width, size.height)
                            val positions = layout.positions
                            val drawLinks = layout.renderedLinks
                            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)

                            if (clusterLayout) {
                                // Subtle backbone guide ring around You
                                drawCircle(
                                    color = Color.White.copy(alpha = 0.08f),
                                    radius = maxR * 0.64f,
                                    center = Offset(cx, cy),
                                    style = Stroke(1.2f, pathEffect = dashEffect),
                                )
                                // Subtle circular orbit rings framing each hub's satellite clients/services
                                layout.clusterRings.forEach { ring ->
                                    drawCircle(
                                        color = ring.color.copy(alpha = 0.06f),
                                        radius = ring.radius,
                                        center = ring.center,
                                    )
                                    drawCircle(
                                        color = ring.color.copy(alpha = 0.28f),
                                        radius = ring.radius,
                                        center = ring.center,
                                        style = Stroke(1.5f, pathEffect = dashEffect),
                                    )
                                }
                            } else {
                                // Concentric hop radar rings with labels
                                val ringSpecs = listOf(0.44f to "1h", 0.68f to "2h", 0.92f to "3h+")
                                ringSpecs.forEach { (factor, label) ->
                                    val r = maxR * factor
                                    drawCircle(
                                        color = Color.White.copy(alpha = 0.10f),
                                        radius = r,
                                        center = Offset(cx, cy),
                                        style = Stroke(1.5f, pathEffect = dashEffect),
                                    )
                                    drawText(
                                        textMeasurer = textMeasurer,
                                        text = label,
                                        topLeft = Offset(cx + 6f, cy - r - 14f),
                                        style = ringStyle,
                                    )
                                }
                            }

                            // Expanding live radar sweep ring
                            if (liveEnabled) {
                                drawCircle(
                                    color = primary.copy(alpha = (1f - pulse) * 0.22f),
                                    radius = maxR * pulse,
                                    center = Offset(cx, cy),
                                    style = Stroke(2.2f),
                                )
                            }

                            // Links + animated traveling packet dots
                            val selfAddr = nodes.firstOrNull { it.isSelf }?.address
                            val relayDash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                            drawLinks.forEachIndexed { idx, link ->
                                val from = positions[link.fromAddress]
                                val to = positions[link.toAddress]
                                if (from != null && to != null) {
                                    val targetNode = nodes.firstOrNull { it.address == link.toAddress }
                                    val lc = aspectColor(targetNode?.aspect.orEmpty(), primary, secondary)
                                    val isFromSelf = selfAddr != null && link.fromAddress == selfAddr
                                    val isRelayed = link.hops >= 2 && isFromSelf
                                    drawLine(
                                        color = lc.copy(alpha = if (isFromSelf) 0.45f else 0.50f),
                                        start = from,
                                        end = to,
                                        strokeWidth = if (isFromSelf) 2.5f else 1.8f,
                                        pathEffect = if (isRelayed) relayDash else null,
                                    )
                                    if (liveEnabled) {
                                        val phase = (pktT + idx * 0.23f) % 1f
                                        val px = from.x + (to.x - from.x) * phase
                                        val py = from.y + (to.y - from.y) * phase
                                        drawCircle(color = lc, radius = if (isFromSelf) 5f else 3.5f, center = Offset(px, py))
                                    }
                                }
                            }

                            // Nodes with hierarchy sizing (You > Hub with satellites > Client leaf)
                            val shownChildrenCount = drawLinks.groupingBy { it.fromAddress }.eachCount()
                            nodes.forEach { n ->
                                val pos = positions[n.address] ?: return@forEach
                                val c = aspectColor(n.aspect, primary, secondary)
                                val kidCount = shownChildrenCount[n.address] ?: 0
                                val isClusterHub = !n.isSelf && kidCount > 0
                                val haloR = when {
                                    n.isSelf -> 38f
                                    isClusterHub -> 30f
                                    n.isHub -> 24f
                                    else -> 18f
                                }
                                val coreR = when {
                                    n.isSelf -> 18f
                                    isClusterHub -> 15f
                                    n.isHub -> 12f
                                    else -> 9.5f
                                }
                                drawCircle(color = c.copy(alpha = if (n.isSelf || isClusterHub) 0.24f else 0.16f), radius = haloR, center = pos)
                                drawCircle(color = c, radius = coreR, center = pos)
                                drawCircle(color = Color.Black, radius = coreR * 0.34f, center = pos)
                                if (isClusterHub) {
                                    drawCircle(color = Color.White.copy(alpha = 0.6f), radius = coreR + 3f, center = pos, style = Stroke(1.3f))
                                }

                                val shortName = when {
                                    n.isSelf -> "You"
                                    isClusterHub -> "${n.label.take(12)} ($kidCount)"
                                    else -> n.label.take(12)
                                }
                                val measured = textMeasurer.measure(shortName, labelStyle)
                                drawText(
                                    textLayoutResult = measured,
                                    topLeft = Offset(pos.x - measured.size.width / 2f, pos.y + coreR + 4f),
                                )
                            }
                        }

                        // Zoom & Reset Controls
                        Column(
                            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            FilledTonalIconButton(onClick = { scale = (scale * 1.25f).coerceAtMost(3.0f) }) {
                                Icon(Icons.Rounded.Add, "Zoom in")
                            }
                            FilledTonalIconButton(onClick = { scale = (scale / 1.25f).coerceAtLeast(0.6f) }) {
                                Icon(Icons.Rounded.Remove, "Zoom out")
                            }
                            FilledTonalIconButton(onClick = { scale = 1f; pan = Offset.Zero }) {
                                Icon(Icons.Rounded.MyLocation, "Reset view")
                            }
                        }

                        // Compact bottom-left legend & hint
                        Surface(
                            color = Color.Black.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
                        ) {
                            Text(
                                text = "Pinch/zoom • Tap any node to open",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.78f),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }
        }

        // Latest event live ticker bar
        events.firstOrNull()?.let { latest ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(latest.direction, style = MaterialTheme.typography.labelSmall, color = primary, fontWeight = FontWeight.Bold)
                    Text(latest.summary, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(timeFmt.format(Date(latest.timestampMs)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    selectedNode?.let { n ->
        val nodeColor = aspectColor(n.aspect, primary, secondary)
        AlertDialog(
            onDismissRequest = { selectedNode = null },
            title = { Text(if (n.isSelf) "${n.label} (You)" else n.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(nodeColor))
                        Text("Type: ${aspectLegendLabel(n.aspect)} (${n.aspect})", style = MaterialTheme.typography.bodyMedium)
                    }
                    Text("Distance: ${if (n.isSelf) "Your device (0 hops)" else "${n.hops} hop(s) away"}")
                    val parentNode = n.parentAddress?.let { pa -> allNodes.firstOrNull { it.address.equals(pa, ignoreCase = true) } }
                    if (!n.isSelf && parentNode != null && !parentNode.isSelf) {
                        Text("Grouped under: ${parentNode.label}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!n.isSelf && n.clusterSize > 0) {
                        Text("Cluster: ${n.clusterSize} orbiting client(s)/service(s)", style = MaterialTheme.typography.bodySmall, color = nodeColor)
                    }
                    Text("Address: ${n.address}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                    if (!n.isSelf) {
                        Spacer(Modifier.height(4.dp))
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = { manager.upsertContact(n.label, n.address); selectedNode = null }) { Text("Save") }
                            TextButton(onClick = { manager.requestPathTo(n.address); selectedNode = null }) { Text("Request Path") }
                            TextButton(onClick = { manager.toggleBlockedAddress(n.address); selectedNode = null }) {
                                Text("Mute", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (!n.isSelf) {
                    Button(onClick = { manager.openPeerByAspect(n.label, n.address, n.aspect); selectedNode = null }) {
                        Text(aspectActionLabel(n.aspect))
                    }
                } else {
                    TextButton(onClick = { selectedNode = null }) { Text("Close") }
                }
            },
            dismissButton = { if (!n.isSelf) TextButton(onClick = { selectedNode = null }) { Text("Close") } },
        )
    }
}
