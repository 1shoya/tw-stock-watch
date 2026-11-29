package io.github.oneshoya.twstockwatch.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import io.github.oneshoya.twstockwatch.data.Candle
import io.github.oneshoya.twstockwatch.data.kd
import io.github.oneshoya.twstockwatch.data.macd
import io.github.oneshoya.twstockwatch.data.rsi

enum class SubIndicator(val label: String) { KD("KD"), MACD("MACD"), RSI("RSI") }

/** K 線下方的副圖：KD、MACD 或 RSI，和主圖同一條時間軸 */
@Composable
fun SubChart(candles: List<Candle>, type: SubIndicator, selected: Int?, gridColor: Color, modifier: Modifier = Modifier) {
    val closes = remember(candles) { candles.map { it.close } }
    val kdV = remember(candles) { kd(candles) }
    val macdV = remember(closes) { macd(closes) }
    val rsiV = remember(closes) { rsi(closes) }
    Canvas(modifier) {
        val n = candles.size
        if (n == 0) return@Canvas
        val step = size.width / n
        fun x(i: Int) = step * i + step / 2
        when (type) {
            SubIndicator.KD -> {
                fun y(v: Double) = (size.height * (1 - v / 100)).toFloat()
                guide(y(80.0), gridColor); guide(y(20.0), gridColor)
                line(kdV.k, ::x, ::y, Ma5Color)
                line(kdV.d, ::x, ::y, Ma20Color)
            }
            SubIndicator.RSI -> {
                fun y(v: Double) = (size.height * (1 - v / 100)).toFloat()
                guide(y(70.0), gridColor); guide(y(30.0), gridColor)
                line(rsiV, ::x, ::y, Ma60Color)
            }
            SubIndicator.MACD -> {
                val all = macdV.dif + macdV.dea + macdV.osc
                val m = (all.maxOfOrNull { kotlin.math.abs(it) } ?: 1.0).takeIf { it > 0 } ?: 1.0
                fun y(v: Double) = (size.height / 2 * (1 - v / m)).toFloat()
                guide(y(0.0), gridColor)
                val bw = (step * 0.6f).coerceAtLeast(1f)
                macdV.osc.forEachIndexed { i, v ->
                    val top = minOf(y(v), y(0.0)); val bottom = maxOf(y(v), y(0.0))
                    drawRect(if (v >= 0) UpColor else DownColor, Offset(x(i) - bw / 2, top), Size(bw, (bottom - top).coerceAtLeast(1f)))
                }
                line(macdV.dif, ::x, ::y, Ma5Color)
                line(macdV.dea, ::x, ::y, Ma20Color)
            }
        }
        selected?.let { if (it in 0 until n) drawLine(gridColor, Offset(x(it), 0f), Offset(x(it), size.height), 1f) }
    }
}

private fun DrawScope.guide(y: Float, c: Color) {
    drawLine(c, Offset(0f, y), Offset(size.width, y), 1f)
}

private fun DrawScope.line(series: List<Double?>, x: (Int) -> Float, y: (Double) -> Float, color: Color) {
    val p = Path()
    var started = false
    series.forEachIndexed { i, v ->
        if (v == null) return@forEachIndexed
        if (!started) { p.moveTo(x(i), y(v)); started = true } else p.lineTo(x(i), y(v))
    }
    if (started) drawPath(p, color, style = Stroke(width = 2f))
}
