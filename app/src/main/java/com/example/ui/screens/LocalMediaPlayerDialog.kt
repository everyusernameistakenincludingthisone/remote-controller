package com.example.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInNew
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.model.MediaItemEntry
import com.example.model.PreferredMediaPlayer

/**
 * Launches the external mpv app (`is.xyz.mpv`) if installed, or optionally opens
 * the Android chooser so the user can pick any installed external media player.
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
    val safeMime = mimeType.ifBlank { "video/*" }
    val mpvIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(parsed, safeMime)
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

    return launchSystemPlayerChooser(context, parsed, title, safeMime)
}

/** Opens the Android system app chooser for playing media in any external player. */
internal fun launchSystemPlayerChooser(
    context: Context,
    parsed: Uri,
    title: String? = null,
    mimeType: String = "video/*",
): Boolean {
    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(parsed, mimeType.ifBlank { "video/*" })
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
            val mime = if (item.isAudio) "audio/*" else if (item.isImage) "image/*" else "video/*"
            val launched = launchExternalMpv(context, item.uriOrUrl, item.title, mime, fallbackToChooser = true)
            if (launched) {
                onDismiss()
            } else {
                onMessage("No external player found — opening built-in mpv.")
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
                onCastItem = onCastItem,
                onSaveProgress = onSaveProgress,
                onOpenExternal = {
                    val mime = if (item.isAudio) "audio/*" else if (item.isImage) "image/*" else "video/*"
                    if (!launchExternalMpv(context, item.uriOrUrl, item.title, mime, fallbackToChooser = true)) {
                        onMessage("No external media player found.")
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
    onCastItem: (MediaItemEntry, startSec: Double) -> Unit,
    onSaveProgress: (id: String, posSec: Double, durSec: Double) -> Unit,
    onOpenExternal: () -> Unit,
    onDismiss: () -> Unit,
) {
    var videoRef by remember { mutableStateOf<VideoView?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            videoRef?.let { vv ->
                runCatching {
                    val pos = vv.currentPosition / 1000.0
                    val dur = vv.duration.coerceAtLeast(0) / 1000.0
                    if (dur > 0.0) onSaveProgress(item.id, pos, dur)
                    vv.stopPlayback()
                }
            }
            videoRef = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(color = Color.Black, modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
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
                        Icon(Icons.Rounded.OpenInNew, contentDescription = "Open external player", tint = Color.White)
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
                Box(modifier = Modifier.weight(1f).fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
                    AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                videoRef = this
                                val mc = MediaController(ctx)
                                mc.setAnchorView(this)
                                setMediaController(mc)
                                setOnPreparedListener {
                                    if (item.positionSec > 2.0) {
                                        runCatching { seekTo((item.positionSec * 1000.0).toInt()) }
                                    }
                                    start()
                                }
                                setVideoURI(Uri.parse(item.uriOrUrl))
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}
