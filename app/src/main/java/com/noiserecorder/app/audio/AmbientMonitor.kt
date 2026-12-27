package com.noiserecorder.app.audio

import android.media.AudioRecord
import com.noiserecorder.app.model.AudioDiagnostics
import com.noiserecorder.app.model.AudioSourcePreference
import com.noiserecorder.app.model.RollingPoint
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Lightweight foreground-only ambient sound monitor.
 * Opens AudioRecord read-only without creating files, notifications, or wake locks.
 * Automatically stops when backgrounded, switching tabs, or before starting actual recording.
 */
class AmbientMonitor(
    private val captureEngine: AudioCaptureEngine,
    private val onReading: (ReadingSnapshot) -> Unit,
    private val onMicBusyChanged: (busy: Boolean) -> Unit
) {
    data class ReadingSnapshot(
        val dbfs: Float,
        val avgDbfs: Float,
        val maxDbfs: Float,
        val startEpochMs: Long,
        val nowEpochMs: Long,
        val rollingPoints: List<RollingPoint>,
        val diagnostics: AudioDiagnostics?
    )

    private val running = AtomicBoolean(false)
    private val resetRequested = AtomicBoolean(false)
    @Volatile private var worker: Thread? = null
    private val lock = Any()

    companion object {
        private const val ROLLING_WINDOW_MS = 130_000L // Retain >= 2 min for instant window switching
        private const val ROLLING_BUCKET_MS = 150L
        private const val UI_EMIT_INTERVAL_MS = 150L
        private const val NUMBER_UPDATE_INTERVAL_MS = 500L
    }

    fun start(preference: AudioSourcePreference) {
        synchronized(lock) {
            if (running.get()) return
            running.set(true)
            resetRequested.set(false)
            worker = thread(name = "AmbientMonitorLoop") {
                runLoop(preference)
            }
        }
    }

    fun resetSession() {
        resetRequested.set(true)
    }

    /**
     * Stops monitoring and waits briefly so AudioRecord is fully released before
     * RecordingService opens the microphone (prevents mic contention on HyperOS).
     */
    fun stop() {
        val threadToJoin: Thread?
        synchronized(lock) {
            running.set(false)
            threadToJoin = worker
            worker = null
        }
        threadToJoin?.join(700L)
    }

    fun isRunning(): Boolean = running.get()

    private fun runLoop(preference: AudioSourcePreference) {
        var opened: AudioCaptureEngine.OpenedRecorder? = null
        try {
            opened = captureEngine.openRecorder(preference)
            onMicBusyChanged(false)
            val diag = opened.diagnostics
            opened.audioRecord.startRecording()

            val chunkSize = 1024
            val buffer = ShortArray(chunkSize)
            val rolling = ArrayDeque<RollingPoint>()
            var sessionStartMs = System.currentTimeMillis()
            var lastEmitMs = 0L
            var lastNumberUpdateMs = 0L
            var bucketStartMs = sessionStartMs
            var bucketPeak = AudioMath.MIN_DBFS
            var smoothedRmsDbfs = AudioMath.MIN_DBFS
            var displayedRmsDbfs = AudioMath.MIN_DBFS
            var sessionMaxDbfs = AudioMath.MIN_DBFS
            var sessionSumRmsDbfs = 0.0
            var sessionSampleCount = 0L
            var firstSample = true

            while (running.get()) {
                val read = opened.audioRecord.read(buffer, 0, chunkSize)
                if (read <= 0) {
                    if (read == AudioRecord.ERROR_INVALID_OPERATION || read == AudioRecord.ERROR_BAD_VALUE) {
                        Thread.sleep(25L)
                    }
                    continue
                }
                val now = System.currentTimeMillis()
                if (resetRequested.compareAndSet(true, false)) {
                    rolling.clear()
                    sessionStartMs = now
                    bucketStartMs = now
                    bucketPeak = AudioMath.MIN_DBFS
                    sessionMaxDbfs = AudioMath.MIN_DBFS
                    sessionSumRmsDbfs = 0.0
                    sessionSampleCount = 0L
                    lastEmitMs = 0L
                    lastNumberUpdateMs = 0L
                }

                // Peak for curve spikes & session max; RMS for calm meter number & session average
                val peak16 = AudioMath.computePeakAmplitude(buffer, read)
                val instantPeakDbfs = AudioMath.peakToDbfs(peak16)
                val instantRmsDbfs = AudioMath.computeRmsDbfs(buffer, read)

                // Slow-weighted damping so quiet bedroom readings stay calm and steady
                smoothedRmsDbfs = when {
                    firstSample -> instantRmsDbfs
                    instantRmsDbfs >= smoothedRmsDbfs -> smoothedRmsDbfs * 0.45f + instantRmsDbfs * 0.55f
                    else -> smoothedRmsDbfs * 0.90f + instantRmsDbfs * 0.10f
                }
                if (firstSample || now - lastNumberUpdateMs >= NUMBER_UPDATE_INTERVAL_MS) {
                    displayedRmsDbfs = smoothedRmsDbfs
                    lastNumberUpdateMs = now
                }
                firstSample = false

                if (instantRmsDbfs > AudioMath.MIN_DBFS + 0.5f) {
                    sessionSumRmsDbfs += instantRmsDbfs.toDouble()
                    sessionSampleCount++
                }
                if (instantPeakDbfs > sessionMaxDbfs) {
                    sessionMaxDbfs = instantPeakDbfs
                }
                if (instantPeakDbfs > bucketPeak) bucketPeak = instantPeakDbfs
                if (now - bucketStartMs >= ROLLING_BUCKET_MS) {
                    rolling.addLast(RollingPoint(now, bucketPeak))
                    val cutoff = now - ROLLING_WINDOW_MS
                    while (rolling.isNotEmpty() && rolling.first().timestampMs < cutoff) {
                        rolling.removeFirst()
                    }
                    bucketPeak = AudioMath.MIN_DBFS
                    bucketStartMs = now
                }

                if (now - lastEmitMs >= UI_EMIT_INTERVAL_MS) {
                    lastEmitMs = now
                    val avgDbfs = if (sessionSampleCount > 0L) {
                        (sessionSumRmsDbfs / sessionSampleCount.toDouble()).toFloat()
                    } else {
                        AudioMath.MIN_DBFS
                    }
                    onReading(
                        ReadingSnapshot(
                            dbfs = displayedRmsDbfs,
                            avgDbfs = avgDbfs,
                            maxDbfs = sessionMaxDbfs,
                            startEpochMs = sessionStartMs,
                            nowEpochMs = now,
                            rollingPoints = rolling.toList(),
                            diagnostics = diag
                        )
                    )
                }
            }
        } catch (_: Throwable) {
            if (running.get()) {
                onMicBusyChanged(true)
            }
        } finally {
            opened?.release()
            running.set(false)
        }
    }
}
