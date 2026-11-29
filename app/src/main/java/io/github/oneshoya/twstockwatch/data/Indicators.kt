package io.github.oneshoya.twstockwatch.data

fun ema(values: List<Double>, n: Int): List<Double> {
    if (values.isEmpty()) return emptyList()
    val k = 2.0 / (n + 1)
    val out = ArrayList<Double>(values.size)
    var prev = values[0]
    for (v in values) {
        prev = v * k + prev * (1 - k)
        out.add(prev)
    }
    return out
}

data class Kd(val k: List<Double?>, val d: List<Double?>)
data class Macd(val dif: List<Double>, val dea: List<Double>, val osc: List<Double>)

/** KD(9,3,3) */
fun kd(c: List<Candle>, n: Int = 9): Kd {
    val ks = ArrayList<Double?>(c.size)
    val ds = ArrayList<Double?>(c.size)
    var k = 50.0
    var d = 50.0
    for (i in c.indices) {
        if (i < n - 1) { ks.add(null); ds.add(null); continue }
        val window = c.subList(i - n + 1, i + 1)
        val hi = window.maxOf { it.high }
        val lo = window.minOf { it.low }
        val rsv = if (hi > lo) (c[i].close - lo) / (hi - lo) * 100 else 50.0
        k = k * 2 / 3 + rsv / 3
        d = d * 2 / 3 + k / 3
        ks.add(k); ds.add(d)
    }
    return Kd(ks, ds)
}

/** MACD(12,26,9) */
fun macd(closes: List<Double>): Macd {
    val e12 = ema(closes, 12)
    val e26 = ema(closes, 26)
    val dif = closes.indices.map { e12[it] - e26[it] }
    val dea = ema(dif, 9)
    val osc = dif.indices.map { dif[it] - dea[it] }
    return Macd(dif, dea, osc)
}

/** RSI，Wilder 平滑 */
fun rsi(closes: List<Double>, n: Int = 14): List<Double?> {
    val out = ArrayList<Double?>(closes.size)
    if (closes.isEmpty()) return out
    out.add(null)
    var gain = 0.0
    var loss = 0.0
    for (i in 1 until closes.size) {
        val ch = closes[i] - closes[i - 1]
        val g = if (ch > 0) ch else 0.0
        val l = if (ch < 0) -ch else 0.0
        if (i <= n) {
            gain += g; loss += l
            if (i == n) { gain /= n; loss /= n; out.add(rsiOf(gain, loss)) } else out.add(null)
        } else {
            gain = (gain * (n - 1) + g) / n
            loss = (loss * (n - 1) + l) / n
            out.add(rsiOf(gain, loss))
        }
    }
    return out
}

private fun rsiOf(g: Double, l: Double) = if (l == 0.0) 100.0 else 100 - 100 / (1 + g / l)

fun crossedUp(a: List<Double?>, b: List<Double?>, within: Int): Boolean {
    val n = a.size
    for (i in maxOf(1, n - within) until n) {
        val a0 = a[i - 1]; val b0 = b[i - 1]; val a1 = a[i]; val b1 = b[i]
        if (a0 != null && b0 != null && a1 != null && b1 != null && a0 <= b0 && a1 > b1) return true
    }
    return false
}

fun crossedDown(a: List<Double?>, b: List<Double?>, within: Int): Boolean =
    crossedUp(b, a, within)
