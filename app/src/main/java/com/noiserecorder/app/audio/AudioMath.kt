package com.noiserecorder.app.audio

import com.noiserecorder.app.model.DbDisplayMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.tanh

object AudioMath {
    const val MIN_DBFS = -90f
    const val MAX_DBFS = 0f
    const val POSITIVE_OFFSET_BASE = 95f
    const val POSITIVE_MIN = 25f
    const val POSITIVE_MAX = 120f
    const val MIN_CALIBRATION = -20f
    const val MAX_CALIBRATION = 20f
    const val MIN_GAIN = 1f
    const val MAX_GAIN = 20f

    const val MIN_THRESHOLD_DBFS = -65f
    const val MAX_THRESHOLD_DBFS = -3f
    const val DEFAULT_THRESHOLD_DBFS = -33f

    /**
     * Compute peak amplitude in [0..32768] over a PCM 16-bit buffer slice.
     */
    fun computePeakAmplitude(buffer: ShortArray, count: Int): Int {
        var peak = 0
        for (i in 0 until count) {
            val s = buffer[i].toInt()
            val a = if (s == Short.MIN_VALUE.toInt()) 32768 else abs(s)
            if (a > peak) peak = a
        }
        return peak
    }

    /**
     * Convert normalized peak amplitude [0..1] or raw 16-bit peak [0..32768] to dBFS in [-90, 0].
     */
    fun peakToDbfs(peak16Bit: Int): Float {
        if (peak16Bit <= 0) return MIN_DBFS
        val normalized = peak16Bit / 32768.0
        val db = (20.0 * log10(max(normalized, 1e-5))).toFloat()
        return db.coerceIn(MIN_DBFS, MAX_DBFS)
    }

    /**
     * Convert raw dBFS to the currently selected display value.
     * Positive mode uses the exact formula: clamp(dBFS + 95 + calibrationOffset, 25, 120).
     */
    fun toDisplayDb(
        dbfs: Float,
        mode: DbDisplayMode,
        calibrationOffset: Float = 0f
    ): Float {
        val clamped = dbfs.coerceIn(MIN_DBFS, MAX_DBFS)
        return when (mode) {
            DbDisplayMode.NEGATIVE_DBFS -> clamped
            DbDisplayMode.POSITIVE_ESTIMATED -> {
                val cal = calibrationOffset.coerceIn(MIN_CALIBRATION, MAX_CALIBRATION)
                (clamped + POSITIVE_OFFSET_BASE + cal).coerceIn(POSITIVE_MIN, POSITIVE_MAX)
            }
        }
    }

    fun formatDbNumber(
        dbfs: Float,
        mode: DbDisplayMode,
        calibrationOffset: Float = 0f
    ): String {
        return toDisplayDb(dbfs, mode, calibrationOffset).roundToInt().toString()
    }

    fun formatDbWithUnit(
        dbfs: Float,
        mode: DbDisplayMode,
        calibrationOffset: Float = 0f
    ): String {
        return "${formatDbNumber(dbfs, mode, calibrationOffset)} dB"
    }

    /**
     * Soft limiter after linear gain amplification.
     * Linear up to 0.72 so boosted faint footsteps stay crisp and accurate;
     * smooth C1-continuous tanh knee above 0.72 asymptotically capped below 0.99
     * so 20x playback never wraps or harshly clips.
     */
    fun softLimit(boostedNormalized: Float): Float {
        val absVal = abs(boostedNormalized)
        if (absVal <= 0.72f) return boostedNormalized
        val sign = if (boostedNormalized >= 0f) 1f else -1f
        val excess = (absVal - 0.72f) / 0.27f
        return sign * (0.72f + 0.27f * tanh(excess.toDouble()).toFloat())
    }

    fun applyGainAndLimit(sample: Short, gain: Float): Short {
        val safeGain = gain.coerceIn(MIN_GAIN, MAX_GAIN)
        val normalized = sample / 32768f
        val limited = if (safeGain <= 1.001f) {
            normalized
        } else {
            softLimit(normalized * safeGain)
        }
        return (limited * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
    }

    fun applyGainAndLimitInPlace(samples: ShortArray, count: Int, gain: Float) {
        val safeGain = gain.coerceIn(MIN_GAIN, MAX_GAIN)
        if (safeGain <= 1.001f) return
        for (i in 0 until count) {
            samples[i] = applyGainAndLimit(samples[i], safeGain)
        }
    }

    fun formatDuration(durationMs: Long): String {
        val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0) {
            String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }

    fun formatDurationAlwaysHours(durationMs: Long): String {
        val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }

    fun formatClock(epochMs: Long): String {
        return SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(epochMs))
    }

    fun formatMonthDayClock(epochMs: Long): String {
        return SimpleDateFormat("M月d日 HH:mm:ss", Locale.CHINA).format(Date(epochMs))
    }

    fun formatFullDateTime(epochMs: Long): String {
        return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(epochMs))
    }

    fun formatShortDateTime(epochMs: Long): String {
        return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(epochMs))
    }

    fun formatFileTimestamp(epochMs: Long): String {
        return SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(epochMs))
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }
}
