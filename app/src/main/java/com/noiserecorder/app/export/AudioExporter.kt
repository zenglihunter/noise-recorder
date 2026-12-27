package com.noiserecorder.app.export

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.model.ExportResult
import com.noiserecorder.app.model.RecordingMeta
import com.noiserecorder.app.storage.SegmentedPcmReader
import com.noiserecorder.app.storage.WavHeader
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.math.roundToInt

/**
 * Exports unamplified raw WAV or soft-limited amplified (optionally trimmed) WAV,
 * writes to MediaStore Music/NoiseRecorder on API 29+ (no storage permission needed),
 * and produces shareable FileProvider URIs for WeChat/system share.
 */
object AudioExporter {

    fun exportWav(
        context: Context,
        recordingDir: File,
        meta: RecordingMeta,
        gain: Float,
        startMs: Long = 0L,
        endMs: Long = meta.durationMs,
        isRawExport: Boolean,
        noiseReduction: Boolean = false,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): ExportResult {
        val safeStart = if (isRawExport) 0L else startMs.coerceIn(0L, meta.durationMs)
        val safeEnd = if (isRawExport) meta.durationMs else endMs.coerceIn(safeStart + 100L, meta.durationMs).coerceAtMost(meta.durationMs)
        val effectiveGain = if (isRawExport) 1f else gain.coerceIn(AudioMath.MIN_GAIN, AudioMath.MAX_GAIN)
        val applyNr = !isRawExport && noiseReduction
        val clipStartEpoch = SegmentedPcmReader.epochMsAtOffset(meta, safeStart)
        val ts = AudioMath.formatFileTimestamp(clipStartEpoch)
        val isTrimmed = !isRawExport && (safeStart > 50L || safeEnd < meta.durationMs - 50L)

        val suffix = buildString {
            if (isRawExport) {
                append("raw")
            } else {
                append("${effectiveGain.roundToInt()}x")
                if (applyNr) append("_nr")
                if (isTrimmed) append("_clip")
            }
        }
        val fileName = "noise_${ts}_$suffix.wav"
        val cacheDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val outFile = File(cacheDir, fileName)

        val sampleRate = meta.sampleRate
        val startSample = (safeStart * sampleRate) / 1000L
        val endSample = (safeEnd * sampleRate) / 1000L
        val totalSamplesToWrite = (endSample - startSample).coerceAtLeast(1L)

        var writtenSamples = 0L
        SegmentedPcmReader(recordingDir, meta).use { reader ->
            reader.seekToSample(startSample)
            val chunk = ShortArray(4096)
            val byteBuf = ByteArray(chunk.size * 2)
            val dcBlocker = AudioMath.DcBlocker(sampleRate)
            val noiseReducer = if (applyNr) AudioMath.NoiseFloorReducer(sampleRate) else null

            BufferedOutputStream(FileOutputStream(outFile, false), 16384).use { bos ->
                bos.write(WavHeader.buildHeader(sampleRate, 0L))
                while (writtenSamples < totalSamplesToWrite) {
                    if (isCancelled()) {
                        outFile.delete()
                        throw InterruptedException("已取消导出")
                    }
                    val need = minOf(chunk.size.toLong(), totalSamplesToWrite - writtenSamples).toInt()
                    val read = reader.readSamples(chunk, need)
                    if (read <= 0) break

                    if (!isRawExport && (effectiveGain > 1.001f || noiseReducer != null)) {
                        AudioMath.applyGainAndLimitInPlace(
                            chunk,
                            read,
                            effectiveGain,
                            dcBlocker = if (noiseReducer == null) dcBlocker else null,
                            noiseReducer = noiseReducer
                        )
                    }

                    var bi = 0
                    for (i in 0 until read) {
                        val v = chunk[i].toInt()
                        byteBuf[bi++] = (v and 0xFF).toByte()
                        byteBuf[bi++] = ((v ushr 8) and 0xFF).toByte()
                    }
                    bos.write(byteBuf, 0, bi)
                    writtenSamples += read
                    onProgress((writtenSamples.toFloat() / totalSamplesToWrite.toFloat()).coerceIn(0f, 1f))
                }
                bos.flush()
            }
        }

        // Patch final WAV header size
        RandomAccessFile(outFile, "rw").use { raf ->
            raf.seek(0L)
            raf.write(WavHeader.buildHeader(sampleRate, writtenSamples * 2L))
        }
        onProgress(1f)

        val savedUri = saveToPublicMusic(context, outFile, fileName)
        val shareUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            outFile
        )

        return ExportResult(
            uriString = (savedUri ?: shareUri).toString(),
            filePath = outFile.absolutePath,
            displayName = fileName,
            mimeType = "audio/wav",
            savedToGalleryOrMusic = savedUri != null,
            locationHint = if (savedUri != null) {
                "已保存至 Music/NoiseRecorder/$fileName"
            } else {
                "已生成导出文件：$fileName"
            }
        )
    }

    private fun saveToPublicMusic(context: Context, file: File, fileName: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
                put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/NoiseRecorder")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(file).use { input -> input.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        }.getOrNull()
    }

    fun saveVideoToGallery(context: Context, file: File, fileName: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/NoiseRecorder")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(file).use { input -> input.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        }.getOrNull()
    }

    fun deleteMediaStoreUri(context: Context, uriString: String?): Boolean {
        if (uriString.isNullOrBlank()) return false
        return runCatching {
            val uri = Uri.parse(uriString)
            context.contentResolver.delete(uri, null, null) > 0
        }.getOrDefault(false)
    }

    fun isMediaStoreUriAlive(context: Context, uriString: String?): Boolean {
        if (uriString.isNullOrBlank()) return false
        return runCatching {
            context.contentResolver.openFileDescriptor(Uri.parse(uriString), "r")?.use { true } ?: false
        }.getOrDefault(false)
    }

    fun shareFile(context: Context, file: File, mimeType: String, title: String) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    fun shareUri(context: Context, uriString: String, mimeType: String, title: String) {
        val uri = Uri.parse(uriString)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}
