package com.example.security

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

/**
 * Optional persistent foreground guard notification giving one-tap access to the
 * App-Wide Emergency Kill Switch even while controlling other apps or locked on another screen.
 */
class KillSwitchGuardService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TRIGGER_KILL -> {
                AppSecurityManager.triggerKillSwitch("Emergency Kill Switch (Notification)")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val notification = buildNotification()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                return START_STICKY
            }
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Emergency Kill Switch Guard",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Persistent quick-access button to cut all RC connections, casts, and torrents."
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val killIntent = Intent(this, KillSwitchGuardService::class.java).apply {
            action = ACTION_TRIGGER_KILL
        }
        val killPi = PendingIntent.getService(
            this,
            1,
            killIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("RC Guard Active")
            .setContentText("Tap KILL SWITCH to cut all bridges, casts & torrents immediately.")
            .setContentIntent(openPi)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "KILL SWITCH",
                killPi,
            )
            .build()
    }

    companion object {
        const val ACTION_START = "com.example.action.KILL_GUARD_START"
        const val ACTION_STOP = "com.example.action.KILL_GUARD_STOP"
        const val ACTION_TRIGGER_KILL = "com.example.action.KILL_SWITCH_TRIGGER"
        private const val CHANNEL_ID = "rc_kill_switch_guard"
        private const val NOTIFICATION_ID = 4701

        fun setGuardActive(context: Context, enabled: Boolean) {
            runCatching {
                val intent = Intent(context, KillSwitchGuardService::class.java).apply {
                    action = if (enabled) ACTION_START else ACTION_STOP
                }
                if (enabled) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.stopService(intent)
                }
            }
        }
    }
}
