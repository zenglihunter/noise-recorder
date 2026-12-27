package com.noiserecorder.app.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.model.AudioDiagnostics
import com.noiserecorder.app.ui.theme.AppColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpDiagnosticsSheet(
    diagnostics: AudioDiagnostics,
    availableBytes: Long,
    totalRecordingsBytes: Long,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val bytesPerHour = diagnostics.sampleRate.toLong() * 2L * 3600L
    val estHoursLeft = if (bytesPerHour > 0) (availableBytes / bytesPerHour.toDouble()) else 0.0

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = AppColors.Card,
        contentColor = AppColors.TextPrimary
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
                text = "说明与音频诊断",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = AppColors.TextPrimary
            )

            // Diagnostics card
            SectionBox(title = "当前音频与存储诊断") {
                DiagRow("实际音频源", diagnostics.audioSourceName)
                DiagRow("UNPROCESSED 属性", if (diagnostics.unprocessedPropertySupported) "系统声明支持" else "未声明（自动回退实测）")
                DiagRow("采样率", "${diagnostics.sampleRate} Hz")
                DiagRow("声道 / 位深", diagnostics.channelLabel)
                DiagRow("降噪 (NS)", diagnostics.nsStatus)
                DiagRow("回声消除 (AEC)", diagnostics.aecStatus)
                DiagRow("自动增益 (AGC)", diagnostics.agcStatus)
                DiagRow("存储格式", diagnostics.formatSummary)
                DiagRow("录音已占空间", AudioMath.formatFileSize(totalRecordingsBytes))
                DiagRow("手机可用空间", "${AudioMath.formatFileSize(availableBytes)}（约可录 ${String.format("%.1f", estHoursLeft)} 小时）")
            }

            // Xiaomi 15 / HyperOS reliability guide
            SectionBox(title = "小米 15 / HyperOS 整夜防杀指引") {
                Text(
                    text = "1. 打开下方「应用详情」→ 省电策略 → 设为「无限制」。\n" +
                        "2. 开启「自启动」，避免夜间后台被回收。\n" +
                        "3. 在多任务卡片界面下拉锁定本应用。\n" +
                        "4. 录音已使用前台服务与每 5 分钟分段 WAV 落盘，每 2 秒同步文件头，异常中断也可自动恢复。",
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = AppColors.TextSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { openAppSettings(context) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AppColors.MintDim,
                        contentColor = AppColors.MintBright
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("打开系统应用详情（设置省电/自启动）", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }

            // Usage explanation
            SectionBox(title = "使用说明") {
                Text(
                    text = "• 负分贝（默认 dBFS）：设备数字上限为 0，数值越接近 0 表示越响，适合取证对比。\n" +
                        "• 正分贝（估算·未校准）：按 dBFS + 95 + 校准偏移（±20）换算并钳制在 25–120，仅作参考。\n" +
                        "• 切换显示模式会同步换算所有读数与曲线刻度，内部触发门限始终按 dBFS 判断。\n" +
                        "• 事件去抖：声音超过门限后 2 秒内只保留峰值最高的一条，避免清单刷屏。\n" +
                        "• 监听放大与回放放大均使用软限幅防爆音，且绝不修改原始录音文件。\n" +
                        "• 导出 WAV 位于 Music/NoiseRecorder，导出 MP4 位于相册 Movies/NoiseRecorder，可直接分享到微信。\n" +
                        "• 本应用完全离线：无网络权限、无账号、无云同步、无广告。",
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = AppColors.TextSecondary
                )
            }
        }
    }
}

@Composable
private fun SectionBox(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(AppColors.PlotBg)
            .border(1.dp, AppColors.CardBorder, RoundedCornerShape(12.dp))
            .padding(14.dp)
    ) {
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = AppColors.MintBright
        )
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            color = AppColors.CardBorder
        )
        content()
    }
}

@Composable
private fun DiagRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, fontSize = 12.sp, color = AppColors.TextMuted)
        Text(
            text = value,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = AppColors.TextPrimary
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
