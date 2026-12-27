package com.noiserecorder.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Loop
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.audio.SegmentedPlayer
import com.noiserecorder.app.export.AudioExporter
import com.noiserecorder.app.export.WaveformVideoExporter
import com.noiserecorder.app.model.ExportProgress
import com.noiserecorder.app.model.ExportResult
import com.noiserecorder.app.model.RecordingMeta
import com.noiserecorder.app.storage.ExportedVideoRepository
import com.noiserecorder.app.storage.RecordingRepository
import com.noiserecorder.app.storage.SegmentedPcmReader
import com.noiserecorder.app.ui.components.InteractiveWaveformView
import com.noiserecorder.app.ui.theme.AppTheme
import com.noiserecorder.app.ui.theme.softCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

@Composable
fun PlaybackScreen(
    meta: RecordingMeta,
    initialSeekMs: Long?,
    repository: RecordingRepository,
    videoRepository: ExportedVideoRepository,
    calibrationOffset: Float,
    darkTheme: Boolean,
    initialGain: Float,
    initialNoiseReduction: Boolean,
    onGainPersisted: (Float) -> Unit,
    onNoiseReductionPersisted: (Boolean) -> Unit,
    onVideoCreated: (String) -> Unit,
    onOpenVideo: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = AppTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val recordingDir = remember(meta.id) { repository.getRecordingDir(meta.id) }
    val suggestedGain = remember(meta.id, meta.peakDbfs) { AudioMath.suggestPlaybackGain(meta.peakDbfs) }

    // Auto-select peak-targeted clean gain for this recording so sound stays loud yet crisp
    val player = remember(meta.id) {
        SegmentedPlayer(
            recordingDir = recordingDir,
            meta = meta,
            initialGain = suggestedGain,
            initialNoiseReduction = initialNoiseReduction
        )
    }
    val playerState by player.state.collectAsState()

    var peaks by remember(meta.id) { mutableStateOf(FloatArray(0)) }
    var selectionStartMs by remember(meta.id) { mutableStateOf<Long?>(null) }
    var selectionEndMs by remember(meta.id) { mutableStateOf<Long?>(null) }

    var exportProgress by remember { mutableStateOf(ExportProgress()) }
    var exportResult by remember { mutableStateOf<ExportResult?>(null) }
    var exportError by remember { mutableStateOf<String?>(null) }
    var showLongVideoWarning by remember { mutableStateOf(false) }
    val cancelFlag = remember { AtomicBoolean(false) }

    LaunchedEffect(meta.id) {
        peaks = withContext(Dispatchers.IO) {
            repository.loadWaveformPeaks(meta, targetColumns = 360)
        }
        if (initialSeekMs != null && initialSeekMs > 0L) {
            player.seekTo(initialSeekMs, autoPlay = true)
        }
    }

    DisposableEffect(player) {
        onDispose {
            cancelFlag.set(true)
            player.release()
        }
    }

    val hasSelection = selectionStartMs != null && selectionEndMs != null && selectionEndMs!! > selectionStartMs!!
    val effectiveStart = if (hasSelection) selectionStartMs!! else 0L
    val effectiveEnd = if (hasSelection) selectionEndMs!! else meta.durationMs
    val currentClockMs = SegmentedPcmReader.epochMsAtOffset(meta, playerState.positionMs)
    val gainInt = playerState.gain.roundToInt()

    fun startWavExport(isRaw: Boolean) {
        cancelFlag.set(false)
        exportError = null
        exportProgress = ExportProgress(
            active = true,
            title = if (isRaw) "导出原始录音 WAV" else {
                val nrTag = if (playerState.noiseReductionEnabled) "·降底噪" else ""
                "导出放大版 WAV (${gainInt}×$nrTag)"
            },
            progress = 0f,
            detail = "准备中..."
        )
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    AudioExporter.exportWav(
                        context = context,
                        recordingDir = recordingDir,
                        meta = meta,
                        gain = playerState.gain,
                        startMs = effectiveStart,
                        endMs = effectiveEnd,
                        isRawExport = isRaw,
                        noiseReduction = if (isRaw) false else playerState.noiseReductionEnabled,
                        isCancelled = { cancelFlag.get() },
                        onProgress = { p ->
                            exportProgress = exportProgress.copy(
                                progress = p,
                                detail = "${(p * 100).roundToInt()}%"
                            )
                        }
                    )
                }
            }.onSuccess { result ->
                exportProgress = ExportProgress()
                exportResult = result
            }.onFailure { err ->
                exportProgress = ExportProgress()
                if (err !is InterruptedException) {
                    exportError = "导出失败：${err.localizedMessage ?: "未知错误"}"
                }
            }
        }
    }

    fun startVideoExport() {
        cancelFlag.set(false)
        exportError = null
        exportProgress = ExportProgress(
            active = true,
            title = "生成波形视频 MP4（1280×720）",
            progress = 0f,
            detail = "初始化编码器..."
        )
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    WaveformVideoExporter.exportMp4(
                        context = context,
                        repository = repository,
                        videoRepository = videoRepository,
                        meta = meta,
                        gain = playerState.gain,
                        startMs = effectiveStart,
                        endMs = effectiveEnd,
                        calibrationOffset = calibrationOffset,
                        darkTheme = darkTheme,
                        noiseReduction = playerState.noiseReductionEnabled,
                        isCancelled = { cancelFlag.get() },
                        onProgress = { p, detail ->
                            exportProgress = exportProgress.copy(progress = p, detail = detail)
                        }
                    )
                }
            }.onSuccess { result ->
                exportProgress = ExportProgress()
                exportResult = result
                result.exportedVideoId?.let { onVideoCreated(it) }
            }.onFailure { err ->
                exportProgress = ExportProgress()
                if (err !is InterruptedException) {
                    exportError = "生成 MP4 失败：${err.localizedMessage ?: "编码器异常"}"
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        exportError?.let { AlertBanner(text = it, isError = true) }

        // Main Playback & Dynamic Waveform Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .softCard(c, cornerRadius = 22.dp)
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("回放与波形（动态增强）", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                Text(
                    text = AudioMath.formatFullDateTime(meta.startEpochMs),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = c.textMuted
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            InteractiveWaveformView(
                peaks = peaks,
                durationMs = meta.durationMs,
                positionMs = playerState.positionMs,
                events = meta.events,
                selectionStartMs = selectionStartMs,
                selectionEndMs = selectionEndMs,
                onSeek = { targetMs -> player.seekTo(targetMs) },
                onSelectionChange = { newStart, newEnd ->
                    selectionStartMs = newStart
                    selectionEndMs = newEnd
                    if (playerState.loopEnabled) {
                        player.setLoopSelection(newStart, newEnd, loop = true)
                    }
                }
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Play button + real clock timestamp + duration offset
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(c.mint)
                            .clickable { player.togglePlayPause() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (playerState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (playerState.isPlaying) "暂停" else "播放",
                            tint = c.onMint,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = AudioMath.formatClock(currentClockMs),
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = c.textPrimary
                        )
                        Text(
                            text = "${AudioMath.formatDuration(playerState.positionMs)} / ${AudioMath.formatDuration(meta.durationMs)}",
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = c.textMuted
                        )
                    }
                }

                // Trim quick controls
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!hasSelection) {
                        CompactPillButton(
                            icon = Icons.Rounded.ContentCut,
                            text = "选段",
                            active = false,
                            onClick = {
                                val span = (meta.durationMs * 0.4f).toLong().coerceIn(500L, minOf(30_000L, meta.durationMs))
                                val center = playerState.positionMs.coerceIn(0L, meta.durationMs)
                                val s = (center - span / 2L).coerceIn(0L, (meta.durationMs - span).coerceAtLeast(0L))
                                val e = (s + span).coerceAtMost(meta.durationMs)
                                selectionStartMs = s
                                selectionEndMs = e
                                player.setLoopSelection(s, e, loop = false)
                            }
                        )
                    } else {
                        CompactPillButton(
                            icon = Icons.Rounded.Loop,
                            text = if (playerState.loopEnabled) "循环中" else "试听",
                            active = playerState.loopEnabled,
                            onClick = {
                                if (playerState.loopEnabled) {
                                    player.setLoopSelection(selectionStartMs, selectionEndMs, loop = false)
                                } else {
                                    player.playSelectionLoop(selectionStartMs!!, selectionEndMs!!)
                                }
                            }
                        )
                        CompactPillButton(
                            icon = Icons.Rounded.Close,
                            text = "清除",
                            active = false,
                            onClick = {
                                selectionStartMs = null
                                selectionEndMs = null
                                player.setLoopSelection(null, null, loop = false)
                            }
                        )
                    }
                }
            }

            if (hasSelection) {
                val selStartWall = SegmentedPcmReader.epochMsAtOffset(meta, selectionStartMs!!)
                val selEndWall = SegmentedPcmReader.epochMsAtOffset(meta, selectionEndMs!!)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "已选片段：${AudioMath.formatClock(selStartWall)} – ${AudioMath.formatClock(selEndWall)}（${AudioMath.formatDuration(selectionEndMs!! - selectionStartMs!!)}）",
                    fontSize = 11.sp,
                    color = c.amber,
                    fontFamily = FontFamily.Monospace
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Playback Gain Amplifier Slider (1x–50x with Smart Recommended Chip!)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("声音放大（软限幅防爆音）", fontSize = 14.sp, color = c.textPrimary)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (gainInt != suggestedGain.roundToInt()) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(c.mintDim)
                                .clickable {
                                    player.setGain(suggestedGain)
                                    onGainPersisted(suggestedGain)
                                }
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoFixHigh,
                                contentDescription = null,
                                tint = c.mintBright,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = "推荐 ${suggestedGain.roundToInt()}×",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = c.mintBright
                            )
                        }
                    }
                    if (gainInt > 1) {
                        Text(
                            text = "1×",
                            fontSize = 11.sp,
                            color = c.textSecondary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(c.surfaceAlt)
                                .clickable {
                                    player.setGain(1f)
                                    onGainPersisted(1f)
                                }
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                    Text(
                        text = "${gainInt}×",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = c.mintBright
                    )
                }
            }
            Slider(
                value = playerState.gain,
                onValueChange = {
                    val snapped = it.roundToInt().toFloat()
                    player.setGain(snapped)
                    onGainPersisted(snapped)
                },
                valueRange = AudioMath.MIN_GAIN..AudioMath.MAX_GAIN,
                colors = SliderDefaults.colors(
                    thumbColor = c.mint,
                    activeTrackColor = c.mint,
                    inactiveTrackColor = c.surfaceAlt
                ),
                modifier = Modifier.height(30.dp)
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Optional Noise-Floor Reduction Toggle (playback & export only; raw WAV stays untouched)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.plotBg)
                    .clickable {
                        val next = !playerState.noiseReductionEnabled
                        player.setNoiseReduction(next)
                        onNoiseReductionPersisted(next)
                    }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = "降底噪（突出噪音）",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.textPrimary
                    )
                    Text(
                        text = "减弱空调与底噪嘶声，仅影响回放与导出，不修改原始录音",
                        fontSize = 11.sp,
                        color = c.textMuted
                    )
                }
                Switch(
                    checked = playerState.noiseReductionEnabled,
                    onCheckedChange = { enabled ->
                        player.setNoiseReduction(enabled)
                        onNoiseReductionPersisted(enabled)
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = c.onMint,
                        checkedTrackColor = c.mint,
                        uncheckedThumbColor = c.textMuted,
                        uncheckedTrackColor = c.surfaceAlt
                    )
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Export Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { startWavExport(isRaw = true) },
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = c.surfaceAlt,
                        contentColor = c.textPrimary
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Text("导出原始录音", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }

                Button(
                    onClick = { startWavExport(isRaw = false) },
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = c.mint,
                        contentColor = c.onMint
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    val suffix = if (hasSelection) "·选段" else ""
                    Text("导出放大版 (${gainInt}×$suffix)", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Button(
                onClick = {
                    val clipDuration = effectiveEnd - effectiveStart
                    if (clipDuration > 15L * 60L * 1000L) {
                        showLongVideoWarning = true
                    } else {
                        startVideoExport()
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = c.surfaceAlt,
                    contentColor = c.textPrimary
                )
            ) {
                Icon(Icons.Rounded.VideoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (hasSelection) "导出选段波形视频 (MP4)" else "导出波形视频 (MP4)",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            val statusLabel = when {
                meta.isRecovered -> " · 异常恢复"
                meta.isLowStorageStopped -> " · 空间不足停止"
                else -> ""
            }
            Text(
                text = "峰值 ${AudioMath.formatDbWithUnit(meta.peakDbfs, calibrationOffset)}(参考) · 时长 ${AudioMath.formatDuration(meta.durationMs)} · " +
                    "大小 ${AudioMath.formatFileSize(meta.totalBytes)} · ${meta.audioSourceName} ${meta.sampleRate / 1000}kHz$statusLabel · 事件 ${meta.eventCount} 次",
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = c.textMuted
            )
        }

        // Event List Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .softCard(c, cornerRadius = 22.dp)
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("噪音事件", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                Text("${meta.eventCount} 次", fontSize = 12.sp, color = c.textMuted)
            }
            Spacer(modifier = Modifier.height(8.dp))

            if (meta.events.isEmpty()) {
                Text("此录音无超过门限的噪音事件", fontSize = 12.sp, color = c.textMuted)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    meta.events.forEach { ev ->
                        EventRow(
                            event = ev,
                            calibrationOffset = calibrationOffset,
                            onClick = {
                                val jumpTarget = (ev.offsetMs - 400L).coerceAtLeast(0L)
                                player.seekTo(jumpTarget, autoPlay = true)
                            }
                        )
                    }
                }
            }
        }
    }

    if (showLongVideoWarning) {
        AlertDialog(
            onDismissRequest = { showLongVideoWarning = false },
            containerColor = c.card,
            title = { Text("片段较长", color = c.textPrimary, fontSize = 17.sp) },
            text = {
                Text(
                    text = "当前时长 ${AudioMath.formatDuration(effectiveEnd - effectiveStart)}，直接生成 MP4 耗时较长且文件较大。建议先在波形上「选段」截取重点片段再导出。",
                    color = c.textSecondary,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showLongVideoWarning = false
                    startVideoExport()
                }) {
                    Text("仍要导出", color = c.amber)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLongVideoWarning = false }) {
                    Text("先去选段", color = c.mintBright, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }

    if (exportProgress.active) {
        Dialog(onDismissRequest = {}) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(c.card)
                    .border(1.dp, c.cardBorder, RoundedCornerShape(18.dp))
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = exportProgress.title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.textPrimary
                )
                LinearProgressIndicator(
                    progress = { exportProgress.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = c.mint,
                    trackColor = c.surfaceAlt
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(exportProgress.detail, fontSize = 12.sp, color = c.textSecondary)
                    Text(
                        "${(exportProgress.progress * 100).roundToInt()}%",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = c.mintBright
                    )
                }
                if (exportProgress.canCancel) {
                    TextButton(
                        onClick = { cancelFlag.set(true) },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("取消", color = c.coral)
                    }
                }
            }
        }
    }

    exportResult?.let { res ->
        AlertDialog(
            onDismissRequest = { exportResult = null },
            containerColor = c.card,
            title = { Text("导出完成", color = c.mintBright, fontSize = 17.sp) },
            text = {
                Text(
                    text = res.locationHint,
                    color = c.textSecondary,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val path = res.filePath
                        if (path != null && File(path).exists()) {
                            AudioExporter.shareFile(context, File(path), res.mimeType, "分享 ${res.displayName}")
                        } else {
                            AudioExporter.shareUri(context, res.uriString, res.mimeType, "分享 ${res.displayName}")
                        }
                        exportResult = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = c.mint,
                        contentColor = c.onMint
                    ),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Rounded.Share, null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("分享 / 发给别人", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                val vidId = res.exportedVideoId
                if (vidId != null) {
                    TextButton(onClick = {
                        exportResult = null
                        onOpenVideo(vidId)
                    }) {
                        Text("去视频库查看", color = c.mintBright, fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    TextButton(onClick = { exportResult = null }) {
                        Text("知道了", color = c.textMuted)
                    }
                }
            }
        )
    }
}

@Composable
private fun CompactPillButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    active: Boolean,
    onClick: () -> Unit
) {
    val c = AppTheme.colors
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (active) c.mintDim else c.surfaceAlt)
            .border(
                1.dp,
                if (active) c.mint else c.cardBorder,
                RoundedCornerShape(18.dp)
            )
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = text,
            tint = if (active) c.mintBright else c.textSecondary,
            modifier = Modifier.size(14.dp)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = text,
            fontSize = 12.sp,
            color = if (active) c.mintBright else c.textPrimary
        )
    }
}
