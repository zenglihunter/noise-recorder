package com.noiserecorder.app.ui.screens

import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.viewinterop.AndroidView
import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.export.AudioExporter
import com.noiserecorder.app.export.VideoTrimmer
import com.noiserecorder.app.model.ExportedVideoMeta
import com.noiserecorder.app.storage.ExportedVideoRepository
import com.noiserecorder.app.ui.theme.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun VideoPlayerScreen(
    meta: ExportedVideoMeta,
    videoRepository: ExportedVideoRepository,
    hasSourceRecording: Boolean,
    onUpdateInfo: (String, String) -> Unit,
    onVideoTrimmed: (ExportedVideoMeta) -> Unit,
    onOpenSourceRecording: () -> Unit,
    onDeleteVideo: (Boolean) -> Unit,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = AppTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val videoFile = remember(meta.id) { videoRepository.getVideoFile(meta) }

    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var totalDurationMs by remember(meta.id) { mutableLongStateOf(meta.durationMs.coerceAtLeast(1L)) }
    var currentPosMs by remember(meta.id) { mutableLongStateOf(0L) }
    var userSeeking by remember { mutableStateOf(false) }

    var titleInput by remember(meta.id) { mutableStateOf(meta.displayName) }
    var noteInput by remember(meta.id) { mutableStateOf(meta.note) }

    val safeDurFloat = totalDurationMs.coerceAtLeast(500L).toFloat()
    var trimRange by remember(meta.id, totalDurationMs) { mutableStateOf(0f..safeDurFloat) }
    var trimming by remember { mutableStateOf(false) }
    var trimProgress by remember { mutableFloatStateOf(0f) }

    var showDeleteDialog by remember { mutableStateOf(false) }
    var deleteGalleryToo by remember { mutableStateOf(meta.mediaStoreUri != null) }

    // Poll playback position while playing
    LaunchedEffect(isPlaying, userSeeking) {
        while (isPlaying && !userSeeking) {
            val vv = videoViewRef
            if (vv != null) {
                currentPosMs = vv.currentPosition.toLong().coerceIn(0L, totalDurationMs)
                if (!vv.isPlaying) {
                    isPlaying = false
                }
            }
            delay(100L)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { videoViewRef?.stopPlayback() }
        }
    }

    val isDirty = titleInput.trim() != meta.displayName || noteInput.trim() != meta.note
    val trimStartMs = trimRange.start.toLong().coerceIn(0L, totalDurationMs)
    val trimEndMs = trimRange.endInclusive.toLong().coerceIn(trimStartMs, totalDurationMs)
    val hasTrimChange = trimStartMs > 250L || trimEndMs < totalDurationMs - 250L

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // In-app Video Player Card (16:9)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(c.card)
                .border(1.dp, c.cardBorder, RoundedCornerShape(18.dp))
                .padding(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.plotBg)
                    .clickable {
                        val vv = videoViewRef ?: return@clickable
                        if (vv.isPlaying) {
                            vv.pause()
                            isPlaying = false
                        } else {
                            if (currentPosMs >= totalDurationMs - 150L) {
                                vv.seekTo(0)
                                currentPosMs = 0L
                            }
                            vv.start()
                            isPlaying = true
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                if (videoFile.exists()) {
                    AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                setVideoURI(Uri.fromFile(videoFile))
                                setOnPreparedListener { mp ->
                                    totalDurationMs = mp.duration.toLong().coerceAtLeast(1L)
                                    seekTo(1) // render first frame cleanly instead of black
                                    videoViewRef = this
                                }
                                setOnCompletionListener {
                                    isPlaying = false
                                    currentPosMs = totalDurationMs
                                }
                                videoViewRef = this
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text("视频文件已丢失", color = c.textMuted, fontSize = 13.sp)
                }

                if (!isPlaying) {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(c.mint.copy(alpha = 0.88f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "播放",
                            tint = c.onMint,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(c.mintDim)
                        .clickable {
                            val vv = videoViewRef ?: return@clickable
                            if (vv.isPlaying) {
                                vv.pause()
                                isPlaying = false
                            } else {
                                if (currentPosMs >= totalDurationMs - 150L) {
                                    vv.seekTo(0)
                                    currentPosMs = 0L
                                }
                                vv.start()
                                isPlaying = true
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = c.mintBright,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Text(
                    text = AudioMath.formatDuration(currentPosMs),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = c.textSecondary
                )
                Slider(
                    value = currentPosMs.toFloat().coerceIn(0f, safeDurFloat),
                    onValueChange = {
                        userSeeking = true
                        currentPosMs = it.toLong()
                    },
                    onValueChangeFinished = {
                        videoViewRef?.seekTo(currentPosMs.toInt())
                        userSeeking = false
                    },
                    valueRange = 0f..safeDurFloat,
                    colors = SliderDefaults.colors(
                        thumbColor = c.mint,
                        activeTrackColor = c.mint,
                        inactiveTrackColor = c.surfaceAlt
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(28.dp)
                )
                Text(
                    text = AudioMath.formatDuration(totalDurationMs),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = c.textMuted
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "录制 ${AudioMath.formatFullDateTime(meta.recordedStartEpochMs)}",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = c.textMuted
                )
                Text(
                    text = "${AudioMath.formatFileSize(meta.sizeBytes)} · ${meta.fileName}",
                    fontSize = 11.sp,
                    color = c.textMuted
                )
            }
        }

        // Quick Actions Card
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    if (videoFile.exists()) {
                        AudioExporter.shareFile(context, videoFile, "video/mp4", "分享 ${meta.displayName}")
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.mint, contentColor = c.onMint)
            ) {
                Icon(Icons.Rounded.Share, null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(5.dp))
                Text("分享视频", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            Button(
                onClick = {
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            if (videoFile.exists()) {
                                AudioExporter.saveVideoToGallery(context, videoFile, meta.fileName)
                            } else null
                        }
                        if (saved != null) {
                            videoRepository.updateMediaStoreUri(meta.id, saved.toString())
                            onMessage("已重新保存到相册 Movies/NoiseRecorder")
                        } else {
                            onMessage("保存相册失败")
                        }
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.surfaceAlt, contentColor = c.textPrimary)
            ) {
                Icon(Icons.Rounded.SaveAlt, null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(5.dp))
                Text("存到相册", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }

        // Rename & Note Edit Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(c.card)
                .border(1.dp, c.cardBorder, RoundedCornerShape(18.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("名称与备注", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
            OutlinedTextField(
                value = titleInput,
                onValueChange = { titleInput = it },
                label = { Text("视频名称") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = c.mint,
                    unfocusedBorderColor = c.cardBorder,
                    focusedTextColor = c.textPrimary,
                    unfocusedTextColor = c.textPrimary,
                    focusedLabelColor = c.mintBright,
                    cursorColor = c.mint
                ),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = noteInput,
                onValueChange = { noteInput = it },
                label = { Text("备注标签（例如：楼上拖椅子）") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = c.mint,
                    unfocusedBorderColor = c.cardBorder,
                    focusedTextColor = c.textPrimary,
                    unfocusedTextColor = c.textPrimary,
                    focusedLabelColor = c.mintBright,
                    cursorColor = c.mint
                ),
                modifier = Modifier.fillMaxWidth()
            )
            if (isDirty) {
                Button(
                    onClick = { onUpdateInfo(titleInput, noteInput) },
                    modifier = Modifier.align(Alignment.End),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.mint, contentColor = c.onMint)
                ) {
                    Text("保存修改", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Lossless Video Trim Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(c.card)
                .border(1.dp, c.cardBorder, RoundedCornerShape(18.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.ContentCut, null, tint = c.mintBright, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("裁剪另存为新视频（无损极速）", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                }
            }
            Text(
                text = "选定区间：${AudioMath.formatDuration(trimStartMs)} – ${AudioMath.formatDuration(trimEndMs)}（时长 ${AudioMath.formatDuration((trimEndMs - trimStartMs).coerceAtLeast(0L))}）",
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                color = c.textSecondary
            )
            RangeSlider(
                value = trimRange,
                onValueChange = { range ->
                    if (range.endInclusive - range.start >= 500f) {
                        trimRange = range
                    }
                },
                valueRange = 0f..safeDurFloat,
                enabled = !trimming && totalDurationMs > 1000L,
                colors = SliderDefaults.colors(
                    thumbColor = c.mint,
                    activeTrackColor = c.mint,
                    inactiveTrackColor = c.surfaceAlt
                )
            )
            if (trimming) {
                LinearProgressIndicator(
                    progress = { trimProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = c.mint,
                    trackColor = c.surfaceAlt
                )
                Text("正在裁剪 ${(trimProgress * 100).roundToInt()}%...", fontSize = 11.sp, color = c.textMuted)
            } else {
                Button(
                    onClick = {
                        trimming = true
                        trimProgress = 0f
                        videoViewRef?.pause()
                        isPlaying = false
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    VideoTrimmer.trimVideo(
                                        context = context,
                                        videoRepository = videoRepository,
                                        sourceMeta = meta,
                                        startMs = trimStartMs,
                                        endMs = trimEndMs,
                                        onProgress = { p -> trimProgress = p }
                                    )
                                }
                            }.onSuccess { created ->
                                trimming = false
                                onVideoTrimmed(created)
                            }.onFailure { err ->
                                trimming = false
                                onMessage("裁剪失败：${err.localizedMessage ?: "未知错误"}")
                            }
                        }
                    },
                    enabled = hasTrimChange && totalDurationMs > 1000L,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = c.mintDim,
                        contentColor = c.mintBright,
                        disabledContainerColor = c.surfaceAlt,
                        disabledContentColor = c.textMuted
                    )
                ) {
                    Text(
                        text = if (hasTrimChange) "裁剪并保存新视频" else "拖动滑块选择要保留的片段",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            Text(
                text = "注：按关键帧对齐（精度约 1 秒），不会降低原视频清晰度。",
                fontSize = 11.sp,
                color = c.textMuted
            )
        }

        // Extra links: re-open source recording / delete
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (hasSourceRecording) {
                Button(
                    onClick = onOpenSourceRecording,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.surfaceAlt, contentColor = c.textPrimary)
                ) {
                    Icon(Icons.Rounded.GraphicEq, null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("回看原录音", fontSize = 13.sp)
                }
            }
            Button(
                onClick = { showDeleteDialog = true },
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.dangerBg, contentColor = c.dangerText)
            ) {
                Icon(Icons.Rounded.DeleteOutline, null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(5.dp))
                Text("删除视频", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            containerColor = c.card,
            title = { Text("确认删除视频？", color = c.textPrimary, fontSize = 17.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "将永久删除「${meta.displayName}」（${AudioMath.formatFileSize(meta.sizeBytes)}）。",
                        color = c.textSecondary,
                        fontSize = 14.sp
                    )
                    if (meta.mediaStoreUri != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { deleteGalleryToo = !deleteGalleryToo }
                        ) {
                            Checkbox(
                                checked = deleteGalleryToo,
                                onCheckedChange = { deleteGalleryToo = it },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = c.coral,
                                    uncheckedColor = c.textMuted
                                )
                            )
                            Text("同时删除手机相册中的副本", fontSize = 13.sp, color = c.textPrimary)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteDialog = false
                    onDeleteVideo(deleteGalleryToo)
                }) {
                    Text("删除", color = c.coral, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("取消", color = c.textMuted)
                }
            }
        )
    }
}
