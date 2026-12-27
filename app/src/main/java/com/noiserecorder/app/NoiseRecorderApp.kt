package com.noiserecorder.app

import android.app.Application
import com.noiserecorder.app.audio.AudioCaptureEngine
import com.noiserecorder.app.model.LiveRecordingSnapshot
import com.noiserecorder.app.storage.AppPreferences
import com.noiserecorder.app.storage.ExportedVideoRepository
import com.noiserecorder.app.storage.RecordingRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

class NoiseRecorderApp : Application() {

    lateinit var repository: RecordingRepository
        private set
    lateinit var videoRepository: ExportedVideoRepository
        private set
    lateinit var prefs: AppPreferences
        private set
    lateinit var captureEngine: AudioCaptureEngine
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _liveSnapshot = MutableStateFlow(LiveRecordingSnapshot())
    val liveSnapshot: StateFlow<LiveRecordingSnapshot> = _liveSnapshot.asStateFlow()

    private val _recoveredCount = MutableStateFlow(0)
    val recoveredCount: StateFlow<Int> = _recoveredCount.asStateFlow()

    private val _libraryRevision = MutableStateFlow(0L)
    val libraryRevision: StateFlow<Long> = _libraryRevision.asStateFlow()

    private val _videoLibraryRevision = MutableStateFlow(0L)
    val videoLibraryRevision: StateFlow<Long> = _videoLibraryRevision.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        repository = RecordingRepository(File(filesDir, "recordings"))
        videoRepository = ExportedVideoRepository(File(filesDir, "videos"))
        prefs = AppPreferences(this)
        captureEngine = AudioCaptureEngine(this)

        _liveSnapshot.value = LiveRecordingSnapshot(
            thresholdDbfs = prefs.thresholdDbfs,
            monitorGain = prefs.monitorGain,
            diagnostics = captureEngine.probeDiagnosticsOnly(prefs.audioSourcePreference)
        )

        // Crash recovery scan on startup
        appScope.launch {
            val recovered = repository.recoverIncompleteRecordings(
                activeRecordingId = _liveSnapshot.value.activeRecordingId
            )
            if (recovered.isNotEmpty()) {
                _recoveredCount.value = recovered.size
                notifyLibraryChanged()
            }
        }
    }

    fun updateLiveSnapshot(transform: (LiveRecordingSnapshot) -> LiveRecordingSnapshot) {
        _liveSnapshot.value = transform(_liveSnapshot.value)
    }

    fun notifyLibraryChanged() {
        _libraryRevision.value = System.currentTimeMillis()
    }

    fun notifyVideoLibraryChanged() {
        _videoLibraryRevision.value = System.currentTimeMillis()
    }

    fun consumeRecoveredNotice() {
        _recoveredCount.value = 0
    }
}
