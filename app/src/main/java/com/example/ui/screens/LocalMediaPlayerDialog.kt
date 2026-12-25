package com.example.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.example.model.MediaItemEntry
import com.example.model.PreferredMediaPlayer
import com.example.security.AppSecurityManager
import java.io.File
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Converts a `file://` URI into a FileProvider `content://` URI if it already resides inside
 * `cacheDir/share/` (matching `res/xml/file_paths.xml`). Returns `null` when a `file://` URI
 * cannot be safely exposed to external apps without risking `FileUriExposedException`.
 */
private fun resolveSafeExternalUri(context: Context, parsed: Uri): Uri? {
    if (parsed.scheme?.lowercase() != "file") return parsed
    val path = parsed.path ?: return null
    val shareDir = File(context.cacheDir, "share").canonicalFile
    val target = runCatching { File(path).canonicalFile }.getOrNull() ?: return null
    if (!target.exists() || !target.isFile) return null
    val sharePrefix = shareDir.path + File.separator
    if (!target.path.startsWith(sharePrefix)) return null
    return runCatching {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
    }.getOrNull()
}

/**
 * Launches the external mpv app (`is.xyz.mpv`) if installed, or optionally opens
 * the Android chooser so the user can pick any installed external media player.
 * Safely refuses raw `file://` URIs outside `cacheDir/share/` so Android 7+ never crashes
 * with `FileUriExposedException`.
 */
internal fun launchExternalMpv(
    context: Context,
    uriOrUrl: String,
    title: String? = null,
    mimeType: String = "video/*",
    fallbackToChooser: Boolean = true,
): Boolean {
    val parsed = runCatching { Uri.parse(uriOrUrl) }.getOrNull() ?: return false
    val scheme = parsed.scheme?.lowercase()
    if (scheme != "http" && scheme != "https" && scheme != "content" && scheme != "file") {
        return false
    }
    val safeUri = resolveSafeExternalUri(context, parsed) ?: return false
    val safeMime = mimeType.ifBlank { "video/*" }
    val mpvIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(safeUri, safeMime)
        setPackage("is.xyz.mpv")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!title.isNullOrBlank()) putExtra("title", title)
    }
    val launchedMpv = try {
        context.startActivity(mpvIntent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: Throwable) {
        false
    }
    if (launchedMpv || !fallbackToChooser) return launchedMpv

    return launchSystemPlayerChooser(context, safeUri, title, safeMime)
}

/** Opens the Android system app chooser for playing media in any external player. */
internal fun launchSystemPlayerChooser(
    context: Context,
    parsed: Uri,
    title: String? = null,
    mimeType: String = "video/*",
): Boolean {
    val safeUri = resolveSafeExternalUri(context, parsed) ?: return false
    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(safeUri, mimeType.ifBlank { "video/*" })
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!title.isNullOrBlank()) putExtra("title", title)
    }
    val chooser = Intent.createChooser(viewIntent, "Open with external player").apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return try {
        context.startActivity(chooser)
        true
    } catch (_: Throwable) {
        false
    }
}

/**
 * Decodes an image stream with downsampling (`inSampleSize`) so huge photos do not cause OOM.
 */
internal fun decodeDownsampledBitmap(
    openStream: () -> java.io.InputStream?,
    maxDimensionPx: Int = 2048,
): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openStream()?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
    val srcW = bounds.outWidth
    val srcH = bounds.outHeight
    if (srcW <= 0 || srcH <= 0) return null
    var sample = 1
    while ((srcW / sample) > maxDimensionPx || (srcH / sample) > maxDimensionPx) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return openStream()?.use { BitmapFactory.decodeStream(it, null, opts) }
}

/**
 * Dispatches playback according to the user's chosen [PreferredMediaPlayer]:
 * - [PreferredMediaPlayer.MPV_BUILT_IN]: bundled native `libmpv` player ([MpvPlayerDialog])
 * - [PreferredMediaPlayer.ANDROID]: lightweight standard Android VideoView player
 * - [PreferredMediaPlayer.MPV_EXTERNAL]: opens `is.xyz.mpv` or the Android external player chooser
 */
@Composable
fun LocalMediaPlayerDialog(
    item: MediaItemEntry,
    canCast: Boolean,
    hasPrev: Boolean,
    hasNext: Boolean,
    preferredPlayer: PreferredMediaPlayer = PreferredMediaPlayer.MPV_BUILT_IN,
    i2pOnlyMode: Boolean = false,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onCastItem: (MediaItemEntry, startSec: Double) -> Unit,
    onSaveProgress: (id: String, posSec: Double, durSec: Double) -> Unit,
    onMessage: (String) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var fallbackToBuiltIn by remember(item.id, preferredPlayer) { mutableStateOf(false) }

    LaunchedEffect(item.id, preferredPlayer) {
        if (preferredPlayer == PreferredMediaPlayer.MPV_EXTERNAL) {
            val blockedByI2p = item.sourceType.name == "REMOTE_URL" &&
                !AppSecurityManager.isRemoteUrlAllowed(item.uriOrUrl, i2pOnlyMode)
            if (blockedByI2p) {
                onMessage("Blocked by Private Network Mode.")
                fallbackToBuiltIn = true
                return@LaunchedEffect
            }
            val mime = if (item.isAudio) "audio/*" else if (item.isImage) "image/*" else "video/*"
            val launched = launchExternalMpv(context, item.uriOrUrl, item.title, mime, fallbackToChooser = true)
            if (launched) {
                onDismiss()
            } else {
                onMessage("External player unavailable for this file — opening built-in mpv.")
                fallbackToBuiltIn = true
            }
        }
    }

    when {
        preferredPlayer == PreferredMediaPlayer.MPV_EXTERNAL && !fallbackToBuiltIn -> Unit
        preferredPlayer == PreferredMediaPlayer.ANDROID -> {
            StandardAndroidPlayerDialog(
                item = item,
                canCast = canCast,
                i2pOnlyMode = i2pOnlyMode,
                onCastItem = onCastItem,
                onSaveProgress = onSaveProgress,
                onOpenExternal = {
                    val mime = if (item.isAudio) "audio/*" else if (item.isImage) "image/*" else "video/*"
                    if (!launchExternalMpv(context, item.uriOrUrl, item.title, mime, fallbackToChooser = true)) {
                        onMessage("No external media player available for this file.")
                    }
                },
                onDismiss = onDismiss,
            )
        }
        else -> {
            MpvPlayerDialog(
                item = item,
                canCast = canCast,
                hasPrev = hasPrev,
                hasNext = hasNext,
                i2pOnlyMode = i2pOnlyMode,
                onPrev = onPrev,
                onNext = onNext,
                onCastItem = onCastItem,
                onSaveProgress = onSaveProgress,
                onMessage = onMessage,
                onDismiss = onDismiss,
            )
        }
    }
}

@Composable
private fun StandardAndroidPlayerDialog(
    item: MediaItemEntry,
    canCast: Boolean,
    i2pOnlyMode: Boolean,
    onCastItem: (MediaItemEntry, startSec: Double) -> Unit,
    onSaveProgress: (id: String, posSec: Double, durSec: Double) -> Unit,
    onOpenExternal: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var videoRef by remember(item.id) { mutableStateOf<VideoView?>(null) }
    var playbackError by remember(item.id) { mutableStateOf<String?>(null) }
    val latestItem by rememberUpdatedState(item)
    val latestOnSaveProgress by rememberUpdatedState(onSaveProgress)

    val blockedByI2pOnly = item.sourceType.name == "REMOTE_URL" &&
        !AppSecurityManager.isRemoteUrlAllowed(item.uriOrUrl, i2pOnlyMode)

    DisposableEffect(item.id) {
        onDispose {
            videoRef?.let { vv ->
                runCatching {
                    val pos = vv.currentPosition / 1000.0
                    val dur = vv.duration.coerceAtLeast(0) / 1000.0
                    if (dur > 0.0 && !latestItem.isImage) {
                        latestOnSaveProgress(latestItem.id, pos, dur)
                    }
                    vv.stopPlayback()
                }
            }
            videoRef = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(color = Color.Black, modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp).testTag("android_player_close")) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close player", tint = Color.White)
                    }
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onOpenExternal, modifier = Modifier.size(48.dp).testTag("android_player_external")) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Open external player", tint = Color.White)
                    }
                    if (canCast) {
                        IconButton(
                            onClick = {
                                val pos = (videoRef?.currentPosition ?: 0) / 1000.0
                                onCastItem(item, pos)
                            },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(Icons.Rounded.Cast, contentDescription = "Cast item", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth().background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        blockedByI2pOnly -> {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = "Blocked by Private Network Mode",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.error,
                                )
                                Text(
                                    text = "This external web stream is blocked to protect your privacy. Turn off Private-Only Mode in Settings or play a local file.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White.copy(alpha = 0.8f),
                                    textAlign = TextAlign.Center,
                                )
                                Button(onClick = onDismiss) { Text("Close") }
                            }
                        }
                        item.isImage -> {
                            val bmp by produceState<Bitmap?>(null, item.uriOrUrl) {
                                value = withContext(Dispatchers.IO) {
                                    runCatching {
                                        decodeDownsampledBitmap(
                                            openStream = {
                                                if (item.uriOrUrl.startsWith("http")) {
                                                    URL(item.uriOrUrl).openConnection().apply {
                                                        connectTimeout = 5000
                                                        readTimeout = 8000
                                                    }.getInputStream()
                                                } else {
                                                    context.contentResolver.openInputStream(Uri.parse(item.uriOrUrl))
                                                }
                                            },
                                        )
                                    }.getOrNull()
                                }
                            }
                            bmp?.let {
                                Image(
                                    bitmap = it.asImageBitmap(),
                                    contentDescription = item.title,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } ?: Text("Loading image…", color = Color.White.copy(alpha = 0.7f))
                        }
                        else -> {
                            AndroidView(
                                factory = { ctx ->
                                    VideoView(ctx).apply {
                                        videoRef = this
                                        val mc = MediaController(ctx)
                                        mc.setAnchorView(this)
                                        setMediaController(mc)
                                        setOnPreparedListener {
                                            playbackError = null
                                            if (item.positionSec > 2.0) {
                                                runCatching { seekTo((item.positionSec * 1000.0).toInt()) }
                                            }
                                            start()
                                        }
                                        setOnErrorListener { _, what, extra ->
                                            playbackError = "Playback error ($what / $extra). Try built-in mpv or an external player."
                                            true
                                        }
                                        setVideoURI(Uri.parse(item.uriOrUrl))
                                    }
                                },
                                update = { vv ->
                                    videoRef = vv
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                            playbackError?.let { msg ->
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.92f),
                                    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                                    modifier = Modifier.padding(20.dp),
                                ) {
                                    Text(msg, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(14.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
