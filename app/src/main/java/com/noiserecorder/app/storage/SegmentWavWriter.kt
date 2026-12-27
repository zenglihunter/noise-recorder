package com.noiserecorder.app.storage

import com.noiserecorder.app.model.AudioSegment
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.Locale
import kotlin.math.abs

/**
 * Streams raw untouched PCM 16-bit mono audio into 5-minute WAV segments with periodic
 * header sync and live 50ms peak envelope cache (`peaks.bin`) for instant 8h waveform rendering.
 */
class SegmentWavWriter(
    private val recordingDir: File,
    private val sampleRate: Int,
    private val segmentDurationSec: Int = 300,
    private val onSegmentListChanged: ((List<AudioSegment>) -> Unit)? = null
) : Closeable {

    companion object {
        const val PEAK_BUCKET_MS = 50
        const val PEAKS_FILE_NAME = "peaks.bin"
        private const val SYNC_INTERVAL_MS = 2000L
    }

    private val maxSamplesPerSegment = sampleRate.toLong() * segmentDurationSec
    private val samplesPerPeakBucket = (sampleRate * PEAK_BUCKET_MS) / 1000

    private val segments = mutableListOf<AudioSegment>()
    private var currentFile: File? = null
    private var currentRaf: RandomAccessFile? = null
    private var currentStartEpochMs: Long = 0L
    private var currentStartSampleOffset: Long = 0L
    private var currentSegmentSamples: Long = 0L
    private var totalSamplesWritten: Long = 0L
    private var totalBytesWritten: Long = 0L

    private var byteBuffer = ByteArray(8192)
    private var lastSyncMs: Long = System.currentTimeMillis()

    // Live peaks.bin writer
    private val peaksOut = BufferedOutputStream(FileOutputStream(File(recordingDir, PEAKS_FILE_NAME), true), 4096)
    private val peakTwoBytes = ByteArray(2)
    private var bucketPeak: Int = 0
    private var bucketSamples: Int = 0

    @Synchronized
    fun startSegmentIfNeeded(nowEpochMs: Long) {
        if (currentRaf != null) return
        val idx = segments.size
        val fileName = String.format(Locale.US, "seg_%04d.wav", idx)
        val file = File(recordingDir, fileName)
        val raf = RandomAccessFile(file, "rw")
        raf.setLength(0L)
        raf.write(WavHeader.buildHeader(sampleRate, 0L))
        raf.fd.sync()

        currentFile = file
        currentRaf = raf
        currentStartEpochMs = nowEpochMs
        currentStartSampleOffset = totalSamplesWritten
        currentSegmentSamples = 0L
        lastSyncMs = System.currentTimeMillis()

        segments.add(
            AudioSegment(
                fileName = fileName,
                startEpochMs = nowEpochMs,
                startSampleOffset = currentStartSampleOffset,
                sampleCount = 0L
            )
        )
        totalBytesWritten += WavHeader.HEADER_SIZE
        onSegmentListChanged?.invoke(segments.toList())
    }

    @Synchronized
    fun writeSamples(samples: ShortArray, count: Int, chunkStartEpochMs: Long) {
        if (count <= 0) return
        var offset = 0
        while (offset < count) {
            if (currentRaf == null) {
                val estimatedStartMs = chunkStartEpochMs + (offset * 1000L) / sampleRate
                startSegmentIfNeeded(estimatedStartMs)
            }
            val remainingInSegment = (maxSamplesPerSegment - currentSegmentSamples).coerceAtLeast(1L)
            val toWrite = minOf((count - offset).toLong(), remainingInSegment).toInt()
            writeRawChunk(samples, offset, toWrite)
            offset += toWrite

            if (currentSegmentSamples >= maxSamplesPerSegment) {
                closeCurrentSegmentInternal(notify = true)
            }
        }

        val now = System.currentTimeMillis()
        if (now - lastSyncMs >= SYNC_INTERVAL_MS) {
            flushHeaderAndSync()
            lastSyncMs = now
        }
    }

    private fun writeRawChunk(samples: ShortArray, start: Int, count: Int) {
        val neededBytes = count * 2
        if (byteBuffer.size < neededBytes) {
            byteBuffer = ByteArray(neededBytes)
        }
        var bIdx = 0
        for (i in 0 until count) {
            val s = samples[start + i]
            val v = s.toInt()
            byteBuffer[bIdx++] = (v and 0xFF).toByte()
            byteBuffer[bIdx++] = ((v ushr 8) and 0xFF).toByte()

            val amp = if (v == Short.MIN_VALUE.toInt()) 32767 else abs(v).coerceAtMost(32767)
            if (amp > bucketPeak) bucketPeak = amp
            bucketSamples++
            if (bucketSamples >= samplesPerPeakBucket) {
                writePeakShort(bucketPeak)
                bucketPeak = 0
                bucketSamples = 0
            }
        }

        val raf = currentRaf ?: return
        raf.write(byteBuffer, 0, neededBytes)
        currentSegmentSamples += count
        totalSamplesWritten += count
        totalBytesWritten += neededBytes

        if (segments.isNotEmpty()) {
            val lastIdx = segments.lastIndex
            segments[lastIdx] = segments[lastIdx].copy(sampleCount = currentSegmentSamples)
        }
    }

    private fun writePeakShort(value: Int) {
        val v = value.coerceIn(0, 32767)
        peakTwoBytes[0] = (v and 0xFF).toByte()
        peakTwoBytes[1] = ((v ushr 8) and 0xFF).toByte()
        peaksOut.write(peakTwoBytes, 0, 2)
    }

    @Synchronized
    fun flushHeaderAndSync() {
        val raf = currentRaf ?: return
        val dataBytes = currentSegmentSamples * 2L
        val pos = raf.filePointer
        raf.seek(0L)
        raf.write(WavHeader.buildHeader(sampleRate, dataBytes))
        raf.seek(pos)
        raf.fd.sync()
        peaksOut.flush()
    }

    /**
     * Closes the active segment cleanly (e.g., on pause during a phone call).
     * Next write opens a fresh segment with accurate wall-clock timestamp.
     */
    @Synchronized
    fun pauseSegment() {
        closeCurrentSegmentInternal(notify = true)
    }

    private fun closeCurrentSegmentInternal(notify: Boolean) {
        val raf = currentRaf ?: return
        val dataBytes = currentSegmentSamples * 2L
        raf.seek(0L)
        raf.write(WavHeader.buildHeader(sampleRate, dataBytes))
        raf.fd.sync()
        raf.close()
        currentRaf = null

        if (currentSegmentSamples == 0L) {
            currentFile?.delete()
            if (segments.isNotEmpty()) {
                segments.removeAt(segments.lastIndex)
                totalBytesWritten = (totalBytesWritten - WavHeader.HEADER_SIZE).coerceAtLeast(0L)
            }
        } else if (segments.isNotEmpty()) {
            val lastIdx = segments.lastIndex
            segments[lastIdx] = segments[lastIdx].copy(sampleCount = currentSegmentSamples)
        }
        currentFile = null
        currentSegmentSamples = 0L
        peaksOut.flush()
        if (notify) {
            onSegmentListChanged?.invoke(segments.toList())
        }
    }

    @Synchronized
    fun getSegmentsSnapshot(): List<AudioSegment> = segments.toList()

    @Synchronized
    fun getTotalSamples(): Long = totalSamplesWritten

    @Synchronized
    fun getTotalBytes(): Long = totalBytesWritten

    @Synchronized
    fun getDurationMs(): Long = (totalSamplesWritten * 1000L) / sampleRate

    @Synchronized
    override fun close() {
        closeCurrentSegmentInternal(notify = true)
        if (bucketSamples > 0) {
            writePeakShort(bucketPeak)
            bucketPeak = 0
            bucketSamples = 0
        }
        runCatching {
            peaksOut.flush()
            peaksOut.close()
        }
    }
}
