package com.noiserecorder.app

import com.noiserecorder.app.model.NoiseEvent
import com.noiserecorder.app.model.RecordingMeta
import com.noiserecorder.app.storage.RecordingRepository
import com.noiserecorder.app.storage.SegmentWavWriter
import com.noiserecorder.app.storage.SegmentedPcmReader
import com.noiserecorder.app.storage.WavHeader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import kotlin.io.path.createTempDirectory

class SegmentedStorageAndRecoveryTest {

    @Test
    fun segmentRotationPreservesSamplesAndExactPauseTimestamps() {
        val tempRoot = createTempDirectory("noise_test_").toFile()
        try {
            val repo = RecordingRepository(tempRoot)
            val recDir = repo.createRecordingDir("rec_test")
            val sampleRate = 1000 // easy exact math for unit test: 1 sample = 1ms
            val writer = SegmentWavWriter(recDir, sampleRate = sampleRate, segmentDurationSec = 2)

            // Write 3 seconds (rotates across seg_0000 = 2000 samples and seg_0001 = 1000 samples)
            val s1 = ShortArray(2000) { (it % 1000).toShort() }
            val s2 = ShortArray(1000) { ((it + 500) % 1000).toShort() }
            writer.writeSamples(s1, s1.size, chunkStartEpochMs = 10_000L)
            writer.pauseSegment() // simulate phone call pause of 60 seconds!
            writer.writeSamples(s2, s2.size, chunkStartEpochMs = 72_000L)
            writer.close()

            val segs = writer.getSegmentsSnapshot()
            assertEquals(2, segs.size)
            assertEquals(2000L, segs[0].sampleCount)
            assertEquals(1000L, segs[1].sampleCount)

            val meta = RecordingMeta(
                id = "rec_test",
                displayName = "Test",
                startEpochMs = 10_000L,
                durationMs = writer.getDurationMs(),
                totalSamples = writer.getTotalSamples(),
                sampleRate = sampleRate,
                audioSourceName = "UNPROCESSED",
                audioEffectsSummary = "NS:off",
                peakDbfs = -10f,
                thresholdDbfs = -33f,
                totalBytes = writer.getTotalBytes(),
                status = "completed",
                segments = segs,
                events = listOf(NoiseEvent("e1", 2200L, 72_200L, -12f))
            )
            repo.saveMetaAtomic(meta)

            // Check wall-clock timestamp mapping across pause gap
            assertEquals(10_500L, SegmentedPcmReader.epochMsAtOffset(meta, 500L))
            assertEquals(72_200L, SegmentedPcmReader.epochMsAtOffset(meta, 2200L))

            // Read across segment boundary seamlessly
            SegmentedPcmReader(recDir, meta).use { reader ->
                reader.seekToMs(1990L)
                val out = ShortArray(20)
                val read = reader.readSamples(out, 20)
                assertEquals(20, read)
                assertEquals(990.toShort(), out[0]) // last chunk of seg_0000
                assertEquals(500.toShort(), out[10]) // start of seg_0001
            }

            // Load waveform peaks cache cleanly
            val peaks = repo.loadWaveformPeaks(meta, targetColumns = 32)
            assertEquals(32, peaks.size)
            assertTrue(peaks.maxOrNull()!! > 0f)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun crashRecoveryRepairsTruncatedWavHeaderAndRetainsEvents() {
        val tempRoot = createTempDirectory("noise_recover_").toFile()
        try {
            val repo = RecordingRepository(tempRoot)
            val recDir = repo.createRecordingDir("rec_crash")
            val segFile = File(recDir, "seg_0000.wav")
            val sampleRate = 48000

            // Simulate sudden kill: WAV header still says 0 data bytes, but 4800 samples (9600 bytes) were flushed
            RandomAccessFile(segFile, "rw").use { raf ->
                raf.write(WavHeader.buildHeader(sampleRate, 0L))
                val pcm = ByteArray(9600) { 0x10 }
                raf.write(pcm)
            }

            val staleMeta = RecordingMeta(
                id = "rec_crash",
                displayName = "半夜录音",
                startEpochMs = 1_700_000_000_000L,
                durationMs = 0L,
                totalSamples = 0L,
                sampleRate = sampleRate,
                audioSourceName = "UNPROCESSED",
                audioEffectsSummary = "NS:已显式禁用",
                peakDbfs = -20f,
                thresholdDbfs = -33f,
                totalBytes = 0L,
                status = "recording",
                segments = emptyList(),
                events = listOf(NoiseEvent("ev1", 50L, 1_700_000_000_050L, -20f))
            )
            repo.saveMetaAtomic(staleMeta)

            val recovered = repo.recoverIncompleteRecordings()
            assertEquals(1, recovered.size)
            val loaded = repo.loadMeta("rec_crash")
            assertNotNull(loaded)
            assertEquals("recovered", loaded!!.status)
            assertEquals(4800L, loaded.totalSamples)
            assertEquals(100L, loaded.durationMs)
            assertEquals(1, loaded.eventCount)
            assertEquals(4800L, WavHeader.readSampleCount(segFile))
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
