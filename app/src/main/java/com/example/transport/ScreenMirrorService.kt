package com.example.transport

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.view.Surface
import androidx.core.app.NotificationCompat
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Play-Policy compliant foreground service (`mediaProjection`) capturing real screen video
 * via hardware `MediaCodec` (`video/avc` H.264) into Annex-B NAL units for live MPEG-TS
 * (`video/mp2t`) FCast v4 screen mirroring — zero `FC-E99` GStreamer stream errors.
 */
class ScreenMirrorService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var encoder: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var bgThread: HandlerThread? = null
    private var drainThread: Thread? = null
    private val running = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        // Prevent leaking an active MediaProjection/MediaCodec if START arrives twice
        cleanupSession()
        startForegroundNotification()

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, -1) ?: -1
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (resultCode != android.app.Activity.RESULT_OK || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager ?: run {
            stopSelf()
            return START_NOT_STICKY
        }
        val proj = runCatching { mpm.getMediaProjection(resultCode, data) }.getOrNull() ?: run {
            stopSelf()
            return START_NOT_STICKY
        }
        mediaProjection = proj

        val thread = HandlerThread("rc-mirror-cb").apply { start() }
        bgThread = thread
        val bgHandler = Handler(thread.looper)

        val metrics = resources.displayMetrics
        val (width, height) = computeSafeDimensions(metrics.widthPixels, metrics.heightPixels)
        val density = metrics.densityDpi

        val batterySaver = intent?.getBooleanExtra(EXTRA_BATTERY_SAVER, false) ?: false
        val codec = createAvcEncoder(width, height, batterySaver) ?: run {
            stopSelf()
            return START_NOT_STICKY
        }

        val surface = runCatching { codec.createInputSurface() }.getOrNull() ?: run {
            runCatching { codec.release() }
            stopSelf()
            return START_NOT_STICKY
        }
        encoder = codec
        inputSurface = surface
        runCatching { codec.start() }.onFailure {
            stopSelf()
            return START_NOT_STICKY
        }

        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, bgHandler)

        virtualDisplay = proj.createVirtualDisplay(
            "RC-FCast-Mirror",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            surface,
            null,
            bgHandler,
        )

        running.set(true)
        isMirroring = true
        activeInstance = this
        onStateChanged?.invoke(true)

        drainThread = Thread({ drainEncoderLoop(codec) }, "rc-mirror-enc").apply {
            isDaemon = true
            start()
        }
        return START_NOT_STICKY
    }

    fun requestSyncFrame() {
        val codec = encoder ?: return
        runCatching {
            val bundle = Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            }
            codec.setParameters(bundle)
        }
    }

    private fun createAvcEncoder(width: Int, height: Int, batterySaver: Boolean): MediaCodec? {
        fun buildFormat(prependHeader: Boolean): MediaFormat =
            MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, if (batterySaver) 1_200_000 else 2_500_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, if (batterySaver) 15 else 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, if (batterySaver) 2 else 1)
                if (prependHeader && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1)
                }
                setInteger(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, if (batterySaver) 200_000 else 100_000)
            }

        val firstTry = runCatching {
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).also {
                it.configure(buildFormat(prependHeader = true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
        }.getOrNull()
        if (firstTry != null) return firstTry
        return runCatching {
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).also {
                it.configure(buildFormat(prependHeader = false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
        }.getOrNull()
    }

    private fun drainEncoderLoop(codec: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        val startNs = System.nanoTime()
        var lastSyncReqMs = 0L
        var lastPtsUs = 0L

        while (running.get()) {
            try {
                val idx = codec.dequeueOutputBuffer(info, 25_000L)
                when {
                    idx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        val now = System.currentTimeMillis()
                        if (now - lastSyncReqMs > 1500L) {
                            lastSyncReqMs = now
                            requestSyncFrame()
                        }
                    }
                    idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        val csd = ByteArrayOutputStream()
                        outFmt.getByteBuffer("csd-0")?.let { bb ->
                            val dup = bb.duplicate().apply { rewind() }
                            val b = ByteArray(dup.remaining())
                            dup.get(b)
                            csd.write(b)
                        }
                        outFmt.getByteBuffer("csd-1")?.let { bb ->
                            val dup = bb.duplicate().apply { rewind() }
                            val b = ByteArray(dup.remaining())
                            dup.get(b)
                            csd.write(b)
                        }
                        val cfg = csd.toByteArray()
                        if (cfg.isNotEmpty()) {
                            onH264Config?.invoke(cfg)
                        }
                    }
                    idx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(idx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val bytes = ByteArray(info.size)
                            outBuf.get(bytes)

                            val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            if (isConfig) {
                                onH264Config?.invoke(bytes)
                            } else {
                                val isKeyframe = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                                val rawPtsUs = if (info.presentationTimeUs > 0L) {
                                    info.presentationTimeUs
                                } else {
                                    (System.nanoTime() - startNs) / 1000L
                                }
                                val ptsUs = if (rawPtsUs < lastPtsUs) lastPtsUs else rawPtsUs
                                lastPtsUs = ptsUs
                                onH264AccessUnit?.invoke(bytes, ptsUs, isKeyframe)
                                if (isKeyframe) {
                                    lastSyncReqMs = System.currentTimeMillis()
                                }
                            }
                        }
                        codec.releaseOutputBuffer(idx, false)
                    }
                }
            } catch (_: Throwable) {
                if (!running.get()) break
            }
        }
    }

    private fun computeSafeDimensions(srcW: Int, srcH: Int): Pair<Int, Int> {
        val maxEdge = 1280f
        val safeW = srcW.coerceAtLeast(320).toFloat()
        val safeH = srcH.coerceAtLeast(320).toFloat()
        val scale = (maxEdge / maxOf(safeW, safeH)).coerceAtMost(1f)
        // Align to 16px macroblocks for maximum hardware AVC encoder compatibility
        val w = (((safeW * scale).toInt() / 16) * 16).coerceIn(320, 1280)
        val h = (((safeH * scale).toInt() / 16) * 16).coerceIn(320, 1280)
        return w to h
    }

    private fun startForegroundNotification() {
        val channelId = "rc_screen_mirror"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(channelId, "Screen Mirroring", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notif: Notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentTitle("RC Screen Mirroring")
            .setContentText("Streaming live H.264 video to FCast receiver")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(46899, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(46899, notif)
        }
    }

    private fun cleanupSession() {
        running.set(false)
        isMirroring = false
        if (activeInstance === this) activeInstance = null
        onStateChanged?.invoke(false)
        runCatching { drainThread?.join(500) }
        runCatching { virtualDisplay?.release() }
        runCatching { encoder?.stop() }
        runCatching { encoder?.release() }
        runCatching { inputSurface?.release() }
        runCatching { mediaProjection?.stop() }
        runCatching { bgThread?.quitSafely() }
        drainThread = null
        virtualDisplay = null
        encoder = null
        inputSurface = null
        mediaProjection = null
        bgThread = null
    }

    override fun onDestroy() {
        cleanupSession()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.example.rc.MIRROR_START"
        const val ACTION_STOP = "com.example.rc.MIRROR_STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_BATTERY_SAVER = "battery_saver"

        @Volatile
        var isMirroring: Boolean = false

        @Volatile
        private var activeInstance: ScreenMirrorService? = null

        var onH264Config: ((ByteArray) -> Unit)? = null
        var onH264AccessUnit: ((annexB: ByteArray, ptsUs: Long, isKeyframe: Boolean) -> Unit)? = null
        var onStateChanged: ((Boolean) -> Unit)? = null

        fun requestKeyframeNow() {
            activeInstance?.requestSyncFrame()
        }
    }
}
