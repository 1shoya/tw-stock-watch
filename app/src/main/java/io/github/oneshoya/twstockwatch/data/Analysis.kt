package io.github.oneshoya.twstockwatch.data

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

// ---------- 籌碼 ----------

data class InstDay(val date: LocalDate, val foreign: Long, val trust: Long, val dealer: Long) {
    val total get() = foreign + trust + dealer
}

data class MarginDay(val date: LocalDate, val margin: Long, val short: Long)

data class Chips(
    val inst: List<InstDay>,
    val margin: List<MarginDay>,
    val foreignRatio: List<Pair<LocalDate, Double>>,
) {
    fun sum(days: Int, f: (InstDay) -> Long) = inst.takeLast(days).sumOf(f)

    /** 連買（正）或連賣（負）天數 */
    fun streak(f: (InstDay) -> Long): Int {
        var n = 0
        for (d in inst.asReversed()) {
            val v = f(d)
            if (n == 0) { n = if (v > 0) 1 else if (v < 0) -1 else 0; if (n == 0) break; continue }
            if (n > 0 && v > 0) n++ else if (n < 0 && v < 0) n-- else break
        }
        return n
    }

    fun marginChange(days: Int): Long? {
        if (margin.size < 2) return null
        val last = margin.last().margin
        val prev = margin[maxOf(0, margin.size - 1 - days)].margin
        return last - prev
    }

    fun marginChangePct(days: Int): Double? {
        if (margin.size < 2) return null
        val prev = margin[maxOf(0, margin.size - 1 - days)].margin
        return if (prev > 0) (margin.last().margin - prev).toDouble() / prev * 100 else null
    }
}

// ---------- 財報 ----------

data class Valuation(val date: LocalDate, val per: Double?, val pbr: Double?, val yieldPct: Double?)
data class QuarterRow(
    val date: LocalDate,
    val revenue: Double?,
    val grossProfit: Double?,
    val operatingIncome: Double?,
    val netIncome: Double?,
    val eps: Double?,
) {
    val label get() = "${date.year}Q${(date.monthValue - 1) / 3 + 1}"
    val grossMargin get() = if (revenue != null && revenue > 0 && grossProfit != null) grossProfit / revenue * 100 else null
    val opMargin get() = if (revenue != null && revenue > 0 && operatingIncome != null) operatingIncome / revenue * 100 else null
}

data class MonthRev(val year: Int, val month: Int, val revenue: Double, val yoy: Double?)
data class Estimate(val nextQLow: Double, val nextQHigh: Double, val yearLow: Double, val yearHigh: Double, val year: Int, val forwardPe: Double?)

data class Fundamentals(
    val valuation: Valuation?,
    val quarters: List<QuarterRow>,
    val months: List<MonthRev>,
    val estimate: Estimate?,
) {
    val eps4q: Double? get() = quarters.takeLast(4).mapNotNull { it.eps }.takeIf { it.size == 4 }?.sum()
}

fun estimate(quarters: List<QuarterRow>, months: List<MonthRev>, price: Double?): Estimate? {
    val ratios = quarters.takeLast(4).mapNotNull { q ->
        if (q.eps != null && q.revenue != null && q.revenue > 0) q.eps / q.revenue else null
    }
    if (ratios.isEmpty() || months.size < 3) return null
    val ratio = ratios.average()
    val projectedRevenue = months.takeLast(3).sumOf { it.revenue }
    val nextQ = ratio * projectedRevenue
    val year = months.last().year
    val reported = quarters.filter { it.date.year == year && it.eps != null }
    val remaining = (4 - reported.size).coerceAtLeast(0)
    val yearMid = reported.sumOf { it.eps ?: 0.0 } + remaining * nextQ
    val spread = abs(nextQ) * 0.1
    return Estimate(
        nextQLow = nextQ - spread, nextQHigh = nextQ + spread,
        yearLow = yearMid - spread * remaining, yearHigh = yearMid + spread * remaining,
        year = year,
        forwardPe = if (price != null && yearMid > 0) price / yearMid else null,
    )
}

// ---------- 綜合評分 ----------

data class ScoreItem(val group: String, val text: String, val points: Double)

data class Score(
    val items: List<ScoreItem>,
    val total: Double,
    val verdict: String,
    val support: Double?,
    val resistance: Double?,
) {
    val topReasons get() = items.sortedByDescending { abs(it.points) }.take(3)
}

/**
 * 規則計分（自訂設計）：技術面乘 0.6（線型容易被做出來），籌碼與消息面原分計入。
 * newsBias：近 7 天利多減利空的加權值（傳聞已減半），沒有就傳 0。
 */
fun score(c: List<Candle>, chips: Chips?, newsBias: Double = 0.0): Score {
    val items = ArrayList<ScoreItem>()
    if (c.size < 30) return Score(items, 0.0, "資料不足", null, null)
    val closes = c.map { it.close }
    val ma5 = sma(closes, 5); val ma20 = sma(closes, 20); val ma60 = sma(closes, 60)
    val last = closes.last()
    val m20 = ma20.last(); val m60 = ma60.last()
    fun tech(text: String, p: Double) = items.add(ScoreItem("技術", text, p * 0.6))

    if (m20 != null && m60 != null) {
        if (last > m20 && m20 > m60) tech("多頭排列：收盤 > MA20 > MA60", 2.0)
        else if (last < m20 && m20 < m60) tech("空頭排列：收盤 < MA20 < MA60", -2.0)
    }
    if (crossedUp(ma5, ma20, 3)) tech("MA5 近 3 日向上穿越 MA20（黃金交叉）", 1.0)
    if (crossedDown(ma5, ma20, 3)) tech("MA5 近 3 日向下跌破 MA20（死亡交叉）", -1.0)
    val k = kd(c)
    val kNow = k.k.last(); val dNow = k.d.last()
    if (kNow != null && dNow != null) {
        if (crossedUp(k.k, k.d, 2) && kNow < 30) tech("KD 低檔黃金交叉（K=${kNow.roundToInt()}）", 1.0)
        if (crossedDown(k.k, k.d, 2) && kNow > 70) tech("KD 高檔死亡交叉（K=${kNow.roundToInt()}）", -1.0)
    }
    val m = macd(closes)
    val o1 = m.osc.last(); val o0 = m.osc[m.osc.size - 2]
    if (o0 <= 0 && o1 > 0) tech("MACD 柱狀體翻正", 1.0)
    if (o0 >= 0 && o1 < 0) tech("MACD 柱狀體翻負", -1.0)
    val r = rsi(closes).last()
    if (r != null) {
        if (r > 80) tech("RSI ${r.roundToInt()} 過熱", -1.0)
        if (r < 20) tech("RSI ${r.roundToInt()} 超賣", 1.0)
    }
    val avg20 = c.takeLast(21).dropLast(1).map { it.volumeLots }.average()
    val lastC = c.last()
    if (avg20 > 0 && lastC.volumeLots > avg20 * 2) {
        if (lastC.close > lastC.open) tech("爆量上漲（${"%.1f".format(lastC.volumeLots / avg20)} 倍均量）", 1.0)
        else if (lastC.close < lastC.open) tech("爆量下跌（${"%.1f".format(lastC.volumeLots / avg20)} 倍均量）", -1.0)
    }

    if (chips != null && chips.inst.isNotEmpty()) {
        val ft5 = chips.sum(5) { it.foreign + it.trust }
        if (ft5 > 0) items.add(ScoreItem("籌碼", "外資＋投信 5 日買超 ${ft5} 張", 1.5))
        else if (ft5 < 0) items.add(ScoreItem("籌碼", "外資＋投信 5 日賣超 ${-ft5} 張", -1.5))
        val ts = chips.streak { it.trust }
        if (ts >= 3) items.add(ScoreItem("籌碼", "投信連買 $ts 天", 1.0))
        if (ts <= -3) items.add(ScoreItem("籌碼", "投信連賣 ${-ts} 天", -1.0))
        val mc = chips.marginChangePct(20)
        val priceCh = if (c.size > 20) (last - closes[closes.size - 21]) / closes[closes.size - 21] * 100 else 0.0
        if (mc != null) {
            if (priceCh < -3 && mc > 5) items.add(ScoreItem("籌碼", "股價跌但融資增加 ${"%.0f".format(mc)}%（散戶接刀）", -1.0))
            if (priceCh > 3 && mc < -5) items.add(ScoreItem("籌碼", "股價漲但融資減少 ${"%.0f".format(-mc)}%（籌碼集中）", 1.0))
        }
    }
    if (newsBias != 0.0) {
        items.add(ScoreItem("消息", if (newsBias > 0) "近 7 天消息偏利多" else "近 7 天消息偏利空", newsBias.coerceIn(-2.0, 2.0)))
    }

    val total = items.sumOf { it.points }
    val verdict = when {
        total >= 1.5 -> "偏多"
        total <= -1.5 -> "偏空"
        else -> "中性觀望"
    }
    val low20 = c.takeLast(20).minOf { it.low }
    val high20 = c.takeLast(20).maxOf { it.high }
    val high60 = c.takeLast(60).maxOf { it.high }
    val low60 = c.takeLast(60).minOf { it.low }
    val levels = listOfNotNull(m20, m60, low20, high20, high60, low60)
    val support = levels.filter { it < last }.maxOrNull()
    val resistance = levels.filter { it > last }.minOrNull()
    return Score(items, total, verdict, support, resistance)
}

// ---------- 市場信心溫度計 ----------

data class TempPart(val name: String, val value: Double, val detail: String)
data class Temperature(val value: Int, val level: String, val parts: List<TempPart>) {
    val summary get() = when (level) {
        "過熱" -> "追價的人很多，信心強但也最容易買在高點"
        "偏熱" -> "關注度高於平常，留意追高風險"
        "正常" -> "人氣在平常範圍"
        "偏冷" -> "關注度偏低，可能被冷落或市場有疑慮"
        else -> "幾乎沒人關注"
    }
}

fun levelOf(v: Double) = when {
    v >= 80 -> "過熱"
    v >= 60 -> "偏熱"
    v >= 40 -> "正常"
    v >= 20 -> "偏冷"
    else -> "冷清"
}

private fun lerp(x: Double, x0: Double, y0: Double, x1: Double, y1: Double): Double {
    val t = ((x - x0) / (x1 - x0)).coerceIn(0.0, 1.0)
    return y0 + (y1 - y0) * t
}

fun temperature(c: List<Candle>, chips: Chips?, newsBias: Double? = null): Temperature? {
    if (c.size < 25) return null
    val parts = ArrayList<TempPart>()
    val v5 = c.takeLast(5).map { it.volumeLots }.average()
    val v20 = c.takeLast(20).map { it.volumeLots }.average()
    if (v20 > 0) {
        val ratio = v5 / v20
        parts.add(TempPart("成交量熱度", lerp(ratio, 0.5, 10.0, 2.0, 95.0), "近 5 日均量是 20 日均量的 ${"%.2f".format(ratio)} 倍"))
    }
    if (chips != null && chips.inst.isNotEmpty()) {
        val fs = chips.streak { it.foreign }
        val ts = chips.streak { it.trust }
        val combined = fs + ts * 1.5
        parts.add(TempPart("法人信心", lerp(combined, -8.0, 5.0, 8.0, 95.0), "外資${streakText(fs)}、投信${streakText(ts)}"))
        val mc = chips.marginChangePct(20)
        if (mc != null) {
            val last = chips.margin.last()
            val ratio = if (last.margin > 0) last.short.toDouble() / last.margin * 100 else 0.0
            parts.add(TempPart("散戶熱度", lerp(mc, -15.0, 10.0, 15.0, 95.0), "融資 20 日 ${"%+.1f".format(mc)}%，券資比 ${"%.1f".format(ratio)}%"))
        }
    }
    if (newsBias != null) {
        parts.add(TempPart("新聞風向", lerp(newsBias, -2.0, 10.0, 2.0, 90.0), if (newsBias > 0) "近 7 天偏利多" else if (newsBias < 0) "近 7 天偏利空" else "近 7 天消息中性"))
    }
    val r = rsi(c.map { it.close }).last()
    if (r != null) parts.add(TempPart("價格情緒", r, "RSI14 = ${r.roundToInt()}"))
    if (parts.isEmpty()) return null
    val v = parts.map { it.value }.average()
    return Temperature(v.roundToInt(), levelOf(v), parts)
}

private fun streakText(n: Int) = when {
    n > 0 -> "連買 $n 天"
    n < 0 -> "連賣 ${-n} 天"
    else -> "無連續買賣"
}
