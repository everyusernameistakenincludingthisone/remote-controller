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
                                IconButton(onClick = { menuForId = a.id }) { Icon(Icons.Rounded.MoreVert, "Open in module") }
                                DropdownMenu(expanded = menuForId == a.id, onDismissRequest = { menuForId = null }) {
                                    DropdownMenuItem(text = { Text("Chat / Call (LXMF)") }, onClick = { menuForId = null; manager.prefillPeerAndOpenChat(a.name, a.address) })
                                    DropdownMenuItem(text = { Text("Add as Propagation Node") }, onClick = { menuForId = null; manager.addPropagationNodeAndOpen(a.name, a.address) })
                                    DropdownMenuItem(text = { Text("Open in NomadNet") }, onClick = { menuForId = null; manager.openNomadAddress(a.address); manager.openModule(ReticulumModule.NOMADNET) })
                                    DropdownMenuItem(text = { Text("Open in RRC") }, onClick = { menuForId = null; manager.openRrcPeer(a.name, a.address) })
                                    DropdownMenuItem(text = { Text("Open in PartyLine") }, onClick = { menuForId = null; manager.openPartyLinePeer(a.name, a.address) })
                                    DropdownMenuItem(text = { Text("Open in Radio-LXST") }, onClick = { menuForId = null; manager.openRadioPeer(a.name, a.address) })
                                    DropdownMenuItem(text = { Text("Open in RetiBBS") }, onClick = { menuForId = null; manager.openBbsPeer(a.name, a.address) })
                                    DropdownMenuItem(
                                        text = { Text("Request Path") },
                                        leadingIcon = { Icon(Icons.Rounded.Route, null) },
                                        onClick = { menuForId = null; manager.requestPathTo(a.address) },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Mute / Block Node") },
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

    fun computePositions(w: Float, h: Float): Map<String, Offset> {
        val cx = w / 2f + pan.x
        val cy = h / 2f + pan.y
        val maxR = minOf(w, h) * 0.39f * scale
        val map = mutableMapOf<String, Offset>()
        val remotes = nodes.filterNot { it.isSelf }
        nodes.firstOrNull { it.isSelf }?.let { map[it.address] = Offset(cx, cy) }
        remotes.forEachIndexed { idx, n ->
            val angle = (2.0 * PI * idx) / maxOf(1, remotes.size) - PI / 2.0
            val ringFactor = when {
                n.hops <= 1 -> 0.44f
                n.hops == 2 -> 0.68f
                else -> 0.92f
            }
            val dist = ringFactor * maxR
            map[n.address] = Offset((cx + cos(angle) * dist).toFloat(), (cy + sin(angle) * dist).toFloat())
        }
        return map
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

        // Tabs + Aspect Filters
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MapTab.entries.forEach { t ->
                FilterChip(selected = activeTab == t, onClick = { activeTab = t }, label = { Text(t.label) })
            }
            (listOf("All") + RETICULUM_ASPECTS).forEach { a ->
                FilterChip(
                    selected = aspectFilter == a,
                    onClick = { aspectFilter = a },
                    label = { Text(aspectDisplayLabel(a)) },
                )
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
                            .pointerInput(nodes, scale, pan, canvasSize) {
                                detectTapGestures { tapOffset ->
                                    val positions = computePositions(canvasSize.width.toFloat(), canvasSize.height.toFloat())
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
                                    contentDescription = "Reticulum live mesh map showing ${nodes.size} nodes and ${links.size} links. ${if (liveEnabled) "Live view active." else "Live view paused."}"
                                },
                        ) {
                            val cx = size.width / 2f + pan.x
                            val cy = size.height / 2f + pan.y
                            val maxR = minOf(size.width, size.height) * 0.39f * scale
                            val positions = computePositions(size.width, size.height)
                            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)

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

                            // Expanding live radar sweep ring
                            if (liveEnabled) {
                                drawCircle(
                                    color = primary.copy(alpha = (1f - pulse) * 0.25f),
                                    radius = maxR * pulse,
                                    center = Offset(cx, cy),
                                    style = Stroke(2.5f),
                                )
                            }

                            // Links + animated traveling packet dots
                            val selfAddr = nodes.firstOrNull { it.isSelf }?.address
                            val relayDash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                            links.forEachIndexed { idx, link ->
                                val from = positions[link.fromAddress]
                                val to = positions[link.toAddress]
                                if (from != null && to != null) {
                                    val targetNode = nodes.firstOrNull { it.address == link.toAddress }
                                    val lc = aspectColor(targetNode?.aspect.orEmpty(), primary, secondary)
                                    val isRelayed = link.hops >= 2 || (selfAddr != null && link.fromAddress != selfAddr)
                                    drawLine(
                                        color = lc.copy(alpha = if (isRelayed) 0.45f else 0.35f),
                                        start = from,
                                        end = to,
                                        strokeWidth = if (isRelayed) 2.0f else 2.5f,
                                        pathEffect = if (isRelayed) relayDash else null,
                                    )
                                    if (liveEnabled) {
                                        val phase = (pktT + idx * 0.23f) % 1f
                                        val px = from.x + (to.x - from.x) * phase
                                        val py = from.y + (to.y - from.y) * phase
                                        drawCircle(color = lc, radius = 5f, center = Offset(px, py))
                                    }
                                }
                            }

                            // Nodes with glow halo & readable labels
                            nodes.forEach { n ->
                                val pos = positions[n.address] ?: return@forEach
                                val c = aspectColor(n.aspect, primary, secondary)
                                drawCircle(color = c.copy(alpha = if (n.isSelf) 0.24f else 0.18f), radius = if (n.isSelf) 38f else 24f, center = pos)
                                drawCircle(color = c, radius = if (n.isSelf) 18f else 12f, center = pos)
                                drawCircle(color = Color.Black, radius = if (n.isSelf) 6f else 4f, center = pos)

                                val shortName = n.label.take(14)
                                val measured = textMeasurer.measure(shortName, labelStyle)
                                drawText(
                                    textLayoutResult = measured,
                                    topLeft = Offset(pos.x - measured.size.width / 2f, pos.y + (if (n.isSelf) 22f else 16f)),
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
        AlertDialog(
            onDismissRequest = { selectedNode = null },
            title = { Text(n.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Aspect: ${aspectDisplayLabel(n.aspect)} (${n.aspect})")
                    Text("Hops: ${if (n.isSelf) "Local (0)" else n.hops}")
                    Text("Address: ${n.address}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                    if (!n.isSelf) {
                        Spacer(Modifier.height(4.dp))
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = { manager.upsertContact(n.label, n.address); selectedNode = null }) { Text("Save") }
                            TextButton(onClick = { manager.openPeerByAspect(n.label, n.address, n.aspect); selectedNode = null }) { Text("Open ${aspectDisplayLabel(n.aspect)}") }
                            TextButton(onClick = { manager.openNomadAddress(n.address); manager.openModule(ReticulumModule.NOMADNET); selectedNode = null }) { Text("NomadNet") }
                            TextButton(onClick = { manager.openRrcPeer(n.label, n.address); selectedNode = null }) { Text("RRC") }
                            TextButton(onClick = { manager.addPropagationNodeAndOpen(n.label, n.address); selectedNode = null }) { Text("Prop. Node") }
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
                    Button(onClick = { manager.prefillPeerAndOpenChat(n.label, n.address); selectedNode = null }) {
                        Icon(Icons.Rounded.Chat, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Chat")
                    }
                } else {
                    TextButton(onClick = { selectedNode = null }) { Text("Close") }
                }
            },
            dismissButton = { TextButton(onClick = { selectedNode = null }) { Text("Close") } },
        )
    }
}
