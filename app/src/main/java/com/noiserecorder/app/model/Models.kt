package com.noiserecorder.app.model

enum class AudioSourcePreference(val label: String, val shortDesc: String) {
    AUTO_UNPROCESSED("纯净优先 (UNPROCESSED)", "减少系统降噪吃掉微弱脚步声，默认推荐"),
    HIGH_SENSITIVITY_MIC("高灵敏度 (MIC)", "硬件前置增益通常更大，录得更响"),
    VOICE_RECOGNITION("语音识别 (VOICE_RECOGNITION)", "平衡响度与原始性，适合部分机型")
}

enum class RecordingState {
    IDLE,
    RECORDING,
    PAUSED_INTERRUPTED
}

data class AudioSegment(
    val fileName: String,
    val startEpochMs: Long,
    val startSampleOffset: Long,
    val sampleCount: Long
)

data class NoiseEvent(
    val id: String,
    val offsetMs: Long,
    val epochMs: Long,
    val peakDbfs: Float,
    val label: String = "脚步/噪音"
)

data class RecordingMeta(
    val id: String,
    val displayName: String,
    val startEpochMs: Long,
    val durationMs: Long,
    val totalSamples: Long,
    val sampleRate: Int,
    val channels: Int = 1,
    val audioSourceName: String,
    val audioEffectsSummary: String,
    val peakDbfs: Float,
    val thresholdDbfs: Float,
    val totalBytes: Long,
    val status: String, // "recording", "completed", "recovered", "low_storage"
    val segments: List<AudioSegment>,
    val events: List<NoiseEvent>,
    // P1 reserved fields
    val note: String = "",
    val mode: String = "continuous"
) {
    val eventCount: Int get() = events.size
    val isRecovered: Boolean get() = status == "recovered"
    val isLowStorageStopped: Boolean get() = status == "low_storage"
}

data class RollingPoint(
    val timestampMs: Long,
    val peakDbfs: Float
)

data class AudioDiagnostics(
    val audioSourceName: String = "未初始化",
    val unprocessedPropertySupported: Boolean = false,
    val sampleRate: Int = 48000,
    val channelLabel: String = "单声道 PCM 16-bit",
    val nsStatus: String = "待检测",
    val aecStatus: String = "待检测",
    val agcStatus: String = "待检测",
    val formatSummary: String = "分段 WAV（无损，5 分钟/段）",
    val headphoneConnected: Boolean = false
)

data class ExportProgress(
    val active: Boolean = false,
    val title: String = "",
    val progress: Float = 0f,
    val detail: String = "",
    val canCancel: Boolean = true
)

data class ExportResult(
    val uriString: String,
    val filePath: String?,
    val displayName: String,
    val mimeType: String,
    val savedToGalleryOrMusic: Boolean,
    val locationHint: String
)

// Reserved for P1 scheduled recording / event-only / retention features
data class FutureSettingsStub(
    val scheduledEnabled: Boolean = false,
    val scheduleStartMinute: Int = 23 * 60,
    val scheduleEndMinute: Int = 7 * 60,
    val eventOnlyMode: Boolean = false,
    val preRollSeconds: Int = 10,
    val postRollSeconds: Int = 20,
    val autoCleanDays: Int = 0
)

data class LiveRecordingSnapshot(
    val state: RecordingState = RecordingState.IDLE,
    val activeRecordingId: String? = null,
    val startEpochMs: Long = 0L,
    val elapsedMs: Long = 0L,
    val currentDbfs: Float = -90f,
    val sessionPeakDbfs: Float = -90f,
    val hasLiveReading: Boolean = false,
    val thresholdDbfs: Float = -33f,
    val events: List<NoiseEvent> = emptyList(),
    val rollingPoints: List<RollingPoint> = emptyList(),
    val monitorEnabled: Boolean = false,
    val monitorGain: Float = 10f,
    val speakerWarningVisible: Boolean = false,
    val interruptionMessage: String? = null,
    val storageWarningMessage: String? = null,
    val diagnostics: AudioDiagnostics = AudioDiagnostics(),
    val lastCompletedRecordingId: String? = null
)
