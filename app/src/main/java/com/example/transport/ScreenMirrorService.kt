package com.example.transport

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import androidx.core.app.NotificationCompat
import java.io.ByteArrayOutputStream

/**
 * Play-Policy compliant foreground service (`mediaProjection`) capturing real screen frames
 * and pushing JPEG frames into FCastMediaServer for live FCast / browser screen mirroring.
 */
class ScreenMirrorService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var bgThread: HandlerThread? = null
    private var bgHandler: Handler? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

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

        val thread = HandlerThread("rc-mirror").apply { start() }
        bgThread = thread
        bgHandler = Handler(thread.looper)

        val metrics = resources.displayMetrics
        val width = (metrics.widthPixels / 2).coerceIn(480, 960)
        val height = (metrics.heightPixels / 2).coerceIn(320, 720)
        val density = metrics.densityDpi

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        val jpegOut = ByteArrayOutputStream(64 * 1024)
        var lastFrameAt = 0L
        reader.setOnImageAvailableListener({ ir ->
            val image = ir.acquireLatestImage() ?: return@setOnImageAvailableListener
            val now = System.currentTimeMillis()
            if (now - lastFrameAt < 65L) {
                image.close()
                return@setOnImageAvailableListener
            }
            lastFrameAt = now
            var bmp: Bitmap? = null
            var cropped: Bitmap? = null
            try {
                val plane = image.planes.firstOrNull() ?: return@setOnImageAvailableListener
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                if (pixelStride <= 0) return@setOnImageAvailableListener
                val rowStride = plane.rowStride
                val rowPadding = (rowStride - pixelStride * width).coerceAtLeast(0)
                val fullWidth = width + rowPadding / pixelStride
                bmp = Bitmap.createBitmap(fullWidth, height, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(buffer)
                val target = if (fullWidth == width) {
                    bmp
                } else {
                    cropped = Bitmap.createBitmap(bmp, 0, 0, width, height)
                    cropped
                }
                jpegOut.reset()
                target.compress(Bitmap.CompressFormat.JPEG, 72, jpegOut)
                onFrameCaptured?.invoke(jpegOut.toByteArray())
            } catch (_: Throwable) {
                // Ignore transient capture frame errors
            } finally {
                cropped?.recycle()
                bmp?.recycle()
                image.close()
            }
        }, bgHandler)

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
            reader.surface,
            null,
            bgHandler,
        )
        isMirroring = true
        onStateChanged?.invoke(true)
        return START_NOT_STICKY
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
            .setContentText("Streaming screen to FCast receiver")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(46899, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(46899, notif)
        }
    }

    override fun onDestroy() {
        isMirroring = false
        onStateChanged?.invoke(false)
        runCatching { virtualDisplay?.release() }
        runCatching { imageReader?.close() }
        runCatching { mediaProjection?.stop() }
        runCatching { bgThread?.quitSafely() }
        virtualDisplay = null
        imageReader = null
        mediaProjection = null
        bgThread = null
        bgHandler = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.example.rc.MIRROR_START"
        const val ACTION_STOP = "com.example.rc.MIRROR_STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        @Volatile
        var isMirroring: Boolean = false

        var onFrameCaptured: ((ByteArray) -> Unit)? = null
        var onStateChanged: ((Boolean) -> Unit)? = null
    }
}
