package com.noiserecorder.app

import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.audio.EventDebouncer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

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
        // Positive estimated mode: clamp(dBFS + 95 + cal, 25, 120), cal clamped [-20, +20]
        assertEquals(62f, AudioMath.toPositiveDb(-33f, 0f), 0.01f)
        assertEquals(72f, AudioMath.toPositiveDb(-33f, 10f), 0.01f)
        assertEquals(42f, AudioMath.toPositiveDb(-33f, -20f), 0.01f)
        assertEquals(25f, AudioMath.toPositiveDb(-90f, -10f), 0.01f)
        // Out-of-range +30 clamps to +20 -> 0 + 95 + 20 = 115
        assertEquals(115f, AudioMath.toPositiveDb(0f, 30f), 0.01f)
    }

    @Test
    fun softLimiterPreventsClippingAt50xGain() {
        // Very faint footstep (~ -50 dBFS = 104) scales linearly at 50x to ~5200 without distortion
        val faint = AudioMath.applyGainAndLimit(104.toShort(), 50f)
        assertTrue("Expected ~5200, got $faint", faint in 5050..5350)

        // Loud bang (10000) boosted 50x must never overflow or clip sharply at 32767
        val loud = AudioMath.applyGainAndLimit(10000.toShort(), 50f)
        assertTrue("Expected soft-limited < 32767, got $loud", loud in 30000..32500)

        val negLoud = AudioMath.applyGainAndLimit((-10000).toShort(), 50f)
        assertTrue("Expected symmetric negative soft limit, got $negLoud", negLoud in -32500..-30000)
    }

    @Test
    fun dynamicAutoScalingMakesFaintFootstepsProminent() {
        // Simulate quiet bedroom floor (~0.001 = -60 dBFS) with faint footsteps (0.01 = -40 dBFS)
        val peaks = FloatArray(100) { i -> if (i in listOf(20, 50, 80)) 0.01f else 0.001f }
        val window = AudioMath.computeDynamicDbWindowFromPeaks(peaks)
        val floorH = AudioMath.normalizePeakForDisplay(0.001f, window)
        val stepH = AudioMath.normalizePeakForDisplay(0.01f, window)

        assertTrue("Quiet floor should stay low (< 0.25), got $floorH", floorH < 0.25f)
        assertTrue("Faint footsteps should jump high (> 0.70), got $stepH", stepH > 0.70f)
    }

    @Test
    fun suggestPlaybackGainAdaptsToPeakLoudness() {
        assertEquals(40f, AudioMath.suggestPlaybackGain(-48f), 0.01f)
        assertEquals(20f, AudioMath.suggestPlaybackGain(-30f), 0.01f)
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
}
