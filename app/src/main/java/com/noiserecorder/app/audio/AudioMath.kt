package com.noiserecorder.app.audio

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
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
    const val MAX_GAIN = 50f
    const val DEFAULT_PLAYBACK_GAIN = 10f

    const val MIN_THRESHOLD_DBFS = -65f
    const val MAX_THRESHOLD_DBFS = -3f
    const val DEFAULT_THRESHOLD_DBFS = -33f

    data class DynamicDbWindow(
        val minDbfs: Float,
        val maxDbfs: Float
    )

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
     * Convert raw 16-bit peak [0..32768] to internal dBFS in [-90, 0].
     */
    fun peakToDbfs(peak16Bit: Int): Float {
        if (peak16Bit <= 0) return MIN_DBFS
        val normalized = peak16Bit / 32768.0
        val db = (20.0 * log10(max(normalized, 1e-5))).toFloat()
        return db.coerceIn(MIN_DBFS, MAX_DBFS)
    }

    /**
     * Converts internal dBFS to consumer-friendly positive estimated dB:
     * clamp(dBFS + 95 + calibrationOffset, 25, 120).
     * Negative dBFS is never shown in the UI.
     */
    fun toPositiveDb(dbfs: Float, calibrationOffset: Float = 0f): Float {
        val clamped = dbfs.coerceIn(MIN_DBFS, MAX_DBFS)
        val cal = calibrationOffset.coerceIn(MIN_CALIBRATION, MAX_CALIBRATION)
        return (clamped + POSITIVE_OFFSET_BASE + cal).coerceIn(POSITIVE_MIN, POSITIVE_MAX)
    }

    fun formatDbNumber(dbfs: Float, calibrationOffset: Float = 0f): String {
        return toPositiveDb(dbfs, calibrationOffset).roundToInt().toString()
    }

    fun formatDbWithUnit(dbfs: Float, calibrationOffset: Float = 0f): String {
        return "${formatDbNumber(dbfs, calibrationOffset)} dB"
    }

    /**
     * Computes an auto-scaled dBFS window [minDbfs, maxDbfs] from a peak envelope array [0..1]
     * so faint upstairs footsteps rise boldly above the quiet bedroom noise floor
     * in both the app waveform and exported MP4 videos.
     */
    fun computeDynamicDbWindowFromPeaks(peaks: FloatArray): DynamicDbWindow {
        if (peaks.isEmpty()) return DynamicDbWindow(-68f, -24f)
        val dbs = FloatArray(peaks.size) { i ->
            peakToDbfs((peaks[i].coerceIn(0f, 1f) * 32767f).roundToInt())
        }
        dbs.sort()
        val floorIdx = (dbs.size * 0.12f).toInt().coerceIn(0, dbs.lastIndex)
        val ceilIdx = (dbs.size * 0.995f).toInt().coerceIn(floorIdx, dbs.lastIndex)
        val floorDb = dbs[floorIdx].coerceIn(-80f, -15f)
        // Enforce at least 18 dB dynamic span so pure room silence stays calm near baseline
        val rawPeakDb = max(dbs.last(), dbs[ceilIdx])
        val minDisplay = (floorDb - 2.5f).coerceAtLeast(-84f)
        val maxDisplay = max(rawPeakDb + 2f, minDisplay + 18f).coerceAtMost(0f)
        return DynamicDbWindow(minDbfs = minDisplay, maxDbfs = maxDisplay)
    }

    /**
     * Computes an auto-scaled dBFS window for the live rolling loudness curve,
     * keeping the orange threshold line cleanly visible while magnifying quiet spikes.
     */
    fun computeDynamicRollingWindow(dbfsValues: List<Float>, thresholdDbfs: Float): DynamicDbWindow {
        if (dbfsValues.isEmpty()) {
            val minD = (thresholdDbfs - 22f).coerceAtLeast(-78f)
            val maxD = (thresholdDbfs + 20f).coerceAtMost(0f)
            return DynamicDbWindow(minD, max(maxD, minD + 24f))
        }
        val sorted = dbfsValues.sorted()
        val floorDb = sorted[(sorted.size * 0.12f).toInt().coerceIn(0, sorted.lastIndex)]
        val peakDb = sorted.last()
        val minDisplay = minOf(floorDb - 3f, thresholdDbfs - 14f).coerceAtLeast(-82f)
        val maxDisplay = maxOf(peakDb + 5f, thresholdDbfs + 14f, minDisplay + 22f).coerceAtMost(0f)
        return DynamicDbWindow(minDisplay, maxDisplay)
    }

    /**
     * Maps a linear peak [0..1] into a dramatic visual height [0.05..1.0] inside [window]
     * using dB-domain normalization plus subtle contrast curve so quiet spikes pop clearly.
     */
    fun normalizePeakForDisplay(linearPeak: Float, window: DynamicDbWindow): Float {
        val db = peakToDbfs((linearPeak.coerceIn(0f, 1f) * 32767f).roundToInt())
        val span = (window.maxDbfs - window.minDbfs).coerceAtLeast(1f)
        val linearNorm = ((db - window.minDbfs) / span).coerceIn(0f, 1f)
        val contrasted = linearNorm.toDouble().pow(1.30).toFloat()
        return contrasted.coerceIn(0.05f, 1f)
    }

    /**
     * Suggests an ideal initial playback amplification factor based on recording peak loudness.
     */
    fun suggestPlaybackGain(peakDbfs: Float): Float {
        return when {
            peakDbfs <= -45f -> 40f
            peakDbfs <= -36f -> 30f
            peakDbfs <= -28f -> 20f
            peakDbfs <= -20f -> 12f
            peakDbfs <= -12f -> 6f
            peakDbfs <= -6f -> 3f
            else -> 1f
        }.coerceIn(MIN_GAIN, MAX_GAIN)
    }

    /**
     * Soft limiter after linear gain amplification (supports up to 50x cleanly).
     * Linear below 0.72 so amplified faint footsteps stay faithful;
     * smooth C1-continuous tanh knee above 0.72 capped below 0.99 to prevent harsh clipping.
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
