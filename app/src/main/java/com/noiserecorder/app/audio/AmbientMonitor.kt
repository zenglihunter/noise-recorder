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
    private val onReading: (dbfs: Float, rollingPoints: List<RollingPoint>, diagnostics: AudioDiagnostics?) -> Unit,
    private val onMicBusyChanged: (busy: Boolean) -> Unit
) {
    private val running = AtomicBoolean(false)
    @Volatile private var worker: Thread? = null
    private val lock = Any()

    companion object {
        private const val ROLLING_WINDOW_MS = 180_000L
        private const val ROLLING_BUCKET_MS = 150L
        private const val UI_EMIT_INTERVAL_MS = 65L
    }

    fun start(preference: AudioSourcePreference) {
        synchronized(lock) {
            if (running.get()) return
            running.set(true)
            worker = thread(name = "AmbientMonitorLoop") {
                runLoop(preference)
            }
        }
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
            var lastEmitMs = 0L
            var bucketStartMs = System.currentTimeMillis()
            var bucketPeak = AudioMath.MIN_DBFS
            var smoothedDbfs = AudioMath.MIN_DBFS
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
                val peak16 = AudioMath.computePeakAmplitude(buffer, read)
                val instantDbfs = AudioMath.peakToDbfs(peak16)

                // Fast attack for footsteps, smooth decay so 1-decimal digits & needle feel natural
                smoothedDbfs = when {
                    firstSample -> instantDbfs
                    instantDbfs >= smoothedDbfs -> smoothedDbfs * 0.25f + instantDbfs * 0.75f
                    else -> smoothedDbfs * 0.72f + instantDbfs * 0.28f
                }
                firstSample = false

                if (instantDbfs > bucketPeak) bucketPeak = instantDbfs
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
                    onReading(smoothedDbfs, rolling.toList(), diag)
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
