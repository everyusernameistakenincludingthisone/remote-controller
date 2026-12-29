package com.example.reticulum.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.example.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Plays the bundled custom cyberpunk ringtone (`res/raw/reticulum_ringtone.mp3`) for
 * incoming Reticulum (LXST) calls, looping cleanly and respecting Android ringer modes
 * (Silent / Vibrate / Normal). Immediately stops on Answer, Decline, Hang Up, Busy,
 * App Lock, Kill Switch, or exit.
 */
class ReticulumRingtonePlayer(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private var player: MediaPlayer? = null

    private val _isRinging = MutableStateFlow(false)
    val isRinging: StateFlow<Boolean> = _isRinging.asStateFlow()

    private val _isTesting = MutableStateFlow(false)
    val isTesting: StateFlow<Boolean> = _isTesting.asStateFlow()

    /** Starts looping ringtone + pulse vibration according to the device's ringer mode. */
    @Synchronized
    fun startRinging(forceAudiblePreview: Boolean = false) {
        stop()
        val mode = audioManager?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
        val shouldPlaySound = forceAudiblePreview || mode == AudioManager.RINGER_MODE_NORMAL
        val shouldVibrate = !forceAudiblePreview &&
            (mode == AudioManager.RINGER_MODE_NORMAL || mode == AudioManager.RINGER_MODE_VIBRATE)

        if (shouldPlaySound) {
            var mp: MediaPlayer? = null
            runCatching {
                val created = MediaPlayer()
                mp = created
                created.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                context.resources.openRawResourceFd(R.raw.reticulum_ringtone).use { afd ->
                    created.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                }
                created.isLooping = true
                created.setOnErrorListener { _, _, _ ->
                    stop()
                    true
                }
                created.prepare()
                created.start()
                player = created
            }.onFailure {
                runCatching { mp?.release() }
                player = null
            }
        }

        if (shouldVibrate) {
            startVibrationLoop()
        }

        _isRinging.value = shouldPlaySound || shouldVibrate
        _isTesting.value = forceAudiblePreview
    }

    @Synchronized
    fun toggleTestRingtone() {
        if (_isTesting.value) {
            stop()
        } else {
            startRinging(forceAudiblePreview = true)
        }
    }

    /** Stops audio and vibration immediately and releases MediaPlayer resources. */
    @Synchronized
    fun stop() {
        runCatching {
            player?.let { mp ->
                if (mp.isPlaying) mp.stop()
                mp.reset()
                mp.release()
            }
        }
        player = null
        runCatching { vibrator?.cancel() }
        _isRinging.value = false
        _isTesting.value = false
    }

    private fun startVibrationLoop() {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        val pattern = longArrayOf(0, 450, 350, 450, 900)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(pattern, 0)
            }
        }
    }
}
