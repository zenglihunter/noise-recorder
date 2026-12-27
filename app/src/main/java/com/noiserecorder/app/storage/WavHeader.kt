package com.noiserecorder.app.storage

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

object WavHeader {
    const val HEADER_SIZE = 44
    const val CHANNELS = 1
    const val BITS_PER_SAMPLE = 16

    fun buildHeader(sampleRate: Int, dataSizeBytes: Long, channels: Int = CHANNELS): ByteArray {
        val safeDataSize = dataSizeBytes.coerceIn(0L, 0xFFFFFFFFL - 36L)
        val riffChunkSize = safeDataSize + 36L
        val byteRate = sampleRate.toLong() * channels * (BITS_PER_SAMPLE / 8)
        val blockAlign = (channels * (BITS_PER_SAMPLE / 8)).toShort()

        val buf = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        buf.put('R'.code.toByte())
        buf.put('I'.code.toByte())
        buf.put('F'.code.toByte())
        buf.put('F'.code.toByte())
        buf.putInt(riffChunkSize.toInt())
        buf.put('W'.code.toByte())
        buf.put('A'.code.toByte())
        buf.put('V'.code.toByte())
        buf.put('E'.code.toByte())
        buf.put('f'.code.toByte())
        buf.put('m'.code.toByte())
        buf.put('t'.code.toByte())
        buf.put(' '.code.toByte())
        buf.putInt(16) // PCM subchunk size
        buf.putShort(1) // PCM audio format
        buf.putShort(channels.toShort())
        buf.putInt(sampleRate)
        buf.putInt(byteRate.toInt())
        buf.putShort(blockAlign)
        buf.putShort(BITS_PER_SAMPLE.toShort())
        buf.put('d'.code.toByte())
        buf.put('a'.code.toByte())
        buf.put('t'.code.toByte())
        buf.put('a'.code.toByte())
        buf.putInt(safeDataSize.toInt())
        return buf.array()
    }

    /**
     * Repairs a WAV file header after unexpected process termination by setting RIFF/data sizes
     * from actual file length (aligned to 2-byte PCM16 sample boundary).
     * Returns actual sample count, or -1 if file is corrupt/too small.
     */
    fun repairHeader(file: File, fallbackSampleRate: Int): Long {
        if (!file.exists() || file.length() < HEADER_SIZE) return -1L
        return RandomAccessFile(file, "rw").use { raf ->
            val rawLength = raf.length()
            val rawDataBytes = (rawLength - HEADER_SIZE).coerceAtLeast(0L)
            val alignedDataBytes = rawDataBytes - (rawDataBytes % 2L)
            if (alignedDataBytes != rawDataBytes) {
                raf.setLength(HEADER_SIZE + alignedDataBytes)
            }
            val detectedRate = readSampleRate(raf).takeIf { it in 8000..192000 } ?: fallbackSampleRate
            raf.seek(0L)
            raf.write(buildHeader(detectedRate, alignedDataBytes))
            alignedDataBytes / 2L
        }
    }

    fun readSampleRate(file: File): Int {
        if (!file.exists() || file.length() < HEADER_SIZE) return 0
        return RandomAccessFile(file, "r").use { readSampleRate(it) }
    }

    private fun readSampleRate(raf: RandomAccessFile): Int {
        raf.seek(24L)
        val bytes = ByteArray(4)
        raf.readFully(bytes)
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).int
    }

    fun readSampleCount(file: File): Long {
        if (!file.exists() || file.length() < HEADER_SIZE) return 0L
        return ((file.length() - HEADER_SIZE).coerceAtLeast(0L)) / 2L
    }
}
