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
import com.noiserecorder.app.ui.components.AmbientReferenceSheet
import com.noiserecorder.app.ui.components.NoiseGaugeDial
import com.noiserecorder.app.ui.components.RollingLoudnessChart
import com.noiserecorder.app.ui.theme.AppTheme
import com.noiserecorder.app.ui.theme.softCard
import kotlin.math.roundToInt

/**
 * Refined flagship consumer layout:
 * - Unified Hero Card: gradient semi-circular dB gauge + 1-decimal readout + unified Chinese ambient pill
 *   + slim live status bar + integrated primary Coral CTA button
 * - Floating softCard elevation on light mode (clean hairline border on dark mode)
 * - Smooth Bézier 1-minute live curve with gradient fill & -60s..0s X-axis ticks
 */
@Composable
fun RecordScreen(
    snapshot: LiveRecordingSnapshot,
    calibrationOffset: Float,
    curveWindowSeconds: Int,
    hasMicPermission: Boolean,
    onCurveWindowChange: (Int) -> Unit,
    onRequestPermission: () -> Unit,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onResumeRecording: () -> Unit,
    onResetPeak: () -> Unit,
    onResetAmbientSession: () -> Unit,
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
    var showRefSheet by remember { mutableStateOf(false) }

    val liveHasReading = when {
        isRecording -> snapshot.hasLiveReading
        !isPaused -> snapshot.ambientHasReading
        else -> false
    }
    val liveDbfs = if (isRecording) snapshot.currentDbfs else snapshot.ambientDbfs
    val livePositiveDb = AudioMath.toPositiveDb(liveDbfs, calibrationOffset)
    val liveRollingPoints = if (isRecording || isPaused) snapshot.rollingPoints else snapshot.ambientRollingPoints

    val sessionMaxDbfs = if (isRecording || isPaused) snapshot.sessionPeakDbfs else snapshot.ambientMaxDbfs
    val sessionAvgDbfs = if (isRecording || isPaused) snapshot.recordingAvgDbfs else snapshot.ambientAvgDbfs
    val hasPeak = sessionMaxDbfs > AudioMath.MIN_DBFS + 0.5f
    val hasAvg = sessionAvgDbfs > AudioMath.MIN_DBFS + 0.5f
    val peakPositiveDb = if (hasPeak) AudioMath.toPositiveDb(sessionMaxDbfs, calibrationOffset) else null

    val sessionStartEpochMs = if (isRecording || isPaused) snapshot.startEpochMs else snapshot.ambientStartEpochMs
    val sessionNowEpochMs = if (isRecording || isPaused) {
        maxOf(
            snapshot.startEpochMs + snapshot.elapsedMs,
            snapshot.rollingPoints.lastOrNull()?.timestampMs ?: snapshot.startEpochMs
        )
    } else {
        maxOf(
            snapshot.ambientNowEpochMs,
            snapshot.ambientRollingPoints.lastOrNull()?.timestampMs ?: snapshot.ambientStartEpochMs
        )
    }
    val elapsedDisplaySec = if (isRecording || isPaused) {
        (snapshot.elapsedMs / 1000L).coerceAtLeast(0L)
    } else if (snapshot.ambientStartEpochMs > 0L) {
        ((sessionNowEpochMs - snapshot.ambientStartEpochMs) / 1000L).coerceAtLeast(0L)
    } else {
        0L
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 2.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        snapshot.storageWarningMessage?.let { msg ->
            AlertBanner(text = msg, isError = true)
        }
        snapshot.interruptionMessage?.let { msg ->
            AlertBanner(text = msg, isError = false)
        }
        if (snapshot.ambientMicBusy && !isRecording && !isPaused) {
            AlertBanner(text = "麦克风暂时被其他应用占用，稍后自动恢复监测", isError = false)
        }

        // Unified Hero Card: Gauge Dial + Unified Pill + Status Strip + Primary CTA Button
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .softCard(c, cornerRadius = 22.dp)
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            NoiseGaugeDial(
                displayDb = livePositiveDb,
                hasReading = liveHasReading,
                onReferenceClick = { showRefSheet = true }
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Slim rounded status strip (light mint tint when live monitoring)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isRecording) c.dangerBg else c.mintDim.copy(alpha = if (c.isDark) 0.55f else 0.72f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    isRecording -> c.coral
                                    isPaused -> c.amber
                                    liveHasReading -> c.mint
                                    else -> c.textMuted
                                }
                            )
                    )
                    Spacer(modifier = Modifier.width(7.dp))
                    val statusText = when {
                        isRecording -> "录音中 ${AudioMath.formatDurationAlwaysHours(snapshot.elapsedMs)}"
                        isPaused -> "已暂停 ${AudioMath.formatDurationAlwaysHours(snapshot.elapsedMs)}"
                        !hasMicPermission -> "未授权麦克风"
                        liveHasReading -> "实时监测中 · 未保存"
                        else -> "准备监测..."
                    }
                    Text(
                        text = statusText,
                        fontSize = 12.sp,
                        fontWeight = if (isRecording) FontWeight.Medium else FontWeight.Normal,
                        color = if (isRecording) c.dangerText else c.textPrimary,
                        fontFamily = if (isRecording || isPaused) FontFamily.Monospace else FontFamily.SansSerif
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isRecording || hasPeak) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    if (isRecording || isPaused) onResetPeak() else onResetAmbientSession()
                                }
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = "峰值 ${if (hasPeak) AudioMath.formatDbOneDecimalWithUnit(sessionMaxDbfs, calibrationOffset) else "--"}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = c.mintBright
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "重置峰值",
                                tint = c.textMuted,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    } else if (!hasMicPermission) {
                        Text(
                            text = "去授权",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.mintBright,
                            modifier = Modifier.clickable { onRequestPermission() }
                        )
                    } else {
                        Text(
                            text = "点录音才保存",
                            fontSize = 11.sp,
                            color = c.textSecondary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Integrated Primary CTA Button inside the Hero Card
            if (isPaused) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onResumeRecording,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp),
                        shape = RoundedCornerShape(15.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = c.mint,
                            contentColor = c.onMint
                        )
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("继续录音", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = onStopRecording,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp),
                        shape = RoundedCornerShape(15.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = c.coral,
                            contentColor = Color.White
                        )
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("停止并查看", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                }
            } else {
                Button(
                    onClick = { if (isRecording) onStopRecording() else onStartRecording() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(15.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isRecording) c.coralDark else c.coral,
                        contentColor = Color.White
                    ),
                    elevation = ButtonDefaults.buttonElevation(
                        defaultElevation = if (c.isDark) 0.dp else 2.dp,
                        pressedElevation = 0.dp
                    ),
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Icon(
                        imageVector = if (isRecording) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord,
                        contentDescription = null,
                        modifier = Modifier.size(if (isRecording) 21.dp else 17.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isRecording) "停止录音并回放" else "开始录音",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Fixed-axis Rolling Loudness Curve Card (30s / 1m / 2m, default 30s)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .softCard(c, cornerRadius = 22.dp)
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("声音波动曲线", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)

                // Segmented window switcher: 30秒 | 1分钟 | 2分钟
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(c.surfaceAlt)
                        .padding(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val options = listOf(30 to "30秒", 60 to "1分钟", 120 to "2分钟")
                    options.forEach { (sec, label) ->
                        val active = curveWindowSeconds == sec
                        Text(
                            text = label,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) c.textPrimary else c.textMuted,
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(if (active) c.card else Color.Transparent)
                                .clickable { onCurveWindowChange(sec) }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Compact Session Stats Row above curve: 平均 / 最高 + 已监测/已录 + reset button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column {
                        Text("平均", fontSize = 11.sp, color = c.textMuted)
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = if (hasAvg) AudioMath.formatDbOneDecimal(sessionAvgDbfs, calibrationOffset) else "--.-",
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = c.textPrimary
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = "dB",
                                fontSize = 11.sp,
                                color = c.textMuted,
                                modifier = Modifier.padding(bottom = 2.dp)
                            )
                        }
                    }
                    Column {
                        Text("最高", fontSize = 11.sp, color = c.textMuted)
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = if (hasPeak) AudioMath.formatDbOneDecimal(sessionMaxDbfs, calibrationOffset) else "--.-",
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = if (hasPeak) c.amber else c.textMuted
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = "dB",
                                fontSize = 11.sp,
                                color = c.textMuted,
                                modifier = Modifier.padding(bottom = 2.dp)
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(bottom = 2.dp)
                ) {
                    Text(
                        text = if (isRecording || isPaused) "本次 ${elapsedDisplaySec}s" else "已监测 ${elapsedDisplaySec}s",
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = c.textSecondary
                    )
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "重置本次统计",
                        tint = c.textMuted,
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .clickable {
                                if (isRecording || isPaused) onResetPeak() else onResetAmbientSession()
                            }
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            RollingLoudnessChart(
                points = liveRollingPoints,
                events = if (isRecording || isPaused) snapshot.events else emptyList(),
                windowSeconds = curveWindowSeconds,
                sessionStartEpochMs = sessionStartEpochMs,
                currentEpochMs = sessionNowEpochMs,
                thresholdDbfs = snapshot.thresholdDbfs,
                calibrationOffset = calibrationOffset,
                showThreshold = isRecording || isPaused
            )
        }

        // Noise Events Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .softCard(c, cornerRadius = 22.dp)
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (snapshot.events.isNotEmpty()) "噪音事件（${snapshot.events.size} 次）" else "噪音事件",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.textPrimary
                )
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

            Spacer(modifier = Modifier.height(6.dp))

            if (snapshot.events.isEmpty()) {
                val hint = if (isRecording) {
                    "超过 ${AudioMath.formatDbWithUnit(snapshot.thresholdDbfs, calibrationOffset)} 的动静会自动标在这里"
                } else {
                    "点击「开始录音」后自动记录噪音时间点"
                }
                Text(
                    text = hint,
                    fontSize = 12.sp,
                    color = c.textMuted,
                    modifier = Modifier.padding(vertical = 4.dp)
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

        // Collapsed Optional Controls ("更多调节")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .softCard(c, cornerRadius = 20.dp)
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
                        text = "提示：监测模式不写文件；原始录音无损保存，停录后最高可放大 50× 回放与导出。",
                        fontSize = 11.sp,
                        color = c.textMuted
                    )
                }
            }
        }
    }

    if (showRefSheet) {
        AmbientReferenceSheet(
            currentPositiveDb = if (liveHasReading) livePositiveDb else null,
            peakPositiveDb = peakPositiveDb,
            onDismiss = { showRefSheet = false }
        )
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
            text = "峰值 ${AudioMath.formatDbOneDecimalWithUnit(event.peakDbfs, calibrationOffset)}",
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
