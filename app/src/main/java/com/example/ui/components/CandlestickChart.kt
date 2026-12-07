package com.example.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.domain.engine.OsflEngine
import com.example.domain.model.Candle
import com.example.domain.model.SetupSide
import com.example.domain.model.TradeSetup
import com.example.ui.theme.OsflBg
import com.example.ui.theme.OsflFaint
import com.example.ui.theme.OsflFg
import com.example.ui.theme.OsflLine
import com.example.ui.theme.OsflLong
import com.example.ui.theme.OsflMuted
import com.example.ui.theme.OsflShort
import com.example.ui.theme.OsflTheme
import com.example.ui.viewmodel.ChartFitMode
import com.example.ui.viewmodel.ChartOverlays
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private data class CrosshairState(
    val index: Int,
    val price: Double,
)

data class TradeChartOverlay(
    val entryPrice: Double,
    val slPrice: Double,
    val tpPrice: Double,
    val livePrice: Double,
    val isShort: Boolean = true,
    val isOpen: Boolean = true,
    val slLabel: String = "STOP",
    val tpLabel: String = "2R TP",
)

@Composable
fun CandlestickChart(
    setup: TradeSetup? = null,
    candles: List<Candle>,
    overlays: ChartOverlays = ChartOverlays(),
    fitMode: ChartFitMode = ChartFitMode.MODEL,
    modifier: Modifier = Modifier,
    tf: String = setup?.tf ?: "15m",
    dp: Int = setup?.dp ?: 2,
    tradeOverlay: TradeChartOverlay? = null,
    chartKey: String = setup?.id ?: "${tf}_${tradeOverlay?.entryPrice ?: 0.0}",
    defaultVisibleCount: Int = 78,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val sansTypeface = remember(context) {
        ResourcesCompat.getFont(context, R.font.ibm_plex_sans) ?: Typeface.DEFAULT
    }
    val serifTypeface = remember(context) {
        ResourcesCompat.getFont(context, R.font.ibm_plex_serif) ?: Typeface.SERIF
    }

    val latestCandles by rememberUpdatedState(candles)
    val latestSetup by rememberUpdatedState(setup)

    var initializedCamera by remember(chartKey) { mutableStateOf(false) }
    var previousCandleCount by remember(chartKey) { mutableIntStateOf(0) }
    var viewCount by remember(chartKey) {
        mutableFloatStateOf(min(defaultVisibleCount, max(candles.size, 20)).toFloat())
    }
    var viewStart by remember(chartKey) { mutableFloatStateOf(0f) }

    var crosshair by remember(chartKey) { mutableStateOf<CrosshairState?>(null) }
    var lastTapTimeMs by remember { mutableStateOf(0L) }
    var canvasWidthPx by remember { mutableFloatStateOf(1f) }
    var canvasHeightPx by remember { mutableFloatStateOf(1f) }
    var lastChartBounds by remember { mutableStateOf(Pair(0.0, 1.0)) }

    LaunchedEffect(chartKey, candles.size) {
        if (candles.isEmpty()) return@LaunchedEffect
        val minCount = min(20, candles.size).coerceAtLeast(1)
        if (!initializedCamera) {
            val count = min(defaultVisibleCount, candles.size).coerceAtLeast(minCount).toFloat()
            val maxStart = max(0f, candles.size - count)
            val initialStart = if (setup != null && setup.sweepIndex in candles.indices) {
                (setup.sweepIndex - count * 0.62f).coerceIn(0f, maxStart)
            } else {
                maxStart
            }
            viewCount = count
            viewStart = initialStart
            initializedCamera = true
            previousCandleCount = candles.size
        } else if (candles.size > previousCandleCount) {
            val diff = candles.size - previousCandleCount
            val atRightEdge = (viewStart + viewCount) >= (previousCandleCount - 1.5f)
            if (atRightEdge) {
                viewStart = (viewStart + diff).coerceIn(0f, max(0f, candles.size - viewCount))
            }
            previousCandleCount = candles.size
        }
    }

    if (candles.isEmpty()) {
        Box(
            modifier = modifier
                .background(OsflBg)
                .border(1.dp, OsflLine),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Loading live candles…",
                color = OsflMuted,
            )
        }
        return
    }

    val padLeftPx = with(density) { 8.dp.toPx() }
    val padRightPx = with(density) { 86.dp.toPx() }
    val padTopPx = with(density) { 26.dp.toPx() }
    val padBottomVolPx = with(density) { 72.dp.toPx() }
    val padBottomNoVolPx = with(density) { 28.dp.toPx() }
    val volHeightPx = with(density) { 42.dp.toPx() }
    val volBottomOffsetPx = with(density) { 22.dp.toPx() }

    val labelTextPx = with(density) { 10.sp.toPx() }
    val axisTextPx = with(density) { 10.5.sp.toPx() }
    val ohlcTextPx = with(density) { 11.sp.toPx() }
    val ohlcMinTextPx = with(density) { 8.5.sp.toPx() }
    val watermarkTextPx = with(density) { 20.sp.toPx() }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .background(OsflTheme.colors.bg)
            .testTag("setup_candlestick_canvas")
            .pointerInput(chartKey, overlays.volume) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    val nowTap = System.currentTimeMillis()
                    val currentList = latestCandles
                    val curSize = currentList.size
                    if (nowTap - lastTapTimeMs < 280L && curSize > 0) {
                        val minCount = min(20, curSize).coerceAtLeast(1)
                        val resetCount = min(defaultVisibleCount, curSize).coerceAtLeast(minCount).toFloat()
                        viewCount = resetCount
                        val maxStart = max(0f, curSize - resetCount)
                        val s = latestSetup
                        viewStart = if (s != null && s.sweepIndex in currentList.indices) {
                            (s.sweepIndex - resetCount * 0.62f).coerceIn(0f, maxStart)
                        } else {
                            maxStart
                        }
                        crosshair = null
                    }
                    lastTapTimeMs = nowTap

                    do {
                        val event = awaitPointerEvent()
                        val listNow = latestCandles
                        if (listNow.isEmpty()) continue
                        val totalNow = listNow.size.toFloat()
                        val minZoomBars = min(20, listNow.size).coerceAtLeast(1).toFloat()
                        val pressedCount = event.changes.count { it.pressed }
                        val plotW = max(20f, canvasWidthPx - padLeftPx - padRightPx)
                        val padBottom = if (overlays.volume) padBottomVolPx else padBottomNoVolPx
                        val plotH = max(20f, canvasHeightPx - padTopPx - padBottom)

                        if (pressedCount >= 2) {
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            if (zoom != 1f || pan.x != 0f) {
                                val oldCount = viewCount
                                val newCount = (oldCount / zoom).coerceIn(minZoomBars, totalNow)
                                val centroidX = event.changes.filter { it.pressed }.map { it.position.x }.average().toFloat()
                                val frac = ((centroidX - padLeftPx) / plotW).coerceIn(0f, 1f)
                                val anchorIdx = viewStart + frac * oldCount
                                val newStart = anchorIdx - frac * newCount - (pan.x / (plotW / newCount))
                                viewCount = newCount
                                viewStart = newStart.coerceIn(0f, max(0f, totalNow - newCount))
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } else if (pressedCount == 1) {
                            val change = event.changes.firstOrNull { it.pressed }
                            if (change != null) {
                                val dx = change.position.x - change.previousPosition.x
                                if (abs(dx) > 0.5f) {
                                    val shiftBars = -dx / (plotW / viewCount)
                                    val maxStart = max(0f, totalNow - viewCount)
                                    viewStart = (viewStart + shiftBars).coerceIn(0f, maxStart)
                                    change.consume()
                                }
                                val frac = ((change.position.x - padLeftPx) / plotW).coerceIn(0f, 0.9999f)
                                val idx = floor(viewStart + frac * viewCount).toInt().coerceIn(0, listNow.lastIndex)
                                val (loP, hiP) = lastChartBounds
                                val price = hiP - ((change.position.y - padTopPx) / plotH) * (hiP - loP)
                                crosshair = CrosshairState(idx, price)
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
    ) {
        canvasWidthPx = size.width
        canvasHeightPx = size.height
        val padBottom = if (overlays.volume) padBottomVolPx else padBottomNoVolPx
        val plotX = padLeftPx
        val plotY = padTopPx
        val plotW = max(20f, size.width - padLeftPx - padRightPx)
        val plotH = max(20f, size.height - padTopPx - padBottom)
        val volY = size.height - volBottomOffsetPx - volHeightPx

        val minBars = min(20, candles.size).coerceAtLeast(1).toFloat()
        val count = viewCount.coerceIn(minBars, candles.size.toFloat())
        val start = viewStart.coerceIn(0f, max(0f, candles.size - count))
        val a = max(0, floor(start).toInt())
        val b = min(candles.size, ceil(start + count).toInt())

        var lo = Double.POSITIVE_INFINITY
        var hi = Double.NEGATIVE_INFINITY
        var maxV = 0.0
        for (i in a until b) {
            lo = min(lo, candles[i].l)
            hi = max(hi, candles[i].h)
            maxV = max(maxV, candles[i].v)
        }
        if (fitMode == ChartFitMode.MODEL) {
            val extras = mutableListOf<Double>()
            setup?.let { s ->
                extras.addAll(
                    listOfNotNull(
                        s.keyLevel,
                        s.eq,
                        s.rangeLow,
                        s.rangeHigh,
                        s.sl,
                        s.tp,
                        s.liqSl,
                        s.liqTp,
                        s.ifvg?.tp,
                        s.ifvg?.sl,
                        s.breaker?.tp,
                        s.breaker?.sl,
                    ),
                )
            }
            tradeOverlay?.let { t ->
                extras.addAll(listOf(t.entryPrice, t.slPrice, t.tpPrice, t.livePrice))
            }
            for (p in extras) {
                if (p.isFinite() && p > 0.0) {
                    lo = min(lo, p)
                    hi = max(hi, p)
                }
            }
        }
        if (!(hi > lo)) {
            lo = 0.0
            hi = 1.0
        }
        val padRange = (hi - lo) * 0.08
        val extLo = lo - padRange
        val extHi = hi + padRange
        lastChartBounds = extLo to extHi

        fun yOf(p: Double): Float = plotY + (((extHi - p) / (extHi - extLo)) * plotH).toFloat()
        fun xOf(i: Int): Float = plotX + (((i - start + 0.5f) / count) * plotW)
        val cw = max(2f, (plotW / count) * 0.68f)

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = sansTypeface
            textSize = labelTextPx
            isFakeBoldText = true
        }
        val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = sansTypeface
            textSize = axisTextPx
            color = OsflMuted.toArgb()
        }
        val ohlcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = sansTypeface
            textSize = ohlcTextPx
        }
        val watermarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(serifTypeface, Typeface.ITALIC)
            textSize = watermarkTextPx
            color = OsflFg.copy(alpha = 0.28f).toArgb()
        }

        clipRect(left = plotX, top = plotY, right = plotX + plotW, bottom = plotY + plotH) {
            // PD zones & EQ line
            if (setup != null && overlays.pd && setup.rangeFrom in candles.indices && setup.sweepIndex in candles.indices) {
                val x0 = xOf(setup.rangeFrom) - cw
                val x1 = xOf(min(candles.lastIndex, setup.sweepIndex + 8)) + cw
                val yEq = yOf(setup.eq)
                val yHi = yOf(setup.rangeHigh)
                val yLo = yOf(setup.rangeLow)
                val isShort = setup.side == SetupSide.SHORT

                val premColor = if (isShort) OsflShort.copy(alpha = 0.10f) else OsflLong.copy(alpha = 0.08f)
                val discColor = if (isShort) OsflLong.copy(alpha = 0.07f) else OsflShort.copy(alpha = 0.08f)

                drawRect(
                    color = premColor,
                    topLeft = Offset(x0, min(yHi, yEq)),
                    size = Size(max(1f, x1 - x0), abs(yEq - yHi)),
                )
                drawRect(
                    color = discColor,
                    topLeft = Offset(x0, min(yEq, yLo)),
                    size = Size(max(1f, x1 - x0), abs(yLo - yEq)),
                )
                drawLine(
                    color = OsflFg.copy(alpha = 0.35f),
                    start = Offset(x0, yEq),
                    end = Offset(x1, yEq),
                    strokeWidth = 1.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 8f)),
                )
                labelPaint.color = OsflFaint.toArgb()
                drawContext.canvas.nativeCanvas.drawText("EQ", x0 + 6f, yEq - 6f, labelPaint)
                drawContext.canvas.nativeCanvas.drawText(
                    if (isShort) "PREMIUM" else "DISCOUNT",
                    x0 + 6f,
                    min(yHi, yEq) + labelTextPx + 4f,
                    labelPaint,
                )
            }

            // Macro column shading
            val dur = OsflEngine.TF_MS[tf] ?: 900_000L
            val slotW = plotW / count
            for (i in a until b) {
                val macros = OsflEngine.candleMacroList(candles[i].t, dur)
                if (macros.isEmpty()) continue
                val strong = setup != null && i == setup.sweepIndex
                val colColor = if (strong) OsflShort.copy(alpha = 0.14f) else OsflFg.copy(alpha = 0.04f)
                drawRect(
                    color = colColor,
                    topLeft = Offset(xOf(i) - slotW / 2f, plotY),
                    size = Size(slotW, plotH),
                )
            }

            // IFVG box
            if (setup != null && overlays.ifvg && setup.ifvg != null) {
                val leg = setup.ifvg
                val x0 = xOf(leg.mid - 1)
                val x1 = xOf(min(candles.lastIndex, leg.entryIndex + 2))
                val y0 = yOf(leg.high)
                val y1 = yOf(leg.low)
                val rectW = max(12f, x1 - x0)
                val rectH = max(2f, abs(y1 - y0))
                val topY = min(y0, y1)
                val strokeColor = if (setup.side == SetupSide.SHORT) OsflShort else OsflLong
                drawRect(
                    color = strokeColor.copy(alpha = 0.20f),
                    topLeft = Offset(x0, topY),
                    size = Size(rectW, rectH),
                )
                drawRect(
                    color = strokeColor,
                    topLeft = Offset(x0, topY),
                    size = Size(rectW, rectH),
                    style = Stroke(width = 2f),
                )
                labelPaint.color = strokeColor.toArgb()
                drawContext.canvas.nativeCanvas.drawText("IFVG", x0 + 6f, topY + labelTextPx + 4f, labelPaint)
            }

            // Breaker box + level
            if (setup != null && overlays.breaker && setup.breaker != null) {
                val leg = setup.breaker
                val x0 = xOf(leg.from)
                val x1 = xOf(min(candles.lastIndex, leg.entryIndex + 1))
                val y0 = yOf(leg.zoneHigh)
                val y1 = yOf(leg.zoneLow)
                val rectW = max(12f, x1 - x0)
                val rectH = max(2f, abs(y1 - y0))
                val topY = min(y0, y1)
                drawRect(
                    color = OsflFg.copy(alpha = 0.08f),
                    topLeft = Offset(x0, topY),
                    size = Size(rectW, rectH),
                )
                drawRect(
                    color = OsflFg.copy(alpha = 0.70f),
                    topLeft = Offset(x0, topY),
                    size = Size(rectW, rectH),
                    style = Stroke(width = 1.5f),
                )
                val yLevel = yOf(leg.level)
                drawLine(
                    color = OsflFg.copy(alpha = 0.70f),
                    start = Offset(xOf(setup.rangeFrom), yLevel),
                    end = Offset(plotX + plotW, yLevel),
                    strokeWidth = 1.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
                )
                labelPaint.color = OsflFg.toArgb()
                drawContext.canvas.nativeCanvas.drawText("BREAKER", x0 + 6f, max(y0, y1) - 6f, labelPaint)
            }

            // Stop Hunt marker
            if (setup != null && overlays.hunt && setup.sweepIndex in candles.indices && setup.poolIndex in candles.indices) {
                val yK = yOf(setup.keyLevel)
                drawLine(
                    color = OsflShort.copy(alpha = 0.85f),
                    start = Offset(xOf(setup.poolIndex), yK),
                    end = Offset(xOf(setup.sweepIndex) + 32f, yK),
                    strokeWidth = 1.8f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f)),
                )
                val sx = xOf(setup.sweepIndex)
                val isShort = setup.side == SetupSide.SHORT
                val sy = if (isShort) yOf(candles[setup.sweepIndex].h) - 4f else yOf(candles[setup.sweepIndex].l) + 4f
                val triColor = if (isShort) OsflShort else OsflLong
                val tri = Path().apply {
                    moveTo(sx, sy)
                    if (isShort) {
                        lineTo(sx - 9f, sy - 14f)
                        lineTo(sx + 9f, sy - 14f)
                    } else {
                        lineTo(sx - 9f, sy + 14f)
                        lineTo(sx + 9f, sy + 14f)
                    }
                    close()
                }
                drawPath(tri, color = triColor)
                labelPaint.color = triColor.toArgb()
                val huntText = if (isShort) "STOP HUNT · BSL" else "STOP HUNT · SSL"
                val huntW = labelPaint.measureText(huntText)
                val huntX = if (sx + 12f + huntW > plotX + plotW - 4f) {
                    max(plotX + 4f, sx - 12f - huntW)
                } else {
                    sx + 12f
                }
                drawContext.canvas.nativeCanvas.drawText(
                    huntText,
                    huntX,
                    if (isShort) sy - 14f else sy + 20f,
                    labelPaint,
                )
            }

            // Candlesticks
            for (i in a until b) {
                val c = candles[i]
                val x = xOf(i)
                val up = c.c >= c.o
                val color = if (up) OsflLong else OsflShort
                drawLine(
                    color = color,
                    start = Offset(x, yOf(c.h)),
                    end = Offset(x, yOf(c.l)),
                    strokeWidth = max(1.5f, cw * 0.16f),
                )
                val yTop = yOf(max(c.o, c.c))
                val yBot = yOf(min(c.o, c.c))
                drawRect(
                    color = color,
                    topLeft = Offset(x - cw / 2f, yTop),
                    size = Size(cw, max(2f, yBot - yTop)),
                )
            }

            // 1:2 R:R lines (setup model + live trade overlay)
            if (overlays.rr) {
                val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                setup?.ifvg?.let { leg ->
                    drawHorizontalLine(yOf(leg.entry), plotX, plotW, OsflFg, dash)
                    drawHorizontalLine(yOf(leg.sl), plotX, plotW, OsflShort, dash)
                    drawHorizontalLine(yOf(leg.tp), plotX, plotW, OsflLong, dash)
                }
                setup?.breaker?.let { leg ->
                    drawHorizontalLine(yOf(leg.entry), plotX, plotW, OsflFg, dash)
                    drawHorizontalLine(yOf(leg.sl), plotX, plotW, OsflShort, dash)
                    drawHorizontalLine(yOf(leg.tp), plotX, plotW, OsflLong, dash)
                }
                tradeOverlay?.let { t ->
                    val fillDash = PathEffect.dashPathEffect(floatArrayOf(5f, 4f))
                    drawHorizontalLine(yOf(t.entryPrice), plotX, plotW, OsflFg, fillDash)
                    if (setup == null) {
                        drawHorizontalLine(yOf(t.slPrice), plotX, plotW, OsflShort, dash)
                        drawHorizontalLine(yOf(t.tpPrice), plotX, plotW, OsflLong, dash)
                    }
                }
            }

            // Previous liquidity SL / TP lines + pool anchor markers
            if (setup != null && overlays.liq) {
                val liqDash = PathEffect.dashPathEffect(floatArrayOf(12f, 5f, 3f, 5f))
                setup.liqSl?.let { lSl ->
                    val ySl = yOf(lSl)
                    val validIdx = (setup.liqSlIndex ?: setup.poolIndex).takeIf { it in candles.indices }
                    val ax = validIdx?.let { xOf(it) } ?: plotX
                    drawLine(
                        color = OsflShort.copy(alpha = 0.90f),
                        start = Offset(ax, ySl),
                        end = Offset(plotX + plotW, ySl),
                        strokeWidth = 2.0f,
                        pathEffect = liqDash,
                    )
                    if (validIdx != null) {
                        drawCircle(
                            color = OsflShort,
                            radius = 5f,
                            center = Offset(ax, ySl),
                            style = Stroke(width = 2.2f),
                        )
                    }
                }
                setup.liqTp?.let { lTp ->
                    val yTp = yOf(lTp)
                    val validIdx = (setup.liqTpIndex ?: setup.sweepIndex).takeIf { it in candles.indices }
                    val ax = validIdx?.let { xOf(it) } ?: plotX
                    drawLine(
                        color = OsflLong.copy(alpha = 0.90f),
                        start = Offset(ax, yTp),
                        end = Offset(plotX + plotW, yTp),
                        strokeWidth = 2.0f,
                        pathEffect = liqDash,
                    )
                    if (validIdx != null) {
                        drawCircle(
                            color = OsflLong,
                            radius = 5f,
                            center = Offset(ax, yTp),
                            style = Stroke(width = 2.2f),
                        )
                    }
                }
            }
        }

        // Volume histogram
        if (overlays.volume && maxV > 0.0) {
            for (i in a until b) {
                val c = candles[i]
                val x = xOf(i)
                val vh = ((c.v / maxV) * volHeightPx).toFloat()
                val col = (if (c.c >= c.o) OsflLong else OsflShort).copy(alpha = 0.55f)
                drawRect(
                    color = col,
                    topLeft = Offset(x - cw / 2f, volY + volHeightPx - vh),
                    size = Size(cw, vh),
                )
            }
        }

        val lastBar = candles.last()
        val liveSpot = tradeOverlay?.livePrice ?: lastBar.c
        val ly = yOf(liveSpot)

        // Grid + right-axis price ticks (skip ticks that collide with the live price badge)
        axisPaint.textAlign = Paint.Align.LEFT
        for (g in 0..4) {
            val y = plotY + (plotH * g) / 4f
            drawLine(
                color = OsflLine,
                start = Offset(plotX, y),
                end = Offset(plotX + plotW, y),
                strokeWidth = 1f,
            )
            if (abs(y - ly) >= 12f + axisTextPx * 0.9f) {
                val p = extHi - ((extHi - extLo) * g) / 4.0
                drawContext.canvas.nativeCanvas.drawText(
                    OsflEngine.fmtPx(p, dp),
                    plotX + plotW + 6f,
                    y + axisTextPx * 0.35f,
                    axisPaint,
                )
            }
        }

        // Bottom NY time axis
        val slotPx = plotW / count
        val step = max(1, (140f / slotPx).roundToInt())
        axisPaint.textAlign = Paint.Align.CENTER
        var ti = a
        while (ti < b) {
            val ny = OsflEngine.fmtNY(candles[ti].t)
            drawContext.canvas.nativeCanvas.drawText(
                ny.clock,
                xOf(ti),
                size.height - 6f,
                axisPaint,
            )
            ti += step
        }

        // Right-axis R:R & Previous Liquidity tags (collision-avoiding against each other & live badge)
        if (overlays.rr || overlays.liq) {
            data class TagItem(val y: Float, val text: String, val color: Color)
            val tags = mutableListOf<TagItem>()
            val liqSlPx = if (overlays.liq) setup?.liqSl else null
            if (overlays.rr) {
                setup?.ifvg?.let { leg ->
                    tags += TagItem(yOf(leg.entry), "IFVG", OsflFg)
                    if (liqSlPx == null || abs(liqSlPx - leg.sl) > 1e-12) {
                        tags += TagItem(yOf(leg.sl), "STOP", OsflShort)
                    }
                    tags += TagItem(yOf(leg.tp), "2R IFVG", OsflLong)
                }
                setup?.breaker?.let { leg ->
                    tags += TagItem(yOf(leg.entry), "BRK", OsflFg)
                    if (setup.ifvg == null && (liqSlPx == null || abs(liqSlPx - leg.sl) > 1e-12)) {
                        tags += TagItem(yOf(leg.sl), "STOP", OsflShort)
                    }
                    tags += TagItem(yOf(leg.tp), "2R BRK", OsflLong)
                }
                tradeOverlay?.let { t ->
                    tags += TagItem(yOf(t.entryPrice), "FILL", OsflFg)
                    if (setup == null) {
                        tags += TagItem(yOf(t.slPrice), t.slLabel, OsflShort)
                        tags += TagItem(yOf(t.tpPrice), t.tpLabel, OsflLong)
                    }
                }
            }
            if (setup != null && overlays.liq) {
                setup.liqSl?.let { lSl ->
                    tags += TagItem(yOf(lSl), "LIQ SL", OsflShort)
                }
                setup.liqTp?.let { lTp ->
                    tags += TagItem(yOf(lTp), "LIQ TP", OsflLong)
                }
            }
            tags.sortBy { it.y }
            val minTagGap = labelTextPx * 1.35f
            val badgeBandHalf = 14f + labelTextPx * 0.6f
            var lastY = -999f
            labelPaint.textAlign = Paint.Align.LEFT
            for (tag in tags) {
                var ty = max(tag.y, lastY + minTagGap)
                if (ly in plotY..(plotY + plotH) && abs(ty - ly) < badgeBandHalf) {
                    val aboveY = ly - badgeBandHalf
                    ty = if (tag.y <= ly && aboveY >= max(plotY, lastY + minTagGap)) {
                        aboveY
                    } else {
                        max(ty, ly + badgeBandHalf)
                    }
                }
                lastY = ty
                if (ty < plotY || ty > plotY + plotH) continue
                labelPaint.color = tag.color.toArgb()
                drawContext.canvas.nativeCanvas.drawText(tag.text, plotX + plotW + 6f, ty + 4f, labelPaint)
            }
        }

        // Last close / live price badge (drawn after tags so price box stays crisp)
        if (ly in plotY..(plotY + plotH)) {
            val badgeColor = if (lastBar.c >= lastBar.o) OsflLong else OsflShort
            val badgeText = OsflEngine.fmtPx(liveSpot, dp)
            val savedSize = labelPaint.textSize
            val maxBadgeW = padRightPx - 10f
            val badgeW = labelPaint.measureText(badgeText)
            if (badgeW > maxBadgeW && badgeW > 0f) {
                labelPaint.textSize = (savedSize * (maxBadgeW / badgeW)).coerceAtLeast(with(density) { 8.sp.toPx() })
            }
            drawRect(
                color = badgeColor,
                topLeft = Offset(plotX + plotW, ly - 12f),
                size = Size(padRightPx - 2f, 24f),
            )
            labelPaint.color = OsflBg.toArgb()
            drawContext.canvas.nativeCanvas.drawText(
                badgeText,
                plotX + plotW + 5f,
                ly + 4.5f,
                labelPaint,
            )
            labelPaint.textSize = savedSize
        }

        // Top OHLC readout bar (auto-fits width so tiny prices never clip off right edge)
        val defaultIdx = setup?.sweepIndex?.takeIf { it in candles.indices } ?: candles.lastIndex
        val inspectedIndex = crosshair?.index?.coerceIn(0, candles.lastIndex) ?: min(candles.lastIndex, max(a, defaultIdx))
        val bar = candles[inspectedIndex]
        val nyBar = OsflEngine.fmtNY(bar.t)
        val fullOhlc = "${nyBar.text}  O ${OsflEngine.fmtPx(bar.o, dp)}  H ${OsflEngine.fmtPx(bar.h, dp)}  L ${OsflEngine.fmtPx(bar.l, dp)}  C ${OsflEngine.fmtPx(bar.c, dp)}"
        val compactOhlc = "${nyBar.clock}  O ${OsflEngine.fmtPx(bar.o, dp)}  H ${OsflEngine.fmtPx(bar.h, dp)}  L ${OsflEngine.fmtPx(bar.l, dp)}  C ${OsflEngine.fmtPx(bar.c, dp)}"
        val maxHeaderW = max(40f, size.width - plotX - 6f)
        ohlcPaint.textSize = ohlcTextPx
        val ohlcText = if (ohlcPaint.measureText(fullOhlc) <= maxHeaderW) fullOhlc else compactOhlc
        val measuredOhlc = ohlcPaint.measureText(ohlcText)
        if (measuredOhlc > maxHeaderW && measuredOhlc > 0f) {
            ohlcPaint.textSize = (ohlcTextPx * (maxHeaderW / measuredOhlc)).coerceAtLeast(ohlcMinTextPx)
        }
        ohlcPaint.color = (if (bar.c >= bar.o) OsflLong else OsflShort).toArgb()
        drawContext.canvas.nativeCanvas.drawText(ohlcText, plotX, ohlcPaint.textSize + 4f, ohlcPaint)

        // Active crosshair lines
        crosshair?.let { ch ->
            val cx = xOf(ch.index.coerceIn(0, candles.lastIndex))
            val cy = yOf(ch.price).coerceIn(plotY, plotY + plotH)
            val chDash = PathEffect.dashPathEffect(floatArrayOf(4f, 6f))
            drawLine(OsflFg.copy(alpha = 0.4f), Offset(cx, plotY), Offset(cx, plotY + plotH), 1.2f, pathEffect = chDash)
            drawLine(OsflFg.copy(alpha = 0.4f), Offset(plotX, cy), Offset(plotX + plotW, cy), 1.2f, pathEffect = chDash)
        }

        // Model map watermark
        if (setup?.isSample == true) {
            drawContext.canvas.nativeCanvas.drawText(
                "Model map",
                plotX + 12f,
                plotY + plotH - 14f,
                watermarkPaint,
            )
        }
    }
}

private fun DrawScope.drawHorizontalLine(
    y: Float,
    plotX: Float,
    plotW: Float,
    color: Color,
    effect: PathEffect,
) {
    drawLine(
        color = color,
        start = Offset(plotX, y),
        end = Offset(plotX + plotW, y),
        strokeWidth = 1.6f,
        pathEffect = effect,
    )
}
