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
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.model.DbDisplayMode
import com.noiserecorder.app.model.LiveRecordingSnapshot
import com.noiserecorder.app.model.NoiseEvent
import com.noiserecorder.app.model.RecordingState
import com.noiserecorder.app.ui.components.RollingLoudnessChart
import com.noiserecorder.app.ui.theme.AppColors
import kotlin.math.roundToInt

@Composable
fun RecordScreen(
    snapshot: LiveRecordingSnapshot,
    dbMode: DbDisplayMode,
    calibrationOffset: Float,
    onToggleDbMode: () -> Unit,
    onCalibrationChange: (Float) -> Unit,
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
    val isRecording = snapshot.state == RecordingState.RECORDING
    val isPaused = snapshot.state == RecordingState.PAUSED_INTERRUPTED

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp)
            .padding(bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Interruption or storage warning banners (shown only when triggered)
        snapshot.storageWarningMessage?.let { msg ->
            AlertBanner(text = msg, isError = true)
        }
        snapshot.interruptionMessage?.let { msg ->
            AlertBanner(text = msg, isError = false)
        }

        // Big readout card (matches web demo screenshot)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(AppColors.Card)
                .border(1.dp, AppColors.CardBorder, RoundedCornerShape(16.dp))
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                // Left: Big dB number + mode toggle pill
                Column {
                    Row(verticalAlignment = Alignment.Bottom) {
                        val readoutText = if (snapshot.hasLiveReading && isRecording) {
                            AudioMath.formatDbNumber(snapshot.currentDbfs, dbMode, calibrationOffset)
                        } else {
                            "--"
                        }
                        Text(
                            text = readoutText,
                            fontSize = 52.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.TextPrimary,
                            lineHeight = 54.sp,
                            letterSpacing = (-1).sp
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "dB",
                            fontSize = 18.sp,
                            color = AppColors.TextSecondary,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(AppColors.SurfaceAlt)
                                .border(1.dp, AppColors.CardBorder, RoundedCornerShape(20.dp))
                                .clickable { onToggleDbMode() }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (dbMode == DbDisplayMode.NEGATIVE_DBFS) "负分贝" else "正分贝",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppColors.TextPrimary
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.Rounded.SwapHoriz,
                                contentDescription = "切换分贝模式",
                                tint = AppColors.MintBright,
                                modifier = Modifier.size(14.dp)
                            )
                        }

                        if (dbMode == DbDisplayMode.POSITIVE_ESTIMATED) {
                            Text(
                                text = "估算·未校准",
                                fontSize = 11.sp,
                                color = AppColors.Amber,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(AppColors.OrangeBg)
                                    .padding(horizontal = 6.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                // Right: Session Peak (tap to reset) + Exceed count
                Column(horizontalAlignment = Alignment.End) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onResetPeak() }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "本次峰值",
                            fontSize = 12.sp,
                            color = AppColors.TextSecondary
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "重置峰值",
                            tint = AppColors.TextMuted,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    val peakText = if (snapshot.sessionPeakDbfs <= AudioMath.MIN_DBFS + 0.5f) {
                        "-- dB"
                    } else {
                        AudioMath.formatDbWithUnit(snapshot.sessionPeakDbfs, dbMode, calibrationOffset)
                    }
                    Text(
                        text = peakText,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.TextPrimary
                    )
                    Text(
                        text = "超过 ${snapshot.events.size} 次",
                        fontSize = 12.sp,
                        color = AppColors.TextMuted
                    )
                }
            }

            // Optional ±20 calibration slider shown ONLY in positive estimated mode
            if (dbMode == DbDisplayMode.POSITIVE_ESTIMATED) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("校准偏移", fontSize = 12.sp, color = AppColors.TextSecondary)
                    val sign = if (calibrationOffset >= 0f) "+" else ""
                    Text(
                        text = "${sign}${calibrationOffset.roundToInt()} dB",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppColors.Amber
                    )
                }
                Slider(
                    value = calibrationOffset,
                    onValueChange = { onCalibrationChange(it.roundToInt().toFloat()) },
                    valueRange = AudioMath.MIN_CALIBRATION..AudioMath.MAX_CALIBRATION,
                    colors = SliderDefaults.colors(
                        thumbColor = AppColors.Amber,
                        activeTrackColor = AppColors.Amber,
                        inactiveTrackColor = AppColors.SurfaceAlt
                    ),
                    modifier = Modifier.height(28.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Status row with dot + real clock start time
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                isRecording -> AppColors.Coral
                                isPaused -> AppColors.Amber
                                else -> AppColors.TextMuted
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
                    else -> "已停止"
                }
                Text(
                    text = statusText,
                    fontSize = 13.sp,
                    color = if (isRecording) AppColors.TextPrimary else AppColors.TextSecondary,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        // Big primary recording action button
        if (isPaused) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onResumeRecording,
                    modifier = Modifier
                        .weight(1f)
                        .height(58.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AppColors.Mint,
                        contentColor = Color(0xFF061611)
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
                        .height(58.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AppColors.Coral,
                        contentColor = Color.White
                    )
                ) {
                    Icon(Icons.Rounded.Stop, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("停止并保存", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                }
            }
        } else {
            Button(
                onClick = { if (isRecording) onStopRecording() else onStartRecording() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isRecording) AppColors.CoralDark else AppColors.Coral,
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
                    text = if (isRecording) "停止录音并查看" else "开始录音",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Rolling 3-minute loudness history curve card (NO top waveform per requirements!)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(AppColors.Card)
                .border(1.dp, AppColors.CardBorder, RoundedCornerShape(16.dp))
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("音量曲线", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = AppColors.TextPrimary)
                Text("最近 3 分钟", fontSize = 11.sp, color = AppColors.TextMuted)
            }
            Spacer(modifier = Modifier.height(10.dp))
            RollingLoudnessChart(
                points = snapshot.rollingPoints,
                events = snapshot.events,
                thresholdDbfs = snapshot.thresholdDbfs,
                dbMode = dbMode,
                calibrationOffset = calibrationOffset
            )
        }

        // Threshold + Live Monitor Sliders Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(AppColors.Card)
                .border(1.dp, AppColors.CardBorder, RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Event threshold slider
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("事件标记线", fontSize = 14.sp, color = AppColors.TextPrimary)
                Text(
                    text = AudioMath.formatDbWithUnit(snapshot.thresholdDbfs, dbMode, calibrationOffset),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppColors.MintBright
                )
            }
            Slider(
                value = snapshot.thresholdDbfs,
                onValueChange = { onThresholdChange(it.roundToInt().toFloat()) },
                valueRange = AudioMath.MIN_THRESHOLD_DBFS..AudioMath.MAX_THRESHOLD_DBFS,
                colors = SliderDefaults.colors(
                    thumbColor = AppColors.MintBright,
                    activeTrackColor = AppColors.Mint,
                    inactiveTrackColor = AppColors.SurfaceAlt
                ),
                modifier = Modifier.height(30.dp)
            )

            Spacer(modifier = Modifier.height(2.dp))

            // Optional Live Monitor toggle + gain slider (default OFF)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "监听放大（不影响录音文件）",
                    fontSize = 14.sp,
                    color = AppColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${snapshot.monitorGain.roundToInt()}×",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppColors.MintBright,
                    modifier = Modifier.padding(end = 10.dp)
                )
                Switch(
                    checked = snapshot.monitorEnabled,
                    onCheckedChange = onMonitorEnabledChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF061611),
                        checkedTrackColor = AppColors.MintBright,
                        uncheckedThumbColor = AppColors.TextMuted,
                        uncheckedTrackColor = AppColors.SurfaceAlt
                    )
                )
            }

            if (snapshot.speakerWarningVisible) {
                AlertBanner(text = "未检测到耳机，外放监听可能啸叫", isError = false)
            }

            Slider(
                value = snapshot.monitorGain,
                onValueChange = { onMonitorGainChange(it.roundToInt().toFloat()) },
                valueRange = AudioMath.MIN_GAIN..AudioMath.MAX_GAIN,
                enabled = snapshot.monitorEnabled,
                colors = SliderDefaults.colors(
                    thumbColor = AppColors.MintBright,
                    activeTrackColor = AppColors.Mint,
                    inactiveTrackColor = AppColors.SurfaceAlt,
                    disabledThumbColor = AppColors.TextMuted,
                    disabledActiveTrackColor = AppColors.WaveUnplayed
                ),
                modifier = Modifier.height(30.dp)
            )
        }

        // Event List Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(AppColors.Card)
                .border(1.dp, AppColors.CardBorder, RoundedCornerShape(16.dp))
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("事件清单", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = AppColors.TextPrimary)
                if (snapshot.events.isNotEmpty()) {
                    Text(
                        text = "清空",
                        fontSize = 13.sp,
                        color = AppColors.TextMuted,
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
                    text = "超过标记线的噪音将自动记录在这里",
                    fontSize = 12.sp,
                    color = AppColors.TextMuted,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    snapshot.events.asReversed().take(50).forEach { ev ->
                        EventRow(
                            event = ev,
                            dbMode = dbMode,
                            calibrationOffset = calibrationOffset,
                            onClick = { onEventClick(ev) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun EventRow(
    event: NoiseEvent,
    dbMode: DbDisplayMode,
    calibrationOffset: Float,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(AppColors.PlotBg)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = event.label,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF1F1105),
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(AppColors.Orange)
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = AudioMath.formatClock(event.epochMs),
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.Monospace,
                color = AppColors.TextPrimary
            )
        }
        Text(
            text = "峰值 ${AudioMath.formatDbWithUnit(event.peakDbfs, dbMode, calibrationOffset)}",
            fontSize = 13.sp,
            color = AppColors.TextSecondary
        )
    }
}

@Composable
fun AlertBanner(text: String, isError: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (isError) AppColors.DangerBg else AppColors.OrangeBg)
            .border(
                1.dp,
                if (isError) AppColors.Coral.copy(alpha = 0.45f) else AppColors.Amber.copy(alpha = 0.45f),
                RoundedCornerShape(10.dp)
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Rounded.Warning,
            contentDescription = null,
            tint = if (isError) AppColors.DangerText else AppColors.Amber,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            fontSize = 12.sp,
            color = if (isError) AppColors.DangerText else AppColors.Amber
        )
    }
}
