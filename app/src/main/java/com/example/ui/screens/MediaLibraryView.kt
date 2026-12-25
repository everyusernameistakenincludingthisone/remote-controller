package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.MediaCategory
import com.example.model.MediaItemEntry
import com.example.model.SeriesGroup
import com.example.security.AppSecurityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun MediaLibraryView(
    items: List<MediaItemEntry>,
    isCastConnected: Boolean,
    onAddLocalUris: (List<Uri>, MediaCategory?) -> Unit,
    onScanFolder: (Uri) -> Unit,
    onAddUrl: (url: String, title: String, category: MediaCategory, seriesName: String, season: Int, episode: Int, artist: String) -> Unit,
    onPlayLocal: (item: MediaItemEntry, queue: List<MediaItemEntry>) -> Unit,
    onCastItem: (item: MediaItemEntry, queue: List<MediaItemEntry>) -> Unit,
    onUpdateItem: (MediaItemEntry) -> Unit,
    onToggleWatched: (id: String, watched: Boolean) -> Unit,
    onDeleteItem: (String) -> Unit,
    onExportLibraryJson: () -> String,
    onImportLibraryJson: (String) -> Unit,
) {
    val context = LocalContext.current
    var selectedCategory by remember { mutableStateOf(MediaCategory.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var showAddUrlDialog by remember { mutableStateOf(false) }
    var editingItem by remember { mutableStateOf<MediaItemEntry?>(null) }
    var expandedSeries by remember { mutableStateOf<Set<String>>(emptySet()) }

    val multiDocPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
            }
            val targetCat = selectedCategory.takeIf { it != MediaCategory.ALL && it != MediaCategory.RECEIVED }
            onAddLocalUris(uris, targetCat)
        }
    }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            onScanFolder(treeUri)
        }
    }

    val scope = rememberCoroutineScope()
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            val payload = onExportLibraryJson()
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(payload.toByteArray(Charsets.UTF_8))
                        }
                    }
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val payload = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    }.getOrNull()
                }
                if (payload != null) onImportLibraryJson(payload)
            }
        }
    }

    val filtered = remember(items, selectedCategory, searchQuery) {
        val q = searchQuery.trim().lowercase()
        items.filter { entry ->
            val catOk = selectedCategory == MediaCategory.ALL || entry.category == selectedCategory
            val qOk = q.isEmpty() ||
                entry.title.lowercase().contains(q) ||
                entry.seriesName.lowercase().contains(q) ||
                entry.artistOrAlbum.lowercase().contains(q)
            catOk && qOk
        }
    }

    val seriesGroups = remember(filtered) {
        filtered
            .filter { it.category == MediaCategory.SERIES }
            .groupBy { it.seriesName.ifBlank { it.title } }
            .map { (name, eps) ->
                SeriesGroup(
                    name = name,
                    episodes = eps.sortedWith(compareBy({ it.seasonNumber }, { it.episodeNumber }, { it.title })),
                )
            }
            .sortedBy { it.name.lowercase() }
    }

    val albumGroups = remember(filtered) {
        filtered
            .filter { it.category == MediaCategory.ALBUMS }
            .groupBy {
                val parts = it.artistOrAlbum.split(" • ")
                parts.lastOrNull()?.takeIf { p -> p.isNotBlank() } ?: "Unknown Album"
            }
            .map { (name, tracks) -> name to tracks.sortedBy { it.title.lowercase() } }
            .sortedBy { it.first.lowercase() }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Quick action bar (2 spacious rows so labels never clip on compact phones)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = { multiDocPicker.launch(arrayOf("video/*", "audio/*", "image/*")) },
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("library_add_files_button"),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add Files", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
                FilledTonalButton(
                    onClick = { folderPicker.launch(null) },
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("library_scan_folder_button"),
                ) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Scan Folder", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = { showAddUrlDialog = true },
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("library_add_url_button"),
                ) {
                    Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add URL", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = { exportLauncher.launch("rc-library.json") },
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("library_export_button"),
                ) {
                    Icon(Icons.Rounded.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Export", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) },
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("library_import_button"),
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Import", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        // Search
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search movies, series, songs, streams…") },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().testTag("library_search_input"),
        )

        // Category filter pills
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MediaCategory.entries.forEach { cat ->
                val count = if (cat == MediaCategory.ALL) items.size else items.count { it.category == cat }
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = cat },
                    label = { Text(if (count > 0) "${cat.label} ($count)" else cat.label, maxLines = 1) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }

        if (filtered.isEmpty()) {
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(24.dp).fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        Icons.Rounded.VideoLibrary,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(34.dp),
                    )
                    Text("No media here yet", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Add local Movies, Series, Songs, Photos, or Stream URLs. Items cast to this phone also appear under Received.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else if (selectedCategory == MediaCategory.SERIES) {
            seriesGroups.forEach { group ->
                val isExpanded = group.name in expandedSeries
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Rounded.Tv, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(group.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${group.episodes.size} episodes • ${group.watchedCount} watched",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { onPlayLocal(group.nextEpisode, group.episodes) }) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = "Play next episode")
                            }
                            IconButton(onClick = { onCastItem(group.nextEpisode, group.episodes) }) {
                                Icon(
                                    Icons.Rounded.Cast,
                                    contentDescription = "Cast next episode",
                                    tint = if (isCastConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = {
                                    expandedSeries = if (isExpanded) expandedSeries - group.name else expandedSeries + group.name
                                }
                            ) {
                                Icon(
                                    if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = "Toggle episodes",
                                )
                            }
                        }
                        if (isExpanded) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                            group.episodes.forEach { ep ->
                                MediaLibraryItemRow(
                                    item = ep,
                                    isCastConnected = isCastConnected,
                                    onPlayLocal = { onPlayLocal(ep, group.episodes) },
                                    onCast = { onCastItem(ep, group.episodes) },
                                    onEdit = { editingItem = ep },
                                    onToggleWatched = { onToggleWatched(ep.id, !ep.watched) },
                                    onDelete = { onDeleteItem(ep.id) },
                                )
                            }
                        }
                    }
                }
            }
        } else if (selectedCategory == MediaCategory.ALBUMS) {
            albumGroups.forEach { (albumName, tracks) ->
                val isExpanded = albumName in expandedSeries
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Rounded.Album, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(albumName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${tracks.size} track(s)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { onPlayLocal(tracks.first(), tracks) }) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = "Play album")
                            }
                            IconButton(onClick = { onCastItem(tracks.first(), tracks) }) {
                                Icon(
                                    Icons.Rounded.Cast,
                                    contentDescription = "Cast album",
                                    tint = if (isCastConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = {
                                    expandedSeries = if (isExpanded) expandedSeries - albumName else expandedSeries + albumName
                                }
                            ) {
                                Icon(
                                    if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = "Toggle album tracks",
                                )
                            }
                        }
                        if (isExpanded) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                            tracks.forEach { track ->
                                MediaLibraryItemRow(
                                    item = track,
                                    isCastConnected = isCastConnected,
                                    onPlayLocal = { onPlayLocal(track, tracks) },
                                    onCast = { onCastItem(track, tracks) },
                                    onEdit = { editingItem = track },
                                    onToggleWatched = { onToggleWatched(track.id, !track.watched) },
                                    onDelete = { onDeleteItem(track.id) },
                                )
                            }
                        }
                    }
                }
            }
        } else {
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(vertical = 6.dp, horizontal = 12.dp)) {
                    filtered.forEachIndexed { idx, entry ->
                        MediaLibraryItemRow(
                            item = entry,
                            isCastConnected = isCastConnected,
                            onPlayLocal = { onPlayLocal(entry, filtered) },
                            onCast = { onCastItem(entry, filtered) },
                            onEdit = { editingItem = entry },
                            onToggleWatched = { onToggleWatched(entry.id, !entry.watched) },
                            onDelete = { onDeleteItem(entry.id) },
                        )
                        if (idx < filtered.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
                        }
                    }
                }
            }
        }
    }

    if (showAddUrlDialog) {
        MediaEditDialog(
            initial = null,
            defaultCategory = selectedCategory.takeIf { it != MediaCategory.ALL } ?: MediaCategory.MOVIES,
            onSave = { _, url, title, cat, series, season, ep, artist ->
                onAddUrl(url, title, cat, series, season, ep, artist)
                showAddUrlDialog = false
            },
            onDismiss = { showAddUrlDialog = false },
        )
    }

    editingItem?.let { current ->
        MediaEditDialog(
            initial = current,
            defaultCategory = current.category,
            onSave = { _, url, title, cat, series, season, ep, artist ->
                onUpdateItem(
                    current.copy(
                        title = title.ifBlank { current.title },
                        uriOrUrl = if (current.sourceType.id == "url" && url.isNotBlank()) url else current.uriOrUrl,
                        category = cat,
                        seriesName = series,
                        seasonNumber = season,
                        episodeNumber = ep,
                        artistOrAlbum = artist,
                    )
                )
                editingItem = null
            },
            onDismiss = { editingItem = null },
        )
    }
}

@Composable
private fun MediaLibraryItemRow(
    item: MediaItemEntry,
    isCastConnected: Boolean,
    onPlayLocal: () -> Unit,
    onCast: () -> Unit,
    onEdit: () -> Unit,
    onToggleWatched: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val icon = when (item.category) {
        MediaCategory.MOVIES, MediaCategory.VIDEOS -> Icons.Rounded.Movie
        MediaCategory.SERIES -> Icons.Rounded.Tv
        MediaCategory.SONGS -> Icons.Rounded.AudioFile
        MediaCategory.ALBUMS -> Icons.Rounded.Album
        MediaCategory.PHOTOS -> Icons.Rounded.Image
        else -> Icons.Rounded.Link
    }

    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (item.watched) {
                        Icon(
                            Icons.Rounded.CheckCircle,
                            contentDescription = "Watched",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
                Text(
                    text = item.subtitleLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onPlayLocal, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = "Play on this device")
            }
            IconButton(onClick = onCast, modifier = Modifier.size(48.dp)) {
                Icon(
                    Icons.Rounded.Cast,
                    contentDescription = "Cast via FCast",
                    tint = if (isCastConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "More actions")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Edit / Category") },
                        leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                        onClick = { menuOpen = false; onEdit() },
                    )
                    DropdownMenuItem(
                        text = { Text(if (item.watched) "Mark Unwatched" else "Mark Watched") },
                        leadingIcon = { Icon(Icons.Rounded.CheckCircle, null) },
                        onClick = { menuOpen = false; onToggleWatched() },
                    )
                    DropdownMenuItem(
                        text = { Text("Remove") },
                        leadingIcon = { Icon(Icons.Rounded.Delete, null) },
                        onClick = { menuOpen = false; onDelete() },
                    )
                }
            }
        }
        if (item.progressFraction > 0.02f && !item.watched) {
            LinearProgressIndicator(
                progress = { item.progressFraction },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, start = 32.dp, end = 12.dp).height(3.dp),
            )
        }
    }
}

@Composable
private fun MediaEditDialog(
    initial: MediaItemEntry?,
    defaultCategory: MediaCategory,
    onSave: (id: String?, url: String, title: String, category: MediaCategory, seriesName: String, season: Int, episode: Int, artist: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var url by remember { mutableStateOf(initial?.uriOrUrl ?: "") }
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var category by remember { mutableStateOf(initial?.category ?: defaultCategory) }
    var seriesName by remember { mutableStateOf(initial?.seriesName ?: "") }
    var seasonText by remember { mutableStateOf((initial?.seasonNumber ?: 1).toString()) }
    var epText by remember { mutableStateOf((initial?.episodeNumber ?: 1).toString()) }
    var artist by remember { mutableStateOf(initial?.artistOrAlbum ?: "") }
    val isUrlEditable = initial == null || initial.sourceType.id == "url"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add Stream / Media URL" else "Edit Media Item") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (isUrlEditable) {
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text("Stream URL (http/https)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MediaCategory.assignableEntries.forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat.label, maxLines = 1) },
                        )
                    }
                }
                if (category == MediaCategory.SERIES) {
                    OutlinedTextField(
                        value = seriesName,
                        onValueChange = { seriesName = it },
                        label = { Text("Series Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = seasonText,
                            onValueChange = { seasonText = it.filter(Char::isDigit).take(3) },
                            label = { Text("Season") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = epText,
                            onValueChange = { epText = it.filter(Char::isDigit).take(4) },
                            label = { Text("Episode") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else if (category == MediaCategory.SONGS || category == MediaCategory.ALBUMS) {
                    OutlinedTextField(
                        value = artist,
                        onValueChange = { artist = it },
                        label = { Text("Artist / Album") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        initial?.id,
                        url.trim(),
                        title.trim(),
                        category,
                        seriesName.trim(),
                        seasonText.toIntOrNull()?.coerceAtLeast(1) ?: 1,
                        epText.toIntOrNull()?.coerceAtLeast(1) ?: 1,
                        artist.trim(),
                    )
                },
                enabled = if (initial == null) {
                    AppSecurityManager.extractSafeHttpHost(url.trim()) != null
                } else {
                    title.isNotBlank()
                },
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
