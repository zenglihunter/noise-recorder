package com.noiserecorder.app.audio

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tanh

object AudioMath {
    const val MIN_DBFS = -90f
    const val MAX_DBFS = 0f
    const val POSITIVE_OFFSET_BASE = 95f
    const val POSITIVE_MIN = 10f
    const val POSITIVE_MAX = 120f
    const val MIN_CALIBRATION = -20f
    const val MAX_CALIBRATION = 20f

    const val MIN_GAIN = 1f
    const val MAX_GAIN = 50f
    const val DEFAULT_PLAYBACK_GAIN = 8f

    const val MIN_THRESHOLD_DBFS = -65f
    const val MAX_THRESHOLD_DBFS = -3f
    const val DEFAULT_THRESHOLD_DBFS = -33f

    data class AmbientLevel(
        val tierDb: Int,
        val minDb: Float,
        val maxDb: Float,
        val label: String,
        val examples: String
    ) {
        val displayLine: String
            get() = if (tierDb >= 100) "100 dB+：$label" else "$tierDb dB：$label"
    }

    val AMBIENT_LEVELS: List<AmbientLevel> = listOf(
        AmbientLevel(10, 0f, 18f, "呼吸声", "极安静，几乎无背景音"),
        AmbientLevel(20, 18f, 28f, "落叶轻响", "极安静的深夜室内"),
        AmbientLevel(30, 28f, 38f, "轻声耳语", "安静卧室、轻微时钟走动"),
        AmbientLevel(40, 38f, 48f, "安静室内", "图书馆、冰箱低鸣"),
        AmbientLevel(50, 48f, 58f, "微风轻拂", "轻声交谈、轻微走动"),
        AmbientLevel(60, 58f, 68f, "正常交谈", "一般室内说话、电视声"),
        AmbientLevel(70, 68f, 78f, "明显脚步/拖椅", "较吵，楼上走动或吸尘器"),
        AmbientLevel(80, 78f, 88f, "繁忙街道", "很吵，持续跑跳或车流声"),
        AmbientLevel(90, 88f, 98f, "电钻施工", "刺耳噪音，装修敲击"),
        AmbientLevel(100, 98f, 150f, "强烈轰鸣", "极吵，近距离电锯或鸣笛")
    )

    fun ambientLevelForPositiveDb(positiveDb: Float): AmbientLevel {
        return AMBIENT_LEVELS.firstOrNull { positiveDb < it.maxDb } ?: AMBIENT_LEVELS.last()
    }

    fun ambientLevelForDbfs(dbfs: Float, calibrationOffset: Float = 0f): AmbientLevel {
        return ambientLevelForPositiveDb(toPositiveDb(dbfs, calibrationOffset))
    }

    data class DynamicDbWindow(
        val minDbfs: Float,
        val maxDbfs: Float
    )

    /**
     * Transparent 1st-order DC-blocking / sub-30Hz rumble filter for playback & export ONLY.
     * Raw saved WAV files are never modified.
     * Removing DC voltage offset and sub-audible drift prevents multiplying DC into the limiter
     * at high gain (which causes muddiness, fuzziness, and pumping).
     */
    class DcBlocker(sampleRate: Int = 48000) {
        private val r: Double = (1.0 - (2.0 * Math.PI * 28.0) / sampleRate.coerceIn(8000, 96000))
            .coerceIn(0.985, 0.998)
        private var prevX = 0.0
        private var prevY = 0.0

        fun process(normalizedSample: Float): Float {
            val x = normalizedSample.toDouble()
            val y = x - prevX + r * prevY
            prevX = x
            prevY = y
            return y.toFloat()
        }

        fun reset() {
            prevX = 0.0
            prevY = 0.0
        }
    }

    /**
     * Two-stage pure-Kotlin noise-floor reducer for playback & export ONLY.
     * Raw saved WAV files are NEVER modified.
     * - Stage 1: ~45 Hz 1st-order HPF + 2-pole ~2200 Hz LPF to remove rumble, AC hum drift, and high-frequency hiss
     *   while preserving 50-1800 Hz upstairs footsteps, knocks, and chair drags.
     * - Stage 2: Adaptive noise-floor soft expander/gate (~-16 dB steady floor attenuation, ~8 ms attack / ~160 ms release)
     *   that suppresses constant background hum without pumping or clipping noise transients.
     */
    class NoiseFloorReducer(sampleRate: Int = 48000) {
        private val sr = sampleRate.coerceIn(8000, 96000)
        private val hpR: Double = (1.0 - (2.0 * Math.PI * 45.0) / sr).coerceIn(0.96, 0.997)
        private val lpAlpha: Double = run {
            val dt = 1.0 / sr
            val rc = 1.0 / (2.0 * Math.PI * 2200.0)
            (dt / (rc + dt)).coerceIn(0.05, 0.95)
        }
        private val attackCoeff: Float = (1.0 - exp(-1.0 / (sr * 0.008))).toFloat()
        private val releaseCoeff: Float = (1.0 - exp(-1.0 / (sr * 0.160))).toFloat()
        private val subFrameSize: Int = (sr / 200).coerceIn(64, 256) // ~5 ms

        private var hpPrevX = 0.0
        private var hpPrevY = 0.0
        private var lp1 = 0.0
        private var lp2 = 0.0
        private var noiseFloorRms = 0.003f
        private var floorInitialized = false
        private var envGain = FLOOR_GAIN
        private var scratch = FloatArray(subFrameSize)

        fun reset() {
            hpPrevX = 0.0
            hpPrevY = 0.0
            lp1 = 0.0
            lp2 = 0.0
            noiseFloorRms = 0.003f
            floorInitialized = false
            envGain = FLOOR_GAIN
        }

        fun processBufferInPlace(samples: ShortArray, count: Int, gain: Float) {
            val safeGain = gain.coerceIn(MIN_GAIN, MAX_GAIN)
            if (count <= 0) return
            if (scratch.size < subFrameSize) {
                scratch = FloatArray(subFrameSize)
            }

            var offset = 0
            while (offset < count) {
                val frameLen = minOf(subFrameSize, count - offset)
                var sumSq = 0.0
                for (i in 0 until frameLen) {
                    val x = (samples[offset + i] / 32768f).toDouble()
                    // 45 Hz high-pass (blocks DC & sub-audible rumble)
                    val hpY = x - hpPrevX + hpR * hpPrevY
                    hpPrevX = x
                    hpPrevY = hpY
                    // Cascaded 2-pole ~2200 Hz low-pass (cuts preamp hiss)
                    lp1 += lpAlpha * (hpY - lp1)
                    lp2 += lpAlpha * (lp1 - lp2)
                    val f = lp2.toFloat()
                    scratch[i] = f
                    sumSq += f * f
                }

                val rms = sqrt(sumSq / frameLen.toDouble()).toFloat()
                if (!floorInitialized) {
                    if (rms > 0.00005f) {
                        noiseFloorRms = rms.coerceIn(0.0002f, 0.08f)
                        floorInitialized = true
                    }
                } else {
                    noiseFloorRms = when {
                        rms < noiseFloorRms -> noiseFloorRms * 0.88f + rms * 0.12f
                        rms <= noiseFloorRms * 2.4f -> noiseFloorRms * 0.996f + rms * 0.004f
                        else -> noiseFloorRms * 0.9998f + rms * 0.0002f
                    }.coerceIn(0.00015f, 0.12f)
                }

                val targetGain = if (!floorInitialized) {
                    FLOOR_GAIN
                } else {
                    val ratio = rms / max(noiseFloorRms, 0.00015f)
                    when {
                        ratio >= OPEN_FULL_RATIO -> 1.0f
                        ratio <= OPEN_START_RATIO -> FLOOR_GAIN
                        else -> {
                            val t = (ratio - OPEN_START_RATIO) / (OPEN_FULL_RATIO - OPEN_START_RATIO)
                            val smooth = t * t * (3f - 2f * t)
                            FLOOR_GAIN + (1f - FLOOR_GAIN) * smooth
                        }
                    }
                }

                for (i in 0 until frameLen) {
                    val coeff = if (targetGain > envGain) attackCoeff else releaseCoeff
                    envGain += coeff * (targetGain - envGain)
                    val cleaned = scratch[i] * envGain
                    val limited = if (safeGain <= 1.001f) cleaned else softLimit(cleaned * safeGain)
                    samples[offset + i] = (limited * 32767f).roundToInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        .toShort()
                }
                offset += frameLen
            }
        }

        companion object {
            const val FLOOR_GAIN = 0.16f       // ~ -16 dB steady noise-floor reduction
            private const val OPEN_START_RATIO = 1.25f
            private const val OPEN_FULL_RATIO = 2.25f
        }
    }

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
     * Compute root-mean-square (RMS) level in dBFS [-90, 0] over a PCM 16-bit buffer slice.
     * Much steadier than single-sample peak in quiet rooms, matching sound-level-meter readings.
     */
    fun computeRmsDbfs(buffer: ShortArray, count: Int): Float {
        if (count <= 0) return MIN_DBFS
        var sumSq = 0.0
        for (i in 0 until count) {
            val s = buffer[i] / 32768.0
            sumSq += s * s
        }
        val rms = sqrt(sumSq / count.toDouble())
        if (rms <= 1e-5) return MIN_DBFS
        val db = (20.0 * log10(rms)).toFloat()
        return db.coerceIn(MIN_DBFS, MAX_DBFS)
    }

    /**
     * Converts internal dBFS to consumer-friendly positive estimated dB:
     * clamp(dBFS + 95 + calibrationOffset, 10, 120).
     */
    fun toPositiveDb(dbfs: Float, calibrationOffset: Float = 0f): Float {
        val clamped = dbfs.coerceIn(MIN_DBFS, MAX_DBFS)
        val cal = calibrationOffset.coerceIn(MIN_CALIBRATION, MAX_CALIBRATION)
        return (clamped + POSITIVE_OFFSET_BASE + cal).coerceIn(POSITIVE_MIN, POSITIVE_MAX)
    }

    fun formatDbNumber(dbfs: Float, calibrationOffset: Float = 0f): String {
        return toPositiveDb(dbfs, calibrationOffset).roundToInt().toString()
    }

    fun formatDbOneDecimal(dbfs: Float, calibrationOffset: Float = 0f): String {
        return String.format(Locale.US, "%.1f", toPositiveDb(dbfs, calibrationOffset))
    }

    fun formatDbWithUnit(dbfs: Float, calibrationOffset: Float = 0f): String {
        return "${formatDbNumber(dbfs, calibrationOffset)} dB"
    }

    fun formatDbOneDecimalWithUnit(dbfs: Float, calibrationOffset: Float = 0f): String {
        return "${formatDbOneDecimal(dbfs, calibrationOffset)} dB"
    }

    /**
     * Computes an auto-scaled dBFS window [minDbfs, maxDbfs] from a peak envelope array [0..1]
     * so faint upstairs footsteps rise boldly above the quiet bedroom noise floor.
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
        val rawPeakDb = max(dbs.last(), dbs[ceilIdx])
        val minDisplay = (floorDb - 2.5f).coerceAtLeast(-84f)
        val maxDisplay = max(rawPeakDb + 2f, minDisplay + 18f).coerceAtMost(0f)
        return DynamicDbWindow(minDbfs = minDisplay, maxDbfs = maxDisplay)
    }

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

    fun normalizePeakForDisplay(linearPeak: Float, window: DynamicDbWindow): Float {
        val db = peakToDbfs((linearPeak.coerceIn(0f, 1f) * 32767f).roundToInt())
        val span = (window.maxDbfs - window.minDbfs).coerceAtLeast(1f)
        val linearNorm = ((db - window.minDbfs) / span).coerceIn(0f, 1f)
        val contrasted = linearNorm.toDouble().pow(1.30).toFloat()
        return contrasted.coerceIn(0.05f, 1f)
    }

    /**
     * Exact peak-targeted recommended gain: targets loudest spike at ~0.78 (-2.1 dBFS)
     * so playback sounds loud AND crystal clear without over-compressing into the soft limiter.
     */
    fun suggestPlaybackGain(peakDbfs: Float): Float {
        if (peakDbfs <= MIN_DBFS + 1f) return DEFAULT_PLAYBACK_GAIN
        val peakLinear = 10.0.pow(peakDbfs.toDouble() / 20.0).toFloat().coerceAtLeast(0.001f)
        val ideal = (0.78f / peakLinear)
        return ideal.roundToInt().toFloat().coerceIn(MIN_GAIN, MAX_GAIN)
    }

    /**
     * High-headroom soft limiter after linear gain amplification (supports up to 50x cleanly).
     * Linear up to 0.82 so normal boosted audio stays 100% transparent & un-squashed;
     * smooth tanh knee above 0.82 capped below 0.99 to prevent harsh clipping.
     */
    fun softLimit(boostedNormalized: Float): Float {
        val absVal = abs(boostedNormalized)
        if (absVal <= 0.82f) return boostedNormalized
        val sign = if (boostedNormalized >= 0f) 1f else -1f
        val excess = (absVal - 0.82f) / 0.17f
        return sign * (0.82f + 0.17f * tanh(excess.toDouble()).toFloat())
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

    fun applyGainAndLimitInPlace(
        samples: ShortArray,
        count: Int,
        gain: Float,
        dcBlocker: DcBlocker? = null,
        noiseReducer: NoiseFloorReducer? = null
    ) {
        val safeGain = gain.coerceIn(MIN_GAIN, MAX_GAIN)
        if (noiseReducer != null) {
            noiseReducer.processBufferInPlace(samples, count, safeGain)
            return
        }
        if (safeGain <= 1.001f && dcBlocker == null) return
        for (i in 0 until count) {
            val raw = samples[i] / 32768f
            val clean = dcBlocker?.process(raw) ?: raw
            val limited = if (safeGain <= 1.001f) clean else softLimit(clean * safeGain)
            samples[i] = (limited * 32767f).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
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
