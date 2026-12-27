package com.noiserecorder.app.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.model.AudioDiagnostics
import com.noiserecorder.app.model.AudioSourcePreference
import com.noiserecorder.app.ui.theme.AppTheme
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpDiagnosticsSheet(
    darkThemeEnabled: Boolean,
    audioSourcePreference: AudioSourcePreference,
    calibrationOffset: Float,
    diagnostics: AudioDiagnostics,
    availableBytes: Long,
    totalRecordingsBytes: Long,
    onDarkThemeChange: (Boolean) -> Unit,
    onAudioSourceChange: (AudioSourcePreference) -> Unit,
    onCalibrationChange: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    val c = AppTheme.colors
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val bytesPerHour = diagnostics.sampleRate.toLong() * 2L * 3600L
    val estHoursLeft = if (bytesPerHour > 0) (availableBytes / bytesPerHour.toDouble()) else 0.0

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = c.card,
        contentColor = c.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "设置与说明",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = c.textPrimary
            )

            // Appearance Theme Toggle (Light default / Dark)
            SectionBox(title = "界面外观") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ThemeOptionChip(
                        text = "浅色模式（默认）",
                        selected = !darkThemeEnabled,
                        onClick = { onDarkThemeChange(false) },
                        modifier = Modifier.weight(1f)
                    )
                    ThemeOptionChip(
                        text = "深色模式（夜间）",
                        selected = darkThemeEnabled,
                        onClick = { onDarkThemeChange(true) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Selectable Microphone Audio Source (if recordings feel too quiet!)
            SectionBox(title = "麦克风音源（下次录音生效）") {
                Text(
                    text = "如果觉得录音偏小声，可尝试切换到「高灵敏度 (MIC)」，通常硬件自带更大前置增益。",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = c.textSecondary
                )
                Spacer(modifier = Modifier.height(6.dp))
                AudioSourcePreference.entries.forEach { pref ->
                    val selected = pref == audioSourcePreference
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) c.mintDim else c.card)
                            .clickable { onAudioSourceChange(pref) }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = { onAudioSourceChange(pref) },
                            colors = RadioButtonDefaults.colors(
                                selectedColor = c.mint,
                                unselectedColor = c.textMuted
                            )
                        )
                        Column(modifier = Modifier.padding(start = 2.dp)) {
                            Text(
                                text = pref.label,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = c.textPrimary
                            )
                            Text(
                                text = pref.shortDesc,
                                fontSize = 11.sp,
                                color = c.textMuted
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                }
            }

            // Positive dB Calibration Offset
            SectionBox(title = "分贝估算校准（可选）") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "估算偏移（默认 0）",
                        fontSize = 13.sp,
                        color = c.textSecondary
                    )
                    val sign = if (calibrationOffset >= 0f) "+" else ""
                    Text(
                        text = "${sign}${calibrationOffset.roundToInt()} dB",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.mintBright
                    )
                }
                Slider(
                    value = calibrationOffset,
                    onValueChange = { onCalibrationChange(it.roundToInt().toFloat()) },
                    valueRange = AudioMath.MIN_CALIBRATION..AudioMath.MAX_CALIBRATION,
                    colors = SliderDefaults.colors(
                        thumbColor = c.mint,
                        activeTrackColor = c.mint,
                        inactiveTrackColor = c.surfaceAlt
                    ),
                    modifier = Modifier.height(28.dp)
                )
                Text(
                    text = "为什么显示「参考分贝」？手机麦克风未经专业声级计校准，数值为参考估算，同一台手机下对比噪音大小起伏很准确。",
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = c.textMuted
                )
            }

            // Xiaomi 15 / HyperOS reliability guide
            SectionBox(title = "小米 15 / HyperOS 整夜防杀设置") {
                Text(
                    text = "1. 打开下方「系统应用详情」→ 省电策略 → 设为「无限制」。\n" +
                        "2. 开启「自启动」，避免夜间后台被系统回收。\n" +
                        "3. 在多任务界面下拉锁定本应用。\n" +
                        "4. 录音每 5 分钟分段无损落盘并每 2 秒同步，异常中断也可自动恢复。",
                    fontSize = 12.sp,
                    lineHeight = 19.sp,
                    color = c.textSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { openAppSettings(context) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = c.mintDim,
                        contentColor = c.mintBright
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("打开系统应用详情", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            // Diagnostics card
            SectionBox(title = "当前音频与存储诊断") {
                DiagRow("实际音频源", diagnostics.audioSourceName)
                DiagRow("UNPROCESSED 属性", if (diagnostics.unprocessedPropertySupported) "系统声明支持" else "未声明（自动回退）")
                DiagRow("采样率", "${diagnostics.sampleRate} Hz · ${diagnostics.channelLabel}")
                DiagRow("降噪 / 回声 / 自动增益", "${diagnostics.nsStatus} / ${diagnostics.aecStatus} / ${diagnostics.agcStatus}")
                DiagRow("存储格式", diagnostics.formatSummary)
                DiagRow("已存录音大小", AudioMath.formatFileSize(totalRecordingsBytes))
                DiagRow("可用空间", "${AudioMath.formatFileSize(availableBytes)}（≈可录 ${String.format("%.1f", estHoursLeft)} 小时）")
            }

            // Brief Usage Guide
            SectionBox(title = "快速说明") {
                Text(
                    text = "• 打开即录：不用提前调任何参数，点「开始录音」即可整夜记录。\n" +
                        "• 最高 50× 放大：原始录音永远无损不改，停录后在播放页可调至 1–50× 并带有软限幅防爆音。\n" +
                        "• 动态起伏曲线：App 波形与导出 MP4 均自动拉伸底噪到峰值，微弱脚步声也能一眼看出。\n" +
                        "• 导出位置：WAV 保存至 Music/NoiseRecorder，MP4 保存至相册 Movies/NoiseRecorder。\n" +
                        "• 完全离线：无网络权限、无账号、无上传、无广告。",
                    fontSize = 12.sp,
                    lineHeight = 19.sp,
                    color = c.textSecondary
                )
            }
        }
    }
}

@Composable
private fun ThemeOptionChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = AppTheme.colors
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) c.mintDim else c.card)
            .border(
                width = 1.dp,
                color = if (selected) c.mint else c.cardBorder,
                shape = RoundedCornerShape(12.dp)
            )
            .clickable { onClick() }
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) c.mintBright else c.textSecondary
        )
    }
}

@Composable
private fun SectionBox(title: String, content: @Composable () -> Unit) {
    val c = AppTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.plotBg)
            .border(1.dp, c.cardBorder, RoundedCornerShape(14.dp))
            .padding(14.dp)
    ) {
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = c.mintBright
        )
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            color = c.cardBorder
        )
        content()
    }
}

@Composable
private fun DiagRow(label: String, value: String) {
    val c = AppTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, fontSize = 12.sp, color = c.textMuted)
        Text(
            text = value,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = c.textPrimary
        )
    }
}

private fun openAppSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}
