package com.noiserecorder.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.ui.theme.AppTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Modern semi-circular sound level gauge dial (0–100 dB) with smooth animated needle,
 * 3-zone color arc (teal -> amber -> coral), 1-decimal positive dB readout,
 * live Chinese ambient sound description, and clickable "参考分贝 ?" badge.
 */
@Composable
fun NoiseGaugeDial(
    displayDb: Float,
    hasReading: Boolean,
    onReferenceClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = AppTheme.colors
    val targetDb = if (hasReading) displayDb.coerceIn(0f, 100f) else 0f
    val animatedDb by animateFloatAsState(
        targetValue = targetDb,
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
        label = "gaugeNeedleDb"
    )

    val density = LocalDensity.current
    val tickTextColor = c.textMuted.toArgb()
    val tickPaint = remember(density, tickTextColor) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = tickTextColor
            textSize = with(density) { 10.dp.toPx() }
            textAlign = android.graphics.Paint.Align.CENTER
        }
    }

    val activeLevel = if (hasReading) AudioMath.ambientLevelForPositiveDb(displayDb) else null
    val zoneColor = when {
        !hasReading -> c.textMuted
        displayDb < 55f -> c.mint
        displayDb < 75f -> c.amber
        else -> c.coral
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(152.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            Canvas(
                modifier = Modifier
                    .width(260.dp)
                    .height(150.dp)
            ) {
                val startAngle = 170f
                val sweepTotal = 200f
                val strokeW = 10.dp.toPx()
                val radius = (size.width / 2f) - 24.dp.toPx()
                val cx = size.width / 2f
                val cy = size.height - 16.dp.toPx()
                val arcTopLeft = Offset(cx - radius, cy - radius)
                val arcSize = Size(radius * 2f, radius * 2f)

                // Soft background track arc
                drawArc(
                    color = c.gridLine,
                    startAngle = startAngle,
                    sweepAngle = sweepTotal,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokeW, cap = StrokeCap.Round)
                )

                // Subtle 3-zone color indicator rim
                val zoneStroke = 3.5.dp.toPx()
                val rimRadius = radius + strokeW * 0.72f
                val rimTopLeft = Offset(cx - rimRadius, cy - rimRadius)
                val rimSize = Size(rimRadius * 2f, rimRadius * 2f)
                drawArc(
                    color = c.mint.copy(alpha = 0.55f),
                    startAngle = startAngle,
                    sweepAngle = sweepTotal * 0.55f,
                    useCenter = false,
                    topLeft = rimTopLeft,
                    size = rimSize,
                    style = Stroke(width = zoneStroke, cap = StrokeCap.Butt)
                )
                drawArc(
                    color = c.amber.copy(alpha = 0.65f),
                    startAngle = startAngle + sweepTotal * 0.55f,
                    sweepAngle = sweepTotal * 0.20f,
                    useCenter = false,
                    topLeft = rimTopLeft,
                    size = rimSize,
                    style = Stroke(width = zoneStroke, cap = StrokeCap.Butt)
                )
                drawArc(
                    color = c.coral.copy(alpha = 0.75f),
                    startAngle = startAngle + sweepTotal * 0.75f,
                    sweepAngle = sweepTotal * 0.25f,
                    useCenter = false,
                    topLeft = rimTopLeft,
                    size = rimSize,
                    style = Stroke(width = zoneStroke, cap = StrokeCap.Butt)
                )

                // Active value progress arc
                if (hasReading && animatedDb > 0.5f) {
                    val activeSweep = sweepTotal * (animatedDb / 100f).coerceIn(0f, 1f)
                    drawArc(
                        color = zoneColor,
                        startAngle = startAngle,
                        sweepAngle = activeSweep,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = strokeW, cap = StrokeCap.Round)
                    )
                }

                // Ticks (0..100 step 5, major step 20)
                val innerR = radius - strokeW * 0.85f
                for (dbTick in 0..100 step 5) {
                    val frac = dbTick / 100f
                    val angleDeg = startAngle + sweepTotal * frac
                    val rad = angleDeg * (PI / 180.0)
                    val isMajor = dbTick % 20 == 0
                    val tickLen = if (isMajor) 9.dp.toPx() else 5.dp.toPx()
                    val rOut = innerR
                    val rIn = innerR - tickLen
                    val x1 = cx + (cos(rad) * rOut).toFloat()
                    val y1 = cy + (sin(rad) * rOut).toFloat()
                    val x2 = cx + (cos(rad) * rIn).toFloat()
                    val y2 = cy + (sin(rad) * rIn).toFloat()
                    drawLine(
                        color = if (isMajor) c.textSecondary else c.textMuted.copy(alpha = 0.5f),
                        start = Offset(x1, y1),
                        end = Offset(x2, y2),
                        strokeWidth = if (isMajor) 1.8.dp.toPx() else 1.dp.toPx(),
                        cap = StrokeCap.Round
                    )

                    if (isMajor) {
                        val labelR = innerR - 21.dp.toPx()
                        val lx = cx + (cos(rad) * labelR).toFloat()
                        val ly = cy + (sin(rad) * labelR).toFloat() + 3.5.dp.toPx()
                        drawContext.canvas.nativeCanvas.drawText(dbTick.toString(), lx, ly, tickPaint)
                    }
                }

                // Smooth tapered needle
                val needleAngleDeg = startAngle + sweepTotal * (animatedDb / 100f).coerceIn(0f, 1f)
                val nRad = needleAngleDeg * (PI / 180.0)
                val perpRad = nRad + PI / 2.0
                val needleLen = radius - 14.dp.toPx()
                val tailLen = 14.dp.toPx()
                val baseHalfW = 3.2.dp.toPx()

                val tip = Offset(
                    cx + (cos(nRad) * needleLen).toFloat(),
                    cy + (sin(nRad) * needleLen).toFloat()
                )
                val tail = Offset(
                    cx - (cos(nRad) * tailLen).toFloat(),
                    cy - (sin(nRad) * tailLen).toFloat()
                )
                val leftBase = Offset(
                    cx + (cos(perpRad) * baseHalfW).toFloat(),
                    cy + (sin(perpRad) * baseHalfW).toFloat()
                )
                val rightBase = Offset(
                    cx - (cos(perpRad) * baseHalfW).toFloat(),
                    cy - (sin(perpRad) * baseHalfW).toFloat()
                )

                val needlePath = Path().apply {
                    moveTo(tip.x, tip.y)
                    lineTo(leftBase.x, leftBase.y)
                    lineTo(tail.x, tail.y)
                    lineTo(rightBase.x, rightBase.y)
                    close()
                }
                drawPath(needlePath, color = if (hasReading) c.coral else c.textMuted)
                drawCircle(color = c.card, radius = 6.5.dp.toPx(), center = Offset(cx, cy))
                drawCircle(color = if (hasReading) c.coral else c.textMuted, radius = 4.dp.toPx(), center = Offset(cx, cy))
            }

            // Big 1-decimal dB readout nested cleanly under the pivot
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier.padding(bottom = 2.dp)
            ) {
                Text(
                    text = if (hasReading) String.format(java.util.Locale.US, "%.1f", displayDb) else "--.-",
                    fontSize = 40.sp,
                    fontWeight = FontWeight.Bold,
                    color = c.textPrimary,
                    style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                    letterSpacing = (-1).sp
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = "dB",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = c.textSecondary,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }
        }

        // Live Chinese ambient description (e.g. "40 dB：安静室内") + clickable "参考分贝 ?" pill
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = activeLevel?.displayLine ?: "正在等待麦克风读数...",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (activeLevel != null) zoneColor else c.textMuted
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(c.surfaceAlt)
                    .clickable { onReferenceClick() }
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "参考分贝",
                    fontSize = 11.sp,
                    color = c.textSecondary
                )
                Spacer(modifier = Modifier.width(3.dp))
                Icon(
                    imageVector = Icons.Rounded.HelpOutline,
                    contentDescription = "查看分贝环境音对照表",
                    tint = c.textSecondary,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}

/**
 * Lightweight Bottom Sheet showing the Chinese ambient sound reference table (10 dB ~ 100+ dB),
 * highlighting whichever tier matches the current live reading (or peak).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AmbientReferenceSheet(
    currentPositiveDb: Float?,
    peakPositiveDb: Float?,
    onDismiss: () -> Unit
) {
    val c = AppTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val currentTier = currentPositiveDb?.let { AudioMath.ambientLevelForPositiveDb(it).tierDb }
    val peakTier = peakPositiveDb?.let { AudioMath.ambientLevelForPositiveDb(it).tierDb }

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
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "分贝与常见环境音对照表",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = c.textPrimary
            )
            Text(
                text = "手机麦克风未经专业声级计校准，数值为参考值，在同一台手机上对比「安静 vs 噪音起伏」非常准确。",
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = c.textSecondary
            )
            Spacer(modifier = Modifier.height(4.dp))

            AudioMath.AMBIENT_LEVELS.forEach { level ->
                val isCurrent = currentTier == level.tierDb
                val isPeak = peakTier == level.tierDb
                val barColor: Color = when {
                    level.tierDb < 50 -> c.mint
                    level.tierDb < 75 -> c.amber
                    else -> c.coral
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isCurrent) c.mintDim else c.plotBg)
                        .border(
                            width = if (isCurrent) 1.2.dp else 1.dp,
                            color = if (isCurrent) c.mint else c.cardBorder,
                            shape = RoundedCornerShape(12.dp)
                        )
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(barColor)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (level.tierDb >= 100) "100+ dB" else "${level.tierDb} dB",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = barColor,
                        modifier = Modifier.width(62.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = level.label,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.textPrimary
                        )
                        Text(
                            text = level.examples,
                            fontSize = 11.sp,
                            color = c.textMuted
                        )
                    }
                    if (isCurrent) {
                        TagChip(text = "当前", fg = c.mintBright, bg = c.card)
                    } else if (isPeak) {
                        TagChip(text = "峰值", fg = c.orangeFg, bg = c.orangeBg)
                    }
                }
            }
        }
    }
}

@Composable
private fun TagChip(text: String, fg: Color, bg: Color) {
    Text(
        text = text,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        color = fg,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}
