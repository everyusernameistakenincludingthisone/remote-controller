package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.automirrored.rounded.MergeType
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NoteAdd
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.VideoLibrary
import com.example.data.FileManagerRepository
import com.example.model.MediaCategory
import com.example.model.MediaItemEntry
import com.example.util.ArchiveEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

private enum class FmMode {
    BROWSE,
    LIBRARY,
    STORAGE,
    CATEGORY,
    RC_WORKSPACE,
    SAF_TREE,
}

private data class FileClipboard(
    val files: List<File>,
    val move: Boolean,
)

/**
 * Full-featured, modern AMOLED **Files-by-Google-style File Manager & Split-Zip Extractor**.
 *
 * Shows all device files directly by default (with a 1-tap All Files Access prompt on first run):
 * Browse home with Storage volumes, Categories grid, Clean Storage tool, Starred favorites,
 * full directory tree with breadcrumbs, global search, list/grid view, quick text/code editor,
 * batch CRUD, Copy/Move/Paste, MD5/SHA-256 checksums, zero-copy sharing, direct `mpv` playback,
 * `.torrent` import, and multi-part/split-zip combining & extraction.
 */
@Composable
fun FileManagerScreen(
    onPlayMedia: (File) -> Unit,
    onPlayMediaUri: (uri: Uri, displayName: String, mimeType: String) -> Unit = { _, _, _ -> },
    onImportTorrentFile: (bytes: ByteArray, fileName: String, isI2p: Boolean) -> Unit,
    onMessage: (String) -> Unit,
    libraryItems: List<MediaItemEntry> = emptyList(),
    isCastConnected: Boolean = false,
    openLibraryTrigger: Int = 0,
    onAddLocalLibraryUris: (List<Uri>, MediaCategory?) -> Unit = { _, _ -> },
    onScanMediaFolder: (Uri) -> Unit = {},
    onAddLibraryUrl: (url: String, title: String, category: MediaCategory, seriesName: String, season: Int, episode: Int, artist: String) -> Unit = { _, _, _, _, _, _, _ -> },
    onPlayLibraryItem: (item: MediaItemEntry, queue: List<MediaItemEntry>) -> Unit = { _, _ -> },
    onCastLibraryItem: (item: MediaItemEntry, queue: List<MediaItemEntry>) -> Unit = { _, _ -> },
    onUpdateLibraryItem: (MediaItemEntry) -> Unit = {},
    onToggleLibraryWatched: (id: String, watched: Boolean) -> Unit = { _, _ -> },
    onDeleteLibraryItem: (String) -> Unit = {},
    onExportLibraryJson: () -> String = { "{}" },
    onImportLibraryJson: (String) -> Unit = {},
    onAddFileToLibrary: (File) -> Unit = {},
    onCastFile: (File) -> Unit = {},
    embeddedInMediaCenter: Boolean = false,
    showHubHome: Boolean = true,
    openCleanerTrigger: Int = 0,
    onEnteredFilesBrowser: () -> Unit = {},
    hubTopSlot: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val rcBookmarks = remember { FileManagerRepository.bookmarks(context) }
    val primaryStorageRoot = remember { FileManagerRepository.primaryExternalRoot() }

    var hasAllAccess by remember { mutableStateOf(FileManagerRepository.hasAllFilesAccess(context)) }
    var storageVolumes by remember { mutableStateOf<List<FileManagerRepository.StorageVolumeInfo>>(emptyList()) }
    var activeVolume by remember { mutableStateOf<FileManagerRepository.StorageVolumeInfo?>(null) }
    var categorySummaries by remember {
        mutableStateOf(
            FileManagerRepository.FileCategory.entries.map {
                FileManagerRepository.CategorySummary(it, 0, 0L)
            },
        )
    }
    var categoriesScanning by remember { mutableStateOf(false) }

    val libraryByUri = remember(libraryItems) { libraryItems.associateBy { it.uriOrUrl } }
    var mode by remember {
        mutableStateOf(
            when {
                openLibraryTrigger > 0 && !embeddedInMediaCenter -> FmMode.LIBRARY
                embeddedInMediaCenter && !showHubHome -> if (hasAllAccess) FmMode.STORAGE else FmMode.BROWSE
                else -> FmMode.BROWSE
            },
        )
    }
    var lastHandledLibraryTrigger by remember { mutableIntStateOf(openLibraryTrigger) }
    LaunchedEffect(openLibraryTrigger, embeddedInMediaCenter) {
        if (!embeddedInMediaCenter && openLibraryTrigger > lastHandledLibraryTrigger) {
            lastHandledLibraryTrigger = openLibraryTrigger
            mode = FmMode.LIBRARY
        }
    }
    var activeCategory by remember { mutableStateOf(FileManagerRepository.FileCategory.DOWNLOADS) }
    var currentDir by remember { mutableStateOf(primaryStorageRoot) }
    var rcDir by remember { mutableStateOf(rcBookmarks.first().dir) }

    var safBookmarks by remember { mutableStateOf(FileManagerRepository.persistedSafFolders(context)) }
    var activeSafTree by remember { mutableStateOf<FileManagerRepository.SafFolderBookmark?>(null) }
    var safDirStack by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var safEntries by remember { mutableStateOf<List<FileManagerRepository.SafEntry>>(emptyList()) }

    var starredPaths by remember { mutableStateOf(FileManagerRepository.getStarredPaths(context)) }
    var starredFiles by remember { mutableStateOf<List<File>>(emptyList()) }

    var refreshTick by remember { mutableIntStateOf(0) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var sortField by remember { mutableStateOf(FileManagerRepository.SortField.NAME) }
    var sortAsc by remember { mutableStateOf(true) }
    var showHidden by remember { mutableStateOf(false) }
    var gridView by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }

    var entries by remember { mutableStateOf<List<File>>(emptyList()) }
    var splitGroups by remember { mutableStateOf<List<ArchiveEngine.SplitArchiveGroup>>(emptyList()) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(showHubHome, embeddedInMediaCenter) {
        if (embeddedInMediaCenter) {
            if (showHubHome) {
                mode = FmMode.BROWSE
                selectedPaths = emptySet()
            } else if (mode == FmMode.BROWSE && hasAllAccess) {
                mode = FmMode.STORAGE
            }
        }
    }
    var openMenuPath by remember { mutableStateOf<String?>(null) }
    var clipboard by remember { mutableStateOf<FileClipboard?>(null) }

    var busyProgress by remember { mutableStateOf<Pair<Float, String>?>(null) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showNewFileDialog by remember { mutableStateOf(false) }
    var newNameInput by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<File?>(null) }
    var deleteConfirmTargets by remember { mutableStateOf<List<File>?>(null) }
    var propertiesTarget by remember { mutableStateOf<FileManagerRepository.FileProperties?>(null) }
    var inspectTarget by remember { mutableStateOf<Pair<File, List<ArchiveEngine.ArchiveEntryInfo>>?>(null) }
    var createZipTargets by remember { mutableStateOf<List<File>?>(null) }
    var createZipName by remember { mutableStateOf("archive.zip") }
    var createZipSplitMb by remember { mutableStateOf("") }
    var editorTarget by remember { mutableStateOf<Pair<File, String>?>(null) }

    var showCleanerDialog by remember { mutableStateOf(false) }
    var cleanerScanning by remember { mutableStateOf(false) }
    var cleanerReport by remember { mutableStateOf<FileManagerRepository.CleanReport?>(null) }

    val conflictPolicy = ArchiveEngine.ConflictPolicy.RENAME
    val dateFormat = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    val activeDir = when (mode) {
        FmMode.STORAGE -> currentDir
        FmMode.RC_WORKSPACE -> rcDir
        else -> rcDir
    }

    // Re-check All Files Access immediately whenever the user returns from Settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val nowGranted = FileManagerRepository.hasAllFilesAccess(context)
                if (nowGranted != hasAllAccess) {
                    hasAllAccess = nowGranted
                    if (nowGranted) onMessage("All device files are now accessible")
                }
                refreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val legacyStoragePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val granted = grants[Manifest.permission.READ_EXTERNAL_STORAGE] == true
        hasAllAccess = granted
        refreshTick++
        onMessage(if (granted) "Storage access granted" else "Storage permission denied")
    }

    fun requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                context.startActivity(
                    FileManagerRepository.buildAllFilesAccessIntent(context)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.onFailure {
                runCatching {
                    context.startActivity(
                        FileManagerRepository.buildAllFilesAccessFallbackIntent()
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }.onFailure { err ->
                    onMessage("Could not open settings: ${err.message}")
                }
            }
        } else {
            legacyStoragePermLauncher.launch(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                ),
            )
        }
    }

    val addSafFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val treeUri = result.data?.data ?: return@rememberLauncherForActivityResult
        runCatching {
            FileManagerRepository.takePersistableFolderPermission(context, treeUri)
            val refreshed = FileManagerRepository.persistedSafFolders(context)
            safBookmarks = refreshed
            val added = refreshed.firstOrNull { it.treeUri == treeUri }
            if (added != null) {
                activeSafTree = added
                safDirStack = emptyList()
                mode = FmMode.SAF_TREE
                onMessage("Linked folder: ${added.label}")
            }
        }.onFailure { onMessage("Could not link folder: ${it.message}") }
    }

    val importFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val destDir = if (mode == FmMode.STORAGE && hasAllAccess) currentDir else rcDir
        scope.launch {
            busyProgress = 0.1f to "Importing ${uris.size} file(s)…"
            val count = withContext(Dispatchers.IO) {
                uris.count { FileManagerRepository.importUriIntoDir(context, it, destDir).isSuccess }
            }
            busyProgress = null
            refreshTick++
            onMessage("Imported $count/${uris.size} file(s) to ${destDir.name}")
        }
    }

    // Load starred files independently so toggling a star never triggers a full storage re-scan
    LaunchedEffect(starredPaths, refreshTick) {
        starredFiles = withContext(Dispatchers.IO) { FileManagerRepository.getStarredFiles(context) }
    }

    // Load storage volumes + category summaries off the main thread
    LaunchedEffect(hasAllAccess, refreshTick) {
        val vols = withContext(Dispatchers.IO) { FileManagerRepository.listStorageVolumes(context) }
        storageVolumes = vols
        if (activeVolume == null) activeVolume = vols.firstOrNull()
        categoriesScanning = true
        val sums = withContext(Dispatchers.IO) { FileManagerRepository.computeCategorySummaries(context) }
        categorySummaries = sums
        categoriesScanning = false
    }

    // Load active directory / category / global search
    LaunchedEffect(mode, currentDir, rcDir, activeCategory, activeSafTree, safDirStack, searchQuery, sortField, sortAsc, showHidden, hasAllAccess, refreshTick) {
        if (mode == FmMode.LIBRARY) return@LaunchedEffect
        when (mode) {
            FmMode.BROWSE -> {
                if (searchQuery.isNotBlank()) {
                    val found = withContext(Dispatchers.IO) {
                        FileManagerRepository.searchAllStorage(context, searchQuery, sortField, sortAsc, showHidden)
                    }
                    entries = found
                    splitGroups = emptyList()
                } else {
                    entries = emptyList()
                    splitGroups = emptyList()
                }
            }

            FmMode.CATEGORY -> {
                val loaded = withContext(Dispatchers.IO) {
                    FileManagerRepository.scanCategory(context, activeCategory, searchQuery, sortField, sortAsc, showHidden)
                }
                entries = loaded
                splitGroups = if (activeCategory == FileManagerRepository.FileCategory.ARCHIVES && searchQuery.isBlank()) {
                    withContext(Dispatchers.IO) { ArchiveEngine.detectSplitGroups(loaded) }
                } else emptyList()
            }

            FmMode.STORAGE, FmMode.RC_WORKSPACE -> {
                val dir = if (mode == FmMode.STORAGE) currentDir else rcDir
                val loaded = withContext(Dispatchers.IO) {
                    val list = FileManagerRepository.listDirectory(dir, searchQuery, sortField, sortAsc, showHidden)
                    val groups = if (searchQuery.isBlank()) ArchiveEngine.detectSplitGroups(list) else emptyList()
                    list to groups
                }
                entries = loaded.first
                splitGroups = loaded.second
            }

            FmMode.SAF_TREE -> {
                val tree = activeSafTree
                if (tree != null) {
                    safEntries = withContext(Dispatchers.IO) {
                        FileManagerRepository.listSafDirectory(
                            context = context,
                            treeUri = tree.treeUri,
                            parentDocumentId = safDirStack.lastOrNull()?.first,
                            query = searchQuery,
                            sortField = sortField,
                            ascending = sortAsc,
                            showHidden = showHidden,
                        )
                    }
                } else {
                    safEntries = emptyList()
                }
                splitGroups = emptyList()
            }

            FmMode.LIBRARY -> Unit
        }
    }

    fun postProgress(progress: Float, label: String) {
        scope.launch(Dispatchers.Main.immediate) {
            busyProgress = progress to label
        }
    }

    fun openStorageAt(dir: File, volume: FileManagerRepository.StorageVolumeInfo? = activeVolume) {
        if (volume != null) activeVolume = volume
        currentDir = dir
        searchQuery = ""
        selectedPaths = emptySet()
        mode = FmMode.STORAGE
        if (embeddedInMediaCenter && showHubHome) onEnteredFilesBrowser()
    }

    fun openCategory(cat: FileManagerRepository.FileCategory) {
        activeCategory = cat
        searchQuery = ""
        selectedPaths = emptySet()
        if (cat == FileManagerRepository.FileCategory.LARGE) {
            sortField = FileManagerRepository.SortField.SIZE
            sortAsc = false
        } else if (cat == FileManagerRepository.FileCategory.RECENT || cat == FileManagerRepository.FileCategory.DOWNLOADS) {
            sortField = FileManagerRepository.SortField.DATE
            sortAsc = false
        }
        mode = FmMode.CATEGORY
        if (embeddedInMediaCenter && showHubHome) onEnteredFilesBrowser()
    }

    fun runCleanScan() {
        showCleanerDialog = true
        cleanerScanning = true
        scope.launch {
            val report = withContext(Dispatchers.IO) { FileManagerRepository.scanCleanReport(context) }
            cleanerReport = report
            cleanerScanning = false
        }
    }

    var lastCleanerTrigger by remember { mutableIntStateOf(openCleanerTrigger) }
    LaunchedEffect(openCleanerTrigger) {
        if (openCleanerTrigger > lastCleanerTrigger) {
            lastCleanerTrigger = openCleanerTrigger
            runCleanScan()
        }
    }

    fun openFileSmart(file: File) {
        if (file.isDirectory) {
            val isInsideRc = file.absolutePath.startsWith(rcBookmarks.first().dir.absolutePath)
            if (isInsideRc) {
                rcDir = file
                mode = FmMode.RC_WORKSPACE
            } else {
                openStorageAt(file)
            }
            searchQuery = ""
            selectedPaths = emptySet()
            return
        }
        when {
            FileManagerRepository.isMediaFile(file.name) -> onPlayMedia(file)
            FileManagerRepository.isArchiveFile(file.name) -> {
                scope.launch {
                    val res = withContext(Dispatchers.IO) { ArchiveEngine.inspectArchive(file) }
                    res.onSuccess { inspectTarget = file to it }
                        .onFailure { onMessage(it.message ?: "Cannot inspect archive") }
                }
            }
            file.extension.equals("torrent", true) -> {
                scope.launch {
                    val bytes = withContext(Dispatchers.IO) { runCatching { file.readBytes() }.getOrNull() }
                    if (bytes != null) onImportTorrentFile(bytes, file.name, false)
                    else onMessage("Could not read torrent file")
                }
            }
            FileManagerRepository.isTextFile(file.name) -> {
                scope.launch {
                    val res = withContext(Dispatchers.IO) { FileManagerRepository.readTextFile(file) }
                    res.onSuccess { editorTarget = file to it }
                        .onFailure { onMessage(it.message ?: "Cannot open text file") }
                }
            }
            else -> {
                FileManagerRepository.openExternal(context, file)
                    .onFailure { onMessage("No app available to open ${file.name}") }
            }
        }
    }

    fun combineSplit(group: ArchiveEngine.SplitArchiveGroup, extractAfter: Boolean) {
        if (!group.isComplete) {
            onMessage("Missing part(s): ${group.missingParts.joinToString(", ")}")
            return
        }
        val destDir = group.parts.firstOrNull()?.parentFile ?: activeDir
        scope.launch {
            val combinedFile = File(destDir, group.outputFileName)
            busyProgress = 0.05f to "Combining ${group.displayName}…"
            val res = withContext(Dispatchers.IO) {
                val combined = ArchiveEngine.combineSplitArchive(group, combinedFile) { p, msg -> postProgress(p, msg) }
                if (combined.isFailure || !extractAfter) return@withContext combined
                if (!ArchiveEngine.canExtractNatively(combinedFile.name)) {
                    return@withContext Result.success(
                        combined.getOrThrow().copy(
                            message = "Combined into ${combinedFile.name}. Use Open Externally for .${combinedFile.extension.uppercase()}",
                        ),
                    )
                }
                val outDir = File(destDir, combinedFile.nameWithoutExtension)
                ArchiveEngine.extractArchive(combinedFile, outDir, conflictPolicy) { p, msg -> postProgress(p, msg) }
            }
            busyProgress = null
            refreshTick++
            res.onSuccess { onMessage(it.message) }
                .onFailure { onMessage("Split archive failed: ${it.message}") }
        }
    }

    fun extractArchiveFile(file: File) {
        val destBase = file.parentFile ?: activeDir
        scope.launch {
            val outDir = File(destBase, file.name.removeSuffix(".tar.gz").substringBeforeLast('.'))
            busyProgress = 0.05f to "Extracting ${file.name}…"
            val res = withContext(Dispatchers.IO) {
                ArchiveEngine.extractArchive(file, outDir, conflictPolicy) { p, msg -> postProgress(p, msg) }
            }
            busyProgress = null
            refreshTick++
            res.onSuccess { onMessage(it.message) }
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
            res.onSuccess { onMessage(it.message) }
                .onFailure { onMessage("Verify failed: ${it.message}") }
        }
    }

    val selectedFiles = remember(entries, selectedPaths) {
        entries.filter { it.absolutePath in selectedPaths }
    }
    val inSelectionMode = selectedPaths.isNotEmpty()
    val volumeRoot = activeVolume?.rootDir ?: primaryStorageRoot
    val canGoUpStorage = mode == FmMode.STORAGE &&
        runCatching { currentDir.canonicalPath != volumeRoot.canonicalPath }.getOrDefault(false) &&
        currentDir.parentFile != null
    val canGoUpRc = mode == FmMode.RC_WORKSPACE &&
        runCatching { rcDir.canonicalPath != rcBookmarks.first().dir.canonicalPath }.getOrDefault(false) &&
        rcDir.parentFile != null
    val canGoUpSaf = mode == FmMode.SAF_TREE && safDirStack.isNotEmpty()

    fun navigateBack() {
        when {
            inSelectionMode -> selectedPaths = emptySet()
            searchOpen -> {
                searchQuery = ""
                searchOpen = false
            }
            canGoUpSaf -> safDirStack = safDirStack.dropLast(1)
            canGoUpStorage -> currentDir.parentFile?.let { currentDir = it }
            canGoUpRc -> rcDir.parentFile?.let { rcDir = it }
            mode != FmMode.BROWSE -> {
                mode = FmMode.BROWSE
                searchQuery = ""
                selectedPaths = emptySet()
            }
        }
    }

    BackHandler(
        enabled = inSelectionMode || searchOpen || canGoUpSaf || canGoUpStorage || canGoUpRc ||
            (!embeddedInMediaCenter && mode != FmMode.BROWSE) ||
            (embeddedInMediaCenter && !showHubHome && mode != FmMode.BROWSE && mode != FmMode.STORAGE),
    ) {
        navigateBack()
    }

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
                        val name = newNameInput
                        newNameInput = ""
                        showNewFolderDialog = false
                        FileManagerRepository.createFolder(activeDir, name)
                            .onSuccess { refreshTick++; onMessage("Created ${it.name}") }
                            .onFailure { onMessage(it.message ?: "Failed") }
                    },
                    enabled = newNameInput.isNotBlank(),
                ) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showNewFolderDialog = false }) { Text("Cancel") } },
        )
    }

    if (showNewFileDialog) {
        AlertDialog(
            onDismissRequest = { showNewFileDialog = false },
            title = { Text("New File") },
            text = {
                OutlinedTextField(
                    value = newNameInput,
                    onValueChange = { newNameInput = it },
                    label = { Text("File name (e.g. notes.txt)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val name = newNameInput
                        newNameInput = ""
                        showNewFileDialog = false
                        FileManagerRepository.createEmptyFile(activeDir, name)
                            .onSuccess { created ->
                                refreshTick++
                                onMessage("Created ${created.name}")
                                if (FileManagerRepository.isTextFile(created.name)) {
                                    editorTarget = created to ""
                                }
                            }
                            .onFailure { onMessage(it.message ?: "Failed") }
                    },
                    enabled = newNameInput.isNotBlank(),
                ) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showNewFileDialog = false }) { Text("Cancel") } },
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
            text = { Text("This permanently removes the selected files/folders from storage.") },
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
        FilePropertiesDialog(
            props = props,
            dateFormat = dateFormat,
            onCopyText = { label, _ -> onMessage("Copied $label") },
            onDismiss = { propertiesTarget = null },
        )
    }

    inspectTarget?.let { (file, items) ->
        ArchiveInspectDialog(
            file = file,
            items = items,
            onExtract = {
                inspectTarget = null
                extractArchiveFile(file)
            },
            onDismiss = { inspectTarget = null },
        )
    }

    editorTarget?.let { (file, content) ->
        QuickTextEditorDialog(
            file = file,
            initialText = content,
            onSave = { nextText ->
                scope.launch {
                    val res = withContext(Dispatchers.IO) { FileManagerRepository.writeTextFile(file, nextText) }
                    res.onSuccess {
                        editorTarget = file to nextText
                        refreshTick++
                        onMessage("Saved ${file.name}")
                    }.onFailure {
                        onMessage("Save failed: ${it.message}")
                    }
                }
            },
            onDismiss = { editorTarget = null },
        )
    }

    if (showCleanerDialog) {
        CleanStorageDialog(
            report = cleanerReport,
            scanning = cleanerScanning,
            onClearCache = {
                scope.launch {
                    val freed = withContext(Dispatchers.IO) { FileManagerRepository.clearAppCache(context) }
                    onMessage("Cleared ${ArchiveEngine.formatBytes(freed)} cache")
                    runCleanScan()
                    refreshTick++
                }
            },
            onDeleteFiles = { files ->
                scope.launch {
                    val res = withContext(Dispatchers.IO) { FileManagerRepository.deleteItems(files) }
                    res.onSuccess { onMessage("Deleted $it item(s)") }
                        .onFailure { onMessage("Delete failed: ${it.message}") }
                    runCleanScan()
                    refreshTick++
                }
            },
            onOpenFile = { file ->
                showCleanerDialog = false
                openFileSmart(file)
            },
            onRescan = ::runCleanScan,
            onDismiss = { showCleanerDialog = false },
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
                        label = { Text("Split size (MB, blank = single ZIP)") },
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
                        val outDir = targets.firstOrNull()?.parentFile ?: activeDir
                        scope.launch {
                            busyProgress = 0.05f to "Creating $safeName…"
                            val outFile = File(outDir, FileManagerRepository.sanitizeName(safeName))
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

    // ==================== Main UI ====================
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 860.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Top App Toolbar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (mode != FmMode.BROWSE || inSelectionMode) {
                    IconButton(onClick = ::navigateBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    val titleText = when {
                        inSelectionMode -> "${selectedPaths.size} selected"
                        embeddedInMediaCenter && showHubHome && searchQuery.isBlank() -> "Device Storage & Files"
                        mode == FmMode.BROWSE && searchQuery.isNotBlank() -> "Search Results"
                        mode == FmMode.BROWSE -> "Files"
                        mode == FmMode.LIBRARY -> "Media Library"
                        mode == FmMode.CATEGORY -> activeCategory.label
                        mode == FmMode.STORAGE -> currentDir.name.ifBlank { activeVolume?.label ?: "Internal Storage" }
                        mode == FmMode.RC_WORKSPACE -> rcDir.name.ifBlank { "RC Workspace" }
                        else -> safDirStack.lastOrNull()?.second ?: (activeSafTree?.label ?: "Linked Folder")
                    }
                    val subtitleText = when {
                        inSelectionMode -> "Tap items to toggle"
                        mode == FmMode.BROWSE && searchQuery.isNotBlank() -> "${entries.size} match(es)"
                        mode == FmMode.BROWSE -> if (hasAllAccess) "All device files & library ready" else "Tap below for full storage access"
                        mode == FmMode.LIBRARY -> "${libraryItems.size} saved item(s) • Movies, series, music & streams"
                        mode == FmMode.SAF_TREE -> "${safEntries.size} item(s)"
                        else -> "${entries.size} item(s)" + if (splitGroups.isNotEmpty()) " • ${splitGroups.size} split set(s)" else ""
                    }
                    Text(
                        text = titleText,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (mode != FmMode.LIBRARY) {
                    IconButton(
                        onClick = { searchOpen = !searchOpen },
                        modifier = Modifier.testTag("fm_search_toggle"),
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = "Search files")
                    }
                }

                if ((mode != FmMode.BROWSE && mode != FmMode.LIBRARY) || searchQuery.isNotBlank()) {
                    IconButton(onClick = { gridView = !gridView }) {
                        Icon(
                            imageVector = if (gridView) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView,
                            contentDescription = if (gridView) "Switch to list view" else "Switch to grid view",
                        )
                    }
                }

                if (mode != FmMode.LIBRARY) {
                    Box {
                        IconButton(onClick = { showSortMenu = true }) {
                            Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = "Sort and options")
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
                            DropdownMenuItem(
                                text = { Text(if (showHidden) "Hide Dotfiles" else "Show Hidden Files") },
                                leadingIcon = {
                                    Icon(
                                        if (showHidden) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = null,
                                    )
                                },
                                onClick = { showHidden = !showHidden; showSortMenu = false },
                            )
                            if (mode == FmMode.STORAGE || mode == FmMode.RC_WORKSPACE) {
                                DropdownMenuItem(
                                    text = { Text("New File") },
                                    leadingIcon = { Icon(Icons.Rounded.NoteAdd, contentDescription = null) },
                                    onClick = {
                                        showSortMenu = false
                                        newNameInput = ""
                                        showNewFileDialog = true
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Select All") },
                                    leadingIcon = { Icon(Icons.Rounded.SelectAll, contentDescription = null) },
                                    onClick = {
                                        showSortMenu = false
                                        selectedPaths = entries.map { it.absolutePath }.toSet()
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Link Restricted Folder (SAF)") },
                                leadingIcon = { Icon(Icons.Rounded.FolderOpen, contentDescription = null) },
                                onClick = {
                                    showSortMenu = false
                                    runCatching {
                                        addSafFolderLauncher.launch(FileManagerRepository.buildOpenFolderTreeIntent())
                                    }.onFailure { onMessage("Folder picker unavailable") }
                                },
                            )
                        }
                    }

                    if (mode == FmMode.STORAGE || mode == FmMode.RC_WORKSPACE) {
                        IconButton(
                            onClick = { newNameInput = ""; showNewFolderDialog = true },
                            modifier = Modifier.testTag("fm_new_folder_button"),
                        ) {
                            Icon(Icons.Rounded.CreateNewFolder, contentDescription = "New folder")
                        }
                    } else {
                        IconButton(
                            onClick = { importFilesLauncher.launch(arrayOf("*/*")) },
                            modifier = Modifier.testTag("fm_import_button"),
                        ) {
                            Icon(Icons.Rounded.FileUpload, contentDescription = "Import files")
                        }
                    }

                    IconButton(onClick = { refreshTick++ }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh")
                    }
                }
            }

            // Primary Navigation Chips (hidden on embedded Media Center Hub where unified top switcher lives)
            if (!embeddedInMediaCenter || !showHubHome) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (!embeddedInMediaCenter) {
                        FilterChip(
                            selected = mode == FmMode.BROWSE,
                            onClick = { mode = FmMode.BROWSE; searchQuery = ""; selectedPaths = emptySet() },
                            leadingIcon = { Icon(Icons.Rounded.Home, null, Modifier.size(16.dp)) },
                            label = { Text("Browse", maxLines = 1) },
                            modifier = Modifier.testTag("fm_tab_browse"),
                        )
                        FilterChip(
                            selected = mode == FmMode.LIBRARY,
                            onClick = { mode = FmMode.LIBRARY; searchOpen = false; searchQuery = ""; selectedPaths = emptySet() },
                            leadingIcon = { Icon(Icons.Rounded.VideoLibrary, null, Modifier.size(16.dp)) },
                            label = {
                                Text(
                                    if (libraryItems.isNotEmpty()) "Library (${libraryItems.size})" else "Library",
                                    maxLines = 1,
                                )
                            },
                            modifier = Modifier.testTag("fm_tab_library"),
                        )
                    }
                    FilterChip(
                        selected = mode == FmMode.STORAGE,
                    onClick = {
                        if (hasAllAccess) {
                            openStorageAt(activeVolume?.rootDir ?: primaryStorageRoot)
                        } else {
                            requestAllFilesAccess()
                        }
                    },
                    leadingIcon = { Icon(Icons.Rounded.Storage, null, Modifier.size(16.dp)) },
                    label = { Text("Internal", maxLines = 1) },
                    modifier = Modifier.testTag("fm_tab_internal"),
                )
                FilterChip(
                    selected = mode == FmMode.RC_WORKSPACE,
                    onClick = { mode = FmMode.RC_WORKSPACE; searchQuery = ""; selectedPaths = emptySet() },
                    leadingIcon = { Icon(Icons.Rounded.FolderOpen, null, Modifier.size(16.dp)) },
                    label = { Text("RC Workspace", maxLines = 1) },
                    modifier = Modifier.testTag("fm_tab_rc"),
                )
                safBookmarks.forEach { saf ->
                    FilterChip(
                        selected = mode == FmMode.SAF_TREE && activeSafTree?.treeUri == saf.treeUri,
                        onClick = {
                            activeSafTree = saf
                            safDirStack = emptyList()
                            mode = FmMode.SAF_TREE
                            searchQuery = ""
                        },
                        label = { Text(saf.label, maxLines = 1) },
                    )
                }
                }
            }

            if (searchOpen) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(
                            if (mode == FmMode.BROWSE) "Search all device files…" else "Search here…",
                        )
                    },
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

            // RC sub-bookmarks when inside RC Workspace
            if (mode == FmMode.RC_WORKSPACE) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    rcBookmarks.forEach { bm ->
                        FilterChip(
                            selected = rcDir.canonicalPath == bm.dir.canonicalPath,
                            onClick = { rcDir = bm.dir; selectedPaths = emptySet(); searchQuery = "" },
                            label = { Text(bm.label, maxLines = 1) },
                        )
                    }
                }
            }

            // Breadcrumbs when browsing folders
            if (mode == FmMode.STORAGE) {
                PathBreadcrumbBar(
                    rootDir = volumeRoot,
                    rootLabel = activeVolume?.label ?: "Internal Storage",
                    currentDir = currentDir,
                    onNavigate = { currentDir = it; selectedPaths = emptySet() },
                )
            }

            // Live progress bar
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

            // Clipboard paste bar
            clipboard?.let { clip ->
                if (mode == FmMode.STORAGE || mode == FmMode.RC_WORKSPACE) {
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
                                "${if (clip.move) "Move" else "Copy"} ${clip.files.size} item(s) to ${activeDir.name}",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            FilledTonalButton(
                                onClick = {
                                    scope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            FileManagerRepository.copyOrMove(clip.files, activeDir, clip.move)
                                        }
                                        clipboard = null
                                        refreshTick++
                                        res.onSuccess { onMessage("${if (clip.move) "Moved" else "Copied"} $it item(s)") }
                                            .onFailure { onMessage(it.message ?: "Paste failed") }
                                    }
                                },
                                modifier = Modifier.height(48.dp),
                            ) {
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
            }

            // Multi-select action bar
            if (inSelectionMode) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { selectedPaths = entries.map { it.absolutePath }.toSet() }) {
                            Icon(Icons.Rounded.SelectAll, contentDescription = "Select all")
                        }
                        IconButton(onClick = { clipboard = FileClipboard(selectedFiles, move = false); selectedPaths = emptySet(); onMessage("Ready to copy") }) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy")
                        }
                        IconButton(onClick = { clipboard = FileClipboard(selectedFiles, move = true); selectedPaths = emptySet(); onMessage("Ready to move") }) {
                            Icon(Icons.Rounded.ContentCut, contentDescription = "Cut")
                        }
                        IconButton(onClick = {
                            createZipTargets = selectedFiles
                            createZipName = (selectedFiles.firstOrNull()?.nameWithoutExtension ?: "archive") + ".zip"
                            createZipSplitMb = ""
                        }) {
                            Icon(Icons.Rounded.FolderZip, contentDescription = "Create ZIP / Split ZIP")
                        }
                        IconButton(onClick = {
                            FileManagerRepository.shareFiles(context, selectedFiles)
                                .onFailure { onMessage(it.message ?: "Share failed") }
                        }) {
                            Icon(Icons.Rounded.Share, contentDescription = "Share selected")
                        }
                        IconButton(onClick = { deleteConfirmTargets = selectedFiles }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Delete selected", tint = MaterialTheme.colorScheme.error)
                        }
                        IconButton(onClick = { selectedPaths = emptySet() }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear selection")
                        }
                    }
                }
            }

            // ==================== Body Content ====================
            if (mode == FmMode.BROWSE && searchQuery.isBlank()) {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (embeddedInMediaCenter && showHubHome) {
                        item(key = "media_center_hub_top") {
                            hubTopSlot()
                        }
                    }

                    if (!hasAllAccess) {
                        item(key = "all_access_banner") {
                            AllFilesAccessBanner(onGrantAccess = ::requestAllFilesAccess)
                        }
                    }

                    item(key = "volumes_section") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Storage",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 2.dp),
                            )
                            storageVolumes.forEach { vol ->
                                StorageVolumeCard(
                                    volume = vol,
                                    onClick = {
                                        if (hasAllAccess) openStorageAt(vol.rootDir, vol)
                                        else requestAllFilesAccess()
                                    },
                                )
                            }
                        }
                    }

                    item(key = "categories_section") {
                        CategoryGridSection(
                            summaries = categorySummaries,
                            scanning = categoriesScanning,
                            onOpenCategory = ::openCategory,
                        )
                    }

                    if (!embeddedInMediaCenter) {
                        item(key = "library_quick_card") {
                            LibraryQuickCard(
                                itemCount = libraryItems.size,
                                onOpenLibrary = {
                                    mode = FmMode.LIBRARY
                                    searchOpen = false
                                    searchQuery = ""
                                    selectedPaths = emptySet()
                                },
                            )
                        }
                    }

                    item(key = "cleaner_card") {
                        CleanStoragePromoCard(onOpenCleaner = ::runCleanScan)
                    }

                    if (starredFiles.isNotEmpty()) {
                        item(key = "starred_header") {
                            Text(
                                text = "Starred (${starredFiles.size})",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 2.dp),
                            )
                        }
                        items(starredFiles.take(12), key = { "star_${it.absolutePath}" }) { file ->
                            val isStarred = file.absolutePath in starredPaths
                            val libEntry = libraryByUri[Uri.fromFile(file).toString()]
                            val resumeFrac = if (libEntry != null && libEntry.durationSec > 0.0 && !libEntry.watched) {
                                (libEntry.positionSec / libEntry.durationSec).toFloat().coerceIn(0f, 1f)
                            } else 0f
                            FileListRow(
                                file = file,
                                selected = false,
                                starred = isStarred,
                                inSelectionMode = false,
                                dateFormat = dateFormat,
                                showParentHint = true,
                                inLibrary = libEntry != null,
                                resumeFraction = resumeFrac,
                                onClick = { openFileSmart(file) },
                                onLongClick = {
                                    starredPaths = FileManagerRepository.toggleStarred(context, file.absolutePath)
                                },
                                menuExpanded = openMenuPath == "star_${file.absolutePath}",
                                onOpenMenu = { openMenuPath = "star_${file.absolutePath}" },
                                onDismissMenu = { openMenuPath = null },
                                menuContent = { dismiss ->
                                    FileOverflowMenu(
                                        file = file,
                                        isStarred = isStarred,
                                        inLibrary = libEntry != null,
                                        expanded = openMenuPath == "star_${file.absolutePath}",
                                        onDismiss = dismiss,
                                        onToggleStar = {
                                            starredPaths = FileManagerRepository.toggleStarred(context, file.absolutePath)
                                        },
                                        onPlay = { onPlayMedia(file) },
                                        onCast = { onCastFile(file) },
                                        onAddToLibrary = { onAddFileToLibrary(file) },
                                        onEditText = {
                                            scope.launch {
                                                val res = withContext(Dispatchers.IO) { FileManagerRepository.readTextFile(file) }
                                                res.onSuccess { editorTarget = file to it }
                                                    .onFailure { onMessage(it.message ?: "Cannot edit") }
                                            }
                                        },
                                        onInspect = {
                                            scope.launch {
                                                val res = withContext(Dispatchers.IO) { ArchiveEngine.inspectArchive(file) }
                                                res.onSuccess { inspectTarget = file to it }
                                                    .onFailure { onMessage(it.message ?: "Cannot inspect") }
                                            }
                                        },
                                        onExtract = { extractArchiveFile(file) },
                                        onVerify = { verifyZipFile(file) },
                                        onCompress = {
                                            createZipTargets = listOf(file)
                                            createZipName = "${file.nameWithoutExtension}.zip"
                                            createZipSplitMb = ""
                                        },
                                        onRename = { newNameInput = file.name; renameTarget = file },
                                        onCopy = { clipboard = FileClipboard(listOf(file), move = false); onMessage("Ready to copy") },
                                        onCut = { clipboard = FileClipboard(listOf(file), move = true); onMessage("Ready to move") },
                                        onShare = { FileManagerRepository.shareFiles(context, listOf(file)).onFailure { onMessage(it.message ?: "Share failed") } },
                                        onOpenExternal = { FileManagerRepository.openExternal(context, file).onFailure { onMessage("No external app found") } },
                                        onProperties = {
                                            scope.launch {
                                                propertiesTarget = withContext(Dispatchers.IO) {
                                                    FileManagerRepository.computeProperties(file, includeHashes = true)
                                                }
                                            }
                                        },
                                        onDelete = { deleteConfirmTargets = listOf(file) },
                                        onImportTorrent = { isI2p ->
                                            scope.launch {
                                                val bytes = withContext(Dispatchers.IO) { runCatching { file.readBytes() }.getOrNull() }
                                                if (bytes != null) onImportTorrentFile(bytes, file.name, isI2p)
                                            }
                                        },
                                    )
                                },
                            )
                        }
                    }
                }
            } else if (mode == FmMode.LIBRARY) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 16.dp),
                ) {
                    MediaLibraryView(
                        items = libraryItems,
                        isCastConnected = isCastConnected,
                        onAddLocalUris = onAddLocalLibraryUris,
                        onScanFolder = onScanMediaFolder,
                        onAddUrl = onAddLibraryUrl,
                        onPlayLocal = onPlayLibraryItem,
                        onCastItem = onCastLibraryItem,
                        onUpdateItem = onUpdateLibraryItem,
                        onToggleWatched = onToggleLibraryWatched,
                        onDeleteItem = onDeleteLibraryItem,
                        onExportLibraryJson = onExportLibraryJson,
                        onImportLibraryJson = onImportLibraryJson,
                    )
                }
            } else if (mode == FmMode.SAF_TREE) {
                val tree = activeSafTree
                if (tree == null || safEntries.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("No files in this linked folder.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(safEntries, key = { it.uri.toString() }) { entry ->
                            Surface(
                                onClick = {
                                    when {
                                        entry.isDirectory -> safDirStack = safDirStack + (entry.documentId to entry.name)
                                        FileManagerRepository.isMediaFile(entry.name) -> onPlayMediaUri(entry.uri, entry.name, entry.mimeType)
                                        else -> FileManagerRepository.openSafExternal(context, entry)
                                            .onFailure { onMessage("No app available to open ${entry.name}") }
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        imageVector = if (entry.isDirectory) Icons.Rounded.FolderOpen else Icons.Rounded.CheckBox,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(entry.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            if (entry.isDirectory) "Folder" else ArchiveEngine.formatBytes(entry.sizeBytes),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                // Directory / Category / Global Search Listing
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Auto-detected Multi-part / Split Archive cards
                    if (splitGroups.isNotEmpty()) {
                        items(splitGroups, key = { "split_${it.outputFileName}" }) { group ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Icon(Icons.AutoMirrored.Rounded.MergeType, null, tint = MaterialTheme.colorScheme.primary)
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(group.displayName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                "${group.parts.size} part(s) • ${ArchiveEngine.formatBytes(group.totalSizeBytes)}" +
                                                    if (group.isComplete) " • Ready" else " • Missing: ${group.missingParts.joinToString()}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (group.isComplete) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                            )
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = { combineSplit(group, extractAfter = true) },
                                            enabled = group.isComplete,
                                            modifier = Modifier.weight(1f).height(48.dp),
                                        ) { Text("Combine & Extract", maxLines = 1) }
                                        OutlinedButton(
                                            onClick = { combineSplit(group, extractAfter = false) },
                                            enabled = group.isComplete,
                                            modifier = Modifier.height(48.dp),
                                        ) { Text("Combine") }
                                    }
                                }
                            }
                        }
                    }

                    if (entries.isEmpty()) {
                        item(key = "empty") {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(40.dp))
                                Text(
                                    text = if (!hasAllAccess && mode == FmMode.STORAGE) "Enable All Files Access to browse device folders."
                                    else if (searchQuery.isNotBlank()) "No matching files found."
                                    else "This folder is empty.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (!hasAllAccess && mode == FmMode.STORAGE) {
                                    Button(onClick = ::requestAllFilesAccess) { Text("Enable All Files Access") }
                                }
                            }
                        }
                    } else if (gridView) {
                        val rows = entries.chunked(3)
                        items(rows.size, key = { "grid_$it" }) { rowIdx ->
                            val rowFiles = rows[rowIdx]
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                rowFiles.forEach { file ->
                                    val selected = file.absolutePath in selectedPaths
                                    val isStarred = file.absolutePath in starredPaths
                                    val libEntry = libraryByUri[Uri.fromFile(file).toString()]
                                    val resumeFrac = if (libEntry != null && libEntry.durationSec > 0.0 && !libEntry.watched) {
                                        (libEntry.positionSec / libEntry.durationSec).toFloat().coerceIn(0f, 1f)
                                    } else 0f
                                    FileGridTile(
                                        file = file,
                                        selected = selected,
                                        starred = isStarred,
                                        inSelectionMode = inSelectionMode,
                                        inLibrary = libEntry != null,
                                        resumeFraction = resumeFrac,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            if (inSelectionMode) {
                                                selectedPaths = if (selected) selectedPaths - file.absolutePath else selectedPaths + file.absolutePath
                                            } else {
                                                openFileSmart(file)
                                            }
                                        },
                                        onLongClick = {
                                            selectedPaths = if (selected) selectedPaths - file.absolutePath else selectedPaths + file.absolutePath
                                        },
                                        onOpenMenu = { openMenuPath = file.absolutePath },
                                        onDismissMenu = { openMenuPath = null },
                                        menuContent = { dismiss ->
                                            FileOverflowMenu(
                                                file = file,
                                                isStarred = isStarred,
                                                inLibrary = libEntry != null,
                                                expanded = openMenuPath == file.absolutePath,
                                                onDismiss = dismiss,
                                                onToggleStar = { starredPaths = FileManagerRepository.toggleStarred(context, file.absolutePath) },
                                                onPlay = { onPlayMedia(file) },
                                                onCast = { onCastFile(file) },
                                                onAddToLibrary = { onAddFileToLibrary(file) },
                                                onEditText = {
                                                    scope.launch {
                                                        val res = withContext(Dispatchers.IO) { FileManagerRepository.readTextFile(file) }
                                                        res.onSuccess { editorTarget = file to it }
                                                            .onFailure { onMessage(it.message ?: "Cannot edit") }
                                                    }
                                                },
                                                onInspect = {
                                                    scope.launch {
                                                        val res = withContext(Dispatchers.IO) { ArchiveEngine.inspectArchive(file) }
                                                        res.onSuccess { inspectTarget = file to it }
                                                            .onFailure { onMessage(it.message ?: "Cannot inspect") }
                                                    }
                                                },
                                                onExtract = { extractArchiveFile(file) },
                                                onVerify = { verifyZipFile(file) },
                                                onCompress = {
                                                    createZipTargets = listOf(file)
                                                    createZipName = "${file.nameWithoutExtension}.zip"
                                                    createZipSplitMb = ""
                                                },
                                                onRename = { newNameInput = file.name; renameTarget = file },
                                                onCopy = { clipboard = FileClipboard(listOf(file), move = false); onMessage("Ready to copy") },
                                                onCut = { clipboard = FileClipboard(listOf(file), move = true); onMessage("Ready to move") },
                                                onShare = { FileManagerRepository.shareFiles(context, listOf(file)).onFailure { onMessage(it.message ?: "Share failed") } },
                                                onOpenExternal = { FileManagerRepository.openExternal(context, file).onFailure { onMessage("No external app found") } },
                                                onProperties = {
                                                    scope.launch {
                                                        propertiesTarget = withContext(Dispatchers.IO) {
                                                            FileManagerRepository.computeProperties(file, includeHashes = true)
                                                        }
                                                    }
                                                },
                                                onDelete = { deleteConfirmTargets = listOf(file) },
                                                onImportTorrent = { isI2p ->
                                                    scope.launch {
                                                        val bytes = withContext(Dispatchers.IO) { runCatching { file.readBytes() }.getOrNull() }
                                                        if (bytes != null) onImportTorrentFile(bytes, file.name, isI2p)
                                                    }
                                                },
                                            )
                                        },
                                    )
                                }
                                repeat(3 - rowFiles.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    } else {
                        items(entries, key = { it.absolutePath }) { file ->
                            val selected = file.absolutePath in selectedPaths
                            val isStarred = file.absolutePath in starredPaths
                            val libEntry = libraryByUri[Uri.fromFile(file).toString()]
                            val resumeFrac = if (libEntry != null && libEntry.durationSec > 0.0 && !libEntry.watched) {
                                (libEntry.positionSec / libEntry.durationSec).toFloat().coerceIn(0f, 1f)
                            } else 0f
                            FileListRow(
                                file = file,
                                selected = selected,
                                starred = isStarred,
                                inSelectionMode = inSelectionMode,
                                dateFormat = dateFormat,
                                showParentHint = mode == FmMode.CATEGORY || searchQuery.isNotBlank(),
                                inLibrary = libEntry != null,
                                resumeFraction = resumeFrac,
                                onClick = {
                                    if (inSelectionMode) {
                                        selectedPaths = if (selected) selectedPaths - file.absolutePath else selectedPaths + file.absolutePath
                                    } else {
                                        openFileSmart(file)
                                    }
                                },
                                onLongClick = {
                                    selectedPaths = if (selected) selectedPaths - file.absolutePath else selectedPaths + file.absolutePath
                                },
                                menuExpanded = openMenuPath == file.absolutePath,
                                onOpenMenu = { openMenuPath = file.absolutePath },
                                onDismissMenu = { openMenuPath = null },
                                menuContent = { dismiss ->
                                    FileOverflowMenu(
                                        file = file,
                                        isStarred = isStarred,
                                        inLibrary = libEntry != null,
                                        expanded = openMenuPath == file.absolutePath,
                                        onDismiss = dismiss,
                                        onToggleStar = { starredPaths = FileManagerRepository.toggleStarred(context, file.absolutePath) },
                                        onPlay = { onPlayMedia(file) },
                                        onCast = { onCastFile(file) },
                                        onAddToLibrary = { onAddFileToLibrary(file) },
                                        onEditText = {
                                            scope.launch {
                                                val res = withContext(Dispatchers.IO) { FileManagerRepository.readTextFile(file) }
                                                res.onSuccess { editorTarget = file to it }
                                                    .onFailure { onMessage(it.message ?: "Cannot edit") }
                                            }
                                        },
                                        onInspect = {
                                            scope.launch {
                                                val res = withContext(Dispatchers.IO) { ArchiveEngine.inspectArchive(file) }
                                                res.onSuccess { inspectTarget = file to it }
                                                    .onFailure { onMessage(it.message ?: "Cannot inspect") }
                                            }
                                        },
                                        onExtract = { extractArchiveFile(file) },
                                        onVerify = { verifyZipFile(file) },
                                        onCompress = {
                                            createZipTargets = listOf(file)
                                            createZipName = "${file.nameWithoutExtension}.zip"
                                            createZipSplitMb = ""
                                        },
                                        onRename = { newNameInput = file.name; renameTarget = file },
                                        onCopy = { clipboard = FileClipboard(listOf(file), move = false); onMessage("Ready to copy") },
                                        onCut = { clipboard = FileClipboard(listOf(file), move = true); onMessage("Ready to move") },
                                        onShare = { FileManagerRepository.shareFiles(context, listOf(file)).onFailure { onMessage(it.message ?: "Share failed") } },
                                        onOpenExternal = { FileManagerRepository.openExternal(context, file).onFailure { onMessage("No external app found") } },
                                        onProperties = {
                                            scope.launch {
                                                propertiesTarget = withContext(Dispatchers.IO) {
                                                    FileManagerRepository.computeProperties(file, includeHashes = true)
                                                }
                                            }
                                        },
                                        onDelete = { deleteConfirmTargets = listOf(file) },
                                        onImportTorrent = { isI2p ->
                                            scope.launch {
                                                val bytes = withContext(Dispatchers.IO) { runCatching { file.readBytes() }.getOrNull() }
                                                if (bytes != null) onImportTorrentFile(bytes, file.name, isI2p)
                                            }
                                        },
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FileOverflowMenu(
    file: File,
    isStarred: Boolean,
    inLibrary: Boolean,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onToggleStar: () -> Unit,
    onPlay: () -> Unit,
    onCast: () -> Unit,
    onAddToLibrary: () -> Unit,
    onEditText: () -> Unit,
    onInspect: () -> Unit,
    onExtract: () -> Unit,
    onVerify: () -> Unit,
    onCompress: () -> Unit,
    onRename: () -> Unit,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onShare: () -> Unit,
    onOpenExternal: () -> Unit,
    onProperties: () -> Unit,
    onDelete: () -> Unit,
    onImportTorrent: (Boolean) -> Unit,
) {
    val isMedia = !file.isDirectory && FileManagerRepository.isMediaFile(file.name)
    val isArchive = !file.isDirectory && FileManagerRepository.isArchiveFile(file.name)
    val isText = !file.isDirectory && FileManagerRepository.isTextFile(file.name)
    val isTorrent = !file.isDirectory && file.extension.equals("torrent", true)

    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (isMedia) {
            DropdownMenuItem(
                text = { Text("Play in mpv") },
                leadingIcon = { Icon(Icons.Rounded.PlayArrow, null) },
                onClick = { onDismiss(); onPlay() },
            )
            DropdownMenuItem(
                text = { Text("Cast Now") },
                leadingIcon = { Icon(Icons.Rounded.Cast, null) },
                onClick = { onDismiss(); onCast() },
            )
            DropdownMenuItem(
                text = { Text(if (inLibrary) "Saved in Library" else "Add to Library") },
                leadingIcon = { Icon(Icons.Rounded.VideoLibrary, null) },
                enabled = !inLibrary,
                onClick = { onDismiss(); onAddToLibrary() },
            )
        }
        if (isText) {
            DropdownMenuItem(
                text = { Text("Edit Text") },
                leadingIcon = { Icon(Icons.Rounded.Code, null) },
                onClick = { onDismiss(); onEditText() },
            )
        }
        if (isArchive) {
            DropdownMenuItem(
                text = { Text("Inspect Contents") },
                leadingIcon = { Icon(Icons.Rounded.Archive, null) },
                onClick = { onDismiss(); onInspect() },
            )
            DropdownMenuItem(
                text = { Text("Extract Here") },
                leadingIcon = { Icon(Icons.Rounded.Unarchive, null) },
                onClick = { onDismiss(); onExtract() },
            )
            if (file.extension.equals("zip", true)) {
                DropdownMenuItem(
                    text = { Text("Verify ZIP") },
                    leadingIcon = { Icon(Icons.Rounded.VerifiedUser, null) },
                    onClick = { onDismiss(); onVerify() },
                )
            }
        }
        if (isTorrent) {
            DropdownMenuItem(
                text = { Text("Add to Clearnet Torrent") },
                onClick = { onDismiss(); onImportTorrent(false) },
            )
            DropdownMenuItem(
                text = { Text("Add to I2P Torrent") },
                onClick = { onDismiss(); onImportTorrent(true) },
            )
        }
        DropdownMenuItem(
            text = { Text(if (isStarred) "Unstar" else "Add to Starred") },
            leadingIcon = { Icon(if (isStarred) Icons.Rounded.StarOutline else Icons.Rounded.Star, null) },
            onClick = { onDismiss(); onToggleStar() },
        )
        DropdownMenuItem(
            text = { Text("Compress to ZIP") },
            leadingIcon = { Icon(Icons.Rounded.FolderZip, null) },
            onClick = { onDismiss(); onCompress() },
        )
        DropdownMenuItem(
            text = { Text("Copy") },
            leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) },
            onClick = { onDismiss(); onCopy() },
        )
        DropdownMenuItem(
            text = { Text("Move / Cut") },
            leadingIcon = { Icon(Icons.Rounded.ContentCut, null) },
            onClick = { onDismiss(); onCut() },
        )
        DropdownMenuItem(
            text = { Text("Rename") },
            leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null) },
            onClick = { onDismiss(); onRename() },
        )
        if (!file.isDirectory) {
            DropdownMenuItem(
                text = { Text("Share") },
                leadingIcon = { Icon(Icons.Rounded.Share, null) },
                onClick = { onDismiss(); onShare() },
            )
            DropdownMenuItem(
                text = { Text("Open Externally") },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, null) },
                onClick = { onDismiss(); onOpenExternal() },
            )
        }
        DropdownMenuItem(
            text = { Text("Properties & Checksum") },
            leadingIcon = { Icon(Icons.Rounded.Info, null) },
            onClick = { onDismiss(); onProperties() },
        )
        DropdownMenuItem(
            text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
            leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
            onClick = { onDismiss(); onDelete() },
        )
    }
}
