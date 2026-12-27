package com.example.reticulum.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import com.example.reticulum.data.AudioOutputRoute
import com.example.reticulum.data.LxstVoiceProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt

/**
 * Real LXST PCM16 audio capture/playback engine backing 1:1 calls, PartyLine rooms, and Live Mic Radio.
 * Gracefully degrades to level=0 if microphone hardware or RECORD_AUDIO permission is unavailable.
 */
class LxstAudioEngine(
    private val scope: CoroutineScope,
    private val audioManager: AudioManager?,
    private val onEncodedFrame: (ByteArray) -> Unit,
) {
    companion object {
        const val SAMPLE_RATE_VOICE = 8_000
        const val SAMPLE_RATE_WIDE = 16_000

        /** Frames an LXST audio packet: `[codecProfileId(1B), seqHi(1B), seqLo(1B), payload...]`. */
        fun packAudioFrame(
            profile: LxstVoiceProfile,
            seq: Int,
            payload: ByteArray,
            length: Int = payload.size,
        ): ByteArray {
            val safeLen = length.coerceIn(0, payload.size)
            val out = ByteArray(3 + safeLen)
            out[0] = (profile.ordinal and 0xFF).toByte()
            out[1] = ((seq ushr 8) and 0xFF).toByte()
            out[2] = (seq and 0xFF).toByte()
            payload.copyInto(out, destinationOffset = 3, startIndex = 0, endIndex = safeLen)
            return out
        }

        fun unpackAudioFrame(raw: ByteArray): Triple<LxstVoiceProfile, Int, ByteArray>? {
            if (raw.size < 4) return null
            val profileIdx = raw[0].toInt() and 0xFF
            val profile = LxstVoiceProfile.entries.getOrNull(profileIdx) ?: LxstVoiceProfile.OPUS_VOICE
            val seq = ((raw[1].toInt() and 0xFF) shl 8) or (raw[2].toInt() and 0xFF)
            return Triple(profile, seq, raw.copyOfRange(3, raw.size))
        }

        fun computePcm16RmsNormalized(buffer: ByteArray, length: Int): Float {
            val samples = length / 2
            if (samples <= 0) return 0f
            var sumSq = 0.0
            var i = 0
            while (i + 1 < length) {
                val lo = buffer[i].toInt() and 0xFF
                val hi = buffer[i + 1].toInt()
                val sample = ((hi shl 8) or lo).toDouble() / 32768.0
                sumSq += sample * sample
                i += 2
            }
            return (sqrt(sumSq / samples) * 3.2).toFloat().coerceIn(0f, 1f)
        }
    }

    private val _micLevel = MutableStateFlow(0f)
    val micLevel: StateFlow<Float> = _micLevel.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    @Volatile private var muted = false
    @Volatile private var deafened = false
    @Volatile private var activeProfile = LxstVoiceProfile.OPUS_VOICE
    @Volatile private var preferredRoute = AudioOutputRoute.SPEAKER
    @Volatile private var modeChanged = false
    private val seq = AtomicInteger(0)
    private val playerLock = Any()

    private var recordJob: Job? = null
    @Volatile private var player: AudioTrack? = null

    fun setMuted(value: Boolean) {
        muted = value
        if (value) _micLevel.value = 0f
    }

    fun setDeafened(value: Boolean) {
        deafened = value
    }

    fun applyOutputRoute(route: AudioOutputRoute) {
        preferredRoute = route
        if (!_running.value) return
        applyRouteToSystem(route)
    }

    private fun applyRouteToSystem(route: AudioOutputRoute) {
        runCatching {
            audioManager?.mode = AudioManager.MODE_IN_COMMUNICATION
            modeChanged = true
            @Suppress("DEPRECATION")
            audioManager?.isSpeakerphoneOn = (route == AudioOutputRoute.SPEAKER)
            @Suppress("DEPRECATION")
            audioManager?.isBluetoothScoOn = (route == AudioOutputRoute.BLUETOOTH)
        }
    }

    @SuppressLint("MissingPermission")
    fun start(profile: LxstVoiceProfile, enableCapture: Boolean = true, enablePlayback: Boolean = true) {
        stop()
        activeProfile = profile
        val sampleRate = if (profile == LxstVoiceProfile.OPUS_MUSIC || profile == LxstVoiceProfile.RAW_PCM) {
            SAMPLE_RATE_WIDE
        } else {
            SAMPLE_RATE_VOICE
        }
        _running.value = true
        if (enablePlayback) applyRouteToSystem(preferredRoute)

        if (enablePlayback) {
            runCatching {
                val minPlay = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(1024)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setBufferSizeInBytes(minPlay * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                    .also { it.play() }
                synchronized(playerLock) { player = track }
            }
        }

        if (enableCapture) {
            recordJob = scope.launch(Dispatchers.IO) {
                val rec = runCatching {
                    val minRec = AudioRecord.getMinBufferSize(
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                    ).coerceAtLeast(640)
                    AudioRecord(
                        MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minRec * 2,
                    ).takeIf { it.state == AudioRecord.STATE_INITIALIZED }
                }.getOrNull()

                if (rec == null) {
                    _micLevel.value = 0f
                    return@launch
                }

                val frameBuf = ByteArray(640) // 40ms @ 8kHz or 20ms @ 16kHz
                try {
                    runCatching { rec.startRecording() }
                    while (isActive && _running.value) {
                        val read = rec.read(frameBuf, 0, frameBuf.size)
                        if (read > 0) {
                            if (muted) {
                                _micLevel.value = 0f
                            } else {
                                _micLevel.value = computePcm16RmsNormalized(frameBuf, read)
                                val packet = packAudioFrame(activeProfile, seq.getAndIncrement(), frameBuf, read)
                                onEncodedFrame(packet)
                            }
                        }
                    }
                } finally {
                    runCatching { rec.stop() }
                    runCatching { rec.release() }
                    _micLevel.value = 0f
                }
            }
        }
    }

    fun playIncomingFrame(raw: ByteArray) {
        if (deafened || !_running.value) return
        val (_, _, pcm) = unpackAudioFrame(raw) ?: return
        synchronized(playerLock) {
            val p = player ?: return
            runCatching { p.write(pcm, 0, pcm.size) }
        }
    }

    fun stop() {
        _running.value = false
        recordJob?.cancel()
        recordJob = null
        synchronized(playerLock) {
            runCatching {
                player?.stop()
                player?.release()
            }
            player = null
        }
        if (modeChanged) {
            runCatching {
                @Suppress("DEPRECATION")
                audioManager?.isBluetoothScoOn = false
                audioManager?.mode = AudioManager.MODE_NORMAL
            }
            modeChanged = false
        }
        _micLevel.value = 0f
    }
}
