package com.example.player

import android.content.Context
import android.net.Uri
import android.os.Build
import android.view.Surface
import dev.jdtech.mpv.MPVLib
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Thread-safe instance lifecycle wrapper around real native `libmpv` (`dev.jdtech.mpv:libmpv:1.1.0`).
 *
 * Uses the instance-based `MPVLib.create(context)` API so multiple players do not collide.
 * Gates initialization on API 26+ (per `libmpv` AAR requirement) and gracefully reports
 * [isAvailable] = false on API 24/25 or JVM unit tests so callers fall back cleanly to
 * Android `MediaPlayer`/`VideoView`.
 */
class MpvNativeEngine(private val context: Context) {

    private val initialized = AtomicBoolean(false)
    private val destroyed = AtomicBoolean(false)
    private val lock = Any()

    @Volatile
    private var mpv: MPVLib? = null

    var isAvailable: Boolean = false
        private set

    var lastError: String? = null
        private set

    fun init(
        vo: String = "gpu",
        hwdec: String = "mediacodec",
        audioOnly: Boolean = false,
    ): Boolean {
        if (destroyed.get()) return false
        if (initialized.get()) return isAvailable
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            initialized.set(true)
            isAvailable = false
            lastError = "Native libmpv requires Android 8.0+"
            return false
        }
        synchronized(lock) {
            if (initialized.get()) return isAvailable
            var created: MPVLib? = null
            return try {
                val instance = MPVLib.create(context.applicationContext)
                    ?: run {
                        initialized.set(true)
                        isAvailable = false
                        lastError = "libmpv failed to create instance"
                        return false
                    }
                created = instance
                instance.setOptionString("config", "no")
                instance.setOptionString("terminal", "no")
                instance.setOptionString("msg-level", "all=warn")
                instance.setOptionString("profile", "fast")
                if (audioOnly) {
                    instance.setOptionString("vid", "no")
                    instance.setOptionString("vo", "null")
                } else {
                    instance.setOptionString("vo", vo)
                    instance.setOptionString("gpu-context", "android")
                    instance.setOptionString("hwdec", hwdec)
                    instance.setOptionString("hwdec-codecs", "all")
                    instance.setOptionString("opengl-es", "yes")
                    instance.setOptionString("force-window", "yes")
                }
                instance.setOptionString("ao", "audiotrack,opensles")
                instance.setOptionString("keep-open", "yes")
                instance.setOptionString("ytdl", "no")
                instance.setOptionString("sub-auto", "fuzzy")
                instance.setOptionString("volume-max", "200")
                instance.setOptionString("cache", "yes")
                instance.setOptionString("demuxer-max-bytes", "67108864")
                instance.setOptionString("demuxer-max-back-bytes", "33554432")
                instance.setOptionString("tls-verify", "yes")
                instance.init()
                mpv = instance
                initialized.set(true)
                isAvailable = true
                lastError = null
                true
            } catch (t: Throwable) {
                created?.let { runCatching { it.destroy() } }
                initialized.set(true)
                isAvailable = false
                mpv = null
                lastError = t.message ?: t.javaClass.simpleName
                false
            }
        }
    }

    fun attachSurface(surface: Surface) {
        if (!isAvailable || destroyed.get()) return
        synchronized(lock) {
            val instance = mpv ?: return
            runCatching {
                instance.attachSurface(surface)
                instance.setPropertyString("force-window", "yes")
            }.onFailure { lastError = it.message }
        }
    }

    fun setSurfaceSize(width: Int, height: Int) {
        if (!isAvailable || destroyed.get() || width <= 0 || height <= 0) return
        setPropertyString("android-surface-size", "${width}x${height}")
    }

    fun detachSurface() {
        if (!isAvailable) return
        synchronized(lock) {
            val instance = mpv ?: return
            runCatching { instance.detachSurface() }
        }
    }

    fun loadFile(uriOrUrl: String, startSec: Double? = null) {
        if (!isAvailable || destroyed.get() || uriOrUrl.isBlank()) return
        if (startSec != null && startSec > 1.0) {
            setPropertyString("start", startSec.toString())
        } else {
            setPropertyString("start", "none")
        }
        val (target, detachedFd) = resolvePlayableTarget(uriOrUrl)
        val dispatched = commandWithResult("loadfile", target, "replace")
        if (!dispatched && detachedFd != null) {
            runCatching { android.os.ParcelFileDescriptor.adoptFd(detachedFd).close() }
        }
    }

    private fun resolvePlayableTarget(uriOrUrl: String): Pair<String, Int?> {
        if (!uriOrUrl.startsWith("content://", ignoreCase = true)) return uriOrUrl to null
        return runCatching {
            val pfd = context.contentResolver.openFileDescriptor(Uri.parse(uriOrUrl), "r")
                ?: return uriOrUrl to null
            val fd = try {
                pfd.detachFd()
            } catch (t: Throwable) {
                runCatching { pfd.close() }
                throw t
            }
            "fdclose://$fd" to fd
        }.getOrElse {
            lastError = it.message
            uriOrUrl to null
        }
    }

    private fun commandWithResult(vararg args: String): Boolean {
        if (!isAvailable || destroyed.get() || args.isEmpty()) return false
        return synchronized(lock) {
            val instance = mpv ?: return@synchronized false
            runCatching {
                instance.command(Array(args.size) { args[it] })
                true
            }.getOrElse {
                lastError = it.message
                false
            }
        }
    }

    fun command(vararg args: String) {
        if (!isAvailable || destroyed.get() || args.isEmpty()) return
        synchronized(lock) {
            val instance = mpv ?: return
            runCatching { instance.command(Array(args.size) { args[it] }) }
                .onFailure { lastError = it.message }
        }
    }

    fun setPaused(paused: Boolean) {
        setPropertyBoolean("pause", paused)
    }

    fun isPaused(): Boolean = getPropertyBoolean("pause") ?: false

    fun seekAbsolute(seconds: Double) {
        command("seek", seconds.coerceAtLeast(0.0).toString(), "absolute")
    }

    fun seekRelative(seconds: Double) {
        command("seek", seconds.toString(), "relative")
    }

    fun setSpeed(speed: Double) {
        setPropertyDouble("speed", speed.coerceIn(0.25, 4.0))
    }

    fun setVolume(percent: Double) {
        setPropertyDouble("volume", percent.coerceIn(0.0, 200.0))
    }

    fun setMuted(muted: Boolean) {
        setPropertyBoolean("mute", muted)
    }

    fun setLoopFile(loop: Boolean) {
        setPropertyString("loop-file", if (loop) "inf" else "no")
    }

    fun setAbLoop(aSec: Double?, bSec: Double?) {
        setPropertyString("ab-loop-a", aSec?.let { String.format(Locale.US, "%.3f", it) } ?: "no")
        setPropertyString("ab-loop-b", bSec?.let { String.format(Locale.US, "%.3f", it) } ?: "no")
    }

    fun setRotation(degrees: Int) {
        val norm = ((degrees % 360) + 360) % 360
        setPropertyString("video-rotate", norm.toString())
    }

    fun setAspectOverride(ratio: String) {
        setPropertyString("video-aspect-override", ratio)
    }

    fun setSubDelaySeconds(delaySec: Double) {
        setPropertyDouble("sub-delay", delaySec)
    }

    fun setSubFontSize(sizePx: Int) {
        setPropertyString("sub-font-size", sizePx.coerceIn(18, 120).toString())
    }

    fun setSubVisibility(visible: Boolean) {
        setPropertyBoolean("sub-visibility", visible)
    }

    fun addSubtitle(uriOrPath: String) {
        if (uriOrPath.isBlank()) return
        val (target, detachedFd) = resolvePlayableTarget(uriOrPath)
        val dispatched = commandWithResult("sub-add", target, "select")
        if (!dispatched && detachedFd != null) {
            runCatching { android.os.ParcelFileDescriptor.adoptFd(detachedFd).close() }
        }
    }

    fun setAudioTrack(trackId: Int) {
        setPropertyString("aid", if (trackId <= 0) "auto" else trackId.toString())
    }

    fun getPositionSec(): Double = getPropertyDouble("time-pos") ?: 0.0

    fun getDurationSec(): Double = getPropertyDouble("duration") ?: 0.0

    fun getEofReached(): Boolean = getPropertyBoolean("eof-reached") ?: false

    fun getMediaTitle(): String = getPropertyString("media-title").orEmpty()

    fun getVideoCodec(): String = getPropertyString("video-codec").orEmpty()

    fun getAudioCodec(): String = getPropertyString("audio-codec-name").orEmpty()

    fun getVideoDimensions(): String {
        val w = getPropertyInt("video-params/w") ?: 0
        val h = getPropertyInt("video-params/h") ?: 0
        return if (w > 0 && h > 0) "${w}x${h}" else "Audio / Pending"
    }

    fun getAudioTracks(): List<Pair<Int, String>> {
        val count = getPropertyInt("track-list/count") ?: return emptyList()
        val result = mutableListOf<Pair<Int, String>>()
        for (i in 0 until count.coerceAtMost(24)) {
            if (getPropertyString("track-list/$i/type") == "audio") {
                val id = getPropertyInt("track-list/$i/id") ?: continue
                val lang = getPropertyString("track-list/$i/lang").orEmpty()
                val title = getPropertyString("track-list/$i/title").orEmpty()
                val label = buildString {
                    append("Track #$id")
                    if (lang.isNotBlank()) append(" ($lang)")
                    if (title.isNotBlank()) append(" • $title")
                }
                result.add(id to label)
            }
        }
        return result
    }

    fun setPropertyString(name: String, value: String) {
        if (!isAvailable || destroyed.get()) return
        synchronized(lock) {
            val instance = mpv ?: return
            runCatching { instance.setPropertyString(name, value) }
        }
    }

    fun setPropertyDouble(name: String, value: Double) {
        if (!isAvailable || destroyed.get()) return
        synchronized(lock) {
            val instance = mpv ?: return
            runCatching { instance.setPropertyDouble(name, value) }
        }
    }

    fun setPropertyBoolean(name: String, value: Boolean) {
        if (!isAvailable || destroyed.get()) return
        synchronized(lock) {
            val instance = mpv ?: return
            runCatching { instance.setPropertyBoolean(name, value) }
        }
    }

    fun getPropertyString(name: String): String? {
        if (!isAvailable || destroyed.get()) return null
        synchronized(lock) {
            val instance = mpv ?: return null
            return runCatching { instance.getPropertyString(name) }.getOrNull()
        }
    }

    fun getPropertyDouble(name: String): Double? {
        if (!isAvailable || destroyed.get()) return null
        synchronized(lock) {
            val instance = mpv ?: return null
            return runCatching { instance.getPropertyDouble(name) }.getOrNull()
        }
    }

    fun getPropertyInt(name: String): Int? {
        if (!isAvailable || destroyed.get()) return null
        synchronized(lock) {
            val instance = mpv ?: return null
            return runCatching { instance.getPropertyInt(name) }.getOrNull()
        }
    }

    fun getPropertyBoolean(name: String): Boolean? {
        if (!isAvailable || destroyed.get()) return null
        synchronized(lock) {
            val instance = mpv ?: return null
            return runCatching { instance.getPropertyBoolean(name) }.getOrNull()
        }
    }

    fun destroy() {
        if (destroyed.getAndSet(true)) return
        synchronized(lock) {
            val instance = mpv
            mpv = null
            isAvailable = false
            if (instance != null) {
                runCatching { instance.detachSurface() }
                runCatching { instance.destroy() }
            }
        }
    }
}
