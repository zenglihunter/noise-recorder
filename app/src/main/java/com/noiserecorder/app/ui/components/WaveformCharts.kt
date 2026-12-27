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
 * Fixed-axis rolling loudness history chart matching the approved curve demo:
 * - Fixed Y-axis 0–100 dB (ticks: 0, 20, 40, 60, 80, 100) so past curve heights NEVER shift or rescale
 * - Selectable window (30s / 60s / 120s), default 30s
 * - While elapsed <= window: plots [0, window] so data fills left (0s) -> right
 * - Once elapsed > window: smoothly scrolls left with advancing X-axis ticks
 * - Subtle horizontal & vertical gridlines, vertical gradient fill, and live head dot (coral >= 65 dB)
 */
@Composable
fun RollingLoudnessChart(
    points: List<RollingPoint>,
    events: List<NoiseEvent>,
    windowSeconds: Int,
    sessionStartEpochMs: Long,
    currentEpochMs: Long,
    thresholdDbfs: Float,
    calibrationOffset: Float,
    showThreshold: Boolean = true,
    modifier: Modifier = Modifier
) {
    val c = AppTheme.colors
    val density = LocalDensity.current
    val safeWindowSec = when (windowSeconds) {
        30, 60, 120 -> windowSeconds.toFloat()
        else -> 30f
    }

    val labelColorArgb = c.textMuted.toArgb()
    val thrLabelColorArgb = c.orange.toArgb()

    val labelPaint = remember(density, labelColorArgb) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = labelColorArgb
            textSize = with(density) { 10.5.dp.toPx() }
            typeface = android.graphics.Typeface.MONOSPACE
        }
    }
    val thrLabelPaint = remember(density, thrLabelColorArgb) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = thrLabelColorArgb
            textSize = with(density) { 10.dp.toPx() }
            isFakeBoldText = true
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(190.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (c.isDark) c.plotBg else c.card)
    ) {
        val leftPad = 32.dp.toPx()
        val rightPad = 12.dp.toPx()
        val topPad = 12.dp.toPx()
        val bottomPad = 24.dp.toPx()
        val plotW = (size.width - leftPad - rightPad).coerceAtLeast(1f)
        val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
        val baseY = topPad + plotH

        val minPosDb = 0f
        val maxPosDb = 100f
        val dbSpan = maxPosDb - minPosDb

        fun posDbToY(posDb: Float): Float {
            val norm = ((posDb.coerceIn(minPosDb, maxPosDb) - minPosDb) / dbSpan).coerceIn(0f, 1f)
            return topPad + plotH * (1f - norm)
        }

        // Fixed X-axis window in seconds since current session start
        val elapsedSec = if (sessionStartEpochMs > 0L) {
            val effectiveNow = max(currentEpochMs, points.lastOrNull()?.timestampMs ?: sessionStartEpochMs)
            ((effectiveNow - sessionStartEpochMs) / 1000f).coerceAtLeast(0f)
        } else {
            0f
        }
        val tStart = if (elapsedSec <= safeWindowSec) 0f else elapsedSec - safeWindowSec
        val tEnd = tStart + safeWindowSec

        fun secToX(tSec: Float): Float {
            return leftPad + ((tSec - tStart) / safeWindowSec).coerceIn(0f, 1f) * plotW
        }

        // Fixed Y-axis gridlines & labels: 0, 20, 40, 60, 80, 100
        val yTicks = intArrayOf(0, 20, 40, 60, 80, 100)
        val gridStroke = 1.dp.toPx()
        yTicks.forEach { yVal ->
            val y = posDbToY(yVal.toFloat())
            drawLine(
                color = c.gridLine,
                start = Offset(leftPad, y),
                end = Offset(leftPad + plotW, y),
                strokeWidth = gridStroke
            )
            val txt = yVal.toString()
            val tw = labelPaint.measureText(txt)
            drawContext.canvas.nativeCanvas.drawText(
                txt,
                (leftPad - 6.dp.toPx() - tw).coerceAtLeast(0f),
                y + 3.5.dp.toPx(),
                labelPaint
            )
        }

        // Vertical gridlines & advancing X-axis time ticks (3 evenly spaced intervals)
        val tickCount = 3
        val xLabelY = size.height - 6.dp.toPx()
        for (i in 0..tickCount) {
            val tv = tStart + (safeWindowSec * i) / tickCount
            val px = leftPad + (plotW * i) / tickCount
            drawLine(
                color = c.gridLine,
                start = Offset(px, topPad),
                end = Offset(px, baseY),
                strokeWidth = gridStroke
            )
            val label = "${tv.roundToInt()}s"
            val tw = labelPaint.measureText(label)
            val tx = when (i) {
                0 -> px
                tickCount -> px - tw
                else -> (px - tw / 2f).coerceIn(leftPad, leftPad + plotW - tw)
            }
            drawContext.canvas.nativeCanvas.drawText(label, tx, xLabelY, labelPaint)
        }

        // Filter visible points in [tStart, tEnd] without distorting past coordinates
        if (sessionStartEpochMs > 0L && points.isNotEmpty()) {
            val visPts = ArrayList<Pair<Offset, Float>>(points.size)
            for (pt in points) {
                val tSec = (pt.timestampMs - sessionStartEpochMs) / 1000f
                if (tSec in tStart..tEnd) {
                    val posDb = AudioMath.toPositiveDb(pt.peakDbfs, calibrationOffset)
                    visPts.add(Offset(secToX(tSec), posDbToY(posDb)) to posDb)
                }
            }

            if (visPts.size >= 2) {
                val linePath = Path()
                val fillPath = Path()
                val first = visPts[0].first
                linePath.moveTo(first.x, first.y)
                fillPath.moveTo(first.x, baseY)
                fillPath.lineTo(first.x, first.y)

                for (i in 1 until visPts.size) {
                    val p = visPts[i].first
                    linePath.lineTo(p.x, p.y)
                    fillPath.lineTo(p.x, p.y)
                }
                val last = visPts.last().first
                fillPath.lineTo(last.x, baseY)
                fillPath.close()

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            c.mint.copy(alpha = if (c.isDark) 0.28f else 0.22f),
                            c.mint.copy(alpha = 0.0f)
                        ),
                        startY = topPad,
                        endY = baseY
                    )
                )
                drawPath(
                    path = linePath,
                    color = c.mint,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }

            // Crisp live head dot at the active right tip (teal normally, coral when >= 65 dB)
            if (visPts.isNotEmpty()) {
                val (headPos, headDb) = visPts.last()
                val dotColor = if (headDb >= 65f) c.coral else c.mint
                drawCircle(
                    color = if (c.isDark) c.plotBg else c.card,
                    radius = 5.5.dp.toPx(),
                    center = headPos
                )
                drawCircle(
                    color = dotColor,
                    radius = 4.dp.toPx(),
                    center = headPos
                )
            }
        }

        // Orange dashed threshold line (shown only during active recording / paused session)
        if (showThreshold) {
            val thrPosDb = AudioMath.toPositiveDb(thresholdDbfs, calibrationOffset)
            val thrY = posDbToY(thrPosDb)
            drawLine(
                color = c.amber,
                start = Offset(leftPad, thrY),
                end = Offset(leftPad + plotW, thrY),
                strokeWidth = 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
            )
            val thrText = "门限 ${AudioMath.formatDbWithUnit(thresholdDbfs, calibrationOffset)}"
            val thrTextW = thrLabelPaint.measureText(thrText)
            val pillX = leftPad + 6.dp.toPx()
            val pillBaselineY = (thrY - 6.dp.toPx()).coerceAtLeast(topPad + 11.dp.toPx())
            val pillBg = if (c.isDark) c.plotBg else c.card
            drawRoundRect(
                color = pillBg.copy(alpha = 0.92f),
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
        if (sessionStartEpochMs > 0L) {
            val triSize = 4.8.dp.toPx()
            events.forEach { ev ->
                val tSec = (ev.epochMs - sessionStartEpochMs) / 1000f
                if (tSec in tStart..tEnd) {
                    val x = secToX(tSec)
                    val evPosDb = AudioMath.toPositiveDb(ev.peakDbfs, calibrationOffset)
                    val y = (posDbToY(evPosDb) - 4.dp.toPx()).coerceIn(topPad + triSize, baseY)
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
