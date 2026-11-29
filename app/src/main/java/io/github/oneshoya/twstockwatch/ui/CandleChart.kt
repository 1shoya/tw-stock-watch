package io.github.oneshoya.twstockwatch.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.PathEffect
import io.github.oneshoya.twstockwatch.data.Candle
import io.github.oneshoya.twstockwatch.data.Seg
import io.github.oneshoya.twstockwatch.data.SegKind
import io.github.oneshoya.twstockwatch.data.sma

val Ma5Color = Color(0xFFFFA000)
val Ma10Color = Color(0xFF00ACC1)
val Ma20Color = Color(0xFF1E88E5)
val Ma60Color = Color(0xFF8E24AA)
val KeyLineColor = Color(0xFFEF6C00)
val TargetLineColor = Color(0xFF2E7D32)
val TrendLineColor = Color(0xFF546E7A)

/** 把整段 K 線座標的輔助線換成目前畫面範圍，左邊超出的部分用直線內插切掉 */
private fun clip(s: Seg, offset: Int, n: Int): Seg? {
    val a = s.i0 - offset; val b = s.i1 - offset
    if (b < 0 || a > n - 1) return null
    if (a >= 0 || b == a) return s.copy(i0 = a, i1 = b)
    val p = s.p0 + (s.p1 - s.p0) * (0 - a).toDouble() / (b - a)
    return Seg(0, p, b, s.p1, s.kind)
}

/**
 * 自己畫的日 K 線：上方 75% 是 K 棒與 MA5/10/20/60，下方是成交量。
 * 點一下或拖曳可以查看某一天的數字。
 */
@Composable
fun CandleChart(
    candles: List<Candle>,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    labelColor: Color,
    modifier: Modifier = Modifier,
    overlays: List<Seg> = emptyList(),
    offset: Int = 0,
) {
    val closes = remember(candles) { candles.map { it.close } }
    val ma5 = remember(closes) { sma(closes, 5) }
    val ma10 = remember(closes) { sma(closes, 10) }
    val ma20 = remember(closes) { sma(closes, 20) }
    val ma60 = remember(closes) { sma(closes, 60) }
    val n = candles.size

    fun indexAt(x: Float, width: Float): Int? =
        if (n == 0) null else (x / (width / n)).toInt().coerceIn(0, n - 1)

    Canvas(
        modifier
            .pointerInput(n) {
                detectTapGestures { onSelect(indexAt(it.x, size.width.toFloat())) }
            }
            .pointerInput(n) {
                detectDragGestures { change, _ -> onSelect(indexAt(change.position.x, size.width.toFloat())) }
            }
    ) {
        if (n == 0) return@Canvas
        val priceH = size.height * 0.75f
        val volTop = priceH + size.height * 0.04f
        val volH = size.height - volTop
        val step = size.width / n
        val bodyW = (step * 0.7f).coerceAtLeast(1f)

        var hi = candles.maxOf { it.high }
        var lo = candles.minOf { it.low }
        listOf(ma5, ma10, ma20, ma60).forEach { s -> s.forEach { v -> if (v != null) { hi = maxOf(hi, v); lo = minOf(lo, v) } } }
        val segs = overlays.mapNotNull { clip(it, offset, n) }
        segs.forEach { s -> hi = maxOf(hi, s.p0, s.p1); lo = minOf(lo, s.p0, s.p1) }
        val pad = (hi - lo) * 0.05
        hi += pad; lo -= pad
        val range = (hi - lo).takeIf { it > 0 } ?: 1.0
        fun y(p: Double): Float = (priceH * (1 - (p - lo) / range)).toFloat()
        val maxVol = candles.maxOf { it.volumeLots }.coerceAtLeast(1L)

        // 格線
        for (i in 0..4) {
            val gy = priceH * i / 4f
            drawLine(labelColor.copy(alpha = 0.15f), Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
        }

        candles.forEachIndexed { i, c ->
            val cx = step * i + step / 2
            val color = when {
                c.close > c.open -> UpColor
                c.close < c.open -> DownColor
                else -> FlatColor
            }
            drawLine(color, Offset(cx, y(c.high)), Offset(cx, y(c.low)), strokeWidth = 1.5f)
            val top = y(maxOf(c.open, c.close))
            val bottom = y(minOf(c.open, c.close))
            drawRect(color, Offset(cx - bodyW / 2, top), Size(bodyW, (bottom - top).coerceAtLeast(1.5f)))
            val vh = volH * c.volumeLots.toFloat() / maxVol
            drawRect(color.copy(alpha = 0.6f), Offset(cx - bodyW / 2, volTop + volH - vh), Size(bodyW, vh))
        }

        fun drawMa(series: List<Double?>, color: Color) {
            val path = Path()
            var started = false
            series.forEachIndexed { i, v ->
                if (v == null) return@forEachIndexed
                val px = step * i + step / 2
                if (!started) { path.moveTo(px, y(v)); started = true } else path.lineTo(px, y(v))
            }
            if (started) drawPath(path, color, style = Stroke(width = 2f))
        }
        drawMa(ma5, Ma5Color)
        drawMa(ma10, Ma10Color)
        drawMa(ma20, Ma20Color)
        drawMa(ma60, Ma60Color)

        val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))
        segs.forEach { sg ->
            val color = when (sg.kind) {
                SegKind.KEY -> KeyLineColor
                SegKind.TARGET -> TargetLineColor
                else -> TrendLineColor
            }
            drawLine(
                color, Offset(step * sg.i0 + step / 2, y(sg.p0)), Offset(step * sg.i1 + step / 2, y(sg.p1)),
                strokeWidth = 2.5f, pathEffect = if (sg.kind == SegKind.TARGET) dash else null,
            )
        }

        // 價格刻度
        val paint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = 26f
            color = labelColor.toArgb()
        }
        drawContext.canvas.nativeCanvas.apply {
            drawText(fmtPrice(hi), 4f, 26f, paint)
            drawText(fmtPrice(lo), 4f, priceH - 6f, paint)
        }

        selected?.let { i ->
            if (i in 0 until n) {
                val cx = step * i + step / 2
                drawLine(labelColor.copy(alpha = 0.6f), Offset(cx, 0f), Offset(cx, size.height), strokeWidth = 1f)
            }
        }
    }
}
