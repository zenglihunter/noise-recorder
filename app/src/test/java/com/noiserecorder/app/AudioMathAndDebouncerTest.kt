package com.noiserecorder.app

import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.audio.EventDebouncer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class AudioMathAndDebouncerTest {

    @Test
    fun peakToDbfsHandlesSilenceAndFullScale() {
        assertEquals(-90f, AudioMath.peakToDbfs(0), 0.01f)
        assertEquals(0f, AudioMath.peakToDbfs(32768), 0.01f)
        val half = AudioMath.peakToDbfs(16384)
        assertTrue("Expected ~ -6 dBFS, got $half", abs(half - (-6.02f)) < 0.2f)
    }

    @Test
    fun positiveDbConvertsAndClampsCalibrationAccurately() {
        assertEquals(62f, AudioMath.toPositiveDb(-33f, 0f), 0.01f)
        assertEquals(72f, AudioMath.toPositiveDb(-33f, 10f), 0.01f)
        assertEquals(42f, AudioMath.toPositiveDb(-33f, -20f), 0.01f)
        // Lower clamp is now 10f so quiet bedrooms can map down to 10-20 dB tiers
        assertEquals(10f, AudioMath.toPositiveDb(-90f, -10f), 0.01f)
        assertEquals(115f, AudioMath.toPositiveDb(0f, 30f), 0.01f)
    }

    @Test
    fun ambientLevelsAndOneDecimalFormattingMatchExpectations() {
        assertEquals("31.3", AudioMath.formatDbOneDecimal(-63.7f, 0f))
        assertEquals("轻声耳语", AudioMath.ambientLevelForPositiveDb(31.3f).label)
        assertEquals("明显脚步/拖椅", AudioMath.ambientLevelForPositiveDb(71.4f).label)
        assertEquals("强烈轰鸣", AudioMath.ambientLevelForPositiveDb(105f).label)
    }

    @Test
    fun softLimiterPreventsClippingAt50xGain() {
        // Very faint footstep (~ -50 dBFS = 104) scales cleanly linearly at 50x (~5200)
        val faint = AudioMath.applyGainAndLimit(104.toShort(), 50f)
        assertTrue("Expected ~5200, got $faint", faint in 5050..5350)

        // Loud bang (10000) boosted 50x must stay smoothly soft-limited below 32767
        val loud = AudioMath.applyGainAndLimit(10000.toShort(), 50f)
        assertTrue("Expected soft-limited < 32767, got $loud", loud in 30000..32500)

        val negLoud = AudioMath.applyGainAndLimit((-10000).toShort(), 50f)
        assertTrue("Expected symmetric negative soft limit, got $negLoud", negLoud in -32500..-30000)
    }

    @Test
    fun dcBlockerRemovesDcOffsetAndPreservesFootstepFrequency() {
        val blocker = AudioMath.DcBlocker(48000)
        var lastDc = 0f
        // Feed constant 0.2 DC offset for 100ms
        for (i in 0 until 4800) {
            lastDc = blocker.process(0.2f)
        }
        assertTrue("Expected DC offset suppressed < 0.05, got $lastDc", abs(lastDc) < 0.05f)

        // Feed 120 Hz footstep-range sine wave and verify amplitude stays preserved (> 0.9x)
        blocker.reset()
        var maxOut = 0f
        for (i in 0 until 4800) {
            val s = (0.1 * sin(2.0 * PI * 120.0 * i / 48000.0)).toFloat()
            val y = blocker.process(s)
            if (i > 2400 && abs(y) > maxOut) maxOut = abs(y)
        }
        assertTrue("Expected 120 Hz preserved (> 0.09), got $maxOut", maxOut > 0.09f)
    }

    @Test
    fun dynamicAutoScalingMakesFaintFootstepsProminent() {
        val peaks = FloatArray(100) { i -> if (i in listOf(20, 50, 80)) 0.01f else 0.001f }
        val window = AudioMath.computeDynamicDbWindowFromPeaks(peaks)
        val floorH = AudioMath.normalizePeakForDisplay(0.001f, window)
        val stepH = AudioMath.normalizePeakForDisplay(0.01f, window)

        assertTrue("Quiet floor should stay low (< 0.25), got $floorH", floorH < 0.25f)
        assertTrue("Faint footsteps should jump high (> 0.70), got $stepH", stepH > 0.70f)
    }

    @Test
    fun suggestPlaybackGainTargetsCleanHeadroom() {
        assertEquals(50f, AudioMath.suggestPlaybackGain(-48f), 0.01f)
        assertEquals(12f, AudioMath.suggestPlaybackGain(-24f), 0.01f)
        assertEquals(10f, AudioMath.suggestPlaybackGain(-22f), 0.01f)
        assertEquals(1f, AudioMath.suggestPlaybackGain(-3f), 0.01f)
    }

    @Test
    fun debouncerMergesEventsWithin2SecondsKeepingPeak() {
        val debouncer = EventDebouncer(2000L)
        assertFalse(debouncer.onSamplePeak(1000, 100_000, -40f, -33f))
        assertEquals(0, debouncer.snapshot().size)

        assertTrue(debouncer.onSamplePeak(1200, 101_000, -30f, -33f))
        assertFalse(debouncer.onSamplePeak(1500, 101_500, -32f, -33f))
        assertTrue(debouncer.onSamplePeak(2000, 102_000, -18f, -33f))
        assertEquals(1, debouncer.snapshot().size)
        assertEquals(-18f, debouncer.snapshot()[0].peakDbfs, 0.01f)
        assertEquals(102_000L, debouncer.snapshot()[0].epochMs)

        assertTrue(debouncer.onSamplePeak(4000, 103_200, -25f, -33f))
        assertEquals(2, debouncer.snapshot().size)
    }

    @Test
    fun noiseFloorReducerAttenuatesHissAndQuietFloorWhilePreservingFootsteps() {
        val sr = 48000
        val nr = AudioMath.NoiseFloorReducer(sr)

        // 1. High-frequency hiss (8 kHz) should be strongly attenuated compared to 120 Hz footstep
        val hiss = ShortArray(4800) { i ->
            (3200.0 * sin(2.0 * PI * 8000.0 * i / sr)).toInt().toShort()
        }
        nr.processBufferInPlace(hiss, hiss.size, gain = 1f)
        val hissPeakAfter = AudioMath.computePeakAmplitude(hiss.sliceArray(2400 until hiss.size), 2400)
        assertTrue("Expected 8kHz hiss strongly attenuated (< 400), got $hissPeakAfter", hissPeakAfter < 400)

        // 2. Steady low floor followed by a 120 Hz footstep burst
        nr.reset()
        val floorLen = 19200 // 400 ms steady background hum (150 Hz low level ~ 250)
        val burstLen = 12000 // 250 ms louder footstep (120 Hz ~ 2600)
        val combined = ShortArray(floorLen + burstLen) { i ->
            val amp = if (i < floorLen) 250.0 else 2600.0
            val freq = if (i < floorLen) 150.0 else 120.0
            (amp * sin(2.0 * PI * freq * i / sr)).toInt().toShort()
        }
        nr.processBufferInPlace(combined, combined.size, gain = 4f)

        val floorOutPeak = AudioMath.computePeakAmplitude(
            combined.sliceArray(14400 until floorLen),
            floorLen - 14400
        )
        val burstOutPeak = AudioMath.computePeakAmplitude(
            combined.sliceArray(floorLen + 4800 until combined.size),
            burstLen - 4800
        )
        val floorRatio = floorOutPeak.toFloat() / (250f * 4f)
        val burstRatio = burstOutPeak.toFloat() / (2600f * 4f)

        assertTrue("Expected steady floor attenuated (< 0.35x nominal gain), got $floorRatio ($floorOutPeak)", floorRatio < 0.35f)
        assertTrue("Expected footstep burst preserved (> 0.80x nominal gain), got $burstRatio ($burstOutPeak)", burstRatio > 0.80f)
        assertTrue("Expected clear SNR boost burst >> floor", burstOutPeak > floorOutPeak * 20)
    }

    @Test
    fun noiseFloorReducerHandlesSilenceAndExtremeGainSafely() {
        val nr = AudioMath.NoiseFloorReducer(48000)
        val silence = ShortArray(2048) { 0 }
        nr.processBufferInPlace(silence, silence.size, gain = 50f)
        assertEquals(0, AudioMath.computePeakAmplitude(silence, silence.size))

        val loud = ShortArray(2048) { i ->
            (18000.0 * sin(2.0 * PI * 180.0 * i / 48000.0)).toInt().toShort()
        }
        nr.processBufferInPlace(loud, loud.size, gain = 50f)
        val outPeak = AudioMath.computePeakAmplitude(loud, loud.size)
        assertTrue("Expected soft-limited < 32767, got $outPeak", outPeak in 1000..32760)
    }

    @Test
    fun computeRmsDbfsHandlesSilenceAndSineAccurately() {
        val silence = ShortArray(1024) { 0 }
        assertEquals(-90f, AudioMath.computeRmsDbfs(silence, silence.size), 0.01f)

        // Full-scale sine has RMS = 1/sqrt(2) -> ~ -3.01 dBFS
        val sine = ShortArray(4800) { i ->
            (32767.0 * sin(2.0 * PI * 1000.0 * i / 48000.0)).toInt().toShort()
        }
        val rmsDb = AudioMath.computeRmsDbfs(sine, sine.size)
        assertTrue("Expected ~ -3.01 dBFS, got $rmsDb", abs(rmsDb - (-3.01f)) < 0.2f)
    }
}
