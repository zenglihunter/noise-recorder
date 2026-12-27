package com.noiserecorder.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.model.LiveRecordingSnapshot
import com.noiserecorder.app.model.NoiseEvent
import com.noiserecorder.app.model.RecordingState
import com.noiserecorder.app.ui.components.RollingLoudnessChart
import com.noiserecorder.app.ui.theme.AppTheme
import kotlin.math.roundToInt

/**
 * Effortless consumer-first Recording screen:
 * Open app -> tap big red Record button immediately with zero configuration required.
 * Shows positive estimated dB only, auto-scaled spiky loudness curve, and noise event log.
 * Threshold & live headphone monitoring live inside a collapsed "更多调节" panel.
 */
@Composable
fun RecordScreen(
    snapshot: LiveRecordingSnapshot,
    calibrationOffset: Float,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onResumeRecording: () -> Unit,
    onResetPeak: () -> Unit,
    onThresholdChange: (Float) -> Unit,
    onMonitorEnabledChange: (Boolean) -> Unit,
    onMonitorGainChange: (Float) -> Unit,
    onClearEvents: () -> Unit,
    onEventClick: (NoiseEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = AppTheme.colors
    val isRecording = snapshot.state == RecordingState.RECORDING
    val isPaused = snapshot.state == RecordingState.PAUSED_INTERRUPTED
    var showAdvanced by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        snapshot.storageWarningMessage?.let { msg ->
            AlertBanner(text = msg, isError = true)
        }
        snapshot.interruptionMessage?.let { msg ->
            AlertBanner(text = msg, isError = false)
        }

        // Clean Hero Readout Card (positive estimated dB only, zero toggle clutter)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(c.card)
                .border(1.dp, c.cardBorder, RoundedCornerShape(20.dp))
                .padding(horizontal = 18.dp, vertical = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                // Left: Big positive dB readout + subtle "估算参考" badge
                Column {
                    Row(verticalAlignment = Alignment.Bottom) {
                        val readoutText = if (snapshot.hasLiveReading && isRecording) {
                            AudioMath.formatDbNumber(snapshot.currentDbfs, calibrationOffset)
                        } else {
                            "--"
                        }
                        Text(
                            text = readoutText,
                            fontSize = 54.sp,
                            fontWeight = FontWeight.Bold,
                            color = c.textPrimary,
                            lineHeight = 56.sp,
                            letterSpacing = (-1).sp
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "dB",
                            fontSize = 18.sp,
                            color = c.textSecondary,
                            modifier = Modifier.padding(bottom = 9.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "参考分贝",
                        fontSize = 11.sp,
                        color = c.textSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(c.surfaceAlt)
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }

                // Right: Peak (tap to reset) + Trigger count
                Column(horizontalAlignment = Alignment.End) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onResetPeak() }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Text("本次峰值", fontSize = 12.sp, color = c.textSecondary)
                        Spacer(modifier = Modifier.width(3.dp))
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "重置峰值",
                            tint = c.textMuted,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    val peakText = if (snapshot.sessionPeakDbfs <= AudioMath.MIN_DBFS + 0.5f) {
                        "-- dB"
                    } else {
                        AudioMath.formatDbWithUnit(snapshot.sessionPeakDbfs, calibrationOffset)
                    }
                    Text(
                        text = peakText,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        color = c.mintBright
                    )
                    Text(
                        text = "记录噪音 ${snapshot.events.size} 次",
                        fontSize = 12.sp,
                        color = c.textMuted
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Recording status line
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                isRecording -> c.coral
                                isPaused -> c.amber
                                else -> c.textMuted
                            }
                        )
                )
                Spacer(modifier = Modifier.width(8.dp))
                val statusText = when {
                    isRecording -> {
                        val started = AudioMath.formatClock(snapshot.startEpochMs)
                        "录音中 ${AudioMath.formatDurationAlwaysHours(snapshot.elapsedMs)} · $started 开始"
                    }
                    isPaused -> "已暂停 ${AudioMath.formatDurationAlwaysHours(snapshot.elapsedMs)}"
                    else -> "点下方按钮直接开始录音"
                }
                Text(
                    text = statusText,
                    fontSize = 13.sp,
                    color = if (isRecording) c.textPrimary else c.textSecondary,
                    fontFamily = if (isRecording || isPaused) FontFamily.Monospace else FontFamily.SansSerif
                )
            }
        }

        // Big Friendly Primary CTA Button
        if (isPaused) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onResumeRecording,
                    modifier = Modifier
                        .weight(1f)
                        .height(60.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = c.mint,
                        contentColor = c.onMint
                    )
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("继续录音", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = onStopRecording,
                    modifier = Modifier
                        .weight(1f)
                        .height(60.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = c.coral,
                        contentColor = Color.White
                    )
                ) {
                    Icon(Icons.Rounded.Stop, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("停止并查看", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                }
            }
        } else {
            Button(
                onClick = { if (isRecording) onStopRecording() else onStartRecording() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isRecording) c.coralDark else c.coral,
                    contentColor = Color.White
                ),
                contentPadding = PaddingValues(0.dp)
            ) {
                Icon(
                    imageVector = if (isRecording) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord,
                    contentDescription = null,
                    modifier = Modifier.size(if (isRecording) 24.dp else 18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isRecording) "停止录音并回放" else "开始录音",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Prominent Auto-Scaled Rolling Loudness Curve
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(c.card)
                .border(1.dp, c.cardBorder, RoundedCornerShape(20.dp))
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("声音波动曲线", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                Text("自动放大起伏 · 最近 3 分钟", fontSize = 11.sp, color = c.textMuted)
            }
            Spacer(modifier = Modifier.height(10.dp))
            RollingLoudnessChart(
                points = snapshot.rollingPoints,
                events = snapshot.events,
                thresholdDbfs = snapshot.thresholdDbfs,
                calibrationOffset = calibrationOffset
            )
        }

        // Noise Events Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(c.card)
                .border(1.dp, c.cardBorder, RoundedCornerShape(20.dp))
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("噪音事件", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                if (snapshot.events.isNotEmpty()) {
                    Text(
                        text = "清空",
                        fontSize = 13.sp,
                        color = c.textMuted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onClearEvents() }
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (snapshot.events.isEmpty()) {
                Text(
                    text = "超过 ${AudioMath.formatDbWithUnit(snapshot.thresholdDbfs, calibrationOffset)} 的动静会自动标在这里",
                    fontSize = 12.sp,
                    color = c.textMuted,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    snapshot.events.asReversed().take(50).forEach { ev ->
                        EventRow(
                            event = ev,
                            calibrationOffset = calibrationOffset,
                            onClick = { onEventClick(ev) }
                        )
                    }
                }
            }
        }

        // Collapsed Optional Controls ("更多调节" - keeps home effortless!)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(c.card)
                .border(1.dp, c.cardBorder, RoundedCornerShape(18.dp))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showAdvanced = !showAdvanced }
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = c.mintBright,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "更多调节（门限与耳机监听）",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.textPrimary
                    )
                }
                Icon(
                    imageVector = if (showAdvanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = c.textMuted
                )
            }

            AnimatedVisibility(visible = showAdvanced) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Event threshold slider in positive dB
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("事件标记门限", fontSize = 13.sp, color = c.textSecondary)
                        Text(
                            text = AudioMath.formatDbWithUnit(snapshot.thresholdDbfs, calibrationOffset),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.mintBright
                        )
                    }
                    Slider(
                        value = snapshot.thresholdDbfs,
                        onValueChange = { onThresholdChange(it.roundToInt().toFloat()) },
                        valueRange = AudioMath.MIN_THRESHOLD_DBFS..AudioMath.MAX_THRESHOLD_DBFS,
                        colors = SliderDefaults.colors(
                            thumbColor = c.mint,
                            activeTrackColor = c.mint,
                            inactiveTrackColor = c.surfaceAlt
                        ),
                        modifier = Modifier.height(28.dp)
                    )

                    Spacer(modifier = Modifier.height(2.dp))

                    // Optional headphone monitor (default OFF, up to 50x)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "耳机监听放大（不影响录音）",
                            fontSize = 13.sp,
                            color = c.textSecondary,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${snapshot.monitorGain.roundToInt()}×",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.mintBright,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        Switch(
                            checked = snapshot.monitorEnabled,
                            onCheckedChange = onMonitorEnabledChange,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = c.onMint,
                                checkedTrackColor = c.mint,
                                uncheckedThumbColor = c.textMuted,
                                uncheckedTrackColor = c.surfaceAlt
                            )
                        )
                    }

                    if (snapshot.speakerWarningVisible) {
                        AlertBanner(text = "未检测到耳机，外放监听可能产生啸叫", isError = false)
                    }

                    Slider(
                        value = snapshot.monitorGain,
                        onValueChange = { onMonitorGainChange(it.roundToInt().toFloat()) },
                        valueRange = AudioMath.MIN_GAIN..AudioMath.MAX_GAIN,
                        enabled = snapshot.monitorEnabled,
                        colors = SliderDefaults.colors(
                            thumbColor = c.mint,
                            activeTrackColor = c.mint,
                            inactiveTrackColor = c.surfaceAlt,
                            disabledThumbColor = c.textMuted,
                            disabledActiveTrackColor = c.waveUnplayed
                        ),
                        modifier = Modifier.height(28.dp)
                    )

                    Text(
                        text = "提示：原始录音保持无损，停录后最高可放大 50× 回放与导出。",
                        fontSize = 11.sp,
                        color = c.textMuted
                    )
                }
            }
        }
    }
}

@Composable
fun EventRow(
    event: NoiseEvent,
    calibrationOffset: Float,
    onClick: () -> Unit
) {
    val c = AppTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(c.plotBg)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = event.label,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.orangeFg,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(c.orangeBg)
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = AudioMath.formatClock(event.epochMs),
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.Monospace,
                color = c.textPrimary
            )
        }
        Text(
            text = "峰值 ${AudioMath.formatDbWithUnit(event.peakDbfs, calibrationOffset)}",
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = c.textSecondary
        )
    }
}

@Composable
fun AlertBanner(text: String, isError: Boolean) {
    val c = AppTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (isError) c.dangerBg else c.orangeBg)
            .border(
                1.dp,
                if (isError) c.coral.copy(alpha = 0.4f) else c.amber.copy(alpha = 0.4f),
                RoundedCornerShape(12.dp)
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Rounded.Warning,
            contentDescription = null,
            tint = if (isError) c.dangerText else c.amber,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            fontSize = 12.sp,
            color = if (isError) c.dangerText else c.orangeFg
        )
    }
}
