package com.noiserecorder.app.storage

import android.os.StatFs
import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.model.AudioSegment
import com.noiserecorder.app.model.NoiseEvent
import com.noiserecorder.app.model.RecordingMeta
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.math.abs

class RecordingRepository(
    val rootDir: File
) {
    init {
        if (!rootDir.exists()) {
            rootDir.mkdirs()
        }
    }

    fun getRecordingDir(id: String): File = File(rootDir, id)

    fun createRecordingDir(id: String): File {
        val dir = getRecordingDir(id)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getAvailableBytes(): Long {
        return runCatching {
            val stat = StatFs(rootDir.path)
            stat.availableBytes
        }.getOrDefault(0L)
    }

    fun getTotalRecordingsBytes(): Long {
        return rootDir.listFiles()
            ?.filter { it.isDirectory }
            ?.sumOf { dir -> dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
            ?: 0L
    }

    fun saveMetaAtomic(meta: RecordingMeta) {
        val dir = createRecordingDir(meta.id)
        val tmpFile = File(dir, "meta.json.tmp")
        val targetFile = File(dir, "meta.json")
        tmpFile.writeText(metaToJson(meta).toString(2), Charsets.UTF_8)
        if (!tmpFile.renameTo(targetFile)) {
            targetFile.writeText(tmpFile.readText(Charsets.UTF_8), Charsets.UTF_8)
            tmpFile.delete()
        }
    }

    fun loadMeta(id: String): RecordingMeta? {
        val file = File(getRecordingDir(id), "meta.json")
        if (!file.exists()) return null
        return runCatching {
            jsonToMeta(JSONObject(file.readText(Charsets.UTF_8)))
        }.getOrNull()
    }

    fun listRecordings(): List<RecordingMeta> {
        val dirs = rootDir.listFiles()?.filter { it.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            val metaFile = File(dir, "meta.json")
            if (!metaFile.exists()) return@mapNotNull null
            runCatching {
                jsonToMeta(JSONObject(metaFile.readText(Charsets.UTF_8)))
            }.getOrNull()
        }.sortedByDescending { it.startEpochMs }
    }

    fun renameRecording(id: String, newName: String): RecordingMeta? {
        val current = loadMeta(id) ?: return null
        val trimmed = newName.trim().ifEmpty { current.displayName }
        val updated = current.copy(displayName = trimmed)
        saveMetaAtomic(updated)
        return updated
    }

    fun updateNote(id: String, note: String): RecordingMeta? {
        val current = loadMeta(id) ?: return null
        val updated = current.copy(note = note.trim())
        saveMetaAtomic(updated)
        return updated
    }

    fun deleteRecording(id: String): Boolean {
        val dir = getRecordingDir(id)
        return if (dir.exists()) dir.deleteRecursively() else false
    }

    /**
     * Scans for recordings left in "recording" state after crash/process kill/battery death,
     * repairs WAV RIFF headers from actual file sizes, rebuilds peaks.bin if needed,
     * and marks them as "recovered" so they are playable in the library.
     */
    fun recoverIncompleteRecordings(activeRecordingId: String? = null): List<RecordingMeta> {
        val recovered = mutableListOf<RecordingMeta>()
        val dirs = rootDir.listFiles()?.filter { it.isDirectory } ?: return recovered
        for (dir in dirs) {
            if (dir.name == activeRecordingId) continue
            val metaFile = File(dir, "meta.json")
            val segFiles = dir.listFiles { f -> f.isFile && f.name.startsWith("seg_") && f.name.endsWith(".wav") }
                ?.sortedBy { it.name }
                ?: emptyList()
            if (segFiles.isEmpty()) {
                // Remove empty orphan directory if stale (>1 min old)
                if (!metaFile.exists() && System.currentTimeMillis() - dir.lastModified() > 60_000L) {
                    dir.deleteRecursively()
                }
                continue
            }

            val existingMeta = if (metaFile.exists()) {
                runCatching { jsonToMeta(JSONObject(metaFile.readText(Charsets.UTF_8))) }.getOrNull()
            } else {
                null
            }

            if (existingMeta != null && existingMeta.status != "recording") {
                continue
            }

            val sampleRate = existingMeta?.sampleRate ?: WavHeader.readSampleRate(segFiles.first()).takeIf { it > 0 } ?: 48000
            var sampleOffset = 0L
            var totalBytes = 0L
            val repairedSegments = mutableListOf<AudioSegment>()
            val existingSegMap = existingMeta?.segments?.associateBy { it.fileName } ?: emptyMap()

            for (segFile in segFiles) {
                val samples = WavHeader.repairHeader(segFile, sampleRate)
                if (samples <= 0L) {
                    segFile.delete()
                    continue
                }
                val startEpoch = existingSegMap[segFile.name]?.startEpochMs
                    ?: ((existingMeta?.startEpochMs ?: segFile.lastModified()) + (sampleOffset * 1000L) / sampleRate)
                repairedSegments.add(
                    AudioSegment(
                        fileName = segFile.name,
                        startEpochMs = startEpoch,
                        startSampleOffset = sampleOffset,
                        sampleCount = samples
                    )
                )
                sampleOffset += samples
                totalBytes += segFile.length()
            }

            if (repairedSegments.isEmpty()) {
                dir.deleteRecursively()
                continue
            }

            val startEpochMs = existingMeta?.startEpochMs ?: repairedSegments.first().startEpochMs
            val durationMs = (sampleOffset * 1000L) / sampleRate
            val peakDbfs = rebuildPeaksIfNeeded(dir, repairedSegments, sampleRate, force = true)
            val updatedMeta = RecordingMeta(
                id = existingMeta?.id ?: dir.name,
                displayName = existingMeta?.displayName ?: "恢复录音 ${AudioMath.formatShortDateTime(startEpochMs)}",
                startEpochMs = startEpochMs,
                durationMs = durationMs,
                totalSamples = sampleOffset,
                sampleRate = sampleRate,
                channels = 1,
                audioSourceName = existingMeta?.audioSourceName ?: "UNPROCESSED/未知",
                audioEffectsSummary = existingMeta?.audioEffectsSummary ?: "已恢复",
                peakDbfs = maxOf(existingMeta?.peakDbfs ?: AudioMath.MIN_DBFS, peakDbfs),
                thresholdDbfs = existingMeta?.thresholdDbfs ?: AudioMath.DEFAULT_THRESHOLD_DBFS,
                totalBytes = totalBytes,
                status = "recovered",
                segments = repairedSegments,
                events = existingMeta?.events ?: emptyList(),
                note = existingMeta?.note ?: "",
                mode = existingMeta?.mode ?: "continuous"
            )
            saveMetaAtomic(updatedMeta)
            recovered.add(updatedMeta)
        }
        return recovered
    }

    /**
     * Loads downsampled peak envelope in [0f..1f] across [startMs, endMs] using max-pooling
     * so transient footstep spikes stay crisp even on 8-hour recordings.
     */
    fun loadWaveformPeaks(
        meta: RecordingMeta,
        targetColumns: Int,
        startMs: Long = 0L,
        endMs: Long = meta.durationMs
    ): FloatArray {
        val cols = targetColumns.coerceIn(16, 2048)
        val result = FloatArray(cols)
        val dir = getRecordingDir(meta.id)
        val peaksFile = File(dir, SegmentWavWriter.PEAKS_FILE_NAME)
        if (!peaksFile.exists() || peaksFile.length() < 2L) {
            rebuildPeaksIfNeeded(dir, meta.segments, meta.sampleRate, force = true)
        }
        if (!peaksFile.exists() || peaksFile.length() < 2L) return result

        val totalBuckets = (peaksFile.length() / 2L).toInt()
        if (totalBuckets <= 0) return result
        val safeDuration = meta.durationMs.coerceAtLeast(1L)
        val startBucket = ((startMs.coerceIn(0L, safeDuration).toDouble() / safeDuration) * totalBuckets)
            .toInt().coerceIn(0, totalBuckets - 1)
        val endBucket = ((endMs.coerceIn(0L, safeDuration).toDouble() / safeDuration) * totalBuckets)
            .toInt().coerceIn(startBucket + 1, totalBuckets)
        val span = (endBucket - startBucket).coerceAtLeast(1)

        RandomAccessFile(peaksFile, "r").use { raf ->
            val chunkShorts = ByteArray(span * 2)
            val safeBytes = if (span <= 60_000) {
                raf.seek(startBucket.toLong() * 2L)
                raf.readFully(chunkShorts)
                true
            } else {
                false
            }

            if (safeBytes) {
                for (c in 0 until cols) {
                    val bStart = (c.toLong() * span / cols).toInt()
                    val bEnd = (((c + 1).toLong() * span / cols).toInt()).coerceIn(bStart + 1, span)
                    var maxPeak = 0
                    for (b in bStart until bEnd) {
                        val lo = chunkShorts[b * 2].toInt() and 0xFF
                        val hi = (chunkShorts[b * 2 + 1].toInt() and 0xFF) shl 8
                        val v = lo or hi
                        if (v > maxPeak) maxPeak = v
                    }
                    result[c] = (maxPeak / 32767f).coerceIn(0f, 1f)
                }
            } else {
                // Ultra-long (>50 min) streaming max-pool with small buffer to keep memory tiny
                val buf = ByteArray(8192)
                for (c in 0 until cols) {
                    val bStart = startBucket + (c.toLong() * span / cols).toInt()
                    val bEnd = startBucket + (((c + 1).toLong() * span / cols).toInt()).coerceIn(bStart - startBucket + 1, span)
                    var remaining = (bEnd - bStart) * 2
                    raf.seek(bStart.toLong() * 2L)
                    var maxPeak = 0
                    while (remaining > 0) {
                        val toRead = minOf(remaining, buf.size)
                        val read = raf.read(buf, 0, toRead)
                        if (read <= 1) break
                        var i = 0
                        while (i + 1 < read) {
                            val lo = buf[i].toInt() and 0xFF
                            val hi = (buf[i + 1].toInt() and 0xFF) shl 8
                            val v = lo or hi
                            if (v > maxPeak) maxPeak = v
                            i += 2
                        }
                        remaining -= read
                    }
                    result[c] = (maxPeak / 32767f).coerceIn(0f, 1f)
                }
            }
        }
        return result
    }

    private fun rebuildPeaksIfNeeded(
        dir: File,
        segments: List<AudioSegment>,
        sampleRate: Int,
        force: Boolean
    ): Float {
        val peaksFile = File(dir, SegmentWavWriter.PEAKS_FILE_NAME)
        if (!force && peaksFile.exists() && peaksFile.length() >= 2L) return AudioMath.MIN_DBFS

        val samplesPerBucket = (sampleRate * SegmentWavWriter.PEAK_BUCKET_MS) / 1000
        var bucketPeak = 0
        var bucketCount = 0
        var globalPeak = 0
        val buf = ByteArray(8192)
        val outBytes = ByteArray(2)

        BufferedOutputStream(FileOutputStream(peaksFile, false), 4096).use { out ->
            for (seg in segments.sortedBy { it.startSampleOffset }) {
                val segFile = File(dir, seg.fileName)
                if (!segFile.exists() || segFile.length() <= WavHeader.HEADER_SIZE) continue
                RandomAccessFile(segFile, "r").use { raf ->
                    raf.seek(WavHeader.HEADER_SIZE.toLong())
                    while (true) {
                        val read = raf.read(buf)
                        if (read <= 1) break
                        var i = 0
                        while (i + 1 < read) {
                            val lo = buf[i].toInt() and 0xFF
                            val hi = buf[i + 1].toInt() shl 8
                            val sample = (lo or hi).toShort().toInt()
                            val amp = if (sample == Short.MIN_VALUE.toInt()) 32767 else abs(sample).coerceAtMost(32767)
                            if (amp > bucketPeak) bucketPeak = amp
                            if (amp > globalPeak) globalPeak = amp
                            bucketCount++
                            if (bucketCount >= samplesPerBucket) {
                                outBytes[0] = (bucketPeak and 0xFF).toByte()
                                outBytes[1] = ((bucketPeak ushr 8) and 0xFF).toByte()
                                out.write(outBytes)
                                bucketPeak = 0
                                bucketCount = 0
                            }
                            i += 2
                        }
                    }
                }
            }
            if (bucketCount > 0) {
                outBytes[0] = (bucketPeak and 0xFF).toByte()
                outBytes[1] = ((bucketPeak ushr 8) and 0xFF).toByte()
                out.write(outBytes)
            }
        }
        return AudioMath.peakToDbfs(globalPeak)
    }

    companion object {
        fun metaToJson(meta: RecordingMeta): JSONObject {
            val obj = JSONObject()
            obj.put("id", meta.id)
            obj.put("displayName", meta.displayName)
            obj.put("startEpochMs", meta.startEpochMs)
            obj.put("durationMs", meta.durationMs)
            obj.put("totalSamples", meta.totalSamples)
            obj.put("sampleRate", meta.sampleRate)
            obj.put("channels", meta.channels)
            obj.put("audioSourceName", meta.audioSourceName)
            obj.put("audioEffectsSummary", meta.audioEffectsSummary)
            obj.put("peakDbfs", meta.peakDbfs.toDouble())
            obj.put("thresholdDbfs", meta.thresholdDbfs.toDouble())
            obj.put("totalBytes", meta.totalBytes)
            obj.put("status", meta.status)
            obj.put("note", meta.note)
            obj.put("mode", meta.mode)

            val segArr = JSONArray()
            meta.segments.forEach { seg ->
                segArr.put(
                    JSONObject().apply {
                        put("fileName", seg.fileName)
                        put("startEpochMs", seg.startEpochMs)
                        put("startSampleOffset", seg.startSampleOffset)
                        put("sampleCount", seg.sampleCount)
                    }
                )
            }
            obj.put("segments", segArr)

            val evArr = JSONArray()
            meta.events.forEach { ev ->
                evArr.put(
                    JSONObject().apply {
                        put("id", ev.id)
                        put("offsetMs", ev.offsetMs)
                        put("epochMs", ev.epochMs)
                        put("peakDbfs", ev.peakDbfs.toDouble())
                        put("label", ev.label)
                    }
                )
            }
            obj.put("events", evArr)
            return obj
        }

        fun jsonToMeta(obj: JSONObject): RecordingMeta {
            val segArr = obj.optJSONArray("segments") ?: JSONArray()
            val segments = buildList {
                for (i in 0 until segArr.length()) {
                    val s = segArr.getJSONObject(i)
                    add(
                        AudioSegment(
                            fileName = s.getString("fileName"),
                            startEpochMs = s.getLong("startEpochMs"),
                            startSampleOffset = s.getLong("startSampleOffset"),
                            sampleCount = s.getLong("sampleCount")
                        )
                    )
                }
            }
            val evArr = obj.optJSONArray("events") ?: JSONArray()
            val events = buildList {
                for (i in 0 until evArr.length()) {
                    val e = evArr.getJSONObject(i)
                    add(
                        NoiseEvent(
                            id = e.getString("id"),
                            offsetMs = e.getLong("offsetMs"),
                            epochMs = e.getLong("epochMs"),
                            peakDbfs = e.getDouble("peakDbfs").toFloat(),
                            label = e.optString("label", "脚步/噪音")
                        )
                    )
                }
            }
            return RecordingMeta(
                id = obj.getString("id"),
                displayName = obj.optString("displayName", "噪音录音"),
                startEpochMs = obj.getLong("startEpochMs"),
                durationMs = obj.optLong("durationMs", 0L),
                totalSamples = obj.optLong("totalSamples", 0L),
                sampleRate = obj.optInt("sampleRate", 48000),
                channels = obj.optInt("channels", 1),
                audioSourceName = obj.optString("audioSourceName", "MIC"),
                audioEffectsSummary = obj.optString("audioEffectsSummary", ""),
                peakDbfs = obj.optDouble("peakDbfs", AudioMath.MIN_DBFS.toDouble()).toFloat(),
                thresholdDbfs = obj.optDouble("thresholdDbfs", AudioMath.DEFAULT_THRESHOLD_DBFS.toDouble()).toFloat(),
                totalBytes = obj.optLong("totalBytes", 0L),
                status = obj.optString("status", "completed"),
                segments = segments,
                events = events,
                note = obj.optString("note", ""),
                mode = obj.optString("mode", "continuous")
            )
        }
    }
}
