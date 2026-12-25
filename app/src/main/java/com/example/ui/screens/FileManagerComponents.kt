package com.example.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.data.FileManagerRepository
import com.example.util.ArchiveEngine
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date

@Composable
internal fun AllFilesAccessBanner(
    onGrantAccess: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.24f),
        modifier = modifier.fillMaxWidth().testTag("fm_all_files_banner"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Security,
                            contentDescription = "Storage access",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Allow All Files Access",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    )
                    Text(
                        text = "Enable once so all your Downloads, Videos, Music, Photos, Archives, and folders appear directly — no importing needed.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Button(
                onClick = onGrantAccess,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("fm_grant_all_files_btn"),
            ) {
                Text("Enable All Files Access")
            }
        }
    }
}

@Composable
internal fun StorageVolumeCard(
    volume: FileManagerRepository.StorageVolumeInfo,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = modifier.fillMaxWidth().testTag("fm_volume_${volume.id}"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = if (volume.isRemovable) Icons.Rounded.SdStorage else Icons.Rounded.Storage,
                    contentDescription = volume.label,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = volume.label,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${ArchiveEngine.formatBytes(volume.freeBytes)} free of ${ArchiveEngine.formatBytes(volume.totalBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LinearProgressIndicator(
                progress = { volume.usedFraction },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
            )
        }
    }
}

@Composable
internal fun CategoryGridSection(
    summaries: List<FileManagerRepository.CategorySummary>,
    scanning: Boolean,
    onOpenCategory: (FileManagerRepository.FileCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = summaries.chunked(3)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "Categories",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowItems.forEach { summary ->
                    val (icon, tint) = categoryVisual(summary.category)
                    Surface(
                        onClick = { onOpenCategory(summary.category) },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("fm_cat_${summary.category.name.lowercase()}"),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = summary.category.label,
                                tint = tint,
                                modifier = Modifier.size(22.dp),
                            )
                            Text(
                                text = summary.category.label,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (scanning) "…" else "${summary.count} • ${ArchiveEngine.formatBytes(summary.totalBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                repeat(3 - rowItems.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
internal fun CleanStoragePromoCard(
    onOpenCleaner: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onOpenCleaner,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth().testTag("fm_clean_storage_card"),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f),
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.CleaningServices,
                        contentDescription = "Clean storage",
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Clean Storage",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                )
                Text(
                    text = "Find cache junk, empty folders, duplicate files, and large items.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FilledTonalButton(
                onClick = onOpenCleaner,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.height(48.dp),
            ) {
                Text("Scan")
            }
        }
    }
}

@Composable
internal fun LibraryQuickCard(
    itemCount: Int,
    onOpenLibrary: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onOpenLibrary,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth().testTag("fm_open_library_card"),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.VideoFile,
                        contentDescription = "Media Library",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Media Library",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                )
                Text(
                    text = if (itemCount == 0) "Organize movies, series, music, photos & streams with resume progress."
                    else "$itemCount saved item(s) • Movies, series, music & streams",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun PathBreadcrumbBar(
    rootDir: File,
    rootLabel: String,
    currentDir: File,
    onNavigate: (File) -> Unit,
    modifier: Modifier = Modifier,
) {
    val segments = buildList {
        val rootCanon = runCatching { rootDir.canonicalPath }.getOrDefault(rootDir.absolutePath)
        val curCanon = runCatching { currentDir.canonicalPath }.getOrDefault(currentDir.absolutePath)
        add(rootLabel to rootDir)
        if (curCanon.startsWith(rootCanon) && curCanon.length > rootCanon.length) {
            val rel = curCanon.removePrefix(rootCanon).trimStart(File.separatorChar)
            var acc = rootDir
            rel.split(File.separatorChar).filter { it.isNotEmpty() }.forEach { part ->
                acc = File(acc, part)
                add(part to acc)
            }
        }
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        segments.forEachIndexed { idx, (label, dir) ->
            val isLast = idx == segments.lastIndex
            if (idx > 0) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
            Surface(
                onClick = { if (!isLast) onNavigate(dir) },
                shape = RoundedCornerShape(10.dp),
                color = if (isLast) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    color = if (isLast) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FileListRow(
    file: File,
    selected: Boolean,
    starred: Boolean,
    inSelectionMode: Boolean,
    dateFormat: SimpleDateFormat,
    showParentHint: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    menuContent: @Composable (dismiss: () -> Unit) -> Unit,
    menuExpanded: Boolean,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    inLibrary: Boolean = false,
    resumeFraction: Float = 0f,
) {
    val (icon, tint) = fileVisual(file)
    val childCount by produceState<Int?>(initialValue = null, key1 = file.absolutePath, key2 = file.lastModified()) {
        value = if (file.isDirectory) {
            withContext(Dispatchers.IO) { file.list()?.size ?: 0 }
        } else {
            null
        }
    }
    val subtitle = if (file.isDirectory) {
        val countLabel = childCount?.let { "$it item(s)" } ?: "Folder"
        "$countLabel • ${dateFormat.format(Date(file.lastModified()))}"
    } else {
        val sizeText = ArchiveEngine.formatBytes(file.length())
        val base = "$sizeText • ${dateFormat.format(Date(file.lastModified()))}"
        val withLib = if (inLibrary) "In Library • $base" else base
        if (showParentHint && file.parentFile != null) "$withLib • ${file.parentFile?.name}" else withLib
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (inSelectionMode) {
                Icon(
                    imageVector = if (selected) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                    contentDescription = if (selected) "Selected" else "Not selected",
                    tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            } else {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = tint.copy(alpha = 0.14f),
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = if (file.isDirectory) "Folder" else "File",
                            tint = tint,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = file.name,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (starred) {
                        Icon(
                            imageVector = Icons.Rounded.Star,
                            contentDescription = "Starred",
                            tint = Color(0xFFFFC107),
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    if (inLibrary) {
                        Icon(
                            imageVector = Icons.Rounded.VideoLibrary,
                            contentDescription = "Saved in Library",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (resumeFraction > 0.02f && resumeFraction < 0.99f) {
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { resumeFraction.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(2.5.dp).clip(CircleShape),
                    )
                }
            }

            Box {
                IconButton(onClick = onOpenMenu) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "More actions for ${file.name}")
                }
                menuContent(onDismissMenu)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FileGridTile(
    file: File,
    selected: Boolean,
    starred: Boolean,
    inSelectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    menuContent: @Composable (dismiss: () -> Unit) -> Unit,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    modifier: Modifier = Modifier,
    inLibrary: Boolean = false,
    resumeFraction: Float = 0f,
) {
    val (icon, tint) = fileVisual(file)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = tint.copy(alpha = 0.14f),
                    modifier = Modifier.size(48.dp).align(Alignment.Center),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(26.dp))
                    }
                }
                if (inSelectionMode) {
                    Icon(
                        imageVector = if (selected) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                        contentDescription = null,
                        tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp).align(Alignment.TopStart),
                    )
                } else if (starred || inLibrary) {
                    Row(
                        modifier = Modifier.align(Alignment.TopStart),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (starred) {
                            Icon(
                                imageVector = Icons.Rounded.Star,
                                contentDescription = "Starred",
                                tint = Color(0xFFFFC107),
                                modifier = Modifier.size(14.dp),
                            )
                        }
                        if (inLibrary) {
                            Icon(
                                imageVector = Icons.Rounded.VideoLibrary,
                                contentDescription = "In Library",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }
                Box(modifier = Modifier.align(Alignment.TopEnd)) {
                    IconButton(onClick = onOpenMenu, modifier = Modifier.size(48.dp)) {
                        Icon(
                            Icons.Rounded.MoreVert,
                            contentDescription = "Actions",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    menuContent(onDismissMenu)
                }
            }
            Text(
                text = file.name,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Text(
                text = if (file.isDirectory) "Folder" else ArchiveEngine.formatBytes(file.length()),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            if (resumeFraction > 0.02f && resumeFraction < 0.99f) {
                LinearProgressIndicator(
                    progress = { resumeFraction.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(2.5.dp).clip(CircleShape),
                )
            }
        }
    }
}

internal fun categoryVisual(category: FileManagerRepository.FileCategory): Pair<ImageVector, Color> = when (category) {
    FileManagerRepository.FileCategory.DOWNLOADS -> Icons.Rounded.Download to Color(0xFF42A5F5)
    FileManagerRepository.FileCategory.VIDEOS -> Icons.Rounded.Movie to Color(0xFFEF5350)
    FileManagerRepository.FileCategory.AUDIO -> Icons.Rounded.MusicNote to Color(0xFFAB47BC)
    FileManagerRepository.FileCategory.IMAGES -> Icons.Rounded.Image to Color(0xFF66BB6A)
    FileManagerRepository.FileCategory.DOCUMENTS -> Icons.Rounded.Description to Color(0xFFFFA726)
    FileManagerRepository.FileCategory.ARCHIVES -> Icons.Rounded.Archive to Color(0xFF26C6DA)
    FileManagerRepository.FileCategory.APKS -> Icons.Rounded.Android to Color(0xFF9CCC65)
    FileManagerRepository.FileCategory.LARGE -> Icons.Rounded.WarningAmber to Color(0xFFFF7043)
    FileManagerRepository.FileCategory.RECENT -> Icons.Rounded.Schedule to Color(0xFF7E57C2)
}

internal fun fileVisual(file: File): Pair<ImageVector, Color> {
    if (file.isDirectory) return Icons.Rounded.Folder to Color(0xFF4FC3F7)
    val mime = FileManagerRepository.guessMimeType(file.name)
    return when {
        FileManagerRepository.isArchiveFile(file.name) || file.extension.equals("torrent", true) ->
            Icons.Rounded.Archive to Color(0xFF26C6DA)
        mime.startsWith("video/") -> Icons.Rounded.VideoFile to Color(0xFFEF5350)
        mime.startsWith("audio/") -> Icons.Rounded.AudioFile to Color(0xFFAB47BC)
        mime.startsWith("image/") -> Icons.Rounded.Image to Color(0xFF66BB6A)
        file.extension.equals("apk", true) -> Icons.Rounded.Android to Color(0xFF9CCC65)
        FileManagerRepository.isTextFile(file.name) -> Icons.Rounded.Code to Color(0xFFFFA726)
        else -> Icons.Rounded.FolderOpen to Color(0xFFB0BEC5)
    }
}
