package com.noiserecorder.app.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.core.content.FileProvider
import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.model.ExportResult
import com.noiserecorder.app.model.ExportedVideoMeta
import com.noiserecorder.app.model.NoiseEvent
import com.noiserecorder.app.model.RecordingMeta
import com.noiserecorder.app.storage.ExportedVideoRepository
import com.noiserecorder.app.storage.RecordingRepository
import com.noiserecorder.app.storage.SegmentedPcmReader
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Generates a clean consumer-friendly 1280x720 (16:9) H.264 + AAC (192 kbps) MP4 video:
 * - Dynamic dB-domain auto-scaled waveform bars + smooth peak envelope curve
 * - Matches active Light (default) or Dark theme
 * - Clean layout: NO threshold line/label and NO amplification multiplier shown
 * - Dedicated left Y-axis margin so event markers never collide with dB labels
 * - Burned-in recording start time, advancing live wall-clock time, progress/duration, and reference dB
 */
object WaveformVideoExporter {

    private const val WIDTH = 1280
    private const val HEIGHT = 720
    private const val FPS = 20
    private const val VIDEO_BITRATE = 1_800_000
    private const val AUDIO_BITRATE = 192_000
    private const val I_FRAME_INTERVAL = 1
    private const val TIMEOUT_US = 10_000L

    private data class QueuedSample(
        val isVideo: Boolean,
        val data: ByteArray,
        val info: MediaCodec.BufferInfo
    )

    fun exportMp4(
        context: Context,
        repository: RecordingRepository,
        videoRepository: ExportedVideoRepository,
        meta: RecordingMeta,
        gain: Float,
        startMs: Long,
        endMs: Long,
        calibrationOffset: Float,
        darkTheme: Boolean,
        noiseReduction: Boolean = false,
        isCancelled: () -> Boolean,
        onProgress: (Float, String) -> Unit
    ): ExportResult {
        val safeStart = startMs.coerceIn(0L, (meta.durationMs - 100L).coerceAtLeast(0L))
        val safeEnd = endMs.coerceIn(safeStart + 200L, meta.durationMs.coerceAtLeast(safeStart + 200L))
        val clipDurationMs = (safeEnd - safeStart).coerceAtLeast(200L)
        val clipStartEpoch = SegmentedPcmReader.epochMsAtOffset(meta, safeStart)
        val fileName = "noise_${AudioMath.formatFileTimestamp(clipStartEpoch)}.mp4"
        val videoId = "vid_${AudioMath.formatFileTimestamp(System.currentTimeMillis())}_${UUID.randomUUID().toString().take(4)}"

        val videoDir = videoRepository.createVideoDir(videoId)
        val outFile = File(videoDir, fileName)
        if (outFile.exists()) outFile.delete()

        val sampleRate = meta.sampleRate.coerceIn(8000, 96000)
        val startSample = (safeStart * sampleRate) / 1000L
        val endSample = (safeEnd * sampleRate) / 1000L
        val totalAudioSamples = (endSample - startSample).coerceAtLeast(1L)
        val totalFrames = max(2, ceil(clipDurationMs / 1000.0 * FPS).toInt())

        val waveformColumns = 960
        val peaks = repository.loadWaveformPeaks(meta, waveformColumns, safeStart, safeEnd)
        val dynamicWindow = AudioMath.computeDynamicDbWindowFromPeaks(peaks)
        val clipEvents = meta.events.filter { it.offsetMs in safeStart..safeEnd }

        val barCount = 210
        val barNormHeights = FloatArray(barCount) { i ->
            val pStart = (i * peaks.size) / barCount
            val pEnd = max(pStart + 1, ((i + 1) * peaks.size) / barCount).coerceAtMost(peaks.size)
            var maxP = 0f
            for (k in pStart until pEnd) {
                if (peaks[k] > maxP) maxP = peaks[k]
            }
            AudioMath.normalizePeakForDisplay(maxP, dynamicWindow)
        }

        val videoFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, VIDEO_BITRATE)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL)
        }
        val videoEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        videoEncoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val inputSurface = videoEncoder.createInputSurface()
        videoEncoder.start()

        val audioFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITRATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val audioEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        audioEncoder.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        audioEncoder.start()

        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val egl = EglSurfaceRenderer(inputSurface, WIDTH, HEIGHT)
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paints = VideoPaints(darkTheme)
        val recordingDir = repository.getRecordingDir(meta.id)
        val reader = SegmentedPcmReader(recordingDir, meta)
        val dcBlocker = AudioMath.DcBlocker(sampleRate)
        val noiseReducer = if (noiseReduction) AudioMath.NoiseFloorReducer(sampleRate) else null

        var muxerStarted = false
        var muxerStopped = false
        var videoTrackIndex = -1
        var audioTrackIndex = -1
        var lastVideoPtsUs = -1L
        var lastAudioPtsUs = -1L
        val pendingSamples = mutableListOf<QueuedSample>()

        val videoBufInfo = MediaCodec.BufferInfo()
        val audioBufInfo = MediaCodec.BufferInfo()

        fun startMuxerIfReady() {
            if (!muxerStarted && videoTrackIndex >= 0 && audioTrackIndex >= 0) {
                muxer.start()
                muxerStarted = true
                for (q in pendingSamples) {
                    val track = if (q.isVideo) videoTrackIndex else audioTrackIndex
                    muxer.writeSampleData(track, ByteBuffer.wrap(q.data), q.info)
                }
                pendingSamples.clear()
            }
        }

        fun drainEncoder(encoder: MediaCodec, isVideo: Boolean, info: MediaCodec.BufferInfo, endOfStream: Boolean) {
            if (endOfStream && isVideo) {
                encoder.signalEndOfInputStream()
            }
            var tryAgainCount = 0
            while (true) {
                val outIndex = encoder.dequeueOutputBuffer(info, if (endOfStream) TIMEOUT_US else 0L)
                when {
                    outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!endOfStream) break
                        tryAgainCount++
                        if (tryAgainCount > 250) break
                    }
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        tryAgainCount = 0
                        val fmt = encoder.outputFormat
                        if (isVideo) {
                            if (videoTrackIndex < 0) videoTrackIndex = muxer.addTrack(fmt)
                        } else {
                            if (audioTrackIndex < 0) audioTrackIndex = muxer.addTrack(fmt)
                        }
                        startMuxerIfReady()
                    }
                    outIndex >= 0 -> {
                        tryAgainCount = 0
                        val outBuf = encoder.getOutputBuffer(outIndex)
                        if (outBuf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)

                            if (isVideo) {
                                if (info.presentationTimeUs <= lastVideoPtsUs) {
                                    info.presentationTimeUs = lastVideoPtsUs + 1L
                                }
                                lastVideoPtsUs = info.presentationTimeUs
                            } else {
                                if (info.presentationTimeUs <= lastAudioPtsUs) {
                                    info.presentationTimeUs = lastAudioPtsUs + 1L
                                }
                                lastAudioPtsUs = info.presentationTimeUs
                            }

                            if (muxerStarted) {
                                val track = if (isVideo) videoTrackIndex else audioTrackIndex
                                muxer.writeSampleData(track, outBuf, info)
                            } else {
                                val copy = ByteArray(info.size)
                                outBuf.get(copy)
                                val infoCopy = MediaCodec.BufferInfo().apply {
                                    set(0, info.size, info.presentationTimeUs, info.flags)
                                }
                                pendingSamples.add(QueuedSample(isVideo, copy, infoCopy))
                            }
                        }
                        encoder.releaseOutputBuffer(outIndex, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            break
                        }
                    }
                }
            }
        }

        try {
            reader.seekToSample(startSample)
            val pcmChunk = ShortArray(1024)
            var audioSamplesFed = 0L
            var audioEosSent = false
            var frameIndex = 0
            val fixedStartLabel = "录制时间：${AudioMath.formatMonthDayClock(clipStartEpoch)}"

            while (frameIndex < totalFrames || !audioEosSent) {
                if (isCancelled()) {
                    throw InterruptedException("已取消生成视频")
                }

                if (frameIndex < totalFrames) {
                    val frameOffsetMs = (frameIndex.toLong() * clipDurationMs) / max(1, totalFrames - 1)
                    val absoluteOffsetMs = (safeStart + frameOffsetMs).coerceIn(safeStart, safeEnd)
                    val frameEpochMs = SegmentedPcmReader.epochMsAtOffset(meta, absoluteOffsetMs)
                    val progressRatio = frameIndex.toFloat() / max(1, totalFrames - 1).toFloat()

                    val colIdx = ((progressRatio * (peaks.size - 1)).roundToInt()).coerceIn(0, peaks.lastIndex)
                    val localPeak16 = (peaks[colIdx] * 32767f).roundToInt()
                    val localDbfs = AudioMath.peakToDbfs(localPeak16)

                    drawVideoFrame(
                        canvas = canvas,
                        paints = paints,
                        fixedStartLabel = fixedStartLabel,
                        currentEpochMs = frameEpochMs,
                        elapsedInClipMs = frameOffsetMs,
                        clipDurationMs = clipDurationMs,
                        safeStartMs = safeStart,
                        safeEndMs = safeEnd,
                        progressRatio = progressRatio,
                        barNormHeights = barNormHeights,
                        dynamicWindow = dynamicWindow,
                        events = clipEvents,
                        localDbfs = localDbfs,
                        calibrationOffset = calibrationOffset
                    )

                    val ptsUs = (frameIndex.toLong() * 1_000_000L) / FPS
                    egl.renderFrame(bitmap, ptsUs * 1000L)
                    drainEncoder(videoEncoder, isVideo = true, info = videoBufInfo, endOfStream = false)
                    frameIndex++

                    val pct = (frameIndex.toFloat() / totalFrames.toFloat()).coerceIn(0f, 0.96f)
                    onProgress(
                        pct,
                        "渲染画面 $frameIndex / $totalFrames (${(pct * 100).roundToInt()}%)"
                    )
                }

                val targetAudioUs = if (frameIndex < totalFrames) {
                    (frameIndex.toLong() * 1_000_000L) / FPS + 100_000L
                } else {
                    Long.MAX_VALUE
                }

                while (!audioEosSent && ((audioSamplesFed * 1_000_000L) / sampleRate) <= targetAudioUs) {
                    val inIndex = audioEncoder.dequeueInputBuffer(TIMEOUT_US)
                    if (inIndex < 0) break
                    val inBuf = audioEncoder.getInputBuffer(inIndex) ?: break
                    inBuf.clear()

                    if (audioSamplesFed >= totalAudioSamples) {
                        val ptsUs = (audioSamplesFed * 1_000_000L) / sampleRate
                        audioEncoder.queueInputBuffer(inIndex, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        audioEosSent = true
                        break
                    }

                    val maxByBuffer = inBuf.capacity() / 2
                    val need = minOf(pcmChunk.size.toLong(), maxByBuffer.toLong(), totalAudioSamples - audioSamplesFed).toInt()
                    val read = reader.readSamples(pcmChunk, need)
                    if (read <= 0) {
                        val ptsUs = (audioSamplesFed * 1_000_000L) / sampleRate
                        audioEncoder.queueInputBuffer(inIndex, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        audioEosSent = true
                        break
                    }

                    // Optional noise-floor reduction + DC-blocker + high-headroom soft limiter
                    AudioMath.applyGainAndLimitInPlace(
                        pcmChunk,
                        read,
                        gain,
                        dcBlocker = if (noiseReducer == null && gain > 1.001f) dcBlocker else null,
                        noiseReducer = noiseReducer
                    )
                    for (i in 0 until read) {
                        val v = pcmChunk[i].toInt()
                        inBuf.put((v and 0xFF).toByte())
                        inBuf.put(((v ushr 8) and 0xFF).toByte())
                    }
                    val ptsUs = (audioSamplesFed * 1_000_000L) / sampleRate
                    audioEncoder.queueInputBuffer(inIndex, 0, read * 2, ptsUs, 0)
                    audioSamplesFed += read
                    drainEncoder(audioEncoder, isVideo = false, info = audioBufInfo, endOfStream = false)
                }

                drainEncoder(audioEncoder, isVideo = false, info = audioBufInfo, endOfStream = false)
            }

            onProgress(0.98f, "封装 MP4 文件...")
            drainEncoder(audioEncoder, isVideo = false, info = audioBufInfo, endOfStream = true)
            drainEncoder(videoEncoder, isVideo = true, info = videoBufInfo, endOfStream = true)

            if (muxerStarted) {
                muxer.stop()
                muxerStopped = true
            }
            onProgress(0.99f, "生成封面并保存至视频库...")
            val thumbFile = File(videoDir, "thumb.jpg")
            VideoTrimmer.generateThumbnail(outFile, thumbFile, clipDurationMs)

            val galleryUri = AudioExporter.saveVideoToGallery(context, outFile, fileName)
            val savedMeta = ExportedVideoMeta(
                id = videoId,
                fileName = fileName,
                displayName = "噪音视频 ${AudioMath.formatShortDateTime(clipStartEpoch)}",
                note = meta.note,
                createdEpochMs = System.currentTimeMillis(),
                recordedStartEpochMs = clipStartEpoch,
                durationMs = clipDurationMs,
                sizeBytes = outFile.length(),
                eventCount = clipEvents.size,
                sourceRecordingId = meta.id,
                mediaStoreUri = galleryUri?.toString()
            )
            videoRepository.saveMetaAtomic(savedMeta)

            val shareUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                outFile
            )
            onProgress(1f, "导出完成")
            return ExportResult(
                uriString = (galleryUri ?: shareUri).toString(),
                filePath = outFile.absolutePath,
                displayName = fileName,
                mimeType = "video/mp4",
                savedToGalleryOrMusic = galleryUri != null,
                locationHint = if (galleryUri != null) {
                    "已存入「视频库」并同步至相册 Movies/NoiseRecorder/$fileName"
                } else {
                    "已存入「视频库」：$fileName"
                },
                exportedVideoId = videoId
            )
        } catch (t: Throwable) {
            videoDir.deleteRecursively()
            throw t
        } finally {
            runCatching { reader.close() }
            runCatching { egl.close() }
            runCatching { bitmap.recycle() }
            runCatching { videoEncoder.stop() }
            runCatching { videoEncoder.release() }
            runCatching { inputSurface.release() }
            runCatching { audioEncoder.stop() }
            runCatching { audioEncoder.release() }
            runCatching {
                if (muxerStarted && !muxerStopped) muxer.stop()
                muxer.release()
            }
        }
    }

    private fun drawVideoFrame(
        canvas: Canvas,
        paints: VideoPaints,
        fixedStartLabel: String,
        currentEpochMs: Long,
        elapsedInClipMs: Long,
        clipDurationMs: Long,
        safeStartMs: Long,
        safeEndMs: Long,
        progressRatio: Float,
        barNormHeights: FloatArray,
        dynamicWindow: AudioMath.DynamicDbWindow,
        events: List<NoiseEvent>,
        localDbfs: Float,
        calibrationOffset: Float
    ) {
        canvas.drawColor(paints.bgColor)

        val padX = 56f
        val waveLeft = padX
        val waveRight = WIDTH - padX
        val waveTop = 144f
        val waveBottom = 572f
        val waveRect = RectF(waveLeft, waveTop, waveRight, waveBottom)
        val waveHeight = waveBottom - waveTop
        val waveCenterY = (waveTop + waveBottom) / 2f

        // Dedicated left axis gutter so dB labels never collide with waveform or orange triangles
        val axisGutterW = 86f
        val barStartOffset = waveLeft + axisGutterW
        val barEndOffset = waveRight - 24f
        val barAreaW = barEndOffset - barStartOffset

        // Header card
        canvas.drawRoundRect(RectF(padX, 34f, WIDTH - padX, 118f), 20f, 20f, paints.cardBg)
        canvas.drawRoundRect(RectF(padX, 34f, WIDTH - padX, 118f), 20f, 20f, paints.waveBorder)

        // Top-left burned-in fixed recording start timestamp + clean neutral subtitle (NO gain multiplier!)
        canvas.drawText(fixedStartLabel, padX + 26f, 70f, paints.titleText)
        canvas.drawText("现场声音波动记录 · 分贝为参考值", padX + 26f, 101f, paints.subtitleText)

        // Top-right advancing live wall-clock time
        val liveClockText = "当前时刻 ${AudioMath.formatClock(currentEpochMs)}"
        val clockWidth = paints.liveClockText.measureText(liveClockText)
        canvas.drawText(liveClockText, WIDTH - padX - 26f - clockWidth, 83f, paints.liveClockText)

        // Waveform card background
        canvas.drawRoundRect(waveRect, 20f, 20f, paints.waveBg)
        canvas.drawRoundRect(waveRect, 20f, 20f, paints.waveBorder)

        // Horizontal grid lines inside plot area only
        for (i in 1..3) {
            val gy = waveTop + waveHeight * i / 4f
            canvas.drawLine(barStartOffset, gy, barEndOffset, gy, paints.gridLine)
        }

        // Y-axis reference dB labels inside dedicated left gutter (no overlap with event triangles!)
        val topAxisText = AudioMath.formatDbWithUnit(dynamicWindow.maxDbfs, calibrationOffset)
        val botAxisText = AudioMath.formatDbWithUnit(dynamicWindow.minDbfs, calibrationOffset)
        val midDbfs = (dynamicWindow.maxDbfs + dynamicWindow.minDbfs) / 2f
        val midAxisText = AudioMath.formatDbWithUnit(midDbfs, calibrationOffset)
        canvas.drawText(topAxisText, waveLeft + 18f, waveTop + 44f, paints.axisText)
        canvas.drawText(midAxisText, waveLeft + 18f, waveCenterY + 6f, paints.axisText)
        canvas.drawText(botAxisText, waveLeft + 18f, waveBottom - 26f, paints.axisText)

        val playheadX = barStartOffset + barAreaW * progressRatio.coerceIn(0f, 1f)
        val stepX = barAreaW / barNormHeights.size
        val halfMaxH = waveHeight * 0.40f

        val playedEnvPath = Path()
        val fullEnvPath = Path()

        // Dynamic auto-scaled symmetric waveform bars + peak envelope curve (NO threshold line!)
        for (i in barNormHeights.indices) {
            val normH = barNormHeights[i]
            val halfH = max(3f, normH * halfMaxH)
            val bx = barStartOffset + (i + 0.5f) * stepX
            val paint = if (bx <= playheadX) paints.wavePlayed else paints.waveUnplayed
            canvas.drawLine(bx, waveCenterY - halfH, bx, waveCenterY + halfH, paint)

            val topY = waveCenterY - halfH
            if (i == 0) {
                fullEnvPath.moveTo(bx, topY)
                playedEnvPath.moveTo(bx, topY)
            } else {
                fullEnvPath.lineTo(bx, topY)
                if (bx <= playheadX) {
                    playedEnvPath.lineTo(bx, topY)
                }
            }
        }

        canvas.drawPath(fullEnvPath, paints.envelopeUnplayed)
        if (progressRatio > 0.01f) {
            canvas.drawPath(playedEnvPath, paints.envelopePlayed)
        }

        // Clean orange triangle event markers across top edge (inside bar area, well clear of axis labels)
        val clipSpan = (safeEndMs - safeStartMs).coerceAtLeast(1L).toFloat()
        for (ev in events) {
            val ratio = ((ev.offsetMs - safeStartMs) / clipSpan).coerceIn(0f, 1f)
            val ex = barStartOffset + barAreaW * ratio
            val triPath = Path().apply {
                moveTo(ex, waveTop + 28f)
                lineTo(ex - 9f, waveTop + 10f)
                lineTo(ex + 9f, waveTop + 10f)
                close()
            }
            canvas.drawPath(triPath, paints.eventMarker)
        }

        // Crisp advancing playhead line
        canvas.drawLine(playheadX, waveTop + 4f, playheadX, waveBottom - 4f, paints.playheadLine)
        canvas.drawCircle(playheadX, waveTop + 4f, 7f, paints.playheadCap)
        canvas.drawCircle(playheadX, waveBottom - 4f, 7f, paints.playheadCap)

        // Bottom progress bar synced to full card width
        val barTop = 608f
        val barBottom = 618f
        val progressFillX = padX + (WIDTH - padX * 2f) * progressRatio.coerceIn(0f, 1f)
        canvas.drawRoundRect(RectF(padX, barTop, WIDTH - padX, barBottom), 5f, 5f, paints.progressTrack)
        canvas.drawRoundRect(RectF(padX, barTop, max(padX + 10f, progressFillX), barBottom), 5f, 5f, paints.progressFill)

        val durLabel = "已播放 ${AudioMath.formatDuration(elapsedInClipMs)} / ${AudioMath.formatDuration(clipDurationMs)}"
        canvas.drawText(durLabel, padX, 668f, paints.footerText)

        val dbText = "参考音量 ${AudioMath.formatDbWithUnit(localDbfs, calibrationOffset)}"
        val dbWidth = paints.footerAccentText.measureText(dbText)
        canvas.drawText(dbText, WIDTH - padX - dbWidth, 668f, paints.footerAccentText)

        val evSummary = "标记噪音 ${events.size} 次"
        val evWidth = paints.subtitleText.measureText(evSummary)
        canvas.drawText(evSummary, (WIDTH - evWidth) / 2f, 668f, paints.subtitleText)
    }

    private class VideoPaints(dark: Boolean) {
        val bgColor = if (dark) Color.parseColor("#0D100F") else Color.parseColor("#F3F6F5")

        val cardBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#181C1A") else Color.parseColor("#FFFFFF")
        }
        val waveBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#0A0D0C") else Color.parseColor("#FFFFFF")
        }
        val waveBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#28302C") else Color.parseColor("#DCE4E0")
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        val gridLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#1B211E") else Color.parseColor("#EDF2F0")
            strokeWidth = 1.5f
        }
        val waveUnplayed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#31423B") else Color.parseColor("#C7D7D2")
            strokeWidth = 3.6f
            strokeCap = Paint.Cap.ROUND
        }
        val wavePlayed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#34D399") else Color.parseColor("#0D9488")
            strokeWidth = 3.6f
            strokeCap = Paint.Cap.ROUND
        }
        val envelopeUnplayed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#4B645A") else Color.parseColor("#94ADA5")
            style = Paint.Style.STROKE
            strokeWidth = 2f
            strokeJoin = Paint.Join.ROUND
        }
        val envelopePlayed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#6EE7B7") else Color.parseColor("#0F766E")
            style = Paint.Style.STROKE
            strokeWidth = 2.6f
            strokeJoin = Paint.Join.ROUND
        }
        val axisText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#6B7280") else Color.parseColor("#8A94A3")
            textSize = 18f
        }
        val eventMarker = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#FB923C") else Color.parseColor("#EA580C")
            style = Paint.Style.FILL
        }
        val playheadLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#F3F4F6") else Color.parseColor("#111827")
            strokeWidth = 3f
        }
        val playheadCap = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#34D399") else Color.parseColor("#0D9488")
            style = Paint.Style.FILL
        }
        val progressTrack = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#232926") else Color.parseColor("#DDE5E2")
        }
        val progressFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#2BB68E") else Color.parseColor("#0D9488")
        }
        val titleText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#F3F4F6") else Color.parseColor("#111827")
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subtitleText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#9CA3AF") else Color.parseColor("#4B5563")
            textSize = 20f
        }
        val liveClockText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#34D399") else Color.parseColor("#0F766E")
            textSize = 36f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val footerText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#E5E7EB") else Color.parseColor("#1F2937")
            textSize = 26f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        val footerAccentText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#34D399") else Color.parseColor("#0F766E")
            textSize = 26f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    }
}
