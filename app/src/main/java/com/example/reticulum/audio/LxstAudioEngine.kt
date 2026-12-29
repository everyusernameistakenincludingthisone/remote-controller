package com.example.reticulum.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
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
        const val DEFAULT_LINK_FRAME_BYTES = 320 // 20ms @ 8kHz (+3B header = 323B <= LINK_MDU 431B)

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

        /**
         * Simple LXST soft-knee AGC & peak limiter for noisy tactical/off-grid mic paths.
         * Modifies `buffer[0..length)` in place.
         */
        fun applySoftAgcInPlace(buffer: ByteArray, length: Int, targetRms: Float = 0.22f, maxGain: Float = 4.0f) {
            val current = computePcm16RmsNormalized(buffer, length)
            if (current < 0.015f) return
            val gain = (targetRms / current).coerceIn(0.4f, maxGain)
            var i = 0
            while (i + 1 < length) {
                val lo = buffer[i].toInt() and 0xFF
                val hi = buffer[i + 1].toInt()
                val sample = ((hi shl 8) or lo).toShort().toFloat()
                val scaled = (sample * gain).coerceIn(-32000f, 32000f).toInt()
                buffer[i] = (scaled and 0xFF).toByte()
                buffer[i + 1] = ((scaled ushr 8) and 0xFF).toByte()
                i += 2
            }
        }
    }

    /**
     * Bounded sequence-aware jitter buffer for multi-hop LXST audio.
     * Drops stale/duplicate frames, reorders out-of-order packets with 16-bit wraparound,
     * and exposes loss/reorder telemetry.
     */
    class LxstJitterBuffer(private val windowSize: Int = 4) {
        private val queue = java.util.TreeMap<Int, ByteArray> { a, b -> compareSeq16(a, b) }
        private var initialized = false
        private var lastEmittedSeq = -1
        var droppedDuplicatesOrStale: Long = 0L
            private set
        var reorderedCount: Long = 0L
            private set
        var lostCount: Long = 0L
            private set

        @Synchronized
        fun pushAndPop(seq16: Int, payload: ByteArray): List<ByteArray> {
            val s = seq16 and 0xFFFF
            if (!initialized) {
                initialized = true
                lastEmittedSeq = s
                return listOf(payload)
            }
            val diff = seqDiff16(s, lastEmittedSeq)
            if (diff <= 0) {
                droppedDuplicatesOrStale++
                return emptyList()
            }
            if (diff == 1) {
                val out = ArrayList<ByteArray>(1 + queue.size)
                out.add(payload)
                lastEmittedSeq = s
                while (queue.isNotEmpty()) {
                    val nextSeq = queue.firstKey()
                    if (seqDiff16(nextSeq, lastEmittedSeq) == 1) {
                        val chunk = queue.remove(nextSeq) ?: break
                        out.add(chunk)
                        lastEmittedSeq = nextSeq
                    } else break
                }
                return out
            }
            // Out-of-order future packet
            if (queue.containsKey(s)) {
                droppedDuplicatesOrStale++
                return emptyList()
            }
            queue[s] = payload
            reorderedCount++
            val flushed = ArrayList<ByteArray>()
            while (queue.size > windowSize) {
                val oldestSeq = queue.firstKey()
                val gap = seqDiff16(oldestSeq, lastEmittedSeq) - 1
                if (gap > 0) lostCount += gap
                val chunk = queue.remove(oldestSeq) ?: continue
                flushed.add(chunk)
                lastEmittedSeq = oldestSeq
            }
            return flushed
        }

        @Synchronized
        fun reset() {
            queue.clear()
            initialized = false
            lastEmittedSeq = -1
            droppedDuplicatesOrStale = 0L
            reorderedCount = 0L
            lostCount = 0L
        }

        private fun seqDiff16(a: Int, b: Int): Int =
            ((a - b) and 0xFFFF).let { if (it >= 0x8000) it - 0x10000 else it }

        private fun compareSeq16(a: Int, b: Int): Int = seqDiff16(a, b)
    }

    private val _micLevel = MutableStateFlow(0f)
    val micLevel: StateFlow<Float> = _micLevel.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    @Volatile private var muted = false
    @Volatile private var deafened = false
    @Volatile private var vadEnabled = true
    @Volatile private var agcEnabled = true
    @Volatile private var activeProfile = LxstVoiceProfile.OPUS_VOICE
    @Volatile private var preferredRoute = AudioOutputRoute.SPEAKER
    @Volatile private var modeChanged = false
    @Volatile private var usedCommDeviceApi = false
    private val seq = AtomicInteger(0)
    private val playerLock = Any()
    private val jitterBuffer = LxstJitterBuffer(windowSize = 4)

    private var recordJob: Job? = null
    @Volatile private var player: AudioTrack? = null

    fun setMuted(value: Boolean) {
        muted = value
        if (value) _micLevel.value = 0f
    }

    fun setDeafened(value: Boolean) {
        deafened = value
    }

    fun setVadEnabled(value: Boolean) {
        vadEnabled = value
    }

    fun setAgcEnabled(value: Boolean) {
        agcEnabled = value
    }

    fun applyOutputRoute(route: AudioOutputRoute) {
        preferredRoute = route
        if (!_running.value) return
        applyRouteToSystem(route)
    }

    private fun applyRouteToSystem(route: AudioOutputRoute) {
        val am = audioManager ?: return
        runCatching {
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            modeChanged = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val targetTypes = when (route) {
                    AudioOutputRoute.SPEAKER -> setOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
                    AudioOutputRoute.EARPIECE -> setOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
                    AudioOutputRoute.BLUETOOTH -> setOf(
                        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                        AudioDeviceInfo.TYPE_BLE_HEADSET,
                        AudioDeviceInfo.TYPE_WIRED_HEADSET,
                    )
                }
                val match = am.availableCommunicationDevices.firstOrNull { it.type in targetTypes }
                if (match != null && am.setCommunicationDevice(match)) {
                    usedCommDeviceApi = true
                    return
                }
            }
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = (route == AudioOutputRoute.SPEAKER)
            @Suppress("DEPRECATION")
            am.isBluetoothScoOn = (route == AudioOutputRoute.BLUETOOTH)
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

                val frameSize = if (sampleRate == SAMPLE_RATE_VOICE) DEFAULT_LINK_FRAME_BYTES else 640
                val frameBuf = ByteArray(frameSize) // 20ms @ 8kHz (fits LINK_MDU) or 20ms @ 16kHz
                var lastVoiceActiveMs = 0L
                try {
                    runCatching { rec.startRecording() }
                    while (isActive && _running.value) {
                        val read = rec.read(frameBuf, 0, frameBuf.size)
                        if (read < 0) {
                            // Prevent 100% CPU spin on AudioRecord error / dead object
                            break
                        }
                        if (read > 0) {
                            if (muted) {
                                _micLevel.value = 0f
                            } else {
                                if (agcEnabled) applySoftAgcInPlace(frameBuf, read)
                                val rms = computePcm16RmsNormalized(frameBuf, read)
                                _micLevel.value = rms
                                val now = System.currentTimeMillis()
                                val isCodec2 = activeProfile == LxstVoiceProfile.CODEC2_ULTRA ||
                                    activeProfile == LxstVoiceProfile.CODEC2_LOW ||
                                    activeProfile == LxstVoiceProfile.CODEC2_MED
                                val vadThreshold = if (isCodec2) 0.045f else 0.025f
                                val voiceActive = if (!vadEnabled) {
                                    true
                                } else if (rms >= vadThreshold) {
                                    lastVoiceActiveMs = now
                                    true
                                } else {
                                    (now - lastVoiceActiveMs) <= 250L
                                }
                                if (voiceActive) {
                                    val packet = packAudioFrame(activeProfile, seq.getAndIncrement(), frameBuf, read)
                                    onEncodedFrame(packet)
                                }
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
        val (_, seqNum, pcm) = unpackAudioFrame(raw) ?: return
        val ready = jitterBuffer.pushAndPop(seqNum, pcm)
        if (ready.isEmpty()) return
        synchronized(playerLock) {
            val p = player ?: return
            for (chunk in ready) {
                runCatching { p.write(chunk, 0, chunk.size) }
            }
        }
    }

    fun stop() {
        _running.value = false
        jitterBuffer.reset()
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
                if (usedCommDeviceApi && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    audioManager?.clearCommunicationDevice()
                }
                @Suppress("DEPRECATION")
                audioManager?.isBluetoothScoOn = false
                audioManager?.mode = AudioManager.MODE_NORMAL
            }
            usedCommDeviceApi = false
            modeChanged = false
        }
        _micLevel.value = 0f
    }
}
