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
import com.noiserecorder.app.model.RecordingMeta
import com.noiserecorder.app.ui.theme.AppTheme

@Composable
fun LibraryScreen(
    recordings: List<RecordingMeta>,
    calibrationOffset: Float,
    availableBytes: Long,
    onOpenRecording: (RecordingMeta) -> Unit,
    onRenameRecording: (RecordingMeta, String) -> Unit,
    onDeleteRecording: (RecordingMeta) -> Unit,
    onShareRecording: (RecordingMeta) -> Unit,
    onGoToRecord: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = AppTheme.colors
    var renameTarget by remember { mutableStateOf<RecordingMeta?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<RecordingMeta?>(null) }

    val totalBytes = recordings.sumOf { it.totalBytes }
    val estHoursLeft = availableBytes / (48000.0 * 2.0 * 3600.0)

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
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
                        tint = c.textMuted,
                        modifier = Modifier.size(52.dp)
                    )
                    Text("还没有录音记录", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.textSecondary)
                    Text("回到录音页点「开始录音」即可记录", fontSize = 13.sp, color = c.textMuted)
                    Spacer(modifier = Modifier.height(4.dp))
                    Button(
                        onClick = onGoToRecord,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = c.mint,
                            contentColor = c.onMint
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

        // Storage summary footer
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "共 ${recordings.size} 条 · 已占 ${AudioMath.formatFileSize(totalBytes)}",
                fontSize = 11.sp,
                color = c.textMuted
            )
            Text(
                text = "可用 ${AudioMath.formatFileSize(availableBytes)}（≈${String.format("%.1f", estHoursLeft)}h）",
                fontSize = 11.sp,
                color = c.textMuted
            )
        }
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = c.card,
            title = { Text("重命名录音", color = c.textPrimary, fontSize = 17.sp) },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = c.mint,
                        unfocusedBorderColor = c.cardBorder,
                        focusedTextColor = c.textPrimary,
                        unfocusedTextColor = c.textPrimary,
                        cursorColor = c.mint
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onRenameRecording(target, renameInput)
                    renameTarget = null
                }) {
                    Text("保存", color = c.mintBright, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text("取消", color = c.textMuted)
                }
            }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = c.card,
            title = { Text("确认删除录音？", color = c.textPrimary, fontSize = 17.sp) },
            text = {
                Text(
                    text = "将永久删除「${target.displayName}」（${AudioMath.formatFileSize(target.totalBytes)}），无法恢复。",
                    color = c.textSecondary,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteRecording(target)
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
private fun RecordingCard(
    meta: RecordingMeta,
    calibrationOffset: Float,
    onOpen: () -> Unit,
    onRenameClick: () -> Unit,
    onShareClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    val c = AppTheme.colors
    var menuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(c.card)
            .border(1.dp, c.cardBorder, RoundedCornerShape(16.dp))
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
                        color = c.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (meta.isRecovered) {
                        Spacer(modifier = Modifier.width(6.dp))
                        StatusPill("已恢复", c.orangeFg, c.orangeBg)
                    } else if (meta.isLowStorageStopped) {
                        Spacer(modifier = Modifier.width(6.dp))
                        StatusPill("空间不足", c.dangerText, c.dangerBg)
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = AudioMath.formatFullDateTime(meta.startEpochMs),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = c.textMuted
                )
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
                        text = { Text("重命名", color = c.textPrimary) },
                        leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null, tint = c.textSecondary) },
                        onClick = {
                            menuExpanded = false
                            onRenameClick()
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

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MetaChip("时长", AudioMath.formatDuration(meta.durationMs))
            MetaChip(
                "峰值(参考)",
                if (meta.peakDbfs <= AudioMath.MIN_DBFS + 0.5f) "--"
                else AudioMath.formatDbWithUnit(meta.peakDbfs, calibrationOffset),
                accent = true
            )
            MetaChip("事件", "${meta.eventCount} 次")
            MetaChip("大小", AudioMath.formatFileSize(meta.totalBytes))
        }

        if (meta.note.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "备注：${meta.note}",
                fontSize = 11.sp,
                color = c.mintBright,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun MetaChip(label: String, value: String, accent: Boolean = false) {
    val c = AppTheme.colors
    Column {
        Text(text = label, fontSize = 10.sp, color = c.textMuted)
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = if (accent) c.mintBright else c.textPrimary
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
