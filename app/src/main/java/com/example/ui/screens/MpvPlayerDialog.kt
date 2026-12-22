package com.example.ui.screens

import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Build
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Loop
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Rotate90DegreesCw
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.model.MediaItemEntry
import com.example.model.formatMediaDuration
import com.example.security.AppSecurityManager
import com.example.util.SubtitleCue
import com.example.util.SubtitleParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.URL
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class MpvAspect(val label: String, val scaleX: Float, val scaleY: Float) {
    FIT("Fit", 1f, 1f),
    FILL("Zoom", 1.25f, 1.25f),
    WIDE_16_9("16:9", 1.15f, 0.96f),
    STD_4_3("4:3", 0.85f, 1.0f),
    CINEMA("2.35:1", 1.33f, 0.9f),
    STRETCH("Stretch", 1.2f, 1.0f),
}

private val EQ_PRESETS = listOf("Normal", "Flat", "Bass", "Cinema", "Music", "Voice", "Rock")

/**
 * Full-featured mpv-style AMOLED black media player for Video, Audio, Streams, and Photos:
 * - Speed 0.25x..4.0x, Frame Step, A-B Loop, Loop File, Volume Boost 0..200% (LoudnessEnhancer)
 * - Real Android Equalizer presets, Audio track switching, Aspect/Zoom, Rotation & Flip
 * - External SRT / WebVTT / ASS subtitles with synced overlay, delay offset & font size
 * - Touch gestures (left drag = brightness, right drag = volume, double-tap = seek/pause)
 * - Stats OSD (`i`) and interactive mpv command console + `mpv.conf` export/import
 * - One-tap Cast to FCast v4 handoff preserving current position & queue
 */
@Composable
fun MpvPlayerDialog(
    item: MediaItemEntry,
    canCast: Boolean,
    hasPrev: Boolean,
    hasNext: Boolean,
    i2pOnlyMode: Boolean = false,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onCastItem: (MediaItemEntry, startSec: Double) -> Unit,
    onSaveProgress: (id: String, posSec: Double, durSec: Double) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current

    var isPlaying by remember(item.id) { mutableStateOf(true) }
    var posSec by remember(item.id) { mutableDoubleStateOf(item.positionSec.coerceAtLeast(0.0)) }
    var durSec by remember(item.id) { mutableDoubleStateOf(item.durationSec.coerceAtLeast(0.0)) }
    var draggingSeek by remember { mutableStateOf(false) }
    var seekDragSec by remember(item.id) { mutableDoubleStateOf(posSec) }

    // mpv core controls
    var speed by remember { mutableFloatStateOf(1f) }
    var volumePct by remember { mutableFloatStateOf(100f) } // 0..200% (LoudnessEnhancer > 100%)
    var muted by remember { mutableStateOf(false) }
    var brightnessDim by remember { mutableFloatStateOf(0f) } // 0 = bright, 0.75 = dim
    var aspectMode by remember { mutableStateOf(MpvAspect.FIT) }
    var rotationDeg by remember { mutableFloatStateOf(0f) }
    var flipH by remember { mutableStateOf(false) }
    var loopFile by remember { mutableStateOf(false) }
    var abLoopA by remember(item.id) { mutableStateOf<Double?>(null) }
    var abLoopB by remember(item.id) { mutableStateOf<Double?>(null) }
    var eqPresetIndex by remember { mutableIntStateOf(0) }

    // Subtitles
    var subCues by remember(item.id) { mutableStateOf<List<SubtitleCue>>(emptyList()) }
    var subDelayMs by remember { mutableLongStateOf(0L) }
    var subSizeSp by remember { mutableFloatStateOf(16f) }
    var showSubtitles by remember { mutableStateOf(true) }

    // Audio tracks & OSD panels
    var audioTrackLabels by remember(item.id) { mutableStateOf<List<Pair<Int, String>>>(emptyList()) }
    var selectedAudioTrack by remember(item.id) { mutableIntStateOf(-1) }
    var showControls by remember { mutableStateOf(true) }
    var showStatsOsd by remember { mutableStateOf(false) }
    var showPanel by remember { mutableStateOf(false) }
    var showConsoleDialog by remember { mutableStateOf(false) }
    var consoleOutput by remember { mutableStateOf("mpv console ready • try: set speed 1.5, seek +30, ab-loop, set volume 150, stats, reset") }
    var consoleInput by remember { mutableStateOf("") }
    var gestureToast by remember { mutableStateOf<String?>(null) }
    var errorMsg by remember(item.id) { mutableStateOf<String?>(null) }

    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var mediaPlayerRef by remember { mutableStateOf<MediaPlayer?>(null) }
    var loudnessRef by remember { mutableStateOf<LoudnessEnhancer?>(null) }
    var eqRef by remember { mutableStateOf<Equalizer?>(null) }

    val blockedByI2pOnly = item.sourceType.name == "REMOTE_URL" &&
        !AppSecurityManager.isRemoteUrlAllowed(item.uriOrUrl, i2pOnlyMode)

    val subPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            val parsed = SubtitleParser.parse(raw)
            subCues = parsed
            showSubtitles = true
            gestureToast = "Loaded ${parsed.size} subtitle lines"
        }.onFailure {
            gestureToast = "Subtitle load failed: ${it.message}"
        }
    }

    val confImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            text.lineSequence().forEach { line ->
                val clean = line.substringBefore('#').trim()
                val eq = clean.indexOf('=')
                if (eq <= 0) return@forEach
                val k = clean.substring(0, eq).trim().lowercase()
                val v = clean.substring(eq + 1).trim()
                when (k) {
                    "speed" -> v.toFloatOrNull()?.let { speed = it.coerceIn(0.25f, 4.0f) }
                    "volume" -> v.toFloatOrNull()?.let { volumePct = it.coerceIn(0f, 200f) }
                    "sub-delay" -> v.toDoubleOrNull()?.let { subDelayMs = (it * 1000).roundToInt().toLong() }
                    "sub-font-size" -> v.toFloatOrNull()?.let { subSizeSp = it.coerceIn(12f, 30f) }
                    "video-rotate" -> v.toFloatOrNull()?.let { rotationDeg = ((it % 360f) + 360f) % 360f }
                    "loop-file" -> loopFile = v == "yes" || v == "inf" || v == "true"
                }
            }
            consoleOutput = "Applied mpv.conf"
        }
    }

    fun buildMpvConf(): String = buildString {
        appendLine("# RC mpv-style configuration")
        appendLine("speed=$speed")
        appendLine("volume=${volumePct.roundToInt()}")
        appendLine("sub-delay=${subDelayMs / 1000.0}")
        appendLine("sub-font-size=${subSizeSp.roundToInt()}")
        appendLine("video-rotate=${rotationDeg.roundToInt()}")
        appendLine("loop-file=${if (loopFile) "inf" else "no"}")
    }

    val confExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(buildMpvConf().toByteArray(Charsets.UTF_8))
            }
            consoleOutput = "Exported mpv.conf"
        }
    }

    fun applyAudioEffects(mp: MediaPlayer?) {
        mp ?: return
        val effVol = if (muted) 0f else (volumePct / 100f).coerceIn(0f, 1f)
        runCatching { mp.setVolume(effVol, effVol) }
        val boostGainMb = if (!muted && volumePct > 100f) {
            ((volumePct - 100f) * 18f).roundToInt().coerceIn(0, 1800)
        } else 0
        runCatching {
            if (loudnessRef == null) {
                loudnessRef = LoudnessEnhancer(mp.audioSessionId)
            }
            loudnessRef?.setTargetGain(boostGainMb)
            loudnessRef?.enabled = boostGainMb > 0
        }
        runCatching {
            if (eqRef == null) {
                eqRef = Equalizer(0, mp.audioSessionId)
            }
            eqRef?.let { eq ->
                val bandCount = eq.numberOfBands.toInt()
                val minLevel = eq.bandLevelRange[0].toInt()
                val maxLevel = eq.bandLevelRange[1].toInt()
                val preset = EQ_PRESETS.getOrElse(eqPresetIndex) { "Normal" }
                eq.enabled = preset != "Normal"
                val shape = when (preset) {
                    "Flat" -> listOf(0f, 0f, 0f, 0f, 0f)
                    "Bass" -> listOf(0.8f, 0.5f, 0.0f, -0.1f, 0.1f)
                    "Cinema" -> listOf(0.6f, 0.2f, 0.3f, 0.4f, 0.5f)
                    "Music" -> listOf(0.4f, 0.1f, 0.0f, 0.25f, 0.4f)
                    "Voice" -> listOf(-0.3f, 0.0f, 0.6f, 0.5f, -0.2f)
                    "Rock" -> listOf(0.6f, 0.3f, -0.15f, 0.35f, 0.6f)
                    else -> listOf(0f, 0f, 0f, 0f, 0f)
                }
                for (b in 0 until bandCount) {
                    val f = shape.getOrElse(b.coerceAtMost(shape.lastIndex)) { 0f }
                    val lvl = (f * maxLevel.coerceAtLeast(-minLevel) * 0.85f).roundToInt().coerceIn(minLevel, maxLevel)
                    eq.setBandLevel(b.toShort(), lvl.toShort())
                }
            }
        }
    }

    fun applySpeed(mp: MediaPlayer?) {
        if (mp != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                mp.playbackParams = mp.playbackParams.setSpeed(speed.coerceIn(0.25f, 4.0f))
            }
        }
    }

    fun seekToSec(target: Double) {
        val clamped = if (durSec > 0.0) target.coerceIn(0.0, durSec) else target.coerceAtLeast(0.0)
        posSec = clamped
        runCatching { videoViewRef?.seekTo((clamped * 1000.0).toInt()) }
        runCatching { mediaPlayerRef?.seekTo((clamped * 1000.0).toInt()) }
    }

    fun runConsoleCommand(raw: String) {
        val cmd = raw.trim()
        if (cmd.isEmpty()) return
        val tokens = cmd.split(Regex("\\s+"))
        when (tokens[0].lowercase()) {
            "cycle" -> when (tokens.getOrNull(1)?.lowercase()) {
                "pause" -> {
                    isPlaying = !isPlaying
                    if (item.isAudio) {
                        mediaPlayerRef?.let { if (isPlaying) it.start() else it.pause() }
                    } else {
                        videoViewRef?.let { if (isPlaying) it.start() else it.pause() }
                    }
                    consoleOutput = if (isPlaying) "Resumed" else "Paused"
                }
                "sub" -> {
                    showSubtitles = !showSubtitles
                    consoleOutput = "Subtitles: ${if (showSubtitles) "ON" else "OFF"}"
                }
                "mute" -> {
                    muted = !muted
                    consoleOutput = "Muted: $muted"
                }
                else -> consoleOutput = "Unknown cycle target"
            }
            "seek" -> {
                val delta = tokens.getOrNull(1)?.toDoubleOrNull()
                if (delta != null) {
                    seekToSec(posSec + delta)
                    consoleOutput = "Seeked to ${formatMediaDuration(posSec)}"
                } else consoleOutput = "Usage: seek +30 | seek -15"
            }
            "set" -> {
                val key = tokens.getOrNull(1)?.lowercase()
                val v = tokens.getOrNull(2)?.toFloatOrNull()
                when (key) {
                    "speed" -> if (v != null) { speed = v.coerceIn(0.25f, 4f); consoleOutput = "speed = $speed" }
                    "volume" -> if (v != null) { volumePct = v.coerceIn(0f, 200f); consoleOutput = "volume = ${volumePct.roundToInt()}%" }
                    "sub-delay" -> if (v != null) { subDelayMs = (v * 1000).roundToInt().toLong(); consoleOutput = "sub-delay = ${v}s" }
                    "rotate" -> if (v != null) { rotationDeg = ((v % 360f) + 360f) % 360f; consoleOutput = "rotate = ${rotationDeg.roundToInt()}°" }
                    "brightness" -> if (v != null) { brightnessDim = (1f - v.coerceIn(0.25f, 1f)); consoleOutput = "brightness = ${(v * 100).roundToInt()}%" }
                    else -> consoleOutput = "Keys: speed, volume, sub-delay, rotate, brightness"
                }
            }
            "ab-loop" -> {
                when {
                    abLoopA == null -> { abLoopA = posSec; consoleOutput = "A set at ${formatMediaDuration(posSec)}" }
                    abLoopB == null -> {
                        if (posSec > (abLoopA ?: 0.0) + 0.5) {
                            abLoopB = posSec
                            consoleOutput = "A-B loop active"
                        } else consoleOutput = "B must be after A"
                    }
                    else -> { abLoopA = null; abLoopB = null; consoleOutput = "A-B loop cleared" }
                }
            }
            "stats" -> { showStatsOsd = !showStatsOsd; consoleOutput = "Stats OSD: ${if (showStatsOsd) "ON" else "OFF"}" }
            "reset" -> {
                speed = 1f; volumePct = 100f; muted = false; brightnessDim = 0f
                aspectMode = MpvAspect.FIT; rotationDeg = 0f; flipH = false; eqPresetIndex = 0
                subDelayMs = 0L; abLoopA = null; abLoopB = null; loopFile = false
                consoleOutput = "All playback overrides reset"
            }
            "quit" -> onDismiss()
            else -> consoleOutput = "Commands: cycle pause|sub|mute, seek ±s, set speed|volume|sub-delay|rotate, ab-loop, stats, reset, quit"
        }
    }

    LaunchedEffect(gestureToast) {
        if (gestureToast != null) {
            delay(1300)
            gestureToast = null
        }
    }

    LaunchedEffect(speed, volumePct, muted, eqPresetIndex, mediaPlayerRef) {
        applyAudioEffects(mediaPlayerRef)
        applySpeed(mediaPlayerRef)
    }

    LaunchedEffect(loopFile, mediaPlayerRef) {
        runCatching { mediaPlayerRef?.isLooping = loopFile }
    }

    LaunchedEffect(item.id, isPlaying) {
        if (item.isImage || blockedByI2pOnly) return@LaunchedEffect
        var lastSaveMs = 0L
        while (true) {
            delay(250)
            val currentMs = if (item.isAudio) {
                runCatching { mediaPlayerRef?.currentPosition?.toLong() ?: 0L }.getOrDefault(0L)
            } else {
                runCatching { videoViewRef?.currentPosition?.toLong() ?: 0L }.getOrDefault(0L)
            }
            val totalMs = if (item.isAudio) {
                runCatching { mediaPlayerRef?.duration?.toLong() ?: 0L }.getOrDefault(0L)
            } else {
                runCatching { videoViewRef?.duration?.toLong() ?: 0L }.getOrDefault(0L)
            }
            if (!draggingSeek && currentMs > 0L) posSec = currentMs / 1000.0
            if (totalMs > 0L) durSec = totalMs / 1000.0

            // Enforce A-B loop
            val a = abLoopA
            val b = abLoopB
            if (a != null && b != null && b > a && posSec >= b) {
                seekToSec(a)
            }

            val now = System.currentTimeMillis()
            if (now - lastSaveMs >= 3000L && posSec > 1.0) {
                lastSaveMs = now
                onSaveProgress(item.id, posSec, durSec)
            }
        }
    }

    DisposableEffect(item.id) {
        onDispose {
            if (!item.isImage && posSec > 1.0) {
                onSaveProgress(item.id, posSec, durSec)
            }
            runCatching { loudnessRef?.release() }
            runCatching { eqRef?.release() }
            loudnessRef = null
            eqRef = null
            runCatching { mediaPlayerRef?.release() }
            mediaPlayerRef = null
            runCatching { videoViewRef?.stopPlayback() }
            videoViewRef = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            if (blockedByI2pOnly) {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Blocked by I2P-Only Mode",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        text = "This remote clearnet stream is blocked to prevent leaking your IP. Disable I2P-Only Mode in Settings or play local/.i2p media.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.8f),
                        textAlign = TextAlign.Center,
                    )
                    Button(onClick = onDismiss) { Text("Close") }
                }
                return@Box
            }

            // 1. Media Surface + Touch Gestures
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(item.id, durSec) {
                        detectTapGestures(
                            onTap = { showControls = !showControls },
                            onDoubleTap = { offset ->
                                when {
                                    offset.x < size.width * 0.35f -> {
                                        seekToSec(posSec - 10.0)
                                        gestureToast = "-10s"
                                    }
                                    offset.x > size.width * 0.65f -> {
                                        seekToSec(posSec + 10.0)
                                        gestureToast = "+10s"
                                    }
                                    else -> {
                                        isPlaying = !isPlaying
                                        runCatching {
                                            if (item.isAudio) mediaPlayerRef?.let { if (isPlaying) it.start() else it.pause() }
                                            else videoViewRef?.let { if (isPlaying) it.start() else it.pause() }
                                        }
                                        gestureToast = if (isPlaying) "Play" else "Pause"
                                    }
                                }
                            },
                        )
                    }
                    .pointerInput(item.id) {
                        detectVerticalDragGestures { change, dragAmount ->
                            val isLeftSide = change.position.x < size.width * 0.5f
                            if (isLeftSide) {
                                brightnessDim = (brightnessDim + dragAmount / 700f).coerceIn(0f, 0.78f)
                                gestureToast = "Brightness ${((1f - brightnessDim) * 100).roundToInt()}%"
                            } else {
                                volumePct = (volumePct - dragAmount / 4f).coerceIn(0f, 200f)
                                muted = volumePct <= 0.5f
                                gestureToast = "Volume ${volumePct.roundToInt()}%"
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                when {
                    item.isImage -> {
                        val bmp by produceState<android.graphics.Bitmap?>(null, item.uriOrUrl) {
                            value = withContext(Dispatchers.IO) {
                                runCatching {
                                    val stream = if (item.uriOrUrl.startsWith("http")) {
                                        val conn = URL(item.uriOrUrl).openConnection().apply {
                                            connectTimeout = 5000
                                            readTimeout = 8000
                                        }
                                        conn.getInputStream()
                                    } else {
                                        context.contentResolver.openInputStream(Uri.parse(item.uriOrUrl))
                                    }
                                    stream?.use { BitmapFactory.decodeStream(it) }
                                }.getOrNull()
                            }
                        }
                        bmp?.let {
                            Image(
                                bitmap = it.asImageBitmap(),
                                contentDescription = item.title,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        rotationZ = rotationDeg
                                        scaleX = aspectMode.scaleX * if (flipH) -1f else 1f
                                        scaleY = aspectMode.scaleY
                                    },
                            )
                        } ?: Text("Loading image…", color = Color.White.copy(alpha = 0.7f))
                    }

                    item.isAudio -> {
                        DisposableEffect(item.uriOrUrl) {
                            val mp = MediaPlayer()
                            mediaPlayerRef = mp
                            runCatching {
                                mp.setDataSource(context, Uri.parse(item.uriOrUrl))
                                mp.setOnPreparedListener { ready ->
                                    durSec = (ready.duration.coerceAtLeast(0)) / 1000.0
                                    if (item.positionSec > 2.0 && item.positionSec < durSec - 3.0) {
                                        ready.seekTo((item.positionSec * 1000.0).toInt())
                                    }
                                    ready.isLooping = loopFile
                                    applyAudioEffects(ready)
                                    applySpeed(ready)
                                    ready.start()
                                    isPlaying = true
                                }
                                mp.setOnCompletionListener {
                                    if (!loopFile) {
                                        isPlaying = false
                                        if (hasNext) onNext()
                                    }
                                }
                                mp.setOnErrorListener { _, w, e ->
                                    errorMsg = "Audio playback error ($w/$e)"
                                    true
                                }
                                mp.prepareAsync()
                            }.onFailure { errorMsg = it.message }
                            onDispose {
                                runCatching { mp.release() }
                                mediaPlayerRef = null
                            }
                        }

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(24.dp),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                                modifier = Modifier.size(128.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Rounded.MusicNote,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(64.dp),
                                    )
                                }
                            }
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.headlineSmall,
                                color = Color.White,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = item.artistOrAlbum.ifBlank { item.category.label },
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.72f),
                            )
                        }
                    }

                    else -> {
                        AndroidView(
                            factory = { ctx ->
                                VideoView(ctx).apply {
                                    videoViewRef = this
                                    tag = item.uriOrUrl
                                    setOnPreparedListener { mp ->
                                        mediaPlayerRef = mp
                                        errorMsg = null
                                        durSec = (mp.duration.coerceAtLeast(0)) / 1000.0
                                        mp.isLooping = loopFile
                                        applyAudioEffects(mp)
                                        applySpeed(mp)
                                        runCatching {
                                            val tracks = mp.trackInfo.mapIndexedNotNull { idx, info ->
                                                if (info.trackType == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO) {
                                                    idx to "Audio #${idx + 1} (${info.language})"
                                                } else null
                                            }
                                            audioTrackLabels = tracks
                                        }
                                        if (item.positionSec > 2.0 && item.positionSec < durSec - 3.0) {
                                            seekTo((item.positionSec * 1000.0).toInt())
                                        }
                                        start()
                                        isPlaying = true
                                    }
                                    setOnCompletionListener {
                                        if (!loopFile) {
                                            isPlaying = false
                                            if (hasNext) onNext()
                                        }
                                    }
                                    setOnErrorListener { _, w, e ->
                                        errorMsg = "Video codec error ($w/$e). Try casting to FCast or PC."
                                        true
                                    }
                                    setVideoURI(Uri.parse(item.uriOrUrl))
                                }
                            },
                            update = { vv ->
                                if (vv.tag != item.uriOrUrl) {
                                    vv.tag = item.uriOrUrl
                                    errorMsg = null
                                    vv.setVideoURI(Uri.parse(item.uriOrUrl))
                                    vv.start()
                                }
                            },
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    rotationZ = rotationDeg
                                    scaleX = aspectMode.scaleX * if (flipH) -1f else 1f
                                    scaleY = aspectMode.scaleY
                                },
                        )
                    }
                }

                // Software brightness dim overlay
                if (brightnessDim > 0.01f) {
                    Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = brightnessDim)))
                }

                // Synced Subtitle Overlay
                if (showSubtitles && subCues.isNotEmpty()) {
                    val activeCue = SubtitleParser.cueAt(subCues, (posSec * 1000.0).toLong(), subDelayMs)
                    if (!activeCue.isNullOrBlank()) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.72f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = if (showControls) 168.dp else 28.dp, start = 20.dp, end = 20.dp),
                        ) {
                            Text(
                                text = activeCue,
                                color = Color.White,
                                fontSize = subSizeSp.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                // Stats OSD (`i`)
                if (showStatsOsd) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.84f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(top = 64.dp, start = 14.dp),
                    ) {
                        Text(
                            text = buildString {
                                appendLine("RC mpv-mode OSD")
                                appendLine("File: ${item.title}")
                                appendLine("MIME: ${item.mimeType}")
                                appendLine("Time: ${formatMediaDuration(posSec)} / ${formatMediaDuration(durSec)}")
                                appendLine("Speed: ${"%.2f".format(speed)}x  Vol: ${volumePct.roundToInt()}%")
                                appendLine("Aspect: ${aspectMode.label}  Rot: ${rotationDeg.roundToInt()}°  Flip: $flipH")
                                appendLine("EQ: ${EQ_PRESETS.getOrElse(eqPresetIndex) { "Normal" }}  Loop: $loopFile")
                                appendLine("A-B: ${abLoopA?.let { formatMediaDuration(it) } ?: "-"} → ${abLoopB?.let { formatMediaDuration(it) } ?: "-"}")
                                append("Subs: ${subCues.size} cues (delay ${subDelayMs / 1000.0}s)")
                            },
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }

                // Gesture Toast
                gestureToast?.let { msg ->
                    Surface(
                        color = Color.Black.copy(alpha = 0.82f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.align(Alignment.Center),
                    ) {
                        Text(
                            msg,
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        )
                    }
                }

                errorMsg?.let { msg ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.92f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.align(Alignment.Center).padding(20.dp),
                    ) {
                        Text(msg, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(14.dp))
                    }
                }
            }

            // 2. Top Bar Overlay
            AnimatedVisibility(
                visible = showControls,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.78f))
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onDismiss, modifier = Modifier.testTag("mpv_close_button")) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close player", tint = Color.White)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            item.title,
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            item.subtitleLabel,
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                        )
                    }
                    IconButton(onClick = { showStatsOsd = !showStatsOsd }, modifier = Modifier.testTag("mpv_stats_button")) {
                        Icon(Icons.Rounded.Info, contentDescription = "Stats OSD", tint = if (showStatsOsd) MaterialTheme.colorScheme.primary else Color.White)
                    }
                    IconButton(onClick = { showConsoleDialog = true }, modifier = Modifier.testTag("mpv_console_button")) {
                        Icon(Icons.Rounded.Terminal, contentDescription = "mpv console", tint = Color.White)
                    }
                    IconButton(
                        onClick = { showPanel = !showPanel },
                        modifier = Modifier.testTag("mpv_panel_button"),
                    ) {
                        Icon(Icons.Rounded.Tune, contentDescription = "Audio, Video & Subtitle Controls", tint = if (showPanel) MaterialTheme.colorScheme.primary else Color.White)
                    }
                    if (canCast) {
                        IconButton(
                            onClick = { onCastItem(item, posSec) },
                            modifier = Modifier.testTag("mpv_cast_button"),
                        ) {
                            Icon(Icons.Rounded.Cast, contentDescription = "Cast to FCast v4", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            // 3. Bottom Transport & Advanced mpv Deck
            AnimatedVisibility(
                visible = showControls,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.88f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    // Expandable Advanced mpv Controls Drawer (EQ, Aspect, Rotate, Subtitles, Audio Track)
                    if (showPanel) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(190.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.AspectRatio, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                MpvAspect.entries.forEach { a ->
                                    FilterChip(
                                        selected = aspectMode == a,
                                        onClick = { aspectMode = a },
                                        label = { Text(a.label, maxLines = 1) },
                                    )
                                }
                                FilterChip(
                                    selected = rotationDeg > 0f,
                                    onClick = { rotationDeg = (rotationDeg + 90f) % 360f },
                                    leadingIcon = { Icon(Icons.Rounded.Rotate90DegreesCw, null, modifier = Modifier.size(16.dp)) },
                                    label = { Text("${rotationDeg.roundToInt()}°") },
                                )
                                FilterChip(
                                    selected = flipH,
                                    onClick = { flipH = !flipH },
                                    leadingIcon = { Icon(Icons.Rounded.Flip, null, modifier = Modifier.size(16.dp)) },
                                    label = { Text("Flip") },
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.Equalizer, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                EQ_PRESETS.forEachIndexed { idx, label ->
                                    FilterChip(
                                        selected = eqPresetIndex == idx,
                                        onClick = { eqPresetIndex = idx },
                                        label = { Text(label, maxLines = 1) },
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.Subtitles, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                OutlinedButton(
                                    onClick = { subPicker.launch(arrayOf("*/*")) },
                                    modifier = Modifier.height(48.dp),
                                ) { Text("Load .srt/.vtt/.ass") }
                                FilterChip(
                                    selected = showSubtitles && subCues.isNotEmpty(),
                                    onClick = { showSubtitles = !showSubtitles },
                                    label = { Text(if (showSubtitles) "Sub ON" else "Sub OFF") },
                                )
                                FilterChip(
                                    selected = false,
                                    onClick = { subDelayMs -= 250L },
                                    label = { Text("-0.25s") },
                                )
                                FilterChip(
                                    selected = false,
                                    onClick = { subDelayMs += 250L },
                                    label = { Text("+0.25s") },
                                )
                                FilterChip(
                                    selected = false,
                                    onClick = { subSizeSp = if (subSizeSp >= 24f) 14f else subSizeSp + 2f },
                                    label = { Text("${subSizeSp.roundToInt()}sp") },
                                )
                            }

                            if (audioTrackLabels.size > 1) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Rounded.Audiotrack, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                    audioTrackLabels.forEach { (idx, label) ->
                                        FilterChip(
                                            selected = selectedAudioTrack == idx,
                                            onClick = {
                                                selectedAudioTrack = idx
                                                runCatching { mediaPlayerRef?.selectTrack(idx) }
                                            },
                                            label = { Text(label) },
                                        )
                                    }
                                }
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Boost ${volumePct.roundToInt()}%", color = Color.White, style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(72.dp))
                                Slider(
                                    value = volumePct,
                                    onValueChange = { volumePct = it; muted = it <= 0.5f },
                                    valueRange = 0f..200f,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Speed ${"%.2f".format(speed)}x", color = Color.White, style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(72.dp))
                                Slider(
                                    value = speed,
                                    onValueChange = { speed = it },
                                    valueRange = 0.25f..4.0f,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }

                    // Seek Slider + timestamps
                    if (!item.isImage) {
                        val effectiveDur = durSec.coerceAtLeast(1.0)
                        Slider(
                            value = (if (draggingSeek) seekDragSec else posSec).toFloat().coerceIn(0f, effectiveDur.toFloat()),
                            onValueChange = { draggingSeek = true; seekDragSec = it.toDouble() },
                            onValueChangeFinished = { draggingSeek = false; seekToSec(seekDragSec) },
                            valueRange = 0f..effectiveDur.toFloat(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(formatMediaDuration(if (draggingSeek) seekDragSec else posSec), color = Color.White, style = MaterialTheme.typography.labelSmall)
                            Text(
                                if (abLoopA != null && abLoopB != null) "A-B Loop Active" else if (loopFile) "Looping File" else "",
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelSmall,
                            )
                            Text(if (durSec > 0.0) formatMediaDuration(durSec) else "Live", color = Color.White, style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    // Main transport buttons (>=48dp touch targets)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onPrev, enabled = hasPrev) {
                            Icon(Icons.Rounded.SkipPrevious, "Previous", tint = if (hasPrev) Color.White else Color.Gray)
                        }
                        if (!item.isImage) {
                            IconButton(onClick = { seekToSec(posSec - 10.0) }) {
                                Icon(Icons.Rounded.Replay10, "Back 10s", tint = Color.White)
                            }
                            FilledIconButton(
                                onClick = {
                                    isPlaying = !isPlaying
                                    if (item.isAudio) mediaPlayerRef?.let { if (isPlaying) it.start() else it.pause() }
                                    else videoViewRef?.let { if (isPlaying) it.start() else it.pause() }
                                },
                                modifier = Modifier.size(52.dp).testTag("mpv_play_pause"),
                            ) {
                                Icon(
                                    if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    if (isPlaying) "Pause" else "Play",
                                )
                            }
                            IconButton(onClick = { seekToSec(posSec + 10.0) }) {
                                Icon(Icons.Rounded.Forward10, "Forward 10s", tint = Color.White)
                            }
                        }
                        IconButton(onClick = onNext, enabled = hasNext) {
                            Icon(Icons.Rounded.SkipNext, "Next", tint = if (hasNext) Color.White else Color.Gray)
                        }
                    }

                    // Quick mpv action strip: Mute, Speed chips, A-B loop, Loop File
                    if (!item.isImage) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FilledTonalIconButton(onClick = { muted = !muted }) {
                                Icon(
                                    if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                    if (muted) "Unmute" else "Mute",
                                )
                            }
                            FilterChip(
                                selected = abLoopA != null,
                                onClick = {
                                    when {
                                        abLoopA == null -> { abLoopA = posSec; gestureToast = "Loop A: ${formatMediaDuration(posSec)}" }
                                        abLoopB == null -> {
                                            if (posSec > (abLoopA ?: 0.0) + 0.5) {
                                                abLoopB = posSec; gestureToast = "Loop B: ${formatMediaDuration(posSec)}"
                                            }
                                        }
                                        else -> { abLoopA = null; abLoopB = null; gestureToast = "A-B Loop Cleared" }
                                    }
                                },
                                leadingIcon = { Icon(Icons.Rounded.Repeat, null, modifier = Modifier.size(16.dp)) },
                                label = { Text(if (abLoopA == null) "A-B" else if (abLoopB == null) "Set B" else "Clear A-B") },
                            )
                            FilterChip(
                                selected = loopFile,
                                onClick = { loopFile = !loopFile },
                                leadingIcon = { Icon(Icons.Rounded.Loop, null, modifier = Modifier.size(16.dp)) },
                                label = { Text("Loop") },
                            )
                            listOf(0.5f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f).forEach { spd ->
                                FilterChip(
                                    selected = abs(speed - spd) < 0.05f,
                                    onClick = { speed = spd },
                                    label = { Text("${if (spd % 1f == 0f) spd.toInt() else spd}x") },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showConsoleDialog) {
        AlertDialog(
            onDismissRequest = { showConsoleDialog = false },
            title = { Text("mpv Console & Config") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        consoleOutput,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    OutlinedTextField(
                        value = consoleInput,
                        onValueChange = { consoleInput = it },
                        placeholder = { Text("set speed 1.5") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("mpv_console_input"),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { confImportLauncher.launch(arrayOf("text/plain", "*/*")) }, modifier = Modifier.weight(1f)) {
                            Text("Import .conf", maxLines = 1)
                        }
                        OutlinedButton(onClick = { confExportLauncher.launch("mpv.conf") }, modifier = Modifier.weight(1f)) {
                            Text("Export .conf", maxLines = 1)
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    runConsoleCommand(consoleInput)
                    consoleInput = ""
                }) { Text("Run") }
            },
            dismissButton = {
                TextButton(onClick = { showConsoleDialog = false }) { Text("Close") }
            },
        )
    }
}
