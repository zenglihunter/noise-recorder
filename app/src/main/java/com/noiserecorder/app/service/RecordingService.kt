package com.noiserecorder.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.AudioTrack
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.noiserecorder.app.MainActivity
import com.noiserecorder.app.NoiseRecorderApp
import com.noiserecorder.app.R
import com.noiserecorder.app.audio.AudioCaptureEngine
import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.audio.EventDebouncer
import com.noiserecorder.app.model.AudioDiagnostics
import com.noiserecorder.app.model.AudioSegment
import com.noiserecorder.app.model.RecordingMeta
import com.noiserecorder.app.model.RecordingState
import com.noiserecorder.app.model.RollingPoint
import com.noiserecorder.app.storage.SegmentWavWriter
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.math.max

class RecordingService : Service() {

    companion object {
        const val ACTION_START = "com.noiserecorder.app.action.START"
        const val ACTION_STOP = "com.noiserecorder.app.action.STOP"
        const val ACTION_RESUME = "com.noiserecorder.app.action.RESUME"
        const val ACTION_PAUSE = "com.noiserecorder.app.action.PAUSE"
        const val ACTION_UPDATE_THRESHOLD = "com.noiserecorder.app.action.UPDATE_THRESHOLD"
        const val ACTION_UPDATE_MONITOR = "com.noiserecorder.app.action.UPDATE_MONITOR"
        const val ACTION_RESET_PEAK = "com.noiserecorder.app.action.RESET_PEAK"
        const val ACTION_CLEAR_EVENTS = "com.noiserecorder.app.action.CLEAR_EVENTS"

        const val EXTRA_THRESHOLD_DBFS = "threshold_dbfs"
        const val EXTRA_MONITOR_ENABLED = "monitor_enabled"
        const val EXTRA_MONITOR_GAIN = "monitor_gain"

        private const val CHANNEL_ID = "noise_recording_channel"
        private const val NOTIF_ID = 1001
        private const val MIN_START_FREE_BYTES = 80L * 1024L * 1024L
        private const val LOW_STORAGE_STOP_BYTES = 40L * 1024L * 1024L
        private const val ROLLING_WINDOW_MS = 130_000L // Retain >= 2 minutes for instant window switching
        private const val ROLLING_BUCKET_MS = 150L
        private const val STORAGE_CHECK_INTERVAL_MS = 5000L
        private const val META_SAVE_INTERVAL_MS = 4000L
        private const val UI_UPDATE_INTERVAL_MS = 150L
        private const val NUMBER_UPDATE_INTERVAL_MS = 500L
        private const val NOTIF_UPDATE_INTERVAL_MS = 1000L
        private const val WAKE_LOCK_TIMEOUT_MS = 12L * 60L * 60L * 1000L

        fun startRecording(context: Context) {
            val intent = Intent(context, RecordingService::class.java).apply { action = ACTION_START }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun sendCommand(context: Context, action: String, block: Intent.() -> Unit = {}) {
            val intent = Intent(context, RecordingService::class.java).apply {
                this.action = action
                block()
            }
            context.startService(intent)
        }
    }

    private lateinit var app: NoiseRecorderApp
    private lateinit var notificationManager: NotificationManager
    private lateinit var audioManager: AudioManager
    private var wakeLock: PowerManager.WakeLock? = null
    private var audioFocusRequest: AudioFocusRequest? = null

    private val isLoopRunning = AtomicBoolean(false)
    private val isPaused = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)
    private val stoppedReasonRef = AtomicReference("completed")
    private val interruptionMessageRef = AtomicReference<String?>(null)
    private val storageWarningRef = AtomicReference<String?>(null)

    @Volatile private var thresholdDbfs: Float = AudioMath.DEFAULT_THRESHOLD_DBFS
    @Volatile private var monitorEnabled: Boolean = false
    @Volatile private var monitorGain: Float = 1f
    @Volatile private var sessionPeakDbfs: Float = AudioMath.MIN_DBFS
    @Volatile private var sessionAvgDbfs: Float = AudioMath.MIN_DBFS
    private var sessionSumDbfs: Double = 0.0
    private var sessionSampleCount: Long = 0L

    private var workerThread: Thread? = null
    private var activeRecordingId: String? = null
    private var recordingStartEpochMs: Long = 0L
    private var activeWriter: SegmentWavWriter? = null
    private var activeDiagnostics: AudioDiagnostics = AudioDiagnostics()
    private val debouncer = EventDebouncer(2000L)
    private val rollingPoints = ArrayDeque<RollingPoint>()
    private val rollingLock = Any()

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (isLoopRunning.get() && !isPaused.get()) {
                    interruptionMessageRef.set("来电或其他应用占用音频，录音已自动暂停")
                    isPaused.set(true)
                    updateNotification(paused = true)
                    pushLivePausedState()
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (isLoopRunning.get() && isPaused.get()) {
                    interruptionMessageRef.set("音频中断已结束，点击「继续录音」恢复")
                    pushLivePausedState()
                    updateNotification(paused = true)
                }
            }
        }
    }

    private val recordingCallback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
                if (!isLoopRunning.get() || isPaused.get()) return
                val ours = configs.firstOrNull { it.clientAudioSessionId == currentAudioSessionId }
                if (ours != null && ours.isClientSilenced) {
                    interruptionMessageRef.set("系统静音了麦克风（可能来电），已自动暂停")
                    isPaused.set(true)
                    updateNotification(paused = true)
                    pushLivePausedState()
                }
            }
        }
    } else null

    @Volatile private var currentAudioSessionId: Int = -1

    override fun onCreate() {
        super.onCreate()
        app = application as NoiseRecorderApp
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        thresholdDbfs = app.prefs.thresholdDbfs
        monitorGain = app.prefs.monitorGain
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (!isLoopRunning.get()) {
                    beginNewSession()
                }
            }
            ACTION_STOP -> {
                stoppedReasonRef.set("completed")
                stopRequested.set(true)
                if (!isLoopRunning.get()) {
                    stopForegroundAndSelf()
                }
            }
            ACTION_PAUSE -> {
                if (isLoopRunning.get() && !isPaused.get()) {
                    interruptionMessageRef.set("已手动暂停，点击「继续录音」恢复")
                    isPaused.set(true)
                    updateNotification(paused = true)
                    pushLivePausedState()
                }
            }
            ACTION_RESUME -> {
                if (isLoopRunning.get() && isPaused.get()) {
                    requestAudioFocus()
                    interruptionMessageRef.set(null)
                    isPaused.set(false)
                    updateNotification(paused = false)
                }
            }
            ACTION_UPDATE_THRESHOLD -> {
                val value = intent.getFloatExtra(EXTRA_THRESHOLD_DBFS, thresholdDbfs)
                    .coerceIn(AudioMath.MIN_THRESHOLD_DBFS, AudioMath.MAX_THRESHOLD_DBFS)
                thresholdDbfs = value
                app.prefs.thresholdDbfs = value
                app.updateLiveSnapshot { it.copy(thresholdDbfs = value) }
            }
            ACTION_UPDATE_MONITOR -> {
                if (intent.hasExtra(EXTRA_MONITOR_ENABLED)) {
                    monitorEnabled = intent.getBooleanExtra(EXTRA_MONITOR_ENABLED, false)
                }
                if (intent.hasExtra(EXTRA_MONITOR_GAIN)) {
                    val g = intent.getFloatExtra(EXTRA_MONITOR_GAIN, monitorGain)
                        .coerceIn(AudioMath.MIN_GAIN, AudioMath.MAX_GAIN)
                    monitorGain = g
                    app.prefs.monitorGain = g
                }
                val headphone = app.captureEngine.isHeadphoneConnected()
                app.updateLiveSnapshot {
                    it.copy(
                        monitorEnabled = monitorEnabled,
                        monitorGain = monitorGain,
                        speakerWarningVisible = monitorEnabled && !headphone,
                        diagnostics = it.diagnostics.copy(headphoneConnected = headphone)
                    )
                }
            }
            ACTION_RESET_PEAK -> {
                sessionPeakDbfs = AudioMath.MIN_DBFS
                synchronized(rollingLock) {
                    sessionSumDbfs = 0.0
                    sessionSampleCount = 0L
                    sessionAvgDbfs = AudioMath.MIN_DBFS
                }
                app.updateLiveSnapshot {
                    it.copy(
                        sessionPeakDbfs = AudioMath.MIN_DBFS,
                        recordingAvgDbfs = AudioMath.MIN_DBFS
                    )
                }
            }
            ACTION_CLEAR_EVENTS -> {
                debouncer.clear()
                app.updateLiveSnapshot { it.copy(events = emptyList()) }
            }
        }
        return START_NOT_STICKY
    }

    private fun beginNewSession() {
        val availableBytes = app.repository.getAvailableBytes()
        if (availableBytes in 1 until MIN_START_FREE_BYTES) {
            storageWarningRef.set("存储空间不足（剩余 ${AudioMath.formatFileSize(availableBytes)}），请先清理空间后再录")
            app.updateLiveSnapshot {
                it.copy(
                    state = RecordingState.IDLE,
                    storageWarningMessage = storageWarningRef.get()
                )
            }
            stopSelf()
            return
        }

        storageWarningRef.set(null)
        interruptionMessageRef.set(null)
        stoppedReasonRef.set("completed")
        stopRequested.set(false)
        isPaused.set(false)
        isLoopRunning.set(true)
        sessionPeakDbfs = AudioMath.MIN_DBFS
        debouncer.clear()
        synchronized(rollingLock) {
            rollingPoints.clear()
            sessionSumDbfs = 0.0
            sessionSampleCount = 0L
            sessionAvgDbfs = AudioMath.MIN_DBFS
        }

        recordingStartEpochMs = System.currentTimeMillis()
        val id = "rec_${AudioMath.formatFileTimestamp(recordingStartEpochMs)}_${UUID.randomUUID().toString().take(4)}"
        activeRecordingId = id

        val startNotif = buildNotification(
            paused = false,
            elapsedMs = 0L,
            peakDbfs = AudioMath.MIN_DBFS,
            eventCount = 0
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIF_ID,
                startNotif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIF_ID, startNotif)
        }

        acquireWakeLock()
        requestAudioFocus()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            recordingCallback?.let { cb ->
                audioManager.registerAudioRecordingCallback(cb, null)
            }
        }

        app.updateLiveSnapshot {
            it.copy(
                state = RecordingState.RECORDING,
                activeRecordingId = id,
                startEpochMs = recordingStartEpochMs,
                elapsedMs = 0L,
                currentDbfs = AudioMath.MIN_DBFS,
                sessionPeakDbfs = AudioMath.MIN_DBFS,
                recordingAvgDbfs = AudioMath.MIN_DBFS,
                hasLiveReading = false,
                events = emptyList(),
                rollingPoints = emptyList(),
                interruptionMessage = null,
                storageWarningMessage = null,
                lastCompletedRecordingId = null,
                speakerWarningVisible = monitorEnabled && !app.captureEngine.isHeadphoneConnected()
            )
        }

        workerThread = thread(name = "NoiseRecorderLoop", priority = Thread.MAX_PRIORITY) {
            runRecordingLoop(id, recordingStartEpochMs)
        }
    }

    private fun runRecordingLoop(recordingId: String, startEpochMs: Long) {
        val dir = app.repository.createRecordingDir(recordingId)
        val displayName = "噪音录音 ${AudioMath.formatShortDateTime(startEpochMs)}"
        var opened: AudioCaptureEngine.OpenedRecorder? = null
        var monitorTrack: AudioTrack? = null
        var writer: SegmentWavWriter? = null

        try {
            opened = app.captureEngine.openRecorder(app.prefs.audioSourcePreference)
            val sampleRate = opened.sampleRate
            currentAudioSessionId = opened.audioRecord.audioSessionId
            activeDiagnostics = opened.diagnostics

            val fxSummary = "NS:${opened.diagnostics.nsStatus} | AEC:${opened.diagnostics.aecStatus} | AGC:${opened.diagnostics.agcStatus}"
            app.updateLiveSnapshot { it.copy(diagnostics = opened.diagnostics) }

            writer = SegmentWavWriter(
                recordingDir = dir,
                sampleRate = sampleRate,
                segmentDurationSec = 300,
                onSegmentListChanged = { segs ->
                    saveSessionMeta(
                        id = recordingId,
                        displayName = displayName,
                        startEpochMs = startEpochMs,
                        sampleRate = sampleRate,
                        sourceName = opened.sourceName,
                        fxSummary = fxSummary,
                        segments = segs,
                        status = "recording"
                    )
                }
            )
            activeWriter = writer

            // Save initial manifest right away for crash recovery visibility
            saveSessionMeta(
                id = recordingId,
                displayName = displayName,
                startEpochMs = startEpochMs,
                sampleRate = sampleRate,
                sourceName = opened.sourceName,
                fxSummary = fxSummary,
                segments = emptyList(),
                status = "recording"
            )

            opened.audioRecord.startRecording()

            val readChunkSize = 1024 // ~21ms at 48kHz for low-latency curve & crisp event timing
            val rawSamples = ShortArray(readChunkSize)
            val monitorSamples = ShortArray(readChunkSize)
            val monitorDcBlocker = AudioMath.DcBlocker(sampleRate)

            var lastUiUpdateMs = 0L
            var lastNumberUpdateMs = 0L
            var lastNotifUpdateMs = 0L
            var lastMetaSaveMs = 0L
            var lastStorageCheckMs = System.currentTimeMillis()
            var lastWakeRefreshMs = System.currentTimeMillis()

            var bucketPeakDbfs = AudioMath.MIN_DBFS
            var bucketStartWallMs = startEpochMs
            var smoothedRmsDbfs = AudioMath.MIN_DBFS
            var displayedRmsDbfs = AudioMath.MIN_DBFS
            var firstMeterSample = true

            while (!stopRequested.get()) {
                val nowWallMs = System.currentTimeMillis()

                // Periodic storage space guard
                if (nowWallMs - lastStorageCheckMs >= STORAGE_CHECK_INTERVAL_MS) {
                    lastStorageCheckMs = nowWallMs
                    val freeBytes = app.repository.getAvailableBytes()
                    if (freeBytes in 1 until LOW_STORAGE_STOP_BYTES) {
                        storageWarningRef.set("存储空间不足（剩余 ${AudioMath.formatFileSize(freeBytes)}），已自动停止并保存已有录音")
                        stoppedReasonRef.set("low_storage")
                        stopRequested.set(true)
                        break
                    }
                }

                // Refresh wake lock well before 12h timeout for overnight sessions
                if (nowWallMs - lastWakeRefreshMs >= 6L * 60L * 60L * 1000L) {
                    lastWakeRefreshMs = nowWallMs
                    acquireWakeLock()
                }

                if (isPaused.get()) {
                    // Release mic cleanly so incoming call has uninterrupted access
                    runCatching {
                        if (opened.audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                            opened.audioRecord.stop()
                        }
                    }
                    writer.pauseSegment()
                    runCatching { monitorTrack?.pause(); monitorTrack?.flush() }
                    saveSessionMeta(
                        id = recordingId,
                        displayName = displayName,
                        startEpochMs = startEpochMs,
                        sampleRate = sampleRate,
                        sourceName = opened.sourceName,
                        fxSummary = fxSummary,
                        segments = writer.getSegmentsSnapshot(),
                        status = "recording"
                    )
                    while (isPaused.get() && !stopRequested.get()) {
                        Thread.sleep(150L)
                    }
                    if (stopRequested.get()) break

                    // Resume with fresh AudioRecord start
                    runCatching { opened.audioRecord.startRecording() }
                    bucketPeakDbfs = AudioMath.MIN_DBFS
                    bucketStartWallMs = System.currentTimeMillis()
                    continue
                }

                val readCount = opened.audioRecord.read(rawSamples, 0, readChunkSize)
                if (readCount <= 0) {
                    if (readCount == AudioRecord.ERROR_INVALID_OPERATION || readCount == AudioRecord.ERROR_BAD_VALUE) {
                        Thread.sleep(20L)
                    }
                    continue
                }

                val chunkEpochMs = System.currentTimeMillis()
                val offsetBeforeMs = writer.getDurationMs()

                // Write untouched raw PCM FIRST (gain never touches saved file!)
                writer.writeSamples(rawSamples, readCount, chunkEpochMs)

                // Peak for curve spikes, max & events; RMS for calm meter number & session average
                val peak16 = AudioMath.computePeakAmplitude(rawSamples, readCount)
                val instantPeakDbfs = AudioMath.peakToDbfs(peak16)
                val instantRmsDbfs = AudioMath.computeRmsDbfs(rawSamples, readCount)

                smoothedRmsDbfs = when {
                    firstMeterSample -> instantRmsDbfs
                    instantRmsDbfs >= smoothedRmsDbfs -> smoothedRmsDbfs * 0.45f + instantRmsDbfs * 0.55f
                    else -> smoothedRmsDbfs * 0.90f + instantRmsDbfs * 0.10f
                }
                if (firstMeterSample || chunkEpochMs - lastNumberUpdateMs >= NUMBER_UPDATE_INTERVAL_MS) {
                    displayedRmsDbfs = smoothedRmsDbfs
                    lastNumberUpdateMs = chunkEpochMs
                }
                firstMeterSample = false

                if (instantPeakDbfs > sessionPeakDbfs) {
                    sessionPeakDbfs = instantPeakDbfs
                }
                if (instantRmsDbfs > AudioMath.MIN_DBFS + 0.5f) {
                    synchronized(rollingLock) {
                        sessionSumDbfs += instantRmsDbfs.toDouble()
                        sessionSampleCount++
                        sessionAvgDbfs = (sessionSumDbfs / sessionSampleCount.toDouble()).toFloat()
                    }
                }
                if (instantPeakDbfs > bucketPeakDbfs) {
                    bucketPeakDbfs = instantPeakDbfs
                }

                // Trigger/merge debounced event strictly on peak dBFS
                debouncer.onSamplePeak(
                    offsetMs = offsetBeforeMs,
                    epochMs = chunkEpochMs,
                    peakDbfs = instantPeakDbfs,
                    thresholdDbfs = thresholdDbfs
                )

                // Rolling 2-minute loudness history bucket (peak-preserving so footsteps stay spiky!)
                if (chunkEpochMs - bucketStartWallMs >= ROLLING_BUCKET_MS) {
                    synchronized(rollingLock) {
                        rollingPoints.addLast(RollingPoint(chunkEpochMs, bucketPeakDbfs))
                        val cutoff = chunkEpochMs - ROLLING_WINDOW_MS
                        while (rollingPoints.isNotEmpty() && rollingPoints.first().timestampMs < cutoff) {
                            rollingPoints.removeFirst()
                        }
                    }
                    bucketPeakDbfs = AudioMath.MIN_DBFS
                    bucketStartWallMs = chunkEpochMs
                }

                // Optional live headphone monitoring (soft-limited + DC blocker, never alters raw WAV)
                if (monitorEnabled) {
                    if (monitorTrack == null) {
                        monitorDcBlocker.reset()
                        monitorTrack = runCatching {
                            app.captureEngine.createMonitorTrack(sampleRate).also { it.play() }
                        }.getOrNull()
                    }
                    if (monitorTrack != null) {
                        System.arraycopy(rawSamples, 0, monitorSamples, 0, readCount)
                        AudioMath.applyGainAndLimitInPlace(monitorSamples, readCount, monitorGain, monitorDcBlocker)
                        monitorTrack.write(monitorSamples, 0, readCount, AudioTrack.WRITE_NON_BLOCKING)
                    }
                } else if (monitorTrack != null) {
                    runCatching {
                        monitorTrack.stop()
                        monitorTrack.release()
                    }
                    monitorTrack = null
                }

                // Throttled UI state emission (~150 ms for curve; big meter number itself updates every 500 ms)
                if (chunkEpochMs - lastUiUpdateMs >= UI_UPDATE_INTERVAL_MS) {
                    lastUiUpdateMs = chunkEpochMs
                    val rollingSnapshot = synchronized(rollingLock) { rollingPoints.toList() }
                    val eventsSnapshot = debouncer.snapshot()
                    val elapsedMs = writer.getDurationMs()
                    val curPeak = sessionPeakDbfs
                    val curAvg = sessionAvgDbfs
                    val curDisplay = displayedRmsDbfs
                    app.updateLiveSnapshot {
                        it.copy(
                            state = RecordingState.RECORDING,
                            activeRecordingId = recordingId,
                            elapsedMs = elapsedMs,
                            currentDbfs = curDisplay,
                            sessionPeakDbfs = curPeak,
                            recordingAvgDbfs = curAvg,
                            hasLiveReading = true,
                            events = eventsSnapshot,
                            rollingPoints = rollingSnapshot,
                            interruptionMessage = interruptionMessageRef.get(),
                            storageWarningMessage = storageWarningRef.get()
                        )
                    }
                }

                // Periodic notification update (~1 Hz)
                if (chunkEpochMs - lastNotifUpdateMs >= NOTIF_UPDATE_INTERVAL_MS) {
                    lastNotifUpdateMs = chunkEpochMs
                    updateNotification(paused = false)
                }

                // Periodic metadata checkpoint for crash recovery
                if (chunkEpochMs - lastMetaSaveMs >= META_SAVE_INTERVAL_MS) {
                    lastMetaSaveMs = chunkEpochMs
                    saveSessionMeta(
                        id = recordingId,
                        displayName = displayName,
                        startEpochMs = startEpochMs,
                        sampleRate = sampleRate,
                        sourceName = opened.sourceName,
                        fxSummary = fxSummary,
                        segments = writer.getSegmentsSnapshot(),
                        status = "recording"
                    )
                }
            }

            // Finalize writer & meta cleanly
            writer.close()
            activeWriter = null
            val finalStatus = stoppedReasonRef.get()
            val finalSegments = writer.getSegmentsSnapshot()
            if (finalSegments.isNotEmpty() && writer.getTotalSamples() > 0L) {
                saveSessionMeta(
                    id = recordingId,
                    displayName = displayName,
                    startEpochMs = startEpochMs,
                    sampleRate = sampleRate,
                    sourceName = opened.sourceName,
                    fxSummary = fxSummary,
                    segments = finalSegments,
                    status = finalStatus
                )
                app.notifyLibraryChanged()
                app.updateLiveSnapshot {
                    it.copy(
                        state = RecordingState.IDLE,
                        activeRecordingId = null,
                        elapsedMs = writer.getDurationMs(),
                        hasLiveReading = false,
                        events = debouncer.snapshot(),
                        lastCompletedRecordingId = recordingId,
                        interruptionMessage = null,
                        storageWarningMessage = storageWarningRef.get()
                    )
                }
            } else {
                app.repository.deleteRecording(recordingId)
                app.updateLiveSnapshot {
                    it.copy(
                        state = RecordingState.IDLE,
                        activeRecordingId = null,
                        hasLiveReading = false,
                        interruptionMessage = null,
                        storageWarningMessage = storageWarningRef.get()
                    )
                }
            }
        } catch (t: Throwable) {
            runCatching { writer?.close() }
            activeWriter = null
            app.repository.recoverIncompleteRecordings()
            app.notifyLibraryChanged()
            app.updateLiveSnapshot {
                it.copy(
                    state = RecordingState.IDLE,
                    activeRecordingId = null,
                    hasLiveReading = false,
                    interruptionMessage = "录音出错已保存已有内容：${t.localizedMessage ?: "未知错误"}"
                )
            }
        } finally {
            currentAudioSessionId = -1
            runCatching {
                monitorTrack?.stop()
                monitorTrack?.release()
            }
            opened?.release()
            activeWriter = null
            isLoopRunning.set(false)
            isPaused.set(false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                recordingCallback?.let { cb ->
                    runCatching { audioManager.unregisterAudioRecordingCallback(cb) }
                }
            }
            abandonAudioFocus()
            releaseWakeLock()
            stopForegroundAndSelf()
        }
    }

    private fun pushLivePausedState() {
        val elapsedMs = activeWriter?.getDurationMs() ?: app.liveSnapshot.value.elapsedMs
        app.updateLiveSnapshot {
            it.copy(
                state = RecordingState.PAUSED_INTERRUPTED,
                elapsedMs = elapsedMs,
                hasLiveReading = false,
                interruptionMessage = interruptionMessageRef.get()
            )
        }
    }

    private fun saveSessionMeta(
        id: String,
        displayName: String,
        startEpochMs: Long,
        sampleRate: Int,
        sourceName: String,
        fxSummary: String,
        segments: List<AudioSegment>,
        status: String
    ) {
        val totalSamples = segments.sumOf { it.sampleCount }
        val durationMs = if (sampleRate > 0) (totalSamples * 1000L) / sampleRate else 0L
        val totalBytes = segments.sumOf { it.sampleCount * 2L + 44L }
        val meta = RecordingMeta(
            id = id,
            displayName = displayName,
            startEpochMs = startEpochMs,
            durationMs = durationMs,
            totalSamples = totalSamples,
            sampleRate = sampleRate,
            channels = 1,
            audioSourceName = sourceName,
            audioEffectsSummary = fxSummary,
            peakDbfs = sessionPeakDbfs,
            thresholdDbfs = thresholdDbfs,
            totalBytes = totalBytes,
            status = status,
            segments = segments,
            events = debouncer.snapshot()
        )
        runCatching { app.repository.saveMetaAtomic(meta) }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "持续录音通知",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "夜间锁屏录音时显示时长、峰值与快捷停止按钮"
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(paused: Boolean) {
        val notif = buildNotification(
            paused = paused,
            elapsedMs = activeWriter?.getDurationMs() ?: app.liveSnapshot.value.elapsedMs,
            peakDbfs = sessionPeakDbfs,
            eventCount = debouncer.snapshot().size
        )
        notificationManager.notify(NOTIF_ID, notif)
    }

    private fun buildNotification(
        paused: Boolean,
        elapsedMs: Long,
        peakDbfs: Float,
        eventCount: Int
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = Intent(this, RecordingService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val peakText = if (peakDbfs <= AudioMath.MIN_DBFS + 0.5f) "-- dB" else {
            AudioMath.formatDbWithUnit(peakDbfs, app.prefs.calibrationOffsetDb)
        }
        val startClock = if (recordingStartEpochMs > 0L) AudioMath.formatClock(recordingStartEpochMs) else ""
        val title = if (paused) "录音已暂停（音频中断）" else "正在录制 · $startClock 开始"
        val body = "已录 ${AudioMath.formatDurationAlwaysHours(elapsedMs)} · 峰值 $peakText · 事件 $eventCount 条"

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_recording)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(contentPending)

        if (paused) {
            val resumeIntent = Intent(this, RecordingService::class.java).apply { action = ACTION_RESUME }
            val resumePending = PendingIntent.getService(
                this,
                2,
                resumeIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(0, "继续录音", resumePending)
        }
        builder.addAction(0, "停止并保存", stopPending)
        return builder.build()
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (wakeLock == null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NoiseRecorder::CaptureLock").apply {
                setReferenceCounted(false)
            }
        }
        wakeLock?.acquire(WAKE_LOCK_TIMEOUT_MS)
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
    }

    private fun requestAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setOnAudioFocusChangeListener(focusChangeListener)
                .setAcceptsDelayedFocusGain(true)
                .build()
            audioFocusRequest = req
            audioManager.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                focusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            audioFocusRequest = null
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(focusChangeListener)
        }
    }

    private fun stopForegroundAndSelf() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopRequested.set(true)
        super.onDestroy()
    }
}
