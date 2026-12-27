package com.noiserecorder.app.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.noiserecorder.app.model.RecordingMeta
import com.noiserecorder.app.storage.SegmentedPcmReader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

data class PlayerUiState(
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val gain: Float = 1f,
    val noiseReductionEnabled: Boolean = false,
    val loopRangeStartMs: Long? = null,
    val loopRangeEndMs: Long? = null,
    val loopEnabled: Boolean = false,
    // Reserved for P1 speed control (0.5 / 1.0 / 1.5 / 2.0)
    val playbackSpeed: Float = 1f
)

/**
 * Streams segmented lossless WAV recordings directly through AudioTrack with real-time
 * 1x-50x soft-limited amplification, optional noise-floor reduction, and selection loop preview.
 * Never loads the entire recording into RAM, so 8-hour recordings play instantaneously.
 */
class SegmentedPlayer(
    private val recordingDir: File,
    private val meta: RecordingMeta,
    initialGain: Float = 1f,
    initialNoiseReduction: Boolean = false
) {
    private val _state = MutableStateFlow(
        PlayerUiState(
            durationMs = meta.durationMs,
            gain = initialGain.coerceIn(AudioMath.MIN_GAIN, AudioMath.MAX_GAIN),
            noiseReductionEnabled = initialNoiseReduction
        )
    )
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    @Volatile private var gain: Float = initialGain.coerceIn(AudioMath.MIN_GAIN, AudioMath.MAX_GAIN)
    @Volatile private var noiseReductionEnabled: Boolean = initialNoiseReduction
    @Volatile private var pendingSeekMs: Long = -1L
    @Volatile private var loopStartMs: Long? = null
    @Volatile private var loopEndMs: Long? = null
    @Volatile private var loopEnabled: Boolean = false

    private val playingFlag = AtomicBoolean(false)
    private val releasedFlag = AtomicBoolean(false)
    private var playbackThread: Thread? = null

    fun setGain(newGain: Float) {
        val safe = newGain.coerceIn(AudioMath.MIN_GAIN, AudioMath.MAX_GAIN)
        gain = safe
        _state.value = _state.value.copy(gain = safe)
    }

    fun setNoiseReduction(enabled: Boolean) {
        noiseReductionEnabled = enabled
        _state.value = _state.value.copy(noiseReductionEnabled = enabled)
    }

    fun setLoopSelection(startMs: Long?, endMs: Long?, loop: Boolean) {
        loopStartMs = startMs
        loopEndMs = endMs
        loopEnabled = loop && startMs != null && endMs != null && endMs > startMs
        _state.value = _state.value.copy(
            loopRangeStartMs = startMs,
            loopRangeEndMs = endMs,
            loopEnabled = loopEnabled
        )
    }

    fun seekTo(offsetMs: Long, autoPlay: Boolean = false) {
        val clamped = offsetMs.coerceIn(0L, meta.durationMs)
        _state.value = _state.value.copy(positionMs = clamped)
        if (playingFlag.get()) {
            pendingSeekMs = clamped
        } else {
            pendingSeekMs = clamped
            if (autoPlay) play()
        }
    }

    fun playSelectionLoop(startMs: Long, endMs: Long) {
        setLoopSelection(startMs, endMs, loop = true)
        seekTo(startMs, autoPlay = true)
    }

    fun togglePlayPause() {
        if (playingFlag.get()) pause() else play()
    }

    fun play() {
        if (releasedFlag.get() || meta.durationMs <= 0L) return
        if (playingFlag.get()) return

        var startPos = _state.value.positionMs
        if (loopEnabled && loopStartMs != null && loopEndMs != null) {
            if (startPos < loopStartMs!! || startPos >= loopEndMs!!) {
                startPos = loopStartMs!!
            }
        } else if (startPos >= meta.durationMs - 80L) {
            startPos = 0L
        }
        pendingSeekMs = startPos
        playingFlag.set(true)
        _state.value = _state.value.copy(isPlaying = true, positionMs = startPos)

        playbackThread = thread(name = "SegmentedPlayerThread") {
            runLoop()
        }
    }

    fun pause() {
        playingFlag.set(false)
        _state.value = _state.value.copy(isPlaying = false)
        playbackThread?.join(500L)
        playbackThread = null
    }

    fun release() {
        releasedFlag.set(true)
        pause()
    }

    private fun runLoop() {
        val sampleRate = meta.sampleRate.coerceIn(8000, 96000)
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(2048)

        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull()

        if (track == null) {
            playingFlag.set(false)
            _state.value = _state.value.copy(isPlaying = false)
            return
        }

        val chunkSize = 1024 // ~21ms latency for responsive gain slider
        val samples = ShortArray(chunkSize)
        val dcBlocker = AudioMath.DcBlocker(sampleRate)
        val noiseReducer = AudioMath.NoiseFloorReducer(sampleRate)
        var lastNrEnabled = noiseReductionEnabled
        var reader: SegmentedPcmReader? = null

        try {
            reader = SegmentedPcmReader(recordingDir, meta)
            val initSeek = pendingSeekMs.also { pendingSeekMs = -1L }
            if (initSeek >= 0L) {
                reader.seekToMs(initSeek)
            } else {
                reader.seekToMs(_state.value.positionMs)
            }

            track.play()
            var lastUiMs = 0L

            while (playingFlag.get() && !releasedFlag.get()) {
                val seekReq = pendingSeekMs
                if (seekReq >= 0L) {
                    pendingSeekMs = -1L
                    reader.seekToMs(seekReq)
                    dcBlocker.reset()
                    noiseReducer.reset()
                    track.pause()
                    track.flush()
                    track.play()
                }

                val posMs = reader.currentPositionMs()
                val lStart = loopStartMs
                val lEnd = loopEndMs
                if (loopEnabled && lStart != null && lEnd != null && lEnd > lStart && posMs >= lEnd) {
                    reader.seekToMs(lStart)
                    dcBlocker.reset()
                    noiseReducer.reset()
                    continue
                }

                var toRead = chunkSize
                if (loopEnabled && lStart != null && lEnd != null && lEnd > lStart) {
                    val remainingSamples = ((lEnd - posMs).coerceAtLeast(1L) * sampleRate) / 1000L
                    toRead = minOf(chunkSize.toLong(), remainingSamples.coerceAtLeast(1L)).toInt()
                }

                val readCount = reader.readSamples(samples, toRead)
                if (readCount <= 0) {
                    if (loopEnabled && lStart != null && lEnd != null && lEnd > lStart) {
                        reader.seekToMs(lStart)
                        dcBlocker.reset()
                        noiseReducer.reset()
                        continue
                    }
                    // Reached end of recording
                    _state.value = _state.value.copy(isPlaying = false, positionMs = meta.durationMs)
                    break
                }

                val nrOn = noiseReductionEnabled
                if (nrOn != lastNrEnabled) {
                    dcBlocker.reset()
                    noiseReducer.reset()
                    lastNrEnabled = nrOn
                }

                AudioMath.applyGainAndLimitInPlace(
                    samples,
                    readCount,
                    gain,
                    dcBlocker = if (!nrOn && gain > 1.001f) dcBlocker else null,
                    noiseReducer = if (nrOn) noiseReducer else null
                )
                track.write(samples, 0, readCount)

                val now = System.currentTimeMillis()
                if (now - lastUiMs >= 45L) {
                    lastUiMs = now
                    _state.value = _state.value.copy(
                        isPlaying = true,
                        positionMs = reader.currentPositionMs()
                    )
                }
            }
        } catch (_: Throwable) {
            // Safely stop playback on unexpected IO error
        } finally {
            playingFlag.set(false)
            runCatching { reader?.close() }
            runCatching {
                track.stop()
                track.release()
            }
            _state.value = _state.value.copy(isPlaying = false)
        }
    }
}
