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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.noiserecorder.app.ui.theme.AppTheme

@Composable
fun PermissionRationaleDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = AppTheme.colors
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(c.card)
                .border(1.dp, c.cardBorder, RoundedCornerShape(20.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "授权后即可直接录音",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = c.textPrimary
            )
            PermLine("麦克风（录音）", "采集楼上环境声音，保存原始无损记录。")
            PermLine("通知", "锁屏和后台常驻显示已录时长与停止按钮。")
            PermLine("前台服务（麦克风）", "息屏、锁屏、切后台时持续录音不中断。")
            PermLine("唤醒锁", "整夜锁屏录音时防止系统休眠断录。")

            Text(
                text = "完全离线运行：不申请网络权限，无账号、无上传、无广告。",
                fontSize = 12.sp,
                color = c.mintBright
            )

            Button(
                onClick = onConfirm,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = c.mint,
                    contentColor = c.onMint
                )
            ) {
                Text("允许并开始使用", fontWeight = FontWeight.SemiBold)
            }
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("稍后再说", color = c.textMuted)
            }
        }
    }
}

@Composable
private fun PermLine(title: String, desc: String) {
    val c = AppTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(c.plotBg)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(text = title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
        Text(text = desc, fontSize = 12.sp, color = c.textSecondary)
    }
}
