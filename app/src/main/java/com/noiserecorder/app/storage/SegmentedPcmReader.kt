package com.noiserecorder.app.storage

import com.noiserecorder.app.model.AudioSegment
import com.noiserecorder.app.model.RecordingMeta
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/**
 * Provides random-access PCM 16-bit reading over a multi-segment WAV recording as one
 * contiguous timeline, while accurately mapping timeline offsets back to real wall-clock time.
 */
class SegmentedPcmReader(
    private val recordingDir: File,
    private val meta: RecordingMeta
) : Closeable {

    val sampleRate: Int = meta.sampleRate
    val totalSamples: Long = meta.segments.sumOf { it.sampleCount }.coerceAtLeast(meta.totalSamples)
    val durationMs: Long = if (sampleRate > 0) (totalSamples * 1000L) / sampleRate else 0L

    private val segments: List<AudioSegment> = meta.segments.sortedBy { it.startSampleOffset }
    private var openSegIndex: Int = -1
    private var openRaf: RandomAccessFile? = null
    private var currentSamplePos: Long = 0L
    private var byteBuf = ByteArray(8192)

    @Synchronized
    fun seekToMs(offsetMs: Long) {
        val target = ((offsetMs.coerceAtLeast(0L) * sampleRate) / 1000L).coerceIn(0L, totalSamples)
        seekToSample(target)
    }

    @Synchronized
    fun seekToSample(sampleIndex: Long) {
        currentSamplePos = sampleIndex.coerceIn(0L, totalSamples)
        ensureSegmentOpenForCurrentPos()
    }

    @Synchronized
    fun currentPositionMs(): Long {
        return if (sampleRate > 0) (currentSamplePos * 1000L) / sampleRate else 0L
    }

    @Synchronized
    fun currentSampleIndex(): Long = currentSamplePos

    @Synchronized
    fun readSamples(dest: ShortArray, maxCount: Int): Int {
        if (maxCount <= 0 || currentSamplePos >= totalSamples || segments.isEmpty()) return 0

        var totalRead = 0
        while (totalRead < maxCount && currentSamplePos < totalSamples) {
            val segIdx = ensureSegmentOpenForCurrentPos()
            if (segIdx < 0) break
            val seg = segments[segIdx]
            val segEnd = seg.startSampleOffset + seg.sampleCount
            val remainingInSeg = (segEnd - currentSamplePos).coerceAtLeast(0L)
            if (remainingInSeg == 0L) {
                closeOpenSegment()
                currentSamplePos = segEnd
                continue
            }

            val raf = openRaf ?: break
            val toRead = minOf((maxCount - totalRead).toLong(), remainingInSeg).toInt()
            val bytesNeeded = toRead * 2
            if (byteBuf.size < bytesNeeded) {
                byteBuf = ByteArray(bytesNeeded)
            }

            val bytesRead = raf.read(byteBuf, 0, bytesNeeded)
            if (bytesRead <= 1) {
                // Reached EOF earlier than expected; skip to next segment boundary.
                currentSamplePos = segEnd
                closeOpenSegment()
                continue
            }

            val samplesRead = bytesRead / 2
            for (i in 0 until samplesRead) {
                val lo = byteBuf[i * 2].toInt() and 0xFF
                val hi = byteBuf[i * 2 + 1].toInt() shl 8
                dest[totalRead + i] = (lo or hi).toShort()
            }
            totalRead += samplesRead
            currentSamplePos += samplesRead
        }
        return totalRead
    }

    private fun ensureSegmentOpenForCurrentPos(): Int {
        val segIdx = findSegmentIndex(currentSamplePos)
        if (segIdx < 0) {
            closeOpenSegment()
            return -1
        }
        val seg = segments[segIdx]
        if (openSegIndex != segIdx || openRaf == null) {
            closeOpenSegment()
            val file = File(recordingDir, seg.fileName)
            if (!file.exists() || file.length() <= WavHeader.HEADER_SIZE) {
                return -1
            }
            openRaf = RandomAccessFile(file, "r")
            openSegIndex = segIdx
        }
        val localSample = (currentSamplePos - seg.startSampleOffset).coerceIn(0L, seg.sampleCount)
        val bytePos = WavHeader.HEADER_SIZE.toLong() + localSample * 2L
        val raf = openRaf!!
        if (raf.filePointer != bytePos) {
            raf.seek(bytePos.coerceAtMost(raf.length()))
        }
        return segIdx
    }

    private fun findSegmentIndex(sampleIndex: Long): Int {
        if (segments.isEmpty()) return -1
        for (i in segments.indices) {
            val s = segments[i]
            if (sampleIndex >= s.startSampleOffset && sampleIndex < s.startSampleOffset + s.sampleCount) {
                return i
            }
        }
        return if (sampleIndex >= segments.last().startSampleOffset + segments.last().sampleCount) -1 else segments.lastIndex
    }

    private fun closeOpenSegment() {
        runCatching { openRaf?.close() }
        openRaf = null
        openSegIndex = -1
    }

    @Synchronized
    override fun close() {
        closeOpenSegment()
    }

    companion object {
        /**
         * Maps any contiguous audio offset in milliseconds back to the real wall-clock epoch time,
         * accounting for any gaps introduced when recording paused (e.g., during phone calls).
         */
        fun epochMsAtOffset(meta: RecordingMeta, offsetMs: Long): Long {
            val segs = meta.segments.sortedBy { it.startSampleOffset }
            if (segs.isEmpty() || meta.sampleRate <= 0) return meta.startEpochMs + offsetMs
            val targetSample = (offsetMs.coerceAtLeast(0L) * meta.sampleRate) / 1000L
            val seg = segs.firstOrNull {
                targetSample >= it.startSampleOffset && targetSample < it.startSampleOffset + it.sampleCount
            } ?: segs.last()
            val deltaSamples = (targetSample - seg.startSampleOffset).coerceAtLeast(0L)
            return seg.startEpochMs + (deltaSamples * 1000L) / meta.sampleRate
        }
    }
}
