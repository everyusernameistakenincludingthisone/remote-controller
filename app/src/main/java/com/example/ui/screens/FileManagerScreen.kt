package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MergeType
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.FileManagerRepository
import com.example.util.ArchiveEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class FileClipboard(
    val files: List<File>,
    val move: Boolean,
)

/**
 * Modern AMOLED black **File Manager & Split-Zip Archive Extractor** screen.
 *
 * Includes bookmarks (Home, Movies, Music, Archives, Torrents, I2P Torrents, Downloads),
 * search, sort, copy/move/rename/delete/share/properties, batch multi-select, and
 * dedicated multi-part / split-zip combining & extraction (`.z01`+`.zip`, `.zip.001`, `.7z.001`, `.part1.rar`).
 */
@Composable
fun FileManagerScreen(
    onPlayMedia: (File) -> Unit,
    onImportTorrentFile: (bytes: ByteArray, fileName: String, isI2p: Boolean) -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bookmarks = remember { FileManagerRepository.bookmarks(context) }

    var currentDir by remember { mutableStateOf(bookmarks.first().dir) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var sortField by remember { mutableStateOf(FileManagerRepository.SortField.NAME) }
    var sortAsc by remember { mutableStateOf(true) }
    var showSortMenu by remember { mutableStateOf(false) }

    var entries by remember { mutableStateOf<List<File>>(emptyList()) }
    var splitGroups by remember { mutableStateOf<List<ArchiveEngine.SplitArchiveGroup>>(emptyList()) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var clipboard by remember { mutableStateOf<FileClipboard?>(null) }

    var busyProgress by remember { mutableStateOf<Pair<Float, String>?>(null) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newNameInput by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<File?>(null) }
    var deleteConfirmTargets by remember { mutableStateOf<List<File>?>(null) }
    var propertiesTarget by remember { mutableStateOf<FileManagerRepository.FileProperties?>(null) }
    var inspectTarget by remember { mutableStateOf<Pair<File, List<ArchiveEngine.ArchiveEntryInfo>>?>(null) }
    var createZipTargets by remember { mutableStateOf<List<File>?>(null) }
    var createZipName by remember { mutableStateOf("archive.zip") }
    var createZipSplitMb by remember { mutableStateOf("") }
    var conflictPolicy by remember { mutableStateOf(ArchiveEngine.ConflictPolicy.RENAME) }
    var exportPendingFile by remember { mutableStateOf<File?>(null) }

    val dateFormat = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    LaunchedEffect(currentDir, searchQuery, sortField, sortAsc, refreshTick) {
        val loaded = withContext(Dispatchers.IO) {
            val list = FileManagerRepository.listDirectory(
                dir = currentDir,
                query = searchQuery,
                sortField = sortField,
                ascending = sortAsc,
            )
            val groups = if (searchQuery.isBlank()) ArchiveEngine.detectSplitGroups(list) else emptyList()
            list to groups
        }
        entries = loaded.first
        splitGroups = loaded.second
    }

    val importFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            busyProgress = 0.1f to "Importing ${uris.size} file(s)…"
            val count = withContext(Dispatchers.IO) {
                uris.count { FileManagerRepository.importUriIntoDir(context, it, currentDir).isSuccess }
            }
            busyProgress = null
            refreshTick++
            onMessage("Imported $count/${uris.size} file(s) to ${currentDir.name}")
        }
    }

    val exportFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*"),
    ) { uri ->
        val file = exportPendingFile ?: return@rememberLauncherForActivityResult
        exportPendingFile = null
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                FileManagerRepository.exportFileToUri(context, file, uri)
            }
            res
                .onSuccess { onMessage("Saved ${file.name} (${ArchiveEngine.formatBytes(it)})") }
                .onFailure { onMessage("Export failed: ${it.message}") }
        }
    }

    fun postProgress(progress: Float, label: String) {
        scope.launch(Dispatchers.Main.immediate) {
            busyProgress = progress to label
        }
    }

    fun combineSplit(group: ArchiveEngine.SplitArchiveGroup, extractAfter: Boolean) {
        if (!group.isComplete) {
            onMessage("Missing part(s): ${group.missingParts.joinToString(", ")}")
            return
        }
        scope.launch {
            val combinedFile = File(currentDir, group.outputFileName)
            busyProgress = 0.05f to "Combining ${group.displayName}…"
            val res = withContext(Dispatchers.IO) {
                val combined = ArchiveEngine.combineSplitArchive(group, combinedFile) { p, msg ->
                    postProgress(p, msg)
                }
                if (combined.isFailure || !extractAfter) return@withContext combined
                if (!ArchiveEngine.canExtractNatively(combinedFile.name)) {
                    return@withContext Result.success(
                        combined.getOrThrow().copy(
                            message = "Combined into ${combinedFile.name}. Tap Open Externally to extract .${combinedFile.extension.uppercase()}",
                        ),
                    )
                }
                val outDir = File(currentDir, combinedFile.nameWithoutExtension)
                ArchiveEngine.extractArchive(combinedFile, outDir, conflictPolicy) { p, msg ->
                    postProgress(p, msg)
                }
            }
            busyProgress = null
            refreshTick++
            res
                .onSuccess { onMessage(it.message) }
                .onFailure { onMessage("Split archive failed: ${it.message}") }
        }
    }

    fun extractArchiveFile(file: File) {
        scope.launch {
            val outDir = File(currentDir, file.name.removeSuffix(".tar.gz").substringBeforeLast('.'))
            busyProgress = 0.05f to "Extracting ${file.name}…"
            val res = withContext(Dispatchers.IO) {
                ArchiveEngine.extractArchive(file, outDir, conflictPolicy) { p, msg ->
                    postProgress(p, msg)
                }
            }
            busyProgress = null
            refreshTick++
            res
                .onSuccess { r ->
                    val warn = if (r.warnings.isNotEmpty()) " (${r.warnings.size} warning(s))" else ""
                    onMessage(r.message + warn)
                }
                .onFailure { onMessage("Extract failed: ${it.message}") }
        }
    }

    fun verifyZipFile(file: File) {
        scope.launch {
            busyProgress = 0.1f to "Verifying ${file.name}…"
            val res = withContext(Dispatchers.IO) {
                ArchiveEngine.verifyZip(file) { p, msg -> postProgress(p, msg) }
            }
            busyProgress = null
            res
                .onSuccess { onMessage(it.message) }
                .onFailure { onMessage("Verify failed: ${it.message}") }
        }
    }

    fun inspectArchiveFile(file: File) {
        scope.launch {
            val res = withContext(Dispatchers.IO) { ArchiveEngine.inspectArchive(file) }
            res
                .onSuccess { inspectTarget = file to it }
                .onFailure { onMessage(it.message ?: "Cannot inspect archive") }
        }
    }

    val selectedFiles = remember(entries, selectedPaths) {
        entries.filter { it.absolutePath in selectedPaths }
    }
    val inSelectionMode = selectedPaths.isNotEmpty()
    val rootPath = bookmarks.first().dir.canonicalPath
    val canGoUp = currentDir.parentFile != null &&
        currentDir.canonicalPath != rootPath &&
        bookmarks.none { it.dir.canonicalPath == currentDir.canonicalPath }

    // ==================== Dialogs ====================
    if (showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text("New Folder") },
            text = {
                OutlinedTextField(
                    value = newNameInput,
                    onValueChange = { newNameInput = it },
                    label = { Text("Folder name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("fm_new_folder_input"),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        FileManagerRepository.createFolder(currentDir, newNameInput)
                            .onSuccess { refreshTick++; onMessage("Created ${it.name}") }
                            .onFailure { onMessage(it.message ?: "Failed") }
                        newNameInput = ""
                        showNewFolderDialog = false
                    },
                    enabled = newNameInput.isNotBlank(),
                ) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showNewFolderDialog = false }) { Text("Cancel") } },
        )
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename") },
            text = {
                OutlinedTextField(
                    value = newNameInput,
                    onValueChange = { newNameInput = it },
                    label = { Text("New name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        FileManagerRepository.rename(target, newNameInput)
                            .onSuccess {
                                selectedPaths = selectedPaths - target.absolutePath
                                refreshTick++
                                onMessage("Renamed to ${it.name}")
                            }
                            .onFailure { onMessage(it.message ?: "Rename failed") }
                        renameTarget = null
                    },
                    enabled = newNameInput.isNotBlank(),
                ) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } },
        )
    }

    deleteConfirmTargets?.let { targets ->
        AlertDialog(
            onDismissRequest = { deleteConfirmTargets = null },
            title = { Text("Delete ${targets.size} item(s)?") },
            text = { Text("This permanently removes the selected files/folders from RC storage.") },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            val res = withContext(Dispatchers.IO) { FileManagerRepository.deleteItems(targets) }
                            selectedPaths = emptySet()
                            deleteConfirmTargets = null
                            refreshTick++
                            res.onSuccess { onMessage("Deleted $it item(s)") }
                                .onFailure { onMessage(it.message ?: "Delete failed") }
                        }
                    },
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleteConfirmTargets = null }) { Text("Cancel") } },
        )
    }

    propertiesTarget?.let { props ->
        AlertDialog(
            onDismissRequest = { propertiesTarget = null },
            title = { Text(props.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Type: ${props.mimeType}", style = MaterialTheme.typography.bodySmall)
                    Text("Size: ${ArchiveEngine.formatBytes(props.sizeBytes)}", style = MaterialTheme.typography.bodySmall)
                    if (props.isDirectory) Text("Items: ${props.itemCount}", style = MaterialTheme.typography.bodySmall)
                    Text("Modified: ${dateFormat.format(Date(props.lastModifiedMs))}", style = MaterialTheme.typography.bodySmall)
                    props.sha256?.let { sha ->
                        Text("SHA-256:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text(sha, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { propertiesTarget = null }) { Text("Close") } },
        )
    }

    inspectTarget?.let { (file, items) ->
        AlertDialog(
            onDismissRequest = { inspectTarget = null },
            title = { Text("${file.name} (${items.size})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                LazyColumn(modifier = Modifier.fillMaxWidth().height(280.dp)) {
                    items(items.take(200)) { entry ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                entry.name,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (entry.isDirectory) "DIR" else ArchiveEngine.formatBytes(entry.uncompressedSize),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    inspectTarget = null
                    extractArchiveFile(file)
                }) { Text("Extract") }
            },
            dismissButton = { TextButton(onClick = { inspectTarget = null }) { Text("Close") } },
        )
    }

    createZipTargets?.let { targets ->
        AlertDialog(
            onDismissRequest = { createZipTargets = null },
            title = { Text("Create ZIP (${targets.size} selected)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = createZipName,
                        onValueChange = { createZipName = it },
                        label = { Text("Archive name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = createZipSplitMb,
                        onValueChange = { createZipSplitMb = it.filter(Char::isDigit).take(5) },
                        label = { Text("Optional split size (MB, blank = single ZIP)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val safeName = createZipName.trim().let { if (it.endsWith(".zip", true)) it else "$it.zip" }
                        val splitBytes = createZipSplitMb.toLongOrNull()?.takeIf { it > 0L }?.times(1024L * 1024L)
                        createZipTargets = null
                        selectedPaths = emptySet()
                        scope.launch {
                            busyProgress = 0.05f to "Creating $safeName…"
                            val outFile = File(currentDir, FileManagerRepository.sanitizeName(safeName))
                            val res = withContext(Dispatchers.IO) {
                                ArchiveEngine.createZip(targets, outFile, splitSizeBytes = splitBytes) { p, msg ->
                                    postProgress(p, msg)
                                }
                            }
                            busyProgress = null
                            refreshTick++
                            res.onSuccess { onMessage(it.message) }
                                .onFailure { onMessage("ZIP failed: ${it.message}") }
                        }
                    },
                    enabled = createZipName.isNotBlank(),
                ) { Text("Compress") }
            },
            dismissButton = { TextButton(onClick = { createZipTargets = null }) { Text("Cancel") } },
        )
    }

    // ==================== Main Layout ====================
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 820.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Top Toolbar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (canGoUp) {
                    IconButton(onClick = {
                        currentDir.parentFile?.let { currentDir = it }
                        selectedPaths = emptySet()
                    }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Up folder")
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = currentDir.name.ifBlank { "Files" },
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${entries.size} item(s)" + if (splitGroups.isNotEmpty()) " • ${splitGroups.size} split set(s)" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                IconButton(onClick = { searchOpen = !searchOpen }, modifier = Modifier.testTag("fm_search_toggle")) {
                    Icon(Icons.Rounded.Search, contentDescription = "Search files")
                }
                Box {
                    IconButton(onClick = { showSortMenu = true }) {
                        Icon(Icons.Rounded.Sort, contentDescription = "Sort")
                    }
                    DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                        FileManagerRepository.SortField.entries.forEach { field ->
                            DropdownMenuItem(
                                text = { Text("${field.label}${if (sortField == field) (if (sortAsc) " ↑" else " ↓") else ""}") },
                                onClick = {
                                    if (sortField == field) sortAsc = !sortAsc else sortField = field
                                    showSortMenu = false
                                },
                            )
                        }
                    }
                }
                IconButton(onClick = { showNewFolderDialog = true }, modifier = Modifier.testTag("fm_new_folder_button")) {
                    Icon(Icons.Rounded.CreateNewFolder, contentDescription = "New folder")
                }
                IconButton(onClick = { importFilesLauncher.launch(arrayOf("*/*")) }, modifier = Modifier.testTag("fm_import_button")) {
                    Icon(Icons.Rounded.FileUpload, contentDescription = "Import files / split zips")
                }
                IconButton(onClick = { refreshTick++ }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh")
                }
            }

            if (searchOpen) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search files & archives…") },
                    singleLine = true,
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("fm_search_input"),
                )
            }

            // Bookmarks bar
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                bookmarks.forEach { bm ->
                    FilterChip(
                        selected = currentDir.canonicalPath == bm.dir.canonicalPath,
                        onClick = {
                            currentDir = bm.dir
                            searchQuery = ""
                            selectedPaths = emptySet()
                        },
                        label = { Text(bm.label, maxLines = 1) },
                    )
                }
            }

            // Live operation progress bar
            busyProgress?.let { (progress, label) ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            // Clipboard Paste bar
            clipboard?.let { clip ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "${if (clip.move) "Move" else "Copy"} ${clip.files.size} item(s)",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(onClick = {
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    FileManagerRepository.copyOrMove(clip.files, currentDir, clip.move)
                                }
                                clipboard = null
                                refreshTick++
                                res.onSuccess { onMessage("${if (clip.move) "Moved" else "Copied"} $it item(s)") }
                                    .onFailure { onMessage(it.message ?: "Paste failed") }
                            }
                        }) {
                            Icon(Icons.Rounded.ContentPaste, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Paste")
                        }
                        IconButton(onClick = { clipboard = null }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Cancel paste")
                        }
                    }
                }
            }

            // Multi-select batch actions bar
            if (inSelectionMode) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { selectedPaths = emptySet() }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear selection")
                        }
                        Text("${selectedPaths.size}", style = MaterialTheme.typography.titleSmall)
                        IconButton(onClick = { clipboard = FileClipboard(selectedFiles, move = false); selectedPaths = emptySet() }) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy")
                        }
                        IconButton(onClick = { clipboard = FileClipboard(selectedFiles, move = true); selectedPaths = emptySet() }) {
                            Icon(Icons.Rounded.ContentCut, contentDescription = "Move")
                        }
                        IconButton(onClick = {
                            createZipName = (selectedFiles.firstOrNull()?.nameWithoutExtension ?: "archive") + ".zip"
                            createZipTargets = selectedFiles
                        }) {
                            Icon(Icons.Rounded.FolderZip, contentDescription = "Compress to ZIP")
                        }
                        IconButton(onClick = {
                            FileManagerRepository.shareFiles(context, selectedFiles)
                                .onFailure { onMessage(it.message ?: "Share failed") }
                        }) {
                            Icon(Icons.Rounded.Share, contentDescription = "Share")
                        }
                        IconButton(onClick = { deleteConfirmTargets = selectedFiles }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            // File list + Split-Zip groups
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (splitGroups.isNotEmpty()) {
                    item(key = "split_header") {
                        Text(
                            "Detected Split Archives",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
                        )
                    }
                    items(splitGroups, key = { it.id }) { group ->
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (group.isComplete) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
                                else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f),
                            ),
                            modifier = Modifier.fillMaxWidth().testTag("fm_split_card_${group.id}"),
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(Icons.Rounded.MergeType, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(group.displayName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            text = "${group.kind.label} • ${group.parts.size} part(s) • ${ArchiveEngine.formatBytes(group.totalSizeBytes)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                if (!group.isComplete) {
                                    Text(
                                        "Missing: ${group.missingParts.joinToString(", ")}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { combineSplit(group, extractAfter = false) },
                                        enabled = group.isComplete && busyProgress == null,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Icon(Icons.Rounded.MergeType, null, Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Combine", maxLines = 1)
                                    }
                                    Button(
                                        onClick = { combineSplit(group, extractAfter = true) },
                                        enabled = group.isComplete && busyProgress == null,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Icon(Icons.Rounded.Unarchive, null, Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Combine & Extract", maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }

                if (entries.isEmpty()) {
                    item(key = "empty_dir") {
                        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Rounded.Folder, contentDescription = null, modifier = Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("Folder is empty", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                OutlinedButton(onClick = { importFilesLauncher.launch(arrayOf("*/*")) }) {
                                    Text("Import Files or Split Zips")
                                }
                            }
                        }
                    }
                }

                items(entries, key = { it.absolutePath }) { file ->
                    val selected = file.absolutePath in selectedPaths
                    var menuOpen by remember { mutableStateOf(false) }
                    val isArchive = !file.isDirectory && FileManagerRepository.isArchiveFile(file.name)
                    val isMedia = !file.isDirectory && FileManagerRepository.isMediaFile(file.name)
                    val isTorrent = !file.isDirectory && file.extension.equals("torrent", ignoreCase = true)

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                        else MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (inSelectionMode) {
                                    selectedPaths = if (selected) selectedPaths - file.absolutePath else selectedPaths + file.absolutePath
                                } else when {
                                    file.isDirectory -> currentDir = file
                                    isMedia -> onPlayMedia(file)
                                    isArchive && ArchiveEngine.canExtractNatively(file.name) -> inspectArchiveFile(file)
                                    else -> FileManagerRepository.openExternal(context, file)
                                        .onFailure { onMessage(it.message ?: "Cannot open file") }
                                }
                            },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = {
                                    selectedPaths = if (selected) selectedPaths - file.absolutePath else selectedPaths + file.absolutePath
                                },
                            ) {
                                Icon(
                                    imageVector = if (selected) Icons.Rounded.CheckBox else fileIconFor(file),
                                    contentDescription = if (selected) "Deselect" else file.name,
                                    tint = if (selected || file.isDirectory || isArchive) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(file.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    text = if (file.isDirectory) "Folder • ${dateFormat.format(Date(file.lastModified()))}"
                                    else "${ArchiveEngine.formatBytes(file.length())} • ${dateFormat.format(Date(file.lastModified()))}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Box {
                                IconButton(onClick = { menuOpen = true }) {
                                    Icon(Icons.Rounded.MoreVert, contentDescription = "More actions")
                                }
                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                    if (isMedia) {
                                        DropdownMenuItem(
                                            text = { Text("Play (mpv / Player)") },
                                            leadingIcon = { Icon(Icons.Rounded.PlayArrow, null) },
                                            onClick = { menuOpen = false; onPlayMedia(file) },
                                        )
                                    }
                                    if (isArchive && ArchiveEngine.canExtractNatively(file.name)) {
                                        DropdownMenuItem(
                                            text = { Text("Inspect Archive") },
                                            leadingIcon = { Icon(Icons.Rounded.Archive, null) },
                                            onClick = { menuOpen = false; inspectArchiveFile(file) },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Extract Here") },
                                            leadingIcon = { Icon(Icons.Rounded.Unarchive, null) },
                                            onClick = { menuOpen = false; extractArchiveFile(file) },
                                        )
                                        if (file.extension.lowercase(Locale.US) in setOf("zip", "cbz", "jar", "apk")) {
                                            DropdownMenuItem(
                                                text = { Text("Verify CRC-32") },
                                                leadingIcon = { Icon(Icons.Rounded.VerifiedUser, null) },
                                                onClick = { menuOpen = false; verifyZipFile(file) },
                                            )
                                        }
                                    }
                                    if (isTorrent) {
                                        DropdownMenuItem(
                                            text = { Text("Add to Clearnet Torrents") },
                                            onClick = {
                                                menuOpen = false
                                                runCatching { onImportTorrentFile(file.readBytes(), file.name, false) }
                                                    .onFailure { onMessage("Read failed: ${it.message}") }
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Add to I2P Torrents") },
                                            onClick = {
                                                menuOpen = false
                                                runCatching { onImportTorrentFile(file.readBytes(), file.name, true) }
                                                    .onFailure { onMessage("Read failed: ${it.message}") }
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Compress to ZIP") },
                                        leadingIcon = { Icon(Icons.Rounded.FolderZip, null) },
                                        onClick = {
                                            menuOpen = false
                                            createZipName = "${file.nameWithoutExtension}.zip"
                                            createZipTargets = listOf(file)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Copy") },
                                        leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) },
                                        onClick = { menuOpen = false; clipboard = FileClipboard(listOf(file), false) },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Move") },
                                        leadingIcon = { Icon(Icons.Rounded.ContentCut, null) },
                                        onClick = { menuOpen = false; clipboard = FileClipboard(listOf(file), true) },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Rename") },
                                        leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null) },
                                        onClick = { menuOpen = false; newNameInput = file.name; renameTarget = file },
                                    )
                                    if (!file.isDirectory) {
                                        DropdownMenuItem(
                                            text = { Text("Export / Save Copy") },
                                            leadingIcon = { Icon(Icons.Rounded.OpenInNew, null) },
                                            onClick = {
                                                menuOpen = false
                                                exportPendingFile = file
                                                exportFileLauncher.launch(file.name)
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Share") },
                                            leadingIcon = { Icon(Icons.Rounded.Share, null) },
                                            onClick = {
                                                menuOpen = false
                                                FileManagerRepository.shareFiles(context, listOf(file))
                                                    .onFailure { onMessage(it.message ?: "Share failed") }
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Open Externally") },
                                            leadingIcon = { Icon(Icons.Rounded.OpenInNew, null) },
                                            onClick = {
                                                menuOpen = false
                                                FileManagerRepository.openExternal(context, file)
                                                    .onFailure { onMessage(it.message ?: "No app available") }
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Properties & SHA-256") },
                                        leadingIcon = { Icon(Icons.Rounded.Info, null) },
                                        onClick = {
                                            menuOpen = false
                                            scope.launch {
                                                propertiesTarget = withContext(Dispatchers.IO) {
                                                    FileManagerRepository.computeProperties(file, includeSha256 = true)
                                                }
                                            }
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                        leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                        onClick = { menuOpen = false; deleteConfirmTargets = listOf(file) },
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

private fun fileIconFor(file: File): ImageVector = when {
    file.isDirectory -> Icons.Rounded.Folder
    FileManagerRepository.isArchiveFile(file.name) -> Icons.Rounded.Archive
    else -> when {
        FileManagerRepository.guessMimeType(file.name).startsWith("video/") -> Icons.Rounded.VideoFile
        FileManagerRepository.guessMimeType(file.name).startsWith("audio/") -> Icons.Rounded.AudioFile
        FileManagerRepository.guessMimeType(file.name).startsWith("image/") -> Icons.Rounded.Image
        else -> Icons.AutoMirrored.Rounded.InsertDriveFile
    }
}
