package com.noiserecorder.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.noiserecorder.app.ui.theme.AppColors

@Composable
fun PermissionRationaleDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(AppColors.Card)
                .border(1.dp, AppColors.CardBorder, RoundedCornerShape(18.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "权限用途说明（完全离线）",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = AppColors.TextPrimary
            )
            PermLine("麦克风（录音）", "原始采集环境声音，用于保存噪音取证录音。")
            PermLine("通知", "锁屏和后台常驻显示已录时长、峰值与停止按钮。")
            PermLine("前台服务（麦克风）", "息屏、锁屏、切后台时持续录音不被中断。")
            PermLine("唤醒锁", "整夜锁屏录音时防止 CPU 休眠导致断录。")

            Text(
                text = "本应用不申请网络权限，无账号、无上传、无广告。",
                fontSize = 12.sp,
                color = AppColors.MintBright
            )

            Button(
                onClick = onConfirm,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AppColors.Mint,
                    contentColor = Color(0xFF061611)
                )
            ) {
                Text("授予必需权限", fontWeight = FontWeight.SemiBold)
            }
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("稍后再说", color = AppColors.TextMuted)
            }
        }
    }
}

@Composable
private fun PermLine(title: String, desc: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(AppColors.PlotBg)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(text = title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AppColors.TextPrimary)
        Text(text = desc, fontSize = 12.sp, color = AppColors.TextSecondary)
    }
}
