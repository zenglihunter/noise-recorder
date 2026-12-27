package com.noiserecorder.app.export

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.model.ExportedVideoMeta
import com.noiserecorder.app.storage.ExportedVideoRepository
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Provides fast lossless MP4 trimming via MediaExtractor + MediaMuxer (no re-encoding!)
 * and video thumbnail extraction for the in-app Video Library.
 */
object VideoTrimmer {

    fun generateThumbnail(videoFile: File, outThumbFile: File, durationMs: Long): Boolean {
        val retriever = MediaMetadataRetriever()
        return runCatching {
            retriever.setDataSource(videoFile.absolutePath)
            val targetUs = ((durationMs.coerceAtLeast(400L) * 0.35f).toLong().coerceAtLeast(200L)) * 1000L
            val frame = retriever.getFrameAtTime(targetUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return false
            val targetW = 480
            val targetH = ((frame.height.toFloat() / frame.width.coerceAtLeast(1)) * targetW).toInt().coerceAtLeast(180)
            val scaled = Bitmap.createScaledBitmap(frame, targetW, targetH, true)
            FileOutputStream(outThumbFile).use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }
            if (scaled !== frame) scaled.recycle()
            frame.recycle()
            true
        }.getOrDefault(false).also {
            runCatching { retriever.release() }
        }
    }

    /**
     * Losslessly trims [sourceMeta] to [startMs]..[endMs] and saves a brand-new video entry
     * into the persistent videos folder AND the public Gallery Movies/NoiseRecorder/.
     */
    fun trimVideo(
        context: Context,
        videoRepository: ExportedVideoRepository,
        sourceMeta: ExportedVideoMeta,
        startMs: Long,
        endMs: Long,
        onProgress: (Float) -> Unit = {}
    ): ExportedVideoMeta {
        val sourceFile = videoRepository.getVideoFile(sourceMeta)
        require(sourceFile.exists()) { "原视频文件不存在" }

        val safeStartMs = startMs.coerceIn(0L, (sourceMeta.durationMs - 300L).coerceAtLeast(0L))
        val safeEndMs = endMs.coerceIn(safeStartMs + 300L, sourceMeta.durationMs.coerceAtLeast(safeStartMs + 300L))
        val startUs = safeStartMs * 1000L
        val endUs = safeEndMs * 1000L
        val clipDurationMs = (safeEndMs - safeStartMs).coerceAtLeast(300L)

        val clipStartEpoch = sourceMeta.recordedStartEpochMs + safeStartMs
        val newId = "vid_${AudioMath.formatFileTimestamp(System.currentTimeMillis())}_${UUID.randomUUID().toString().take(4)}"
        val fileName = "noise_${AudioMath.formatFileTimestamp(clipStartEpoch)}_trim.mp4"
        val newDir = videoRepository.createVideoDir(newId)
        val outFile = File(newDir, fileName)

        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            extractor.setDataSource(sourceFile.absolutePath)
            val trackCount = extractor.trackCount
            val trackMap = HashMap<Int, Int>()
            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            var maxBufferSize = 256 * 1024
            for (i in 0 until trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    extractor.selectTrack(i)
                    val dstIndex = muxer.addTrack(fmt)
                    trackMap[i] = dstIndex
                    if (fmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                        maxBufferSize = maxOf(maxBufferSize, fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                    }
                }
            }
            require(trackMap.isNotEmpty()) { "未找到有效音视频轨" }

            muxer.start()
            muxerStarted = true

            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val buffer = ByteBuffer.allocate(maxBufferSize)
            val info = MediaCodec.BufferInfo()

            var basePtsUs = -1L
            val lastPtsByTrack = HashMap<Int, Long>()
            val spanUs = (endUs - startUs).coerceAtLeast(1L)

            while (true) {
                info.offset = 0
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break

                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs > endUs) break

                val srcTrack = extractor.sampleTrackIndex
                val dstTrack = trackMap[srcTrack]
                if (dstTrack != null) {
                    if (basePtsUs < 0L) basePtsUs = sampleTimeUs
                    var relPtsUs = (sampleTimeUs - basePtsUs).coerceAtLeast(0L)
                    val prevPts = lastPtsByTrack[dstTrack] ?: -1L
                    if (relPtsUs <= prevPts) {
                        relPtsUs = prevPts + 1L
                    }
                    lastPtsByTrack[dstTrack] = relPtsUs

                    info.size = sampleSize
                    info.presentationTimeUs = relPtsUs
                    info.flags = extractor.sampleFlags
                    buffer.position(0)
                    buffer.limit(sampleSize)
                    muxer.writeSampleData(dstTrack, buffer, info)

                    val progress = ((sampleTimeUs - startUs).toFloat() / spanUs.toFloat()).coerceIn(0f, 0.96f)
                    onProgress(progress)
                }
                extractor.advance()
            }

            muxer.stop()
            muxerStarted = false
            muxer.release()
            muxer = null

            val actualDurationMs = readActualDurationMs(outFile) ?: clipDurationMs
            val thumbFile = File(newDir, "thumb.jpg")
            generateThumbnail(outFile, thumbFile, actualDurationMs)

            val galleryUri = AudioExporter.saveVideoToGallery(context, outFile, fileName)
            val newMeta = ExportedVideoMeta(
                id = newId,
                fileName = fileName,
                displayName = "${sourceMeta.displayName} (裁剪)",
                note = sourceMeta.note,
                createdEpochMs = System.currentTimeMillis(),
                recordedStartEpochMs = clipStartEpoch,
                durationMs = actualDurationMs,
                sizeBytes = outFile.length(),
                eventCount = sourceMeta.eventCount,
                sourceRecordingId = sourceMeta.sourceRecordingId,
                mediaStoreUri = galleryUri?.toString()
            )
            videoRepository.saveMetaAtomic(newMeta)
            onProgress(1f)
            return newMeta
        } catch (t: Throwable) {
            newDir.deleteRecursively()
            throw t
        } finally {
            runCatching { extractor.release() }
            runCatching {
                if (muxerStarted) muxer?.stop()
                muxer?.release()
            }
        }
    }

    private fun readActualDurationMs(file: File): Long? {
        val retriever = MediaMetadataRetriever()
        return runCatching {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        }.getOrNull().also {
            runCatching { retriever.release() }
        }
    }
}
