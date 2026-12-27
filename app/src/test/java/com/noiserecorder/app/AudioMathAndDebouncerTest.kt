package com.noiserecorder.app

import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.audio.EventDebouncer
import com.noiserecorder.app.model.DbDisplayMode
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
    fun dualDbModeConvertsAndClampsAccurately() {
        // Negative dBFS stays raw
        assertEquals(-33f, AudioMath.toDisplayDb(-33f, DbDisplayMode.NEGATIVE_DBFS, 10f), 0.01f)
        // Positive estimated mode: dBFS + 95 + calibration, clamped [25, 120]
        assertEquals(62f, AudioMath.toDisplayDb(-33f, DbDisplayMode.POSITIVE_ESTIMATED, 0f), 0.01f)
        assertEquals(72f, AudioMath.toDisplayDb(-33f, DbDisplayMode.POSITIVE_ESTIMATED, 10f), 0.01f)
        assertEquals(42f, AudioMath.toDisplayDb(-33f, DbDisplayMode.POSITIVE_ESTIMATED, -20f), 0.01f)
        assertEquals(25f, AudioMath.toDisplayDb(-90f, DbDisplayMode.POSITIVE_ESTIMATED, -10f), 0.01f)
        // Calibration offset is clamped to [-20, +20], so +30 behaves as +20 -> 0 + 95 + 20 = 115
        assertEquals(115f, AudioMath.toDisplayDb(0f, DbDisplayMode.POSITIVE_ESTIMATED, 30f), 0.01f)
    }

    @Test
    fun softLimiterPreventsClippingAt20xGain() {
        // Faint footstep (-40 dBFS = ~328) scales cleanly linearly at 20x without distortion
        val faint = AudioMath.applyGainAndLimit(328.toShort(), 20f)
        assertTrue("Expected ~6560, got $faint", faint in 6400..6700)

        // Loud bang (10000) boosted 20x must never overflow or clip sharply at 32767
        val loud = AudioMath.applyGainAndLimit(10000.toShort(), 20f)
        assertTrue("Expected soft-limited < 32767, got $loud", loud in 30000..32500)

        val negLoud = AudioMath.applyGainAndLimit((-10000).toShort(), 20f)
        assertTrue("Expected symmetric negative soft limit, got $negLoud", negLoud in -32500..-30000)
    }

    @Test
    fun debouncerMergesEventsWithin2SecondsKeepingPeak() {
        val debouncer = EventDebouncer(2000L)
        // Below threshold ignored
        assertFalse(debouncer.onSamplePeak(1000, 100_000, -40f, -33f))
        assertEquals(0, debouncer.snapshot().size)

        // First trigger
        assertTrue(debouncer.onSamplePeak(1200, 101_000, -30f, -33f))
        // Quieter event within 2s ignored
        assertFalse(debouncer.onSamplePeak(1500, 101_500, -32f, -33f))
        // Louder event within 2s merges and updates peak + time
        assertTrue(debouncer.onSamplePeak(2000, 102_000, -18f, -33f))
        assertEquals(1, debouncer.snapshot().size)
        assertEquals(-18f, debouncer.snapshot()[0].peakDbfs, 0.01f)
        assertEquals(102_000L, debouncer.snapshot()[0].epochMs)

        // Event after 2s creates a new entry
        assertTrue(debouncer.onSamplePeak(4000, 103_200, -25f, -33f))
        assertEquals(2, debouncer.snapshot().size)
    }
}
