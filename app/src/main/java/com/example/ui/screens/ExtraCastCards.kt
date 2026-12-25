package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.protocol.DialProtocol
import com.example.protocol.DlnaProtocol
import com.example.transport.DialCastTransport
import com.example.transport.DlnaCastTransport

/**
 * Additional open-specification casting protocols (max 3 alongside FCast v4):
 * 1. **DLNA / UPnP AV 1.0** (SSDP + AVTransport + RenderingControl)
 * 2. **DIAL v2.2.1** (Smart TV app Discovery & Launch)
 * 3. **HLS (RFC 8216)** (Live `/mirror.m3u8` adaptive stream endpoint)
 */
@Composable
fun ExtraCastingProtocolsCard(
    hlsMirrorUrl: String,
    dlnaStatus: DlnaCastTransport.Status,
    dlnaRenderers: List<DlnaProtocol.MediaRenderer>,
    dlnaSelected: DlnaProtocol.MediaRenderer?,
    dialStatus: DialCastTransport.Status,
    dialDevices: List<DialProtocol.DialDevice>,
    dialSelected: DialProtocol.DialDevice?,
    onScanDlna: () -> Unit,
    onSelectDlna: (DlnaProtocol.MediaRenderer) -> Unit,
    onDlnaCastUrl: (String, String) -> Unit,
    onDlnaPlay: () -> Unit,
    onDlnaPause: () -> Unit,
    onDlnaStop: () -> Unit,
    onDlnaMirrorHls: () -> Unit,
    onDisconnectDlna: () -> Unit = {},
    onScanDial: () -> Unit,
    onSelectDial: (DialProtocol.DialDevice) -> Unit,
    onLaunchDialApp: (String) -> Unit,
    onStopDialApp: (String) -> Unit,
    onDisconnectDial: () -> Unit = {},
    onCopyHlsUrl: () -> Unit,
) {
    var dlnaUrl by remember { mutableStateOf("") }
    var lastDialApp by remember { mutableStateOf<String?>(null) }

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth().testTag("cast_extra_protocols_card"),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.Tv, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column {
                    Text("More Cast Protocols", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "DLNA • DIAL v2.2.1 • HLS — each runs independently or together with FCast v4",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 1. DLNA / UPnP AV
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = when (dlnaStatus) {
                        DlnaCastTransport.Status.Idle -> "DLNA (${dlnaRenderers.size} found)"
                        DlnaCastTransport.Status.Discovering -> "Scanning DLNA TVs…"
                        is DlnaCastTransport.Status.Connected -> "DLNA • ${dlnaStatus.renderer.friendlyName}"
                        is DlnaCastTransport.Status.Error -> "DLNA: ${dlnaStatus.message}"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = onScanDlna, modifier = Modifier.height(48.dp)) {
                    Icon(Icons.Rounded.Radar, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Scan")
                }
            }
            if (dlnaRenderers.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    dlnaRenderers.forEach { renderer ->
                        FilterChip(
                            selected = dlnaSelected?.udn == renderer.udn,
                            onClick = { onSelectDlna(renderer) },
                            label = { Text(renderer.friendlyName, maxLines = 1) },
                        )
                    }
                }
            }
            if (dlnaSelected != null) {
                OutlinedTextField(
                    value = dlnaUrl,
                    onValueChange = { dlnaUrl = it },
                    label = { Text("Stream URL (MP4 / HLS .m3u8)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onDlnaCastUrl(dlnaUrl, "RC Stream") },
                        enabled = dlnaUrl.isNotBlank(),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) {
                        Icon(Icons.Rounded.Cast, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Cast URL", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FilledTonalButton(
                        onClick = onDlnaMirrorHls,
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) {
                        Text("Send HLS", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    IconButton(onClick = onDlnaPlay) { Icon(Icons.Rounded.PlayArrow, contentDescription = "DLNA Play") }
                    IconButton(onClick = onDlnaPause) { Icon(Icons.Rounded.Pause, contentDescription = "DLNA Pause") }
                    IconButton(onClick = onDlnaStop) { Icon(Icons.Rounded.Stop, contentDescription = "DLNA Stop") }
                    IconButton(onClick = onDisconnectDlna, modifier = Modifier.testTag("dlna_disconnect_button")) {
                        Icon(Icons.Rounded.LinkOff, contentDescription = "Disconnect DLNA")
                    }
                }
            }

            // 2. DIAL v2.2.1
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = when (dialStatus) {
                        DialCastTransport.Status.Idle -> "DIAL Apps (${dialDevices.size} found)"
                        DialCastTransport.Status.Discovering -> "Scanning DIAL TVs…"
                        is DialCastTransport.Status.Connected -> "DIAL • ${dialStatus.device.friendlyName}"
                        is DialCastTransport.Status.Error -> "DIAL: ${dialStatus.message}"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = onScanDial, modifier = Modifier.height(48.dp)) {
                    Icon(Icons.Rounded.LiveTv, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Scan")
                }
            }
            if (dialDevices.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    dialDevices.forEach { dev ->
                        FilterChip(
                            selected = dialSelected?.usn == dev.usn,
                            onClick = { onSelectDial(dev) },
                            label = { Text(dev.friendlyName, maxLines = 1) },
                        )
                    }
                }
            }
            if (dialSelected != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DialProtocol.COMMON_APPS.forEach { app ->
                        FilledTonalButton(
                            onClick = {
                                lastDialApp = app
                                onLaunchDialApp(app)
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            modifier = Modifier.height(48.dp),
                        ) {
                            Text(app, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    lastDialApp?.let { app ->
                        OutlinedButton(
                            onClick = {
                                onStopDialApp(app)
                                lastDialApp = null
                            },
                            modifier = Modifier.weight(1f).height(48.dp),
                        ) {
                            Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Stop $app", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            lastDialApp = null
                            onDisconnectDial()
                        },
                        modifier = Modifier.weight(1f).height(48.dp).testTag("dial_disconnect_button"),
                    ) {
                        Icon(Icons.Rounded.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Disconnect", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            // 3. HLS RFC 8216 Endpoint
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("HLS Live Stream (RFC 8216)", style = MaterialTheme.typography.labelMedium)
                        Text(
                            hlsMirrorUrl,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    OutlinedButton(onClick = onCopyHlsUrl, modifier = Modifier.height(48.dp)) {
                        Text("Copy")
                    }
                }
            }
        }
    }
}
