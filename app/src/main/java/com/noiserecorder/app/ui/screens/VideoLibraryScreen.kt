package com.noiserecorder.app.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.model.ExportedVideoMeta
import com.noiserecorder.app.storage.ExportedVideoRepository
import com.noiserecorder.app.ui.theme.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun VideoLibraryScreen(
    videos: List<ExportedVideoMeta>,
    videoRepository: ExportedVideoRepository,
    availableBytes: Long,
    onOpenVideo: (ExportedVideoMeta) -> Unit,
    onEditVideoInfo: (ExportedVideoMeta, String, String) -> Unit,
    onDeleteVideo: (ExportedVideoMeta, Boolean) -> Unit,
    onShareVideo: (ExportedVideoMeta) -> Unit,
    onResaveToGallery: (ExportedVideoMeta) -> Unit,
    onGoToLibrary: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = AppTheme.colors
    var editTarget by remember { mutableStateOf<ExportedVideoMeta?>(null) }
    var editTitle by remember { mutableStateOf("") }
    var editNote by remember { mutableStateOf("") }

    var deleteTarget by remember { mutableStateOf<ExportedVideoMeta?>(null) }
    var deleteGalleryToo by remember { mutableStateOf(true) }

    val totalBytes = videos.sumOf { it.sizeBytes }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        // Fixed folder badge so user always knows where exported videos live
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(c.mintDim)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Folder,
                contentDescription = null,
                tint = c.mintBright,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "固定文件夹：相册 Movies/NoiseRecorder（软件内独立留存）",
                fontSize = 11.sp,
                color = c.mintBright,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (videos.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VideoLibrary,
                        contentDescription = null,
                        tint = c.textMuted,
                        modifier = Modifier.size(52.dp)
                    )
                    Text("还没有导出的视频", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.textSecondary)
                    Text("在录音库打开任意录音，点击「导出波形视频 (MP4)」后会自动保存在这里", fontSize = 12.sp, color = c.textMuted)
                    Spacer(modifier = Modifier.height(4.dp))
                    Button(
                        onClick = onGoToLibrary,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = c.mint,
                            contentColor = c.onMint
                        )
                    ) {
                        Text("去录音库", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(videos, key = { it.id }) { vid ->
                    VideoCard(
                        meta = vid,
                        videoRepository = videoRepository,
                        onOpen = { onOpenVideo(vid) },
                        onEditClick = {
                            editTarget = vid
                            editTitle = vid.displayName
                            editNote = vid.note
                        },
                        onShareClick = { onShareVideo(vid) },
                        onResaveClick = { onResaveToGallery(vid) },
                        onDeleteClick = {
                            deleteTarget = vid
                            deleteGalleryToo = vid.mediaStoreUri != null
                        }
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "共 ${videos.size} 个视频 · 已占 ${AudioMath.formatFileSize(totalBytes)}",
                fontSize = 11.sp,
                color = c.textMuted
            )
            Text(
                text = "可用 ${AudioMath.formatFileSize(availableBytes)}",
                fontSize = 11.sp,
                color = c.textMuted
            )
        }
    }

    // Rename + Note edit dialog
    editTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { editTarget = null },
            containerColor = c.card,
            title = { Text("编辑视频信息", color = c.textPrimary, fontSize = 17.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = editTitle,
                        onValueChange = { editTitle = it },
                        label = { Text("名称") },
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
                        value = editNote,
                        onValueChange = { editNote = it },
                        label = { Text("备注（如：楼上拖椅子）") },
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
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onEditVideoInfo(target, editTitle, editNote)
                    editTarget = null
                }) {
                    Text("保存", color = c.mintBright, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { editTarget = null }) {
                    Text("取消", color = c.textMuted)
                }
            }
        )
    }

    // Delete confirmation dialog (with optional synced gallery deletion)
    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = c.card,
            title = { Text("确认删除视频？", color = c.textPrimary, fontSize = 17.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "将永久删除「${target.displayName}」（${AudioMath.formatFileSize(target.sizeBytes)}）。",
                        color = c.textSecondary,
                        fontSize = 14.sp
                    )
                    if (target.mediaStoreUri != null) {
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
                            Text(
                                text = "同时删除手机相册中的副本",
                                fontSize = 13.sp,
                                color = c.textPrimary
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteVideo(target, deleteGalleryToo)
                    deleteTarget = null
                }) {
                    Text("删除", color = c.coral, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("取消", color = c.textMuted)
                }
            }
        )
    }
}

@Composable
private fun VideoCard(
    meta: ExportedVideoMeta,
    videoRepository: ExportedVideoRepository,
    onOpen: () -> Unit,
    onEditClick: () -> Unit,
    onShareClick: () -> Unit,
    onResaveClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    val c = AppTheme.colors
    var menuExpanded by remember { mutableStateOf(false) }

    val thumbBitmap by produceState<ImageBitmap?>(initialValue = null, meta.id) {
        value = withContext(Dispatchers.IO) {
            val thumbFile = videoRepository.getThumbFile(meta)
            if (thumbFile.exists()) {
                runCatching { BitmapFactory.decodeFile(thumbFile.absolutePath)?.asImageBitmap() }.getOrNull()
            } else {
                null
            }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(c.card)
            .border(1.dp, c.cardBorder, RoundedCornerShape(16.dp))
            .clickable { onOpen() }
            .padding(start = 10.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Video thumbnail with play overlay & duration pill
        Box(
            modifier = Modifier
                .width(116.dp)
                .height(66.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(c.plotBg)
                .border(1.dp, c.cardBorder, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            thumbBitmap?.let { bmp ->
                Image(
                    bitmap = bmp,
                    contentDescription = meta.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.52f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "播放",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = AudioMath.formatDuration(meta.durationMs),
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.Black.copy(alpha = 0.65f))
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = meta.displayName,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = AudioMath.formatFullDateTime(meta.recordedStartEpochMs),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = c.textMuted
            )
            Spacer(modifier = Modifier.height(3.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = AudioMath.formatFileSize(meta.sizeBytes),
                    fontSize = 11.sp,
                    color = c.textSecondary
                )
                if (meta.eventCount > 0) {
                    Text(
                        text = "噪音 ${meta.eventCount} 次",
                        fontSize = 11.sp,
                        color = c.mintBright
                    )
                }
            }
            if (meta.note.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = meta.note,
                    fontSize = 11.sp,
                    color = c.orangeFg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(c.orangeBg)
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
        }

        Box {
            IconButton(onClick = { menuExpanded = true }) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "更多操作",
                    tint = c.textSecondary
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                containerColor = c.card
            ) {
                DropdownMenuItem(
                    text = { Text("播放 / 裁剪编辑", color = c.textPrimary) },
                    leadingIcon = { Icon(Icons.Rounded.PlayArrow, null, tint = c.mintBright) },
                    onClick = {
                        menuExpanded = false
                        onOpen()
                    }
                )
                DropdownMenuItem(
                    text = { Text("重命名 / 备注", color = c.textPrimary) },
                    leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null, tint = c.textSecondary) },
                    onClick = {
                        menuExpanded = false
                        onEditClick()
                    }
                )
                DropdownMenuItem(
                    text = { Text("系统分享", color = c.textPrimary) },
                    leadingIcon = { Icon(Icons.Rounded.Share, null, tint = c.mintBright) },
                    onClick = {
                        menuExpanded = false
                        onShareClick()
                    }
                )
                DropdownMenuItem(
                    text = { Text("重新存到相册", color = c.textPrimary) },
                    leadingIcon = { Icon(Icons.Rounded.SaveAlt, null, tint = c.textSecondary) },
                    onClick = {
                        menuExpanded = false
                        onResaveClick()
                    }
                )
                DropdownMenuItem(
                    text = { Text("删除", color = c.coral) },
                    leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = c.coral) },
                    onClick = {
                        menuExpanded = false
                        onDeleteClick()
                    }
                )
            }
        }
    }
}
