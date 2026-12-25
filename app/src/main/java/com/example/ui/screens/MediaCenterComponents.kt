package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.MediaCategory
import com.example.model.MediaItemEntry
import com.example.protocol.FCastProtocol
import com.example.protocol.I2cpClient
import com.example.transport.FCastTransport

@Composable
internal fun MediaCenterLiveCastStrip(
    senderStatus: FCastTransport.SenderStatus,
    senderPlayback: FCastProtocol.PlaybackStateUpdate,
    lastCastLabel: String?,
    mirrorActive: Boolean,
    receiverRunning: Boolean,
    receiverClientCount: Int,
    onPlayPause: (isPlaying: Boolean) -> Unit,
    onStop: () -> Unit,
    onOpenCast: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isConnected = senderStatus is FCastTransport.SenderStatus.Connected
    val isPlaying = senderPlayback.state == 1
    val accent = MaterialTheme.colorScheme.primary
    val bgBrush = when {
        isConnected || mirrorActive -> Brush.horizontalGradient(
            listOf(accent.copy(alpha = 0.22f), MaterialTheme.colorScheme.surfaceContainerLow),
        )
        else -> Brush.horizontalGradient(
            listOf(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.colorScheme.surfaceContainerLow),
        )
    }

    Surface(
        onClick = onOpenCast,
        shape = RoundedCornerShape(18.dp),
        color = Color.Transparent,
        border = BorderStroke(
            width = 1.dp,
            color = if (isConnected || mirrorActive) accent.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        ),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(bgBrush)
            .testTag("media_hub_cast_strip"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = if (isConnected) 4.dp else 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = if (isConnected || mirrorActive || receiverRunning) accent.copy(alpha = 0.2f)
                else MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.size(38.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isConnected) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
                        contentDescription = "Cast status",
                        tint = if (isConnected || mirrorActive || receiverRunning) accent
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when {
                        mirrorActive -> "Screen Mirroring Live"
                        isConnected -> lastCastLabel?.ifBlank { null } ?: "Cast Connected"
                        receiverRunning -> "Receiver Ready ($receiverClientCount client${if (receiverClientCount == 1) "" else "s"})"
                        else -> "Cast & Mirror"
                    },
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = when {
                        mirrorActive -> "Tap to manage MPEG-TS / HLS stream"
                        isConnected -> "${(senderStatus as FCastTransport.SenderStatus.Connected).name} • ${if (isPlaying) "Playing" else "Ready"}"
                        receiverRunning -> "Accepting FCast v4 streams on Wi-Fi"
                        else -> "FCast v4, DLNA, DIAL & live mirroring"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (isConnected) {
                FilledTonalIconButton(
                    onClick = { onPlayPause(isPlaying) },
                    modifier = Modifier.testTag("media_hub_cast_play_pause"),
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "Pause cast" else "Play cast",
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = onStop,
                    modifier = Modifier.testTag("media_hub_cast_stop"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Stop,
                        contentDescription = "Stop cast",
                        modifier = Modifier.size(20.dp),
                    )
                }
            } else {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun MediaCenterContinueShelf(
    items: List<MediaItemEntry>,
    isCastConnected: Boolean,
    onPlayItem: (MediaItemEntry, List<MediaItemEntry>) -> Unit,
    onCastItem: (MediaItemEntry, List<MediaItemEntry>) -> Unit,
    onOpenLibrary: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (items.isNotEmpty()) "Library & Continue (${items.size})" else "Library",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Surface(
                onClick = onOpenLibrary,
                shape = CircleShape,
                color = Color.Transparent,
                modifier = Modifier.heightIn(min = 48.dp).testTag("media_hub_see_all_library"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = if (items.isNotEmpty()) "See all" else "Open",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        if (items.isEmpty()) {
            Surface(
                onClick = onOpenLibrary,
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                        modifier = Modifier.size(38.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.VideoLibrary,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Build your unified library",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        )
                        Text(
                            "Save movies, series, music, streams, or any device file below with resume progress.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            val ranked = items.sortedWith(
                compareByDescending<MediaItemEntry> { it.positionSec > 2.0 && !it.watched }
                    .thenByDescending { it.lastPlayedAtMs }
                    .thenByDescending { it.addedAtMs },
            ).take(14)

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(end = 4.dp),
            ) {
                items(ranked, key = { "hub_lib_${it.id}" }) { entry ->
                    val progress = if (entry.durationSec > 0.0) {
                        (entry.positionSec / entry.durationSec).toFloat().coerceIn(0f, 1f)
                    } else 0f
                    val (catIcon, catColor) = hubCategoryVisual(entry.category)

                    Surface(
                        onClick = { onPlayItem(entry, ranked) },
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)),
                        modifier = Modifier.width(172.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(11.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(11.dp),
                                    color = catColor.copy(alpha = 0.16f),
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(catIcon, contentDescription = null, tint = catColor, modifier = Modifier.size(18.dp))
                                    }
                                }
                                Text(
                                    text = entry.category.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = catColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (entry.watched) {
                                    Icon(
                                        Icons.Rounded.CheckCircle,
                                        contentDescription = "Watched",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                            }
                            Text(
                                text = entry.title,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = when {
                                    entry.category == MediaCategory.SERIES && entry.seriesName.isNotBlank() ->
                                        "${entry.seriesName} • S${entry.seasonNumber}E${entry.episodeNumber}"
                                    entry.artistOrAlbum.isNotBlank() -> entry.artistOrAlbum
                                    entry.positionSec > 2.0 -> "Resume ${formatShortSec(entry.positionSec)}"
                                    else -> "Tap to play"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (progress > 0.02f && !entry.watched) {
                                LinearProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
                                )
                            } else {
                                Spacer(Modifier.height(3.dp))
                            }
                            if (isCastConnected) {
                                Surface(
                                    onClick = { onCastItem(entry, ranked) },
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                    ) {
                                        Icon(
                                            Icons.Rounded.Cast,
                                            contentDescription = "Cast ${entry.title}",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            "Cast",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.primary,
                                        )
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

/**
 * Strictly separated torrent summary row on the unified Media Center Hub.
 * Clearnet BitTorrent and Anonymous I2P Torrents never share lists, trackers, or storage.
 */
@Composable
internal fun MediaCenterTorrentsSplitRow(
    btCount: Int,
    i2pCount: Int,
    i2pOnlyMode: Boolean,
    i2pRouterStatus: I2cpClient.RouterProbeResult?,
    onOpenBitTorrent: () -> Unit,
    onOpenPrivateI2p: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Torrents (Separated Networks)",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Card 1: Clearnet BitTorrent
            Surface(
                onClick = onOpenBitTorrent,
                shape = RoundedCornerShape(18.dp),
                color = if (i2pOnlyMode) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
                else MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(
                    1.dp,
                    if (i2pOnlyMode) MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                ),
                modifier = Modifier.weight(1f).heightIn(min = 84.dp).testTag("media_hub_bt_card"),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = if (i2pOnlyMode) Icons.Rounded.Security else Icons.Rounded.Download,
                            contentDescription = "BitTorrent",
                            tint = if (i2pOnlyMode) MaterialTheme.colorScheme.error else Color(0xFF42A5F5),
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "BitTorrent",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = if (i2pOnlyMode) "Blocked (I2P-Only)" else "$btCount saved • Clearnet",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (i2pOnlyMode) MaterialTheme.colorScheme.onErrorContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Card 2: Anonymous I2P Torrents
            Surface(
                onClick = onOpenPrivateI2p,
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                modifier = Modifier.weight(1f).heightIn(min = 84.dp).testTag("media_hub_i2p_card"),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = "Private I2P Torrents",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "Private I2P",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = when {
                            i2pRouterStatus?.connected == true -> "$i2pCount saved • Router OK"
                            else -> "$i2pCount saved • .i2p only"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (i2pRouterStatus?.connected == true) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun MediaCenterQuickActionsRow(
    onOpenFiles: () -> Unit,
    onAddLibrary: () -> Unit,
    onOpenCast: () -> Unit,
    onCleanStorage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HubQuickActionPill(Icons.Rounded.Add, "Add Media", onAddLibrary, "media_hub_add_media")
        HubQuickActionPill(Icons.Rounded.FolderOpen, "Browse Files", onOpenFiles, "media_hub_browse_files")
        HubQuickActionPill(Icons.Rounded.Cast, "Cast / Mirror", onOpenCast, "media_hub_open_cast")
        HubQuickActionPill(Icons.Rounded.CleaningServices, "Clean", onCleanStorage, "media_hub_clean")
    }
}

@Composable
private fun HubQuickActionPill(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tag: String,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.heightIn(min = 48.dp).testTag(tag),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Text(label, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium), maxLines = 1)
        }
    }
}

private fun hubCategoryVisual(category: MediaCategory): Pair<ImageVector, Color> = when (category) {
    MediaCategory.MOVIES -> Icons.Rounded.Movie to Color(0xFFEF5350)
    MediaCategory.SERIES -> Icons.Rounded.Tv to Color(0xFF7E57C2)
    MediaCategory.SONGS -> Icons.Rounded.AudioFile to Color(0xFFAB47BC)
    MediaCategory.ALBUMS -> Icons.Rounded.Album to Color(0xFFEC407A)
    MediaCategory.PHOTOS -> Icons.Rounded.Image to Color(0xFF66BB6A)
    MediaCategory.VIDEOS -> Icons.Rounded.VideoFile to Color(0xFF42A5F5)
    MediaCategory.TORRENTS_BT -> Icons.Rounded.Download to Color(0xFF29B6F6)
    MediaCategory.TORRENTS_I2P -> Icons.Rounded.Shield to Color(0xFF26A69A)
    MediaCategory.STREAMS -> Icons.Rounded.Cast to Color(0xFF26C6DA)
    MediaCategory.RECEIVED -> Icons.Rounded.CastConnected to Color(0xFFFFA726)
    MediaCategory.ALL -> Icons.Rounded.VideoLibrary to Color(0xFF90CAF9)
}

private fun formatShortSec(seconds: Double): String {
    val total = seconds.toInt().coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
