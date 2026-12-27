package com.noiserecorder.app.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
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
import com.noiserecorder.app.model.NoiseEvent
import com.noiserecorder.app.model.RecordingMeta
import com.noiserecorder.app.storage.RecordingRepository
import com.noiserecorder.app.storage.SegmentedPcmReader
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Generates a 1280x720 (16:9) H.264 + AAC MP4 waveform video with:
 * - Dynamic dB-domain auto-scaled waveform bars + smooth peak envelope curve (faint footsteps pop clearly!)
 * - Matches active Light (default) or Dark theme
 * - Positive estimated dB only
 * - Burned-in recording start time, advancing live wall-clock time, progress/duration, threshold line, and event triangles
 */
object WaveformVideoExporter {

    private const val WIDTH = 1280
    private const val HEIGHT = 720
    private const val FPS = 20
    private const val VIDEO_BITRATE = 1_800_000
    private const val AUDIO_BITRATE = 128_000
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
        meta: RecordingMeta,
        gain: Float,
        startMs: Long,
        endMs: Long,
        calibrationOffset: Float,
        darkTheme: Boolean,
        isCancelled: () -> Boolean,
        onProgress: (Float, String) -> Unit
    ): ExportResult {
        val safeStart = startMs.coerceIn(0L, (meta.durationMs - 100L).coerceAtLeast(0L))
        val safeEnd = endMs.coerceIn(safeStart + 200L, meta.durationMs.coerceAtLeast(safeStart + 200L))
        val clipDurationMs = (safeEnd - safeStart).coerceAtLeast(200L)
        val clipStartEpoch = SegmentedPcmReader.epochMsAtOffset(meta, safeStart)
        val fileName = "noise_${AudioMath.formatFileTimestamp(clipStartEpoch)}.mp4"

        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val outFile = File(exportDir, fileName)
        if (outFile.exists()) outFile.delete()

        val sampleRate = meta.sampleRate.coerceIn(8000, 96000)
        val startSample = (safeStart * sampleRate) / 1000L
        val endSample = (safeEnd * sampleRate) / 1000L
        val totalAudioSamples = (endSample - startSample).coerceAtLeast(1L)
        val totalFrames = max(2, ceil(clipDurationMs / 1000.0 * FPS).toInt())

        // Preload downsampled peaks and compute clip's dynamic dB auto-scale window
        val waveformColumns = 960
        val peaks = repository.loadWaveformPeaks(meta, waveformColumns, safeStart, safeEnd)
        val dynamicWindow = AudioMath.computeDynamicDbWindowFromPeaks(peaks)
        val clipEvents = meta.events.filter { it.offsetMs in safeStart..safeEnd }

        // Precompute bar heights once for super fast crisp frame rendering
        val barCount = 220
        val barNormHeights = FloatArray(barCount) { i ->
            val pStart = (i * peaks.size) / barCount
            val pEnd = max(pStart + 1, ((i + 1) * peaks.size) / barCount).coerceAtMost(peaks.size)
            var maxP = 0f
            for (k in pStart until pEnd) {
                if (peaks[k] > maxP) maxP = peaks[k]
            }
            AudioMath.normalizePeakForDisplay(maxP, dynamicWindow)
        }

        // Setup H.264 video encoder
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

        // Setup AAC-LC audio encoder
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
                        thresholdDbfs = meta.thresholdDbfs,
                        gain = gain,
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

                    AudioMath.applyGainAndLimitInPlace(pcmChunk, read, gain)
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
            onProgress(1f, "导出完成")

            val galleryUri = AudioExporter.saveVideoToGallery(context, outFile, fileName)
            val shareUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                outFile
            )
            return ExportResult(
                uriString = (galleryUri ?: shareUri).toString(),
                filePath = outFile.absolutePath,
                displayName = fileName,
                mimeType = "video/mp4",
                savedToGalleryOrMusic = galleryUri != null,
                locationHint = if (galleryUri != null) {
                    "已保存至相册 Movies/NoiseRecorder/$fileName"
                } else {
                    "已生成 MP4：$fileName"
                }
            )
        } catch (t: Throwable) {
            outFile.delete()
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
        thresholdDbfs: Float,
        gain: Float,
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
        val waveWidth = waveRight - waveLeft
        val waveHeight = waveBottom - waveTop
        val waveCenterY = (waveTop + waveBottom) / 2f

        // Header card
        canvas.drawRoundRect(RectF(padX, 34f, WIDTH - padX, 118f), 20f, 20f, paints.cardBg)
        canvas.drawRoundRect(RectF(padX, 34f, WIDTH - padX, 118f), 20f, 20f, paints.waveBorder)

        // Top-left burned-in fixed recording start timestamp
        canvas.drawText(fixedStartLabel, padX + 26f, 70f, paints.titleText)

        // Subtitle badge
        val gainText = if (gain <= 1.05f) "原始音量 1×" else "声音放大 ${gain.roundToInt()}×（软限幅）"
        canvas.drawText("$gainText · 曲线动态增强 · 分贝为估算值", padX + 26f, 101f, paints.subtitleText)

        // Top-right advancing live wall-clock time
        val liveClockText = "当前时刻 ${AudioMath.formatClock(currentEpochMs)}"
        val clockWidth = paints.liveClockText.measureText(liveClockText)
        canvas.drawText(liveClockText, WIDTH - padX - 26f - clockWidth, 83f, paints.liveClockText)

        // Waveform card background
        canvas.drawRoundRect(waveRect, 20f, 20f, paints.waveBg)
        canvas.drawRoundRect(waveRect, 20f, 20f, paints.waveBorder)

        // Subtle horizontal grid lines
        for (i in 1..3) {
            val gy = waveTop + waveHeight * i / 4f
            canvas.drawLine(waveLeft + 2f, gy, waveRight - 2f, gy, paints.gridLine)
        }

        // Dynamic dB axis ticks inside left edge
        val span = (dynamicWindow.maxDbfs - dynamicWindow.minDbfs).coerceAtLeast(1f)
        val topAxisText = AudioMath.formatDbWithUnit(dynamicWindow.maxDbfs, calibrationOffset)
        val botAxisText = AudioMath.formatDbWithUnit(dynamicWindow.minDbfs, calibrationOffset)
        canvas.drawText(topAxisText, waveLeft + 16f, waveTop + 28f, paints.axisText)
        canvas.drawText(botAxisText, waveLeft + 16f, waveBottom - 14f, paints.axisText)

        val playheadX = waveLeft + 16f + (waveWidth - 32f) * progressRatio.coerceIn(0f, 1f)
        val barStartOffset = waveLeft + 16f
        val barAreaW = waveWidth - 32f
        val stepX = barAreaW / barNormHeights.size
        val halfMaxH = waveHeight * 0.41f

        val playedEnvPath = Path()
        val fullEnvPath = Path()

        // Draw dynamic auto-scaled symmetric waveform bars + bold peak envelope line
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
        // Subtle full envelope + vivid played envelope curve
        canvas.drawPath(fullEnvPath, paints.envelopeUnplayed)
        if (progressRatio > 0.01f) {
            canvas.drawPath(playedEnvPath, paints.envelopePlayed)
        }

        // Orange dashed threshold line mapped to the same dynamic window
        val thrLinear = ((thresholdDbfs - dynamicWindow.minDbfs) / span).coerceIn(0.08f, 0.94f)
        val thrY = waveCenterY - thrLinear * halfMaxH
        canvas.drawLine(waveLeft + 10f, thrY, waveRight - 10f, thrY, paints.thresholdLine)
        val thrLabel = "门限 ${AudioMath.formatDbWithUnit(thresholdDbfs, calibrationOffset)}"
        val thrW = paints.thresholdText.measureText(thrLabel)
        canvas.drawText(
            thrLabel,
            waveRight - 18f - thrW,
            (thrY - 8f).coerceAtLeast(waveTop + 26f),
            paints.thresholdText
        )

        // Orange triangle event markers across top edge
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
        canvas.drawLine(playheadX, waveTop, playheadX, waveBottom, paints.playheadLine)
        canvas.drawCircle(playheadX, waveTop, 7f, paints.playheadCap)
        canvas.drawCircle(playheadX, waveBottom, 7f, paints.playheadCap)

        // Bottom progress bar + elapsed / total + live positive dB
        val barTop = 608f
        val barBottom = 618f
        canvas.drawRoundRect(RectF(padX, barTop, WIDTH - padX, barBottom), 5f, 5f, paints.progressTrack)
        canvas.drawRoundRect(RectF(padX, barTop, max(padX + 10f, playheadX), barBottom), 5f, 5f, paints.progressFill)

        val durLabel = "已播放 ${AudioMath.formatDuration(elapsedInClipMs)} / ${AudioMath.formatDuration(clipDurationMs)}"
        canvas.drawText(durLabel, padX, 668f, paints.footerText)

        val dbText = "当前音量 ${AudioMath.formatDbWithUnit(localDbfs, calibrationOffset)}"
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
        val thresholdLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#F59E0B") else Color.parseColor("#D97706")
            strokeWidth = 2.2f
            pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
        }
        val thresholdText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#FBBF24") else Color.parseColor("#C2410C")
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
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
