package com.noiserecorder.app.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import com.noiserecorder.app.model.AudioDiagnostics
import com.noiserecorder.app.model.AudioSourcePreference

/**
 * Probes AudioRecord according to user preference (default UNPROCESSED -> VOICE_RECOGNITION -> MIC;
 * optional MIC-first or VOICE_RECOGNITION-first for louder hardware preamp gain),
 * picks 48 kHz -> 44.1 kHz, explicitly disables NS / AEC / AGC AudioEffects,
 * and manages optional live headphone monitoring with soft limiter up to 50x.
 */
class AudioCaptureEngine(private val context: Context) {

    data class OpenedRecorder(
        val audioRecord: AudioRecord,
        val sampleRate: Int,
        val sourceId: Int,
        val sourceName: String,
        val bufferSizeBytes: Int,
        val diagnostics: AudioDiagnostics,
        private val attachedEffects: List<AutoCloseable>
    ) {
        fun release() {
            runCatching {
                if (audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    audioRecord.stop()
                }
            }
            attachedEffects.forEach { effect ->
                runCatching {
                    when (effect) {
                        is NoiseSuppressor -> effect.release()
                        is AcousticEchoCanceler -> effect.release()
                        is AutomaticGainControl -> effect.release()
                        else -> effect.close()
                    }
                }
            }
            runCatching { audioRecord.release() }
        }
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun isHeadphoneConnected(): Boolean {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return outputs.any { d ->
            d.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                d.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                d.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                d.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                d.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                d.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (android.os.Build.VERSION.SDK_INT >= 31 &&
                    (d.type == AudioDeviceInfo.TYPE_BLE_HEADSET || d.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
        }
    }

    fun probeDiagnosticsOnly(preference: AudioSourcePreference = AudioSourcePreference.VOICE_RECOGNITION): AudioDiagnostics {
        val propSupported = audioManager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val hint = when (preference) {
            AudioSourcePreference.VOICE_RECOGNITION -> "VOICE_RECOGNITION（清晰平衡默认）"
            AudioSourcePreference.HIGH_SENSITIVITY_MIC -> "MIC（系统同款高响度）"
            AudioSourcePreference.AUTO_UNPROCESSED -> if (propSupported) "UNPROCESSED (支持)" else "待启动实测 (UNPROCESSED优先)"
        }
        return AudioDiagnostics(
            audioSourceName = hint,
            unprocessedPropertySupported = propSupported,
            sampleRate = probeSampleRateSupport(),
            channelLabel = "单声道 PCM 16-bit",
            nsStatus = if (NoiseSuppressor.isAvailable()) "可用（录音时显式禁用）" else "系统不支持",
            aecStatus = if (AcousticEchoCanceler.isAvailable()) "可用（录音时显式禁用）" else "系统不支持",
            agcStatus = if (AutomaticGainControl.isAvailable()) "可用（录音时显式禁用）" else "系统不支持",
            formatSummary = "分段 WAV（无损，5 分钟/段，约 5.5 MB/分）",
            headphoneConnected = isHeadphoneConnected()
        )
    }

    private fun probeSampleRateSupport(): Int {
        val min48 = AudioRecord.getMinBufferSize(48000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        return if (min48 > 0) 48000 else 44100
    }

    @SuppressLint("MissingPermission")
    fun openRecorder(preference: AudioSourcePreference = AudioSourcePreference.VOICE_RECOGNITION): OpenedRecorder {
        val propSupported = audioManager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val sourceCandidates = when (preference) {
            AudioSourcePreference.AUTO_UNPROCESSED -> listOf(
                MediaRecorder.AudioSource.UNPROCESSED to "UNPROCESSED",
                MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_RECOGNITION",
                MediaRecorder.AudioSource.MIC to "MIC"
            )
            AudioSourcePreference.HIGH_SENSITIVITY_MIC -> listOf(
                MediaRecorder.AudioSource.MIC to "MIC",
                MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_RECOGNITION",
                MediaRecorder.AudioSource.UNPROCESSED to "UNPROCESSED"
            )
            AudioSourcePreference.VOICE_RECOGNITION -> listOf(
                MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_RECOGNITION",
                MediaRecorder.AudioSource.MIC to "MIC",
                MediaRecorder.AudioSource.UNPROCESSED to "UNPROCESSED"
            )
        }
        val rateCandidates = listOf(48000, 44100)

        var lastError: Throwable? = null
        for ((srcId, srcName) in sourceCandidates) {
            for (rate in rateCandidates) {
                val minBuf = AudioRecord.getMinBufferSize(
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                if (minBuf <= 0) continue

                val bufferSize = maxOf(minBuf * 4, rate * 2 / 5)
                val record = try {
                    AudioRecord(
                        srcId,
                        rate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufferSize
                    )
                } catch (t: Throwable) {
                    lastError = t
                    continue
                }

                if (record.state != AudioRecord.STATE_INITIALIZED) {
                    runCatching { record.release() }
                    continue
                }

                val sessionId = record.audioSessionId
                val effectsToRelease = mutableListOf<AutoCloseable>()

                val nsStatus = disableNoiseSuppressor(sessionId, effectsToRelease)
                val aecStatus = disableAec(sessionId, effectsToRelease)
                val agcStatus = disableAgc(sessionId, effectsToRelease)

                val bytesPerMin = rate.toLong() * 2L * 60L
                val mbPerMin = bytesPerMin / (1024.0 * 1024.0)
                val diagnostics = AudioDiagnostics(
                    audioSourceName = srcName,
                    unprocessedPropertySupported = propSupported,
                    sampleRate = rate,
                    channelLabel = "单声道 PCM 16-bit",
                    nsStatus = nsStatus,
                    aecStatus = aecStatus,
                    agcStatus = agcStatus,
                    formatSummary = String.format("分段 WAV（无损，5 分钟/段，约 %.1f MB/分）", mbPerMin),
                    headphoneConnected = isHeadphoneConnected()
                )

                return OpenedRecorder(
                    audioRecord = record,
                    sampleRate = rate,
                    sourceId = srcId,
                    sourceName = srcName,
                    bufferSizeBytes = bufferSize,
                    diagnostics = diagnostics,
                    attachedEffects = effectsToRelease
                )
            }
        }

        throw IllegalStateException("无法初始化麦克风录音（AudioRecord）", lastError)
    }

    private fun disableNoiseSuppressor(sessionId: Int, pool: MutableList<AutoCloseable>): String {
        if (!NoiseSuppressor.isAvailable()) return "系统无此音效"
        return runCatching {
            val fx = NoiseSuppressor.create(sessionId) ?: return "未挂载"
            pool.add(AutoCloseable { fx.release() })
            fx.enabled = false
            if (!fx.enabled) "已显式禁用" else "禁用失败(系统锁定)"
        }.getOrElse { "未挂载/系统拒绝" }
    }

    private fun disableAec(sessionId: Int, pool: MutableList<AutoCloseable>): String {
        if (!AcousticEchoCanceler.isAvailable()) return "系统无此音效"
        return runCatching {
            val fx = AcousticEchoCanceler.create(sessionId) ?: return "未挂载"
            pool.add(AutoCloseable { fx.release() })
            fx.enabled = false
            if (!fx.enabled) "已显式禁用" else "禁用失败(系统锁定)"
        }.getOrElse { "未挂载/系统拒绝" }
    }

    private fun disableAgc(sessionId: Int, pool: MutableList<AutoCloseable>): String {
        if (!AutomaticGainControl.isAvailable()) return "系统无此音效"
        return runCatching {
            val fx = AutomaticGainControl.create(sessionId) ?: return "未挂载"
            pool.add(AutoCloseable { fx.release() })
            fx.enabled = false
            if (!fx.enabled) "已显式禁用" else "禁用失败(系统锁定)"
        }.getOrElse { "未挂载/系统拒绝" }
    }

    fun createMonitorTrack(sampleRate: Int): AudioTrack {
        val minOut = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(2048)

        return AudioTrack.Builder()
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
            .setBufferSizeInBytes(minOut * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }
}
