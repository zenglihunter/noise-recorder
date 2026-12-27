package com.noiserecorder.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.model.DbDisplayMode
import com.noiserecorder.app.model.NoiseEvent
import com.noiserecorder.app.model.RollingPoint
import com.noiserecorder.app.ui.theme.AppColors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Rolling ~3-minute loudness history curve for the Recording screen.
 * Strictly NO real-time oscillating waveform on top — only this scrolling loudness curve
 * where footsteps appear as sharp spikes with orange triangle event markers.
 */
@Composable
fun RollingLoudnessChart(
    points: List<RollingPoint>,
    events: List<NoiseEvent>,
    thresholdDbfs: Float,
    dbMode: DbDisplayMode,
    calibrationOffset: Float,
    modifier: Modifier = Modifier
) {
    val windowMs = 180_000L
    val minDb = -80f
    val maxDb = 0f
    val density = LocalDensity.current

    val labelPaint = remember(density) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#6B7280")
            textSize = with(density) { 10.dp.toPx() }
        }
    }
    val thrLabelPaint = remember(density) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#FB923C")
            textSize = with(density) { 10.dp.toPx() }
            isFakeBoldText = true
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(176.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(AppColors.PlotBg)
            .border(1.dp, AppColors.CardBorder, RoundedCornerShape(10.dp))
    ) {
        val leftPad = 36.dp.toPx()
        val rightPad = 8.dp.toPx()
        val topPad = 14.dp.toPx()
        val bottomPad = 10.dp.toPx()
        val plotW = (size.width - leftPad - rightPad).coerceAtLeast(1f)
        val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)

        fun dbToY(dbfs: Float): Float {
            val norm = ((dbfs.coerceIn(minDb, maxDb) - minDb) / (maxDb - minDb)).coerceIn(0f, 1f)
            return topPad + plotH * (1f - norm)
        }

        // Grid ticks (-20, -40, -60 dBFS, converted dynamically in positive mode!)
        val tickValues = listOf(-20f, -40f, -60f)
        tickValues.forEach { tickDbfs ->
            val y = dbToY(tickDbfs)
            drawLine(
                color = AppColors.GridLine,
                start = Offset(leftPad, y),
                end = Offset(size.width - rightPad, y),
                strokeWidth = 1.dp.toPx()
            )
            val txt = AudioMath.formatDbNumber(tickDbfs, dbMode, calibrationOffset)
            drawContext.canvas.nativeCanvas.drawText(txt, 8.dp.toPx(), y + 4.dp.toPx(), labelPaint)
        }

        val endTimeMs = points.lastOrNull()?.timestampMs ?: System.currentTimeMillis()
        val startTimeMs = endTimeMs - windowMs

        // Rolling loudness curve (mint green area + crisp peak line)
        if (points.size >= 2) {
            val linePath = Path()
            val fillPath = Path()
            var firstX = leftPad
            var started = false

            // Bucket down to pixels using MAX peak so narrow footstep spikes are never averaged away
            val cols = plotW.roundToInt().coerceIn(60, 400)
            val colMax = FloatArray(cols) { Float.NaN }

            points.forEach { pt ->
                val rel = (pt.timestampMs - startTimeMs).toFloat() / windowMs.toFloat()
                if (rel in 0f..1f) {
                    val col = (rel * (cols - 1)).roundToInt().coerceIn(0, cols - 1)
                    if (colMax[col].isNaN() || pt.peakDbfs > colMax[col]) {
                        colMax[col] = pt.peakDbfs
                    }
                }
            }

            var lastX = leftPad
            for (c in 0 until cols) {
                if (colMax[c].isNaN()) continue
                val x = leftPad + (c.toFloat() / (cols - 1)) * plotW
                val y = dbToY(colMax[c])
                if (!started) {
                    firstX = x
                    linePath.moveTo(x, y)
                    fillPath.moveTo(x, topPad + plotH)
                    fillPath.lineTo(x, y)
                    started = true
                } else {
                    linePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
                lastX = x
            }

            if (started) {
                fillPath.lineTo(lastX, topPad + plotH)
                fillPath.lineTo(firstX, topPad + plotH)
                fillPath.close()
                drawPath(fillPath, color = AppColors.MintBright.copy(alpha = 0.16f))
                drawPath(
                    linePath,
                    color = AppColors.MintBright,
                    style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }

        // Orange dashed threshold line
        val thrY = dbToY(thresholdDbfs)
        drawLine(
            color = AppColors.Amber,
            start = Offset(leftPad, thrY),
            end = Offset(size.width - rightPad, thrY),
            strokeWidth = 1.4.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
        )
        val thrText = "门限 ${AudioMath.formatDbWithUnit(thresholdDbfs, dbMode, calibrationOffset)}"
        val thrTextW = thrLabelPaint.measureText(thrText)
        drawContext.canvas.nativeCanvas.drawText(
            thrText,
            (size.width - rightPad - thrTextW - 4.dp.toPx()).coerceAtLeast(leftPad + 4.dp.toPx()),
            (thrY - 5.dp.toPx()).coerceAtLeast(topPad + 10.dp.toPx()),
            thrLabelPaint
        )

        // Orange triangle event markers inside the 3-min window
        val triSize = 5.dp.toPx()
        events.forEach { ev ->
            val rel = (ev.epochMs - startTimeMs).toFloat() / windowMs.toFloat()
            if (rel in 0f..1f) {
                val x = leftPad + rel * plotW
                val y = (dbToY(ev.peakDbfs) - 3.dp.toPx()).coerceIn(topPad + triSize, size.height - bottomPad)
                val tri = Path().apply {
                    moveTo(x, y)
                    lineTo(x - triSize, y - triSize * 1.4f)
                    lineTo(x + triSize, y - triSize * 1.4f)
                    close()
                }
                drawPath(tri, color = AppColors.Orange)
            }
        }
    }
}

/**
 * Interactive full-recording waveform for Playback / Edit screen with:
 * - Instant max-pooled peak bars (works smoothly for 8-hour recordings)
 * - Orange triangle event markers
 * - Tap to seek, horizontal drag to scrub playhead OR drag trim selection handles
 */
@Composable
fun InteractiveWaveformView(
    peaks: FloatArray,
    durationMs: Long,
    positionMs: Long,
    events: List<NoiseEvent>,
    gain: Float,
    selectionStartMs: Long?,
    selectionEndMs: Long?,
    onSeek: (Long) -> Unit,
    onSelectionChange: (Long, Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeDuration = durationMs.coerceAtLeast(1L)
    val hasSelection = selectionStartMs != null && selectionEndMs != null && selectionEndMs > selectionStartMs
    var dragTarget by remember { mutableStateOf(0) } // 0=none, 1=leftHandle, 2=rightHandle, 3=playhead

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(144.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(AppColors.PlotBg)
            .border(1.dp, AppColors.CardBorder, RoundedCornerShape(10.dp))
            .pointerInput(safeDuration, selectionStartMs, selectionEndMs) {
                detectTapGestures { offset ->
                    val pad = 10.dp.toPx()
                    val w = (size.width - pad * 2f).coerceAtLeast(1f)
                    val ratio = ((offset.x - pad) / w).coerceIn(0f, 1f)
                    onSeek((ratio * safeDuration).toLong())
                }
            }
            .pointerInput(safeDuration, selectionStartMs, selectionEndMs) {
                detectHorizontalDragGestures(
                    onDragStart = { startOffset ->
                        val pad = 10.dp.toPx()
                        val w = (size.width - pad * 2f).coerceAtLeast(1f)
                        val touchSlop = 22.dp.toPx()
                        if (selectionStartMs != null && selectionEndMs != null && selectionEndMs > selectionStartMs) {
                            val lx = pad + (selectionStartMs.toFloat() / safeDuration) * w
                            val rx = pad + (selectionEndMs.toFloat() / safeDuration) * w
                            dragTarget = when {
                                abs(startOffset.x - lx) <= touchSlop && abs(startOffset.x - lx) <= abs(startOffset.x - rx) -> 1
                                abs(startOffset.x - rx) <= touchSlop -> 2
                                else -> 3
                            }
                        } else {
                            dragTarget = 3
                        }
                        if (dragTarget == 3) {
                            val ratio = ((startOffset.x - pad) / w).coerceIn(0f, 1f)
                            onSeek((ratio * safeDuration).toLong())
                        }
                    },
                    onDragEnd = { dragTarget = 0 },
                    onDragCancel = { dragTarget = 0 },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val pad = 10.dp.toPx()
                        val w = (size.width - pad * 2f).coerceAtLeast(1f)
                        val ratio = ((change.position.x - pad) / w).coerceIn(0f, 1f)
                        val targetMs = (ratio * safeDuration).toLong()
                        val minSpan = minOf(500L, safeDuration)
                        when (dragTarget) {
                            1 -> {
                                val curEnd = selectionEndMs ?: safeDuration
                                onSelectionChange(targetMs.coerceIn(0L, (curEnd - minSpan).coerceAtLeast(0L)), curEnd)
                            }
                            2 -> {
                                val curStart = selectionStartMs ?: 0L
                                onSelectionChange(curStart, targetMs.coerceIn((curStart + minSpan).coerceAtMost(safeDuration), safeDuration))
                            }
                            else -> onSeek(targetMs)
                        }
                    }
                )
            }
    ) {
        val padX = 10.dp.toPx()
        val topPad = 20.dp.toPx()
        val bottomPad = 14.dp.toPx()
        val waveW = (size.width - padX * 2f).coerceAtLeast(1f)
        val waveH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
        val centerY = topPad + waveH / 2f
        val maxHalfH = waveH * 0.44f

        // Selection shaded window
        if (hasSelection) {
            val lx = padX + (selectionStartMs!!.toFloat() / safeDuration) * waveW
            val rx = padX + (selectionEndMs!!.toFloat() / safeDuration) * waveW
            drawRect(
                color = AppColors.Mint.copy(alpha = 0.14f),
                topLeft = Offset(lx, 0f),
                size = Size((rx - lx).coerceAtLeast(2f), size.height)
            )
        }

        // Subtle center baseline
        drawLine(
            color = AppColors.GridLine,
            start = Offset(padX, centerY),
            end = Offset(size.width - padX, centerY),
            strokeWidth = 1.dp.toPx()
        )

        // Gain visual scaling so user immediately sees faint footsteps rise with amplification
        val visualScale = if (gain <= 1.05f) 1f else (1f + (gain - 1f) * 0.16f).coerceAtMost(3.5f)
        val playX = padX + (positionMs.toFloat() / safeDuration).coerceIn(0f, 1f) * waveW

        if (peaks.isNotEmpty()) {
            val bars = 140
            val barStep = waveW / bars
            val strokeW = (barStep * 0.62f).coerceIn(1.5.dp.toPx(), 4.dp.toPx())
            for (i in 0 until bars) {
                val pStart = (i * peaks.size) / bars
                val pEnd = max(pStart + 1, ((i + 1) * peaks.size) / bars).coerceAtMost(peaks.size)
                var maxP = 0f
                for (k in pStart until pEnd) {
                    if (peaks[k] > maxP) maxP = peaks[k]
                }
                val scaled = AudioMath.softLimit(maxP * visualScale).coerceIn(0f, 1f)
                val halfH = max(1.5.dp.toPx(), scaled * maxHalfH)
                val x = padX + (i + 0.5f) * barStep
                val inSelection = !hasSelection || (
                    x >= padX + (selectionStartMs!!.toFloat() / safeDuration) * waveW &&
                        x <= padX + (selectionEndMs!!.toFloat() / safeDuration) * waveW
                    )
                val barColor = when {
                    x <= playX && inSelection -> AppColors.MintBright
                    x <= playX -> AppColors.Mint.copy(alpha = 0.5f)
                    inSelection -> AppColors.WaveUnplayed.copy(alpha = 0.95f)
                    else -> AppColors.WaveUnplayed.copy(alpha = 0.4f)
                }
                drawLine(
                    color = barColor,
                    start = Offset(x, centerY - halfH),
                    end = Offset(x, centerY + halfH),
                    strokeWidth = strokeW,
                    cap = StrokeCap.Round
                )
            }
        }

        // Orange triangle event markers along top edge
        val triSize = 4.5.dp.toPx()
        events.forEach { ev ->
            val ratio = (ev.offsetMs.toFloat() / safeDuration).coerceIn(0f, 1f)
            val ex = padX + ratio * waveW
            val tri = Path().apply {
                moveTo(ex, topPad - 2.dp.toPx())
                lineTo(ex - triSize, topPad - 2.dp.toPx() - triSize * 1.6f)
                lineTo(ex + triSize, topPad - 2.dp.toPx() - triSize * 1.6f)
                close()
            }
            drawPath(tri, color = AppColors.Orange)
        }

        // Trim handles
        if (hasSelection) {
            val lx = padX + (selectionStartMs!!.toFloat() / safeDuration) * waveW
            val rx = padX + (selectionEndMs!!.toFloat() / safeDuration) * waveW
            drawLine(AppColors.Amber, Offset(lx, 0f), Offset(lx, size.height), strokeWidth = 2.dp.toPx())
            drawLine(AppColors.Amber, Offset(rx, 0f), Offset(rx, size.height), strokeWidth = 2.dp.toPx())
            drawRoundRect(
                color = AppColors.Amber,
                topLeft = Offset(lx - 5.dp.toPx(), size.height / 2f - 18.dp.toPx()),
                size = Size(10.dp.toPx(), 36.dp.toPx()),
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
            )
            drawRoundRect(
                color = AppColors.Amber,
                topLeft = Offset(rx - 5.dp.toPx(), size.height / 2f - 18.dp.toPx()),
                size = Size(10.dp.toPx(), 36.dp.toPx()),
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
            )
        }

        // Playhead line
        drawLine(
            color = Color.White,
            start = Offset(playX, 0f),
            end = Offset(playX, size.height),
            strokeWidth = 1.8.dp.toPx()
        )
        drawCircle(
            color = AppColors.MintBright,
            radius = 4.dp.toPx(),
            center = Offset(playX, 5.dp.toPx())
        )
    }
}
