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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.noiserecorder.app.audio.AudioMath
import com.noiserecorder.app.model.NoiseEvent
import com.noiserecorder.app.model.RollingPoint
import com.noiserecorder.app.ui.theme.AppTheme
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Dynamic auto-scaled rolling ~1-minute loudness history curve for the Recording screen.
 * Auto-adapts vertical axis to ambient noise floor -> peak so even quiet upstairs footsteps
 * form tall, unmistakable spikes. Displays positive estimated dB only.
 */
@Composable
fun RollingLoudnessChart(
    points: List<RollingPoint>,
    events: List<NoiseEvent>,
    thresholdDbfs: Float,
    calibrationOffset: Float,
    showThreshold: Boolean = true,
    modifier: Modifier = Modifier
) {
    val c = AppTheme.colors
    val windowMs = 60_000L
    val density = LocalDensity.current

    val labelColorArgb = c.textMuted.toArgb()
    val thrLabelColorArgb = c.orange.toArgb()

    val labelPaint = remember(density, labelColorArgb) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = labelColorArgb
            textSize = with(density) { 10.dp.toPx() }
        }
    }
    val thrLabelPaint = remember(density, thrLabelColorArgb) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = thrLabelColorArgb
            textSize = with(density) { 10.dp.toPx() }
            isFakeBoldText = true
        }
    }

    val dynamicWindow = remember(points, thresholdDbfs) {
        AudioMath.computeDynamicRollingWindow(
            dbfsValues = points.map { it.peakDbfs },
            thresholdDbfs = thresholdDbfs
        )
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(176.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (c.isDark) c.plotBg else c.card)
    ) {
        val leftPad = 32.dp.toPx()
        val rightPad = 10.dp.toPx()
        val topPad = 14.dp.toPx()
        val bottomPad = 24.dp.toPx()
        val plotW = (size.width - leftPad - rightPad).coerceAtLeast(1f)
        val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)

        val minDb = dynamicWindow.minDbfs
        val maxDb = dynamicWindow.maxDbfs
        val span = (maxDb - minDb).coerceAtLeast(1f)

        fun dbToY(dbfs: Float): Float {
            val norm = ((dbfs.coerceIn(minDb, maxDb) - minDb) / span).coerceIn(0f, 1f)
            return topPad + plotH * (1f - norm)
        }

        // Dynamic Y-axis ticks (subtle dashed horizontal gridlines)
        val dashGrid = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
        val tickFractions = listOf(0.85f, 0.5f, 0.15f)
        tickFractions.forEach { frac ->
            val tickDbfs = minDb + span * frac
            val y = dbToY(tickDbfs)
            drawLine(
                color = c.gridLine,
                start = Offset(leftPad, y),
                end = Offset(size.width - rightPad, y),
                strokeWidth = 1.dp.toPx(),
                pathEffect = dashGrid
            )
            val txt = AudioMath.formatDbNumber(tickDbfs, calibrationOffset)
            drawContext.canvas.nativeCanvas.drawText(txt, 4.dp.toPx(), y + 3.5.dp.toPx(), labelPaint)
        }

        // Clean X-axis time labels: -60s, -40s, -20s, 0s
        val xTickLabels = listOf(0f to "-60s", 0.333f to "-40s", 0.667f to "-20s", 1f to "0s")
        val xLabelY = size.height - 6.dp.toPx()
        xTickLabels.forEach { (frac, txt) ->
            val w = labelPaint.measureText(txt)
            val rawX = leftPad + plotW * frac - w / 2f
            val clampedX = rawX.coerceIn(leftPad, size.width - rightPad - w)
            drawContext.canvas.nativeCanvas.drawText(txt, clampedX, xLabelY, labelPaint)
        }

        val endTimeMs = points.lastOrNull()?.timestampMs ?: System.currentTimeMillis()
        val startTimeMs = endTimeMs - windowMs

        // Peak-preserving smooth cubic Bézier curve + soft vertical gradient fill
        if (points.size >= 2) {
            val cols = 90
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

            val curvePts = ArrayList<Offset>(cols)
            for (col in 0 until cols) {
                if (colMax[col].isNaN()) continue
                val x = leftPad + (col.toFloat() / (cols - 1)) * plotW
                val y = dbToY(colMax[col])
                curvePts.add(Offset(x, y))
            }

            if (curvePts.isNotEmpty()) {
                val linePath = Path()
                val fillPath = Path()
                val baseY = topPad + plotH

                linePath.moveTo(curvePts[0].x, curvePts[0].y)
                fillPath.moveTo(curvePts[0].x, baseY)
                fillPath.lineTo(curvePts[0].x, curvePts[0].y)

                for (i in 1 until curvePts.size) {
                    val prev = curvePts[i - 1]
                    val curr = curvePts[i]
                    val midX = (prev.x + curr.x) / 2f
                    linePath.cubicTo(midX, prev.y, midX, curr.y, curr.x, curr.y)
                    fillPath.cubicTo(midX, prev.y, midX, curr.y, curr.x, curr.y)
                }

                fillPath.lineTo(curvePts.last().x, baseY)
                fillPath.close()

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            c.mint.copy(alpha = if (c.isDark) 0.30f else 0.22f),
                            c.mint.copy(alpha = 0.0f)
                        ),
                        startY = topPad,
                        endY = baseY
                    )
                )
                drawPath(
                    path = linePath,
                    color = c.mint,
                    style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }

        // Orange dashed threshold line (shown only during active recording / paused session)
        if (showThreshold) {
            val thrY = dbToY(thresholdDbfs)
            drawLine(
                color = c.amber,
                start = Offset(leftPad, thrY),
                end = Offset(size.width - rightPad, thrY),
                strokeWidth = 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
            )
            val thrText = "门限 ${AudioMath.formatDbWithUnit(thresholdDbfs, calibrationOffset)}"
            val thrTextW = thrLabelPaint.measureText(thrText)
            val pillX = leftPad + 6.dp.toPx()
            val pillBaselineY = (thrY - 6.dp.toPx()).coerceAtLeast(topPad + 11.dp.toPx())
            drawRoundRect(
                color = c.plotBg.copy(alpha = 0.92f),
                topLeft = Offset(pillX - 4.dp.toPx(), pillBaselineY - 11.dp.toPx()),
                size = Size(thrTextW + 8.dp.toPx(), 14.dp.toPx()),
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
            )
            drawContext.canvas.nativeCanvas.drawText(
                thrText,
                pillX,
                pillBaselineY,
                thrLabelPaint
            )
        }

        // Orange triangle event markers above spikes
        val triSize = 5.dp.toPx()
        events.forEach { ev ->
            val rel = (ev.epochMs - startTimeMs).toFloat() / windowMs.toFloat()
            if (rel in 0f..1f) {
                val x = leftPad + rel * plotW
                val y = (dbToY(ev.peakDbfs) - 4.dp.toPx()).coerceIn(topPad + triSize, size.height - bottomPad)
                val tri = Path().apply {
                    moveTo(x, y)
                    lineTo(x - triSize, y - triSize * 1.4f)
                    lineTo(x + triSize, y - triSize * 1.4f)
                    close()
                }
                drawPath(tri, color = c.orange)
            }
        }
    }
}

/**
 * Dynamic auto-scaled full-recording waveform for Playback / Edit screen.
 * Uses dB-domain floor-to-peak normalization so quiet footsteps jump clearly off the baseline,
 * plus an overlaid peak envelope line and draggable playhead / trim selection handles.
 */
@Composable
fun InteractiveWaveformView(
    peaks: FloatArray,
    durationMs: Long,
    positionMs: Long,
    events: List<NoiseEvent>,
    selectionStartMs: Long?,
    selectionEndMs: Long?,
    onSeek: (Long) -> Unit,
    onSelectionChange: (Long, Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = AppTheme.colors
    val safeDuration = durationMs.coerceAtLeast(1L)
    val hasSelection = selectionStartMs != null && selectionEndMs != null && selectionEndMs > selectionStartMs
    var dragTarget by remember { mutableStateOf(0) } // 0=none, 1=leftHandle, 2=rightHandle, 3=playhead

    val dynamicWindow = remember(peaks) {
        AudioMath.computeDynamicDbWindowFromPeaks(peaks)
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(160.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(c.plotBg)
            .border(1.dp, c.cardBorder, RoundedCornerShape(12.dp))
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
        val topPad = 22.dp.toPx()
        val bottomPad = 14.dp.toPx()
        val waveW = (size.width - padX * 2f).coerceAtLeast(1f)
        val waveH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
        val centerY = topPad + waveH / 2f
        val maxHalfH = waveH * 0.45f

        // Selection shaded window
        if (hasSelection) {
            val lx = padX + (selectionStartMs!!.toFloat() / safeDuration) * waveW
            val rx = padX + (selectionEndMs!!.toFloat() / safeDuration) * waveW
            drawRect(
                color = c.mint.copy(alpha = 0.14f),
                topLeft = Offset(lx, 0f),
                size = Size((rx - lx).coerceAtLeast(2f), size.height)
            )
        }

        // Center baseline
        drawLine(
            color = c.gridLine,
            start = Offset(padX, centerY),
            end = Offset(size.width - padX, centerY),
            strokeWidth = 1.dp.toPx()
        )

        val playX = padX + (positionMs.toFloat() / safeDuration).coerceIn(0f, 1f) * waveW

        if (peaks.isNotEmpty()) {
            val bars = 128
            val barStep = waveW / bars
            val strokeW = (barStep * 0.60f).coerceIn(1.8.dp.toPx(), 4.2.dp.toPx())
            val envPath = Path()

            for (i in 0 until bars) {
                val pStart = (i * peaks.size) / bars
                val pEnd = max(pStart + 1, ((i + 1) * peaks.size) / bars).coerceAtMost(peaks.size)
                var maxP = 0f
                for (k in pStart until pEnd) {
                    if (peaks[k] > maxP) maxP = peaks[k]
                }
                val normH = AudioMath.normalizePeakForDisplay(maxP, dynamicWindow)
                val halfH = max(2.dp.toPx(), normH * maxHalfH)
                val x = padX + (i + 0.5f) * barStep

                val inSelection = !hasSelection || (
                    x >= padX + (selectionStartMs!!.toFloat() / safeDuration) * waveW &&
                        x <= padX + (selectionEndMs!!.toFloat() / safeDuration) * waveW
                    )
                val barColor = when {
                    x <= playX && inSelection -> c.mint
                    x <= playX -> c.mint.copy(alpha = 0.4f)
                    inSelection -> c.waveUnplayed
                    else -> c.waveUnplayed.copy(alpha = 0.45f)
                }
                drawLine(
                    color = barColor,
                    start = Offset(x, centerY - halfH),
                    end = Offset(x, centerY + halfH),
                    strokeWidth = strokeW,
                    cap = StrokeCap.Round
                )

                if (i == 0) envPath.moveTo(x, centerY - halfH) else envPath.lineTo(x, centerY - halfH)
            }

            // Crisp top envelope curve so quiet->loud fluctuations read clearly at a glance
            drawPath(
                path = envPath,
                color = c.mintBright.copy(alpha = if (c.isDark) 0.72f else 0.55f),
                style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }

        // Orange triangle event markers along top edge
        val triSize = 4.8.dp.toPx()
        events.forEach { ev ->
            val ratio = (ev.offsetMs.toFloat() / safeDuration).coerceIn(0f, 1f)
            val ex = padX + ratio * waveW
            val tri = Path().apply {
                moveTo(ex, topPad - 3.dp.toPx())
                lineTo(ex - triSize, topPad - 3.dp.toPx() - triSize * 1.55f)
                lineTo(ex + triSize, topPad - 3.dp.toPx() - triSize * 1.55f)
                close()
            }
            drawPath(tri, color = c.orange)
        }

        // Trim handles
        if (hasSelection) {
            val lx = padX + (selectionStartMs!!.toFloat() / safeDuration) * waveW
            val rx = padX + (selectionEndMs!!.toFloat() / safeDuration) * waveW
            drawLine(c.amber, Offset(lx, 0f), Offset(lx, size.height), strokeWidth = 2.dp.toPx())
            drawLine(c.amber, Offset(rx, 0f), Offset(rx, size.height), strokeWidth = 2.dp.toPx())
            drawRoundRect(
                color = c.amber,
                topLeft = Offset(lx - 5.dp.toPx(), size.height / 2f - 18.dp.toPx()),
                size = Size(10.dp.toPx(), 36.dp.toPx()),
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
            )
            drawRoundRect(
                color = c.amber,
                topLeft = Offset(rx - 5.dp.toPx(), size.height / 2f - 18.dp.toPx()),
                size = Size(10.dp.toPx(), 36.dp.toPx()),
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
            )
        }

        // Playhead line
        drawLine(
            color = c.playheadColor,
            start = Offset(playX, 0f),
            end = Offset(playX, size.height),
            strokeWidth = 2.dp.toPx()
        )
        drawCircle(
            color = c.mint,
            radius = 4.5.dp.toPx(),
            center = Offset(playX, 5.dp.toPx())
        )
    }
}
