package io.github.oneshoya.twstockwatch.data

import java.util.Locale
import kotlin.math.abs

/** 圖上的一條輔助線，索引是 K 線陣列的位置 */
data class Seg(val i0: Int, val p0: Double, val i1: Int, val p1: Double, val kind: SegKind)

enum class SegKind { KEY, TARGET, UPPER, LOWER }

/** status：1 向上突破、0 整理中、-1 向下跌破（或做頭中的空方型態） */
data class Pattern(
    val type: String,
    val name: String,
    val status: String,
    val dir: Int,
    val pivot: Double,
    val target: Double,
    val note: String,
    val lines: List<Seg> = emptyList(),
)

data class TemplateItem(val label: String, val ok: Boolean?)

/** 一檔股票的型態雷達結果 */
data class RadarResult(
    val code: String,
    val name: String,
    val industry: String?,
    val close: Double,
    val chgPct: Double?,
    val rs: Int?,
    val template: List<TemplateItem>,
    val fromHi: Double?,
    val toPivot: Double?,
    val r21: Double?,
    val val20: Double,
    val breakout: Boolean,
    val pullback: Boolean,
    val contraction: Boolean,
    val patterns: List<Pattern>,
) {
    val ttScore get() = template.count { it.ok == true }
    val ttFull get() = template.size == 8 && template.all { it.ok == true }
}

val PATTERN_TYPES = listOf(
    "cup" to "杯柄", "asc" to "上升三角", "desc" to "下降三角", "sym" to "對稱三角", "dbot" to "W底", "dtop" to "M頭",
)

/**
 * 用簡單規則辨識常見型態。這些都是簡化判斷，結果要配合圖上的輔助線自己確認。
 * 規則是自己寫的：轉折點用左右各 k 根的高低點，型態再用幾個比例條件過濾。
 */
object Patterns {
    private fun f2(v: Double) = String.format(Locale.US, "%.2f", v)
    private fun pct(v: Double) = String.format(Locale.US, "%.0f%%", v * 100)

    const val REACHED = "已達目標"

    /**
     * 突破（跌破）之後，第一根最高價碰到目標（向下則最低價碰到目標）的位置；還沒碰到就是 null。
     * 用來標出「目標價已經達成、型態已經走完」，避免股價早就漲過頭了還秀舊目標。
     */
    fun targetHit(c: List<Candle>, from: Int, target: Double, up: Boolean): Int? =
        (maxOf(0, from) until c.size).firstOrNull { if (up) c[it].high >= target else c[it].low <= target }

    private fun reachedNote(c: List<Candle>, from: Int, hit: Int, target: Double, up: Boolean): String {
        val last = c[c.size - 1].close
        val beyond = if (up) last / target - 1 else 1 - last / target
        return "⚠️ 目標 ${f2(target)} 已在 ${c[hit].date.monthValue}/${c[hit].date.dayOfMonth} 達成（${if (up) "突破" else "跌破"}後第 ${hit - from} 日），" +
            "型態已經走完，目前收盤${if (beyond >= 0) "已${if (up) "超過" else "低於"}目標 ${pct(beyond)}" else "從目標回落 ${pct(-beyond)}"}，這個目標價不再適用。"
    }

    fun swingHighs(c: List<Candle>, k: Int, from: Int = 0): List<Int> =
        (maxOf(from, k) until c.size - k).filter { i -> (i - k..i + k).all { j -> c[j].high <= c[i].high } && (i - k until i).all { c[it].high < c[i].high } }

    fun swingLows(c: List<Candle>, k: Int, from: Int = 0): List<Int> =
        (maxOf(from, k) until c.size - k).filter { i -> (i - k..i + k).all { j -> c[j].low >= c[i].low } && (i - k until i).all { c[it].low > c[i].low } }

    fun detect(c: List<Candle>): List<Pattern> {
        if (c.size < 60) return emptyList()
        val cp = cup(c)
        val tri = triangle(c)
        val triStart = tri?.lines?.firstOrNull()?.i0 ?: Int.MAX_VALUE
        // 三角形裡面的來回震盪、杯柄的兩個杯緣，都很容易被誤判成 W 底或 M 頭，重疊時以前者為準
        fun keep(p: Pattern?) = p != null && (p.lines.firstOrNull()?.i0 ?: 0) < triStart - 5
        val db = doubleBottom(c)?.takeIf { keep(it) }
        val dt = doubleTop(c)?.takeIf { keep(it) && cp == null }
        return listOfNotNull(cp, tri, db, dt)
    }

    // ---------- 杯柄 ----------
    fun cup(c: List<Candle>): Pattern? {
        val n = c.size
        if (n < 60) return null
        val lips = swingHighs(c, 5, maxOf(0, n - 200)).filter { it <= n - 25 }.reversed()
        for (i in lips) {
            val hi = c[i].high
            // 杯底
            var b = i + 1
            for (j in i + 1 until n - 1) if (c[j].low < c[b].low) b = j
            val lb = c[b].low
            val depth = (hi - lb) / hi
            // O'Neil：杯深一般 12%～33%，波動大的市場可到 50%
            if (depth !in 0.12..0.50 || b - i < 7) continue
            // 杯子之前要有一段至少 30% 的上漲
            val priorLow = (maxOf(0, i - 120) until i).minOfOrNull { c[it].low } ?: continue
            if (hi < priorLow * 1.30) continue
            // 右杯緣（不含今天，今天拿來判斷突破）
            if (b + 1 > n - 2) continue
            var r = b + 1
            for (j in b + 1..n - 2) if (c[j].high > c[r].high) r = j
            val hr = c[r].high
            if (hr < hi * 0.92 || hr > hi * 1.10 || r - b < 7) continue
            val len = r - i
            // 杯長約 7 週到 6 個月
            if (len !in 30..130) continue
            // 柄部
            val handleLen = n - 1 - r
            // 柄部 1～4 週
            if (handleLen !in 5..25) continue
            val hl = (r + 1 until n).minOf { c[it].low }
            val drop = (hr - hl) / hr
            // 柄部回檔不超過 12%，也不超過杯子回升段的 1/3，且要在杯子上半部
            if (drop !in 0.02..0.12 || hr - hl > (hr - lb) / 3 || hl < lb + (hr - lb) * 0.5) continue
            val last = c[n - 1].close
            val broke = last > hr
            if (!broke && last < hl) continue
            // StockCharts 量幅：右杯緣到杯底的距離，從突破點往上加
            val target = hr + (hr - lb)
            return Pattern(
                "cup", "杯柄", if (broke) "向上突破" else "柄部整理中", if (broke) 1 else 0, hr, target,
                "杯深 ${pct(depth)}${if (depth > 0.33) "（偏深）" else ""}、杯長 $len 日、柄部 $handleLen 日回檔 ${pct(drop)}；目標價＝突破價＋杯深",
                listOf(Seg(i, hi, n - 1, hr, SegKind.KEY), Seg(r, target, n - 1, target, SegKind.TARGET)),
            )
        }
        return null
    }

    // ---------- 三角收斂 ----------
    private fun fit(xs: List<Int>, ys: List<Double>): Pair<Double, Double> {
        val mx = xs.average(); val my = ys.average()
        var num = 0.0; var den = 0.0
        for (k in xs.indices) { num += (xs[k] - mx) * (ys[k] - my); den += (xs[k] - mx) * (xs[k] - mx) }
        val slope = if (den == 0.0) 0.0 else num / den
        return slope to (my - slope * mx)
    }

    fun triangle(c: List<Candle>): Pattern? {
        val n = c.size
        for (w in listOf(60, 45)) {
            if (n < w + 5) continue
            val s = n - w
            val hs = swingHighs(c, 3, s).filter { it < n - 3 }
            val ls = swingLows(c, 3, s).filter { it < n - 3 }
            if (hs.size < 2 || ls.size < 2) continue
            val (su, bu) = fit(hs, hs.map { c[it].high })
            val (sl, bl) = fit(ls, ls.map { c[it].low })
            val m = (s until n).map { c[it].close }.average()
            val tu = hs.count { abs(c[it].high - (su * it + bu)) <= m * 0.015 }
            val tl = ls.count { abs(c[it].low - (sl * it + bl)) <= m * 0.015 }
            if (maxOf(tu, tl) < 3 || minOf(tu, tl) < 2) continue
            val u0 = su * s + bu; val u1 = su * (n - 1) + bu
            val l0 = sl * s + bl; val l1 = sl * (n - 1) + bl
            if (u1 <= l1 || u0 <= l0) continue
            if (u1 - l1 > (u0 - l0) * 0.65) continue
            // 整理期間（扣掉最後 5 根）大部分收盤要在兩條線之間
            val inside = (s until n - 5).count { i -> val cl = c[i].close; cl <= (su * i + bu) * 1.02 && cl >= (sl * i + bl) * 0.98 }
            if (inside < (w - 5) * 0.85) continue
            val pu = su / m * 100; val pl = sl / m * 100
            val flat = 0.06
            val (type, name) = when {
                abs(pu) <= flat && pl > flat -> "asc" to "上升三角"
                abs(pl) <= flat && pu < -flat -> "desc" to "下降三角"
                pu < -flat && pl > flat -> "sym" to "對稱三角"
                else -> continue
            }
            // Bulkowski 量幅：型態內最高峰到最低谷
            val h = hs.maxOf { c[it].high } - ls.minOf { c[it].low }
            val last = c[n - 1].close
            val (status, dir) = when {
                last > u1 -> "向上突破" to 1
                last < l1 -> "向下跌破" to -1
                else -> "收斂中" to 0
            }
            val target = when {
                dir > 0 -> u1 + h
                dir < 0 -> l1 - h
                type == "desc" -> l1 - h
                else -> u1 + h
            }
            // Bulkowski 統計的量幅達成率：上升三角 70%／44%、對稱三角 58%／36%（向上／向下）
            val rate = when (type) {
                "asc" -> if (dir < 0) 0.44 else 0.70
                "sym" -> if (dir < 0) 0.36 else 0.58
                else -> null
            }
            val conservative = rate?.let { if (target < u1) l1 - h * it else u1 + h * it }
            // 突破日＝最後一段連續收在線外的第一根（整理期間偶爾刺出線外不算），從那天起檢查是否已碰到目標
            fun outside(i: Int) = if (dir > 0) c[i].close > su * i + bu else c[i].close < sl * i + bl
            val cross = if (dir == 0) null else {
                var i = n - 1
                while (i - 1 >= s && outside(i - 1)) i--
                i
            }
            val hit = cross?.let { targetHit(c, it, target, dir > 0) }
            return Pattern(
                type, name, if (hit != null) REACHED else status, dir, u1, target,
                (if (cross != null && hit != null) reachedNote(c, cross, hit, target, dir > 0) else "") +
                "壓力線斜率 ${String.format(Locale.US, "%+.2f", pu)}%/日、支撐線斜率 ${String.format(Locale.US, "%+.2f", pl)}%/日，" +
                    "碰壓力線 $tu 次、支撐線 $tl 次，支撐線目前在 ${f2(l1)}；目標價為型態高度等幅推算" +
                    (conservative?.let { "，保守目標 ${f2(it)}" } ?: ""),
                listOf(Seg(s, u0, n - 1, u1, SegKind.UPPER), Seg(s, l0, n - 1, l1, SegKind.LOWER), Seg(n - 10, target, n - 1, target, SegKind.TARGET)),
            )
        }
        return null
    }

    // ---------- W 底 / M 頭 ----------
    fun doubleBottom(c: List<Candle>): Pattern? = double(c, bottom = true)
    fun doubleTop(c: List<Candle>): Pattern? = double(c, bottom = false)

    private fun double(c: List<Candle>, bottom: Boolean): Pattern? {
        val n = c.size
        val pts = if (bottom) swingLows(c, 5, maxOf(0, n - 130)) else swingHighs(c, 5, maxOf(0, n - 130))
        fun p(i: Int) = if (bottom) c[i].low else c[i].high
        for (bi in pts.indices.reversed().take(3)) {
            val b = pts[bi]
            for (ai in bi - 1 downTo 0) {
                val a = pts[ai]
                val gap = b - a
                if (gap < 10) continue
                if (gap > 60) break
                val diff = abs(p(a) - p(b)) / minOf(p(a), p(b))
                // Bulkowski：兩個底差 4% 以內、兩個頭差 3% 以內
                if (diff > (if (bottom) 0.04 else 0.03)) continue
                val extreme = if (bottom) minOf(p(a), p(b)) else maxOf(p(a), p(b))
                // 兩點之間不能有更低（更高）的點
                val between = (a..b)
                if (bottom && between.any { c[it].low < extreme * 0.995 }) continue
                if (!bottom && between.any { c[it].high > extreme * 1.005 }) continue
                val neck = if (bottom) between.maxOf { c[it].high } else between.minOf { c[it].low }
                val height = abs(neck - extreme)
                // 中間的反彈（回檔）至少 10%
                if (height / extreme < 0.10) continue
                // 第二個點之後不能破底（過頂）
                val after = (b + 1 until n)
                if (bottom && after.any { c[it].low < extreme * 0.97 }) continue
                if (!bottom && after.any { c[it].high > extreme * 1.03 }) continue
                val crossIdx = after.firstOrNull { if (bottom) c[it].close > neck else c[it].close < neck }
                val last = c[n - 1].close
                val target = if (bottom) neck + height else neck - height
                var status: String
                val dir: Int
                var head = ""
                if (crossIdx != null) {
                    if (n - 1 - crossIdx > 25) continue // 突破太久了，型態已經走完
                    if (bottom && last < neck * 0.97) continue
                    if (!bottom && last > neck * 1.03) continue
                    status = if (bottom) "向上突破" else "向下跌破"; dir = if (bottom) 1 else -1
                    targetHit(c, crossIdx, target, bottom)?.let { hit ->
                        status = REACHED
                        head = reachedNote(c, crossIdx, hit, target, bottom)
                    }
                } else {
                    if (n - 1 - b > 40) continue
                    status = if (bottom) "打底中" else "做頭中"; dir = if (bottom) 0 else -1
                }
                return Pattern(
                    if (bottom) "dbot" else "dtop", if (bottom) "W底" else "M頭", status, dir, neck, target,
                    head + "兩個${if (bottom) "底" else "頭"}相距 $gap 日、差距 ${String.format(Locale.US, "%.1f", diff * 100)}%、${if (bottom) "反彈" else "回檔"} ${pct(height / extreme)}；" +
                        "目標價為頸線加減型態高度，保守目標 ${f2(if (bottom) neck + height * 0.72 else neck - height * 0.55)}",
                    listOf(Seg(a, neck, n - 1, neck, SegKind.KEY), Seg(a, p(a), b, p(b), SegKind.LOWER), Seg(maxOf(b, n - 15), target, n - 1, target, SegKind.TARGET)),
                )
            }
        }
        return null
    }

    // ---------- 突破、拉回、收斂 ----------
    private fun avgVol(c: List<Candle>, end: Int, len: Int): Double {
        val s = maxOf(0, end - len)
        if (end <= s) return 0.0
        return (s until end).map { c[it].volumeLots.toDouble() }.average()
    }

    /** 第 i 根是否為帶量突破：收盤站上前 40 日最高，且量 ≥ 前 50 日均量 1.5 倍 */
    fun isBreakout(c: List<Candle>, i: Int): Boolean {
        if (i < 50) return false
        val prevHigh = (i - 40 until i).maxOf { c[it].high }
        val av = avgVol(c, i, 50)
        return c[i].close > prevHigh && av > 0 && c[i].volumeLots >= av * 1.5
    }

    fun breakout(c: List<Candle>) = c.size > 50 && isBreakout(c, c.size - 1)

    /** 10 日內有過帶量突破，現在量縮回到突破價附近 */
    fun pullback(c: List<Candle>): Boolean {
        val n = c.size
        if (n < 62 || breakout(c)) return false
        val j = (n - 11..n - 2).lastOrNull { isBreakout(c, it) } ?: return false
        val level = (j - 40 until j).maxOf { c[it].high }
        val last = c[n - 1].close
        val peak = (j until n).maxOf { c[it].close }
        val recentVol = (n - 3 until n).map { c[it].volumeLots.toDouble() }.average()
        return last in level * 0.97..level * 1.05 && last < peak * 0.99 && recentVol < avgVol(c, j, 50)
    }

    /**
     * 波動收斂（參考 Minervini VCP）：近 100 日高點之後的回檔至少 2 段、一段比一段淺，
     * 第一段不超過 50%、最後一段 10% 以內，最近量縮，股價離最後一段高點 6% 以內，之前有 30% 以上漲幅。
     */
    fun contraction(c: List<Candle>): Boolean {
        val n = c.size
        if (n < 120) return false
        val s0 = n - 100
        val top = (s0 until n).maxBy { c[it].high }
        val priorLow = (maxOf(0, top - 120) until top).minOfOrNull { c[it].low } ?: return false
        if (c[top].high < priorLow * 1.30) return false
        val highs = swingHighs(c, 3, top).filter { it >= top } .let { if (top !in it) listOf(top) + it else it }
        val depths = ArrayList<Double>()
        var lastHigh = c[top].high
        for ((k, h) in highs.withIndex()) {
            val end = if (k + 1 < highs.size) highs[k + 1] else n
            if (end - h < 3) continue
            val lo = (h + 1 until end).minOf { c[it].low }
            depths.add((c[h].high - lo) / c[h].high)
            lastHigh = c[h].high
        }
        if (depths.size < 2 || depths.size > 6) return false
        if (depths.first() > 0.50 || depths.last() > 0.10) return false
        if ((1 until depths.size).any { depths[it] >= depths[it - 1] }) return false
        return avgVol(c, n, 10) < avgVol(c, n, 50) * 0.9 && c[n - 1].close >= lastHigh * 0.94
    }

    // ---------- 趨勢樣板 ----------
    /** Minervini 趨勢樣板 8 項。資料不夠時該項為 null */
    fun template(c: List<Candle>, rs: Int?): List<TemplateItem> {
        val closes = c.map { it.close }
        val n = c.size
        val last = closes.lastOrNull() ?: return emptyList()
        val ma50 = sma(closes, 50); val ma150 = sma(closes, 150); val ma200 = sma(closes, 200)
        val m50 = ma50.last(); val m150 = ma150.last(); val m200 = ma200.last()
        val m200ago = if (n > 22) ma200[n - 22] else null
        val yr = c.takeLast(250)
        val hi = yr.maxOf { it.high }; val lo = yr.minOf { it.low }
        fun both(a: Double?, b: Double?, f: (Double, Double) -> Boolean) = if (a == null || b == null) null else f(a, b)
        return listOf(
            TemplateItem("股價在 150 日與 200 日均線之上", if (m150 == null || m200 == null) null else last > m150 && last > m200),
            TemplateItem("150 日均線在 200 日均線之上", both(m150, m200) { a, b -> a > b }),
            TemplateItem("200 日均線至少上揚 1 個月", both(m200, m200ago) { a, b -> a > b }),
            TemplateItem("50 日均線在 150 與 200 日均線之上", if (m50 == null || m150 == null || m200 == null) null else m50 > m150 && m50 > m200),
            TemplateItem("股價在 50 日均線之上", m50?.let { last > it }),
            TemplateItem("比一年低點高 30% 以上", if (yr.size < 200) null else last >= lo * 1.30),
            TemplateItem("距一年高點 25% 以內", if (yr.size < 200) null else last >= hi * 0.75),
            TemplateItem("RS 強度 ≥ 70", rs?.let { it >= 70 }),
        )
    }

    /** 從 K 線算出整份雷達結果 */
    fun analyze(stock: StockInfo, industry: String?, c: List<Candle>, rs: Int?): RadarResult? {
        if (c.size < 30) return null
        val n = c.size
        val last = c[n - 1].close
        val prev = c[n - 2].close
        val pats = detect(c)
        val yr = c.takeLast(250)
        val hi = yr.maxOf { it.high }
        val pivot = pats.firstOrNull()?.pivot ?: (maxOf(0, n - 41) until n - 1).maxOf { c[it].high }
        val val20 = c.takeLast(20).map { it.close * it.volumeLots * 1000 }.average() / 1e8
        return RadarResult(
            stock.code, stock.name, industry, last, if (prev > 0) (last - prev) / prev * 100 else null, rs,
            template(c, rs), (last / hi - 1) * 100, (last / pivot - 1) * 100,
            if (n > 21) (last / c[n - 22].close - 1) * 100 else null, val20,
            breakout(c), pullback(c), contraction(c), pats,
        )
    }
}
