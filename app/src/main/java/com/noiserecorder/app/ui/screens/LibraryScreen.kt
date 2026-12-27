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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.model.DbDisplayMode
import com.noiserecorder.app.model.RecordingMeta
import com.noiserecorder.app.ui.theme.AppColors

@Composable
fun LibraryScreen(
    recordings: List<RecordingMeta>,
    dbMode: DbDisplayMode,
    calibrationOffset: Float,
    availableBytes: Long,
    onOpenRecording: (RecordingMeta) -> Unit,
    onRenameRecording: (RecordingMeta, String) -> Unit,
    onDeleteRecording: (RecordingMeta) -> Unit,
    onShareRecording: (RecordingMeta) -> Unit,
    onGoToRecord: () -> Unit,
    modifier: Modifier = Modifier
) {
    var renameTarget by remember { mutableStateOf<RecordingMeta?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<RecordingMeta?>(null) }

    val totalBytes = recordings.sumOf { it.totalBytes }
    val estHoursLeft = availableBytes / (48000.0 * 2.0 * 3600.0)

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp)
    ) {
        if (recordings.isEmpty()) {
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
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = AppColors.TextMuted,
                        modifier = Modifier.size(48.dp)
                    )
                    Text("暂无录音记录", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = AppColors.TextSecondary)
                    Text("去录音页点击「开始录音」即可留证", fontSize = 13.sp, color = AppColors.TextMuted)
                    Spacer(modifier = Modifier.height(4.dp))
                    Button(
                        onClick = onGoToRecord,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AppColors.Mint,
                            contentColor = Color(0xFF061611)
                        )
                    ) {
                        Text("去录音", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(recordings, key = { it.id }) { rec ->
                    RecordingCard(
                        meta = rec,
                        dbMode = dbMode,
                        calibrationOffset = calibrationOffset,
                        onOpen = { onOpenRecording(rec) },
                        onRenameClick = {
                            renameTarget = rec
                            renameInput = rec.displayName
                        },
                        onShareClick = { onShareRecording(rec) },
                        onDeleteClick = { deleteTarget = rec }
                    )
                }
            }
        }

        // Compact storage summary footer
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "共 ${recordings.size} 条 · 已占 ${AudioMath.formatFileSize(totalBytes)}",
                fontSize = 11.sp,
                color = AppColors.TextMuted
            )
            Text(
                text = "可用 ${AudioMath.formatFileSize(availableBytes)}（≈${String.format("%.1f", estHoursLeft)}h）",
                fontSize = 11.sp,
                color = AppColors.TextMuted
            )
        }
    }

    // Rename dialog
    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = AppColors.Card,
            title = { Text("重命名录音", color = AppColors.TextPrimary, fontSize = 17.sp) },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AppColors.Mint,
                        unfocusedBorderColor = AppColors.CardBorder,
                        focusedTextColor = AppColors.TextPrimary,
                        unfocusedTextColor = AppColors.TextPrimary,
                        cursorColor = AppColors.MintBright
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onRenameRecording(target, renameInput)
                    renameTarget = null
                }) {
                    Text("保存", color = AppColors.MintBright, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text("取消", color = AppColors.TextMuted)
                }
            }
        )
    }

    // Delete secondary confirmation dialog
    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = AppColors.Card,
            title = { Text("确认删除录音？", color = AppColors.TextPrimary, fontSize = 17.sp) },
            text = {
                Text(
                    text = "将永久删除「${target.displayName}」（${AudioMath.formatFileSize(target.totalBytes)}），无法恢复。",
                    color = AppColors.TextSecondary,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteRecording(target)
                    deleteTarget = null
                }) {
                    Text("删除", color = AppColors.Coral, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("取消", color = AppColors.TextMuted)
                }
            }
        )
    }
}

@Composable
private fun RecordingCard(
    meta: RecordingMeta,
    dbMode: DbDisplayMode,
    calibrationOffset: Float,
    onOpen: () -> Unit,
    onRenameClick: () -> Unit,
    onShareClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(AppColors.Card)
            .border(1.dp, AppColors.CardBorder, RoundedCornerShape(14.dp))
            .clickable { onOpen() }
            .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = meta.displayName,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (meta.isRecovered) {
                        Spacer(modifier = Modifier.width(6.dp))
                        StatusPill("已恢复", AppColors.Amber, AppColors.OrangeBg)
                    } else if (meta.isLowStorageStopped) {
                        Spacer(modifier = Modifier.width(6.dp))
                        StatusPill("空间不足", AppColors.DangerText, AppColors.DangerBg)
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = AudioMath.formatFullDateTime(meta.startEpochMs),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = AppColors.TextMuted
                )
            }

            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "更多操作",
                        tint = AppColors.TextSecondary
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = AppColors.SurfaceAlt
                ) {
                    DropdownMenuItem(
                        text = { Text("重命名", color = AppColors.TextPrimary) },
                        leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null, tint = AppColors.TextSecondary) },
                        onClick = {
                            menuExpanded = false
                            onRenameClick()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("系统分享", color = AppColors.TextPrimary) },
                        leadingIcon = { Icon(Icons.Rounded.Share, null, tint = AppColors.MintBright) },
                        onClick = {
                            menuExpanded = false
                            onShareClick()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("删除", color = AppColors.Coral) },
                        leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = AppColors.Coral) },
                        onClick = {
                            menuExpanded = false
                            onDeleteClick()
                        }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MetaChip("时长", AudioMath.formatDuration(meta.durationMs))
            MetaChip(
                "峰值",
                if (meta.peakDbfs <= AudioMath.MIN_DBFS + 0.5f) "--"
                else AudioMath.formatDbWithUnit(meta.peakDbfs, dbMode, calibrationOffset),
                accent = true
            )
            MetaChip("事件", "${meta.eventCount} 条")
            MetaChip("大小", AudioMath.formatFileSize(meta.totalBytes))
        }

        if (meta.note.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "备注：${meta.note}",
                fontSize = 11.sp,
                color = AppColors.MintBright,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun MetaChip(label: String, value: String, accent: Boolean = false) {
    Column {
        Text(text = label, fontSize = 10.sp, color = AppColors.TextMuted)
        Text(
            text = value,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (accent) AppColors.MintBright else AppColors.TextPrimary
        )
    }
}

@Composable
private fun StatusPill(text: String, fg: Color, bg: Color) {
    Text(
        text = text,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        color = fg,
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(bg)
            .padding(horizontal = 5.dp, vertical = 1.dp)
    )
}
