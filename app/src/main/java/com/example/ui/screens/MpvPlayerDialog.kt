package com.example.ui.screens

import android.media.MediaPlayer
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Build
import android.view.SurfaceHolder
import android.view.SurfaceView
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
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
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
import com.example.player.MpvNativeEngine
import com.example.security.AppSecurityManager
import com.example.util.SubtitleCue
import com.example.util.SubtitleParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class MpvAspect(val label: String, val mpvRatio: String, val scaleX: Float, val scaleY: Float) {
    FIT("Fit", "-1", 1f, 1f),
    FILL("Zoom", "-1", 1.25f, 1.25f),
    WIDE_16_9("16:9", "16:9", 1.15f, 0.96f),
    STD_4_3("4:3", "4:3", 0.85f, 1.0f),
    CINEMA("2.35:1", "2.35:1", 1.33f, 0.9f),
    STRETCH("Stretch", "16:9", 1.2f, 1.0f),
}

private val EQ_PRESETS = listOf("Normal", "Flat", "Bass", "Cinema", "Music", "Voice", "Rock")

/**
 * Built-in **native `libmpv`** AMOLED black media player (`dev.jdtech.mpv:libmpv:1.1.0`).
 *
 * - Plays MKV, MP4, WebM, AVI, FLV, TS, HLS, DASH, FLAC, Opus, AAC, MP3, OGG, and photos
 * - Hardware-accelerated `vo=gpu` + `hwdec=mediacodec` surface output
 * - Speed 0.25x..4.0x, Volume 0..200%, A-B Loop, Loop File, Audio tracks, Aspect, Rotate, Flip
 * - External & embedded SRT / VTT / ASS subtitles with delay & font size
 * - Real `mpv` command console (`MPVLib.command`) + `mpv.conf` import/export
 * - One-tap Cast handoff and **External Player** button (`is.xyz.mpv` or system chooser)
 * - Cleanly falls back to Android `MediaPlayer`/`VideoView` if native `libmpv` fails to load
 */
private val MPV_WHITESPACE_REGEX = Regex("\\s+")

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
    onMessage: (String) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Try real native libmpv for audio/video items (recreate when switching video <-> audio <-> image)
    val mpvEngine = remember(item.isImage, item.isAudio) {
        if (item.isImage) null else MpvNativeEngine(context)
    }
    var useNativeMpv by remember(mpvEngine) {
        mutableStateOf(
            if (mpvEngine == null) false else mpvEngine.init(audioOnly = item.isAudio)
        )
    }
    var nativeSurfaceReady by remember(item.id, mpvEngine) { mutableStateOf(false) }

    var isPlaying by remember(item.id) { mutableStateOf(true) }
    var posSec by remember(item.id) { mutableDoubleStateOf(item.positionSec.coerceAtLeast(0.0)) }
    var durSec by remember(item.id) { mutableDoubleStateOf(item.durationSec.coerceAtLeast(0.0)) }
    var draggingSeek by remember { mutableStateOf(false) }
    var seekDragSec by remember(item.id) { mutableDoubleStateOf(posSec) }

    var speed by remember { mutableFloatStateOf(1f) }
    var volumePct by remember { mutableFloatStateOf(100f) }
    var muted by remember { mutableStateOf(false) }
    var brightnessDim by remember { mutableFloatStateOf(0f) }
    var aspectMode by remember { mutableStateOf(MpvAspect.FIT) }
    var rotationDeg by remember { mutableFloatStateOf(0f) }
    var flipH by remember { mutableStateOf(false) }
    var loopFile by remember { mutableStateOf(false) }
    var abLoopA by remember(item.id) { mutableStateOf<Double?>(null) }
    var abLoopB by remember(item.id) { mutableStateOf<Double?>(null) }
    var eqPresetIndex by remember { mutableIntStateOf(0) }

    var subCues by remember(item.id) { mutableStateOf<List<SubtitleCue>>(emptyList()) }
    var subDelayMs by remember { mutableLongStateOf(0L) }
    var subSizeSp by remember { mutableFloatStateOf(16f) }
    var showSubtitles by remember { mutableStateOf(true) }

    var audioTrackLabels by remember(item.id) { mutableStateOf<List<Pair<Int, String>>>(emptyList()) }
    var selectedAudioTrack by remember(item.id) { mutableIntStateOf(-1) }
    var showControls by remember { mutableStateOf(true) }
    var showStatsOsd by remember { mutableStateOf(false) }
    var showPanel by remember { mutableStateOf(false) }
    var showConsoleDialog by remember { mutableStateOf(false) }
    var consoleOutput by remember {
        mutableStateOf(
            if (useNativeMpv) "libmpv active • commands execute directly (e.g. set speed 1.5, seek +30, cycle pause, ab-loop)"
            else "Fallback player active • try: set speed 1.5, seek +30, ab-loop, set volume 150, stats, reset"
        )
    }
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
        scope.launch {
            runCatching {
                val (raw, parsed, tempSubPath) = withContext(Dispatchers.IO) {
                    val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val cues = SubtitleParser.parse(text)
                    val path = if (useNativeMpv) {
                        val subDir = java.io.File(context.cacheDir, "subs").apply { mkdirs() }
                        val ext = when {
                            text.contains("[Script Info]", ignoreCase = true) -> "ass"
                            text.trimStart().startsWith("WEBVTT", ignoreCase = true) -> "vtt"
                            else -> "srt"
                        }
                        val tempSub = java.io.File(subDir, "picked_sub.$ext")
                        tempSub.writeText(text, Charsets.UTF_8)
                        tempSub.absolutePath
                    } else null
                    Triple(text, cues, path)
                }
                subCues = parsed
                showSubtitles = true
                if (useNativeMpv && tempSubPath != null) {
                    mpvEngine?.addSubtitle(tempSubPath)
                }
                gestureToast = "Loaded ${parsed.size} subtitle lines (${raw.length} chars)"
            }.onFailure {
                gestureToast = "Subtitle load failed: ${it.message}"
            }
        }
    }

    val confImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                }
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
                    if (useNativeMpv) {
                        mpvEngine?.setPropertyString(k, v)
                    }
                }
                consoleOutput = "Applied mpv.conf"
            }.onFailure {
                consoleOutput = "Failed to read mpv.conf: ${it.message}"
            }
        }
    }

    fun buildMpvConf(): String = buildString {
        appendLine("# RC mpv configuration")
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
        val confText = buildMpvConf()
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(confText.toByteArray(Charsets.UTF_8))
                    }
                }
                consoleOutput = "Exported mpv.conf"
            }.onFailure {
                consoleOutput = "Failed to export mpv.conf: ${it.message}"
            }
        }
    }

    fun applyAndroidAudioEffects(mp: MediaPlayer?) {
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

    fun applyAndroidSpeed(mp: MediaPlayer?) {
        if (mp != null && isPlaying) {
            runCatching {
                mp.playbackParams = mp.playbackParams.setSpeed(speed.coerceIn(0.25f, 4.0f))
            }
        }
    }

    fun seekToSec(target: Double) {
        val clamped = if (durSec > 0.0) target.coerceIn(0.0, durSec) else target.coerceAtLeast(0.0)
        posSec = clamped
        when {
            useNativeMpv && mpvEngine != null -> mpvEngine.seekAbsolute(clamped)
            item.isAudio -> runCatching { mediaPlayerRef?.seekTo((clamped * 1000.0).toInt()) }
            else -> runCatching { videoViewRef?.seekTo((clamped * 1000.0).toInt()) }
        }
    }

    fun togglePlayPause() {
        isPlaying = !isPlaying
        when {
            useNativeMpv && mpvEngine != null -> mpvEngine.setPaused(!isPlaying)
            item.isAudio -> runCatching { mediaPlayerRef?.let { if (isPlaying) it.start() else it.pause() } }
            else -> runCatching { videoViewRef?.let { if (isPlaying) it.start() else it.pause() } }
        }
    }

    fun runConsoleCommand(raw: String) {
        val cmd = raw.trim()
        if (cmd.isEmpty()) return
        val tokens = cmd.split(MPV_WHITESPACE_REGEX)
        when (tokens[0].lowercase()) {
            "cycle" -> when (tokens.getOrNull(1)?.lowercase()) {
                "pause" -> {
                    togglePlayPause()
                    consoleOutput = if (isPlaying) "Resumed" else "Paused"
                }
                "sub" -> {
                    showSubtitles = !showSubtitles
                    if (useNativeMpv) mpvEngine?.setSubVisibility(showSubtitles)
                    consoleOutput = "Subtitles: ${if (showSubtitles) "ON" else "OFF"}"
                }
                "mute" -> {
                    muted = !muted
                    if (useNativeMpv) mpvEngine?.setMuted(muted)
                    consoleOutput = "Muted: $muted"
                }
                else -> {
                    if (useNativeMpv) {
                        mpvEngine?.command(*tokens.toTypedArray())
                        consoleOutput = "Sent to libmpv: $cmd"
                    } else {
                        consoleOutput = "Unknown cycle target"
                    }
                }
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
                    else -> {
                        if (useNativeMpv && tokens.size >= 3) {
                            mpvEngine?.setPropertyString(tokens[1], tokens.drop(2).joinToString(" "))
                            consoleOutput = "libmpv set ${tokens[1]}"
                        } else {
                            consoleOutput = "Keys: speed, volume, sub-delay, rotate, brightness"
                        }
                    }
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
            else -> {
                if (useNativeMpv) {
                    mpvEngine?.command(*tokens.toTypedArray())
                    consoleOutput = "Executed on libmpv: $cmd"
                } else {
                    consoleOutput = "Commands: cycle pause|sub|mute, seek ±s, set speed|volume|sub-delay|rotate, ab-loop, stats, reset, quit"
                }
            }
        }
    }

    // Load file into native libmpv when item changes (after surface attaches for video)
    LaunchedEffect(item.id, useNativeMpv, nativeSurfaceReady, blockedByI2pOnly) {
        if (!useNativeMpv || mpvEngine == null || blockedByI2pOnly) return@LaunchedEffect
        if (!item.isAudio && !nativeSurfaceReady) return@LaunchedEffect
        errorMsg = null
        mpvEngine.loadFile(
            uriOrUrl = item.uriOrUrl,
            startSec = item.positionSec.takeIf { it > 2.0 },
        )
        mpvEngine.setPaused(false)
        mpvEngine.setSpeed(speed.toDouble())
        mpvEngine.setVolume(volumePct.toDouble())
        mpvEngine.setMuted(muted)
        mpvEngine.setLoopFile(loopFile)
        isPlaying = true
    }

    // Sync runtime properties to libmpv
    LaunchedEffect(speed, volumePct, muted, loopFile, abLoopA, abLoopB, rotationDeg, aspectMode, subDelayMs, subSizeSp, showSubtitles, eqPresetIndex, useNativeMpv) {
        if (useNativeMpv && mpvEngine != null) {
            mpvEngine.setSpeed(speed.toDouble())
            mpvEngine.setVolume(volumePct.toDouble())
            mpvEngine.setMuted(muted)
            mpvEngine.setLoopFile(loopFile)
            mpvEngine.setAbLoop(abLoopA, abLoopB)
            mpvEngine.setRotation(rotationDeg.roundToInt())
            mpvEngine.setAspectOverride(aspectMode.mpvRatio)
            mpvEngine.setSubDelaySeconds(subDelayMs / 1000.0)
            mpvEngine.setSubFontSize((subSizeSp * 3).roundToInt())
            mpvEngine.setSubVisibility(showSubtitles)
        } else {
            applyAndroidAudioEffects(mediaPlayerRef)
            applyAndroidSpeed(mediaPlayerRef)
            runCatching { mediaPlayerRef?.isLooping = loopFile }
        }
    }

    var controlsTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(showControls, isPlaying, showPanel, draggingSeek, controlsTick) {
        if (showControls && isPlaying && !showPanel && !draggingSeek && !item.isImage) {
            delay(3500L)
            showControls = false
        }
    }

    LaunchedEffect(gestureToast) {
        if (gestureToast != null) {
            delay(1300)
            gestureToast = null
        }
    }

    // Position / duration / track polling
    LaunchedEffect(item.id, isPlaying, useNativeMpv) {
        if (item.isImage || blockedByI2pOnly) return@LaunchedEffect
        var lastSaveMs = 0L
        var trackPolled = false
        var eofHandled = false
        while (true) {
            delay(250)
            if (useNativeMpv && mpvEngine != null) {
                val cur = mpvEngine.getPositionSec()
                val dur = mpvEngine.getDurationSec()
                if (!draggingSeek && cur > 0.0) posSec = cur
                if (dur > 0.0) durSec = dur
                if (!trackPolled && dur > 0.0) {
                    val tracks = mpvEngine.getAudioTracks()
                    if (tracks.isNotEmpty()) {
                        audioTrackLabels = tracks
                        trackPolled = true
                    }
                }
                if (!loopFile && !eofHandled && mpvEngine.getEofReached() && dur > 1.0 && posSec >= dur - 0.5) {
                    eofHandled = true
                    isPlaying = false
                    if (hasNext) onNext()
                }
            } else {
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

                val a = abLoopA
                val b = abLoopB
                if (a != null && b != null && b > a && posSec >= b) {
                    seekToSec(a)
                }
            }

            val now = System.currentTimeMillis()
            if (now - lastSaveMs >= 3000L && posSec > 1.0) {
                lastSaveMs = now
                onSaveProgress(item.id, posSec, durSec)
            }
        }
    }

    val latestItem by androidx.compose.runtime.rememberUpdatedState(item)
    val latestPosSec by androidx.compose.runtime.rememberUpdatedState(posSec)
    val latestDurSec by androidx.compose.runtime.rememberUpdatedState(durSec)
    val latestOnSaveProgress by androidx.compose.runtime.rememberUpdatedState(onSaveProgress)

    DisposableEffect(mpvEngine) {
        onDispose {
            mpvEngine?.destroy()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (!latestItem.isImage && latestPosSec > 1.0) {
                latestOnSaveProgress(latestItem.id, latestPosSec, latestDurSec)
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
        onDismissRequest = {
            when {
                showConsoleDialog -> showConsoleDialog = false
                showPanel -> showPanel = false
                showStatsOsd -> showStatsOsd = false
                else -> onDismiss()
            }
        },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            val isLandscape = maxWidth > maxHeight
            val panelHeight = (maxHeight * 0.40f).coerceIn(120.dp, 220.dp)
            val sidePanelWidth = (maxWidth * 0.42f).coerceIn(260.dp, 340.dp)
            if (blockedByI2pOnly) {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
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
                return@BoxWithConstraints
            }

            // 1. Media Surface + Touch Gestures
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(item.id, durSec) {
                        detectTapGestures(
                            onTap = {
                                showControls = !showControls
                                if (showControls) controlsTick++
                            },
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
                                        togglePlayPause()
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
                        if (!useNativeMpv) {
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
                                        applyAndroidAudioEffects(ready)
                                        applyAndroidSpeed(ready)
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

                    useNativeMpv && mpvEngine != null -> {
                        AndroidView(
                            factory = { ctx ->
                                SurfaceView(ctx).apply {
                                    holder.addCallback(object : SurfaceHolder.Callback {
                                        override fun surfaceCreated(holder: SurfaceHolder) {
                                            mpvEngine.attachSurface(holder.surface)
                                            nativeSurfaceReady = true
                                        }

                                        override fun surfaceChanged(
                                            holder: SurfaceHolder,
                                            format: Int,
                                            width: Int,
                                            height: Int,
                                        ) {
                                            mpvEngine.setSurfaceSize(width, height)
                                        }

                                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                                            nativeSurfaceReady = false
                                            mpvEngine.detachSurface()
                                        }
                                    })
                                }
                            },
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = if (flipH) -1f else 1f
                                },
                        )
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
                                        applyAndroidAudioEffects(mp)
                                        applyAndroidSpeed(mp)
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
                                        errorMsg = "Playback error ($w/$e). Try External Player or Cast."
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

                if (brightnessDim > 0.01f) {
                    Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = brightnessDim)))
                }

                if (showSubtitles && subCues.isNotEmpty() && !useNativeMpv) {
                    val activeCue = SubtitleParser.cueAt(subCues, (posSec * 1000.0).toLong(), subDelayMs)
                    if (!activeCue.isNullOrBlank()) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.72f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(
                                    bottom = if (showControls) (if (isLandscape) 88.dp else 108.dp) else 20.dp,
                                    start = 20.dp,
                                    end = if (isLandscape && showPanel) sidePanelWidth + 12.dp else 20.dp,
                                ),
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
                                appendLine(if (useNativeMpv) "Engine: libmpv (native arm64-v8a)" else "Engine: Android fallback")
                                appendLine("File: ${item.title}")
                                if (useNativeMpv && mpvEngine != null) {
                                    appendLine("Video: ${mpvEngine.getVideoCodec().ifBlank { "-" }} • ${mpvEngine.getVideoDimensions()}")
                                    appendLine("Audio: ${mpvEngine.getAudioCodec().ifBlank { "-" }}")
                                }
                                appendLine("Time: ${formatMediaDuration(posSec)} / ${formatMediaDuration(durSec)}")
                                appendLine("Speed: ${"%.2f".format(speed)}x  Vol: ${volumePct.roundToInt()}%")
                                appendLine("Aspect: ${aspectMode.label}  Rot: ${rotationDeg.roundToInt()}°  Flip: $flipH")
                                append("A-B: ${abLoopA?.let { formatMediaDuration(it) } ?: "-"} → ${abLoopB?.let { formatMediaDuration(it) } ?: "-"}")
                            },
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }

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

            // 2. Slim Gradient Top Bar Overlay
            AnimatedVisibility(
                visible = showControls,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Black.copy(alpha = 0.85f), Color.Transparent),
                            ),
                        )
                        .padding(horizontal = 4.dp, vertical = 2.dp),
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
                            text = (if (useNativeMpv) "mpv • " else "Android • ") + item.subtitleLabel,
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(
                        onClick = { controlsTick++; showStatsOsd = !showStatsOsd },
                        modifier = Modifier.testTag("mpv_stats_button"),
                    ) {
                        Icon(
                            Icons.Rounded.Info,
                            contentDescription = "Stats OSD",
                            tint = if (showStatsOsd) MaterialTheme.colorScheme.primary else Color.White,
                        )
                    }
                    IconButton(
                        onClick = { controlsTick++; showConsoleDialog = true },
                        modifier = Modifier.testTag("mpv_console_button"),
                    ) {
                        Icon(Icons.Rounded.Terminal, contentDescription = "mpv console", tint = Color.White)
                    }
                    IconButton(
                        onClick = { controlsTick++; showPanel = !showPanel },
                        modifier = Modifier.testTag("mpv_panel_button"),
                    ) {
                        Icon(
                            Icons.Rounded.Tune,
                            contentDescription = "Audio, Video & Subtitle Controls",
                            tint = if (showPanel) MaterialTheme.colorScheme.primary else Color.White,
                        )
                    }
                    if (canCast) {
                        IconButton(
                            onClick = { onCastItem(item, posSec) },
                            modifier = Modifier.testTag("mpv_cast_button"),
                        ) {
                            Icon(Icons.Rounded.Cast, contentDescription = "Cast media", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            // 3. Center Floating Playback Controls (keeps bottom bar ultra-slim and video visible!)
            AnimatedVisibility(
                visible = showControls && !(isLandscape && showPanel),
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(if (isLandscape) 18.dp else 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.48f),
                    ) {
                        IconButton(
                            onClick = { controlsTick++; onPrev() },
                            enabled = hasPrev,
                        ) {
                            Icon(Icons.Rounded.SkipPrevious, "Previous", tint = if (hasPrev) Color.White else Color.Gray)
                        }
                    }
                    if (!item.isImage) {
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.48f),
                        ) {
                            IconButton(onClick = { controlsTick++; seekToSec(posSec - 10.0) }) {
                                Icon(Icons.Rounded.Replay10, "Back 10s", tint = Color.White)
                            }
                        }
                        FilledIconButton(
                            onClick = { controlsTick++; togglePlayPause() },
                            modifier = Modifier.size(56.dp).testTag("mpv_play_pause"),
                        ) {
                            Icon(
                                if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                if (isPlaying) "Pause" else "Play",
                                modifier = Modifier.size(30.dp),
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.48f),
                        ) {
                            IconButton(onClick = { controlsTick++; seekToSec(posSec + 10.0) }) {
                                Icon(Icons.Rounded.Forward10, "Forward 10s", tint = Color.White)
                            }
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.48f),
                    ) {
                        IconButton(
                            onClick = { controlsTick++; onNext() },
                            enabled = hasNext,
                        ) {
                            Icon(Icons.Rounded.SkipNext, "Next", tint = if (hasNext) Color.White else Color.Gray)
                        }
                    }
                }
            }

            // Shared Tune Panel Content (renders as a sleek right side sheet in landscape, bottom sheet in portrait)
            val tunePanelContent: @Composable () -> Unit = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Player Settings", style = MaterialTheme.typography.titleSmall, color = Color.White)
                        TextButton(onClick = {
                            speed = 1f; volumePct = 100f; muted = false; brightnessDim = 0f
                            aspectMode = MpvAspect.FIT; rotationDeg = 0f; flipH = false; eqPresetIndex = 0
                            subDelayMs = 0L; abLoopA = null; abLoopB = null; loopFile = false
                        }) { Text("Reset") }
                    }
                    OutlinedButton(
                        onClick = {
                            val mime = if (item.isAudio) "audio/*" else if (item.isImage) "image/*" else "video/*"
                            if (!launchExternalMpv(context, item.uriOrUrl, item.title, mime, fallbackToChooser = true)) {
                                onMessage("No external media player found.")
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("mpv_external_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Open in External Player")
                    }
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
                    if (!useNativeMpv) {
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
                            selected = showSubtitles,
                            onClick = { showSubtitles = !showSubtitles },
                            label = { Text(if (showSubtitles) "Sub ON" else "Sub OFF") },
                        )
                        FilterChip(selected = false, onClick = { subDelayMs -= 250L }, label = { Text("-0.25s") })
                        FilterChip(selected = false, onClick = { subDelayMs += 250L }, label = { Text("+0.25s") })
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
                                        if (useNativeMpv) mpvEngine?.setAudioTrack(idx)
                                        else runCatching { mediaPlayerRef?.selectTrack(idx) }
                                    },
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Boost ${volumePct.roundToInt()}%", color = Color.White, style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(74.dp))
                        Slider(
                            value = volumePct,
                            onValueChange = { volumePct = it; muted = it <= 0.5f },
                            valueRange = 0f..200f,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Speed ${"%.2f".format(speed)}x", color = Color.White, style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(74.dp))
                        Slider(
                            value = speed,
                            onValueChange = { speed = it },
                            valueRange = 0.25f..4.0f,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // 4. Landscape Right-Hand Settings Drawer (never overlaps video center or seekbar!)
            if (isLandscape) {
                AnimatedVisibility(
                    visible = showControls && showPanel,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 52.dp, bottom = if (item.isImage) 0.dp else 80.dp)
                        .width(sidePanelWidth),
                ) {
                    Surface(
                        color = Color(0xEC101010),
                        shape = RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        tunePanelContent()
                    }
                }
            }

            // 5. Ultra-Slim Bottom Seekbar & Compact Quick Chips
            AnimatedVisibility(
                visible = showControls,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.90f)),
                            ),
                        )
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (!isLandscape && showPanel) {
                        Surface(
                            color = Color(0xEC101010),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().height(panelHeight),
                        ) {
                            tunePanelContent()
                        }
                    }

                    if (!item.isImage) {
                        val effectiveDur = durSec.coerceAtLeast(1.0)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = formatMediaDuration(if (draggingSeek) seekDragSec else posSec),
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                            )
                            Slider(
                                value = (if (draggingSeek) seekDragSec else posSec).toFloat().coerceIn(0f, effectiveDur.toFloat()),
                                onValueChange = { controlsTick++; draggingSeek = true; seekDragSec = it.toDouble() },
                                onValueChangeFinished = { draggingSeek = false; seekToSec(seekDragSec) },
                                valueRange = 0f..effectiveDur.toFloat(),
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = if (durSec > 0.0) formatMediaDuration(durSec) else "Live",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FilledTonalIconButton(onClick = { controlsTick++; muted = !muted }) {
                                Icon(
                                    if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                    if (muted) "Unmute" else "Mute",
                                )
                            }
                            FilterChip(
                                selected = abs(speed - 1f) > 0.05f,
                                onClick = {
                                    controlsTick++
                                    val steps = listOf(0.5f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f)
                                    val nextIdx = (steps.indexOfFirst { abs(it - speed) < 0.08f } + 1) % steps.size
                                    speed = steps[nextIdx]
                                    gestureToast = "Speed ${if (speed % 1f == 0f) speed.toInt() else speed}x"
                                },
                                label = { Text("${if (speed % 1f == 0f) speed.toInt() else "%.2g".format(speed)}x") },
                            )
                            FilterChip(
                                selected = abLoopA != null,
                                onClick = {
                                    controlsTick++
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
                                onClick = { controlsTick++; loopFile = !loopFile },
                                leadingIcon = { Icon(Icons.Rounded.Loop, null, modifier = Modifier.size(16.dp)) },
                                label = { Text("Loop") },
                            )
                            FilterChip(
                                selected = aspectMode != MpvAspect.FIT,
                                onClick = {
                                    controlsTick++
                                    val all = MpvAspect.entries
                                    aspectMode = all[(all.indexOf(aspectMode) + 1) % all.size]
                                    gestureToast = "Aspect: ${aspectMode.label}"
                                },
                                leadingIcon = { Icon(Icons.Rounded.AspectRatio, null, modifier = Modifier.size(16.dp)) },
                                label = { Text(aspectMode.label) },
                            )
                            FilterChip(
                                selected = showSubtitles && subCues.isNotEmpty(),
                                onClick = { controlsTick++; showSubtitles = !showSubtitles },
                                leadingIcon = { Icon(Icons.Rounded.Subtitles, null, modifier = Modifier.size(16.dp)) },
                                label = { Text(if (showSubtitles) "Sub" else "Sub Off") },
                            )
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
