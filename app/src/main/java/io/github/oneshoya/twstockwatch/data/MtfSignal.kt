package io.github.oneshoya.twstockwatch.data

import java.time.LocalDate
import java.time.temporal.IsoFields

/**
 * 多時區均線燈號：5 分、60 分、日、週、月各自看均線位置、排列、斜率與交叉，
 * 給「偏多／盤整／偏空」三色燈，再把長短時區合起來給一句結論。
 * 這個檔只放純計算，不碰網路，方便單獨測試。
 */
enum class Tf(val label: String, val horizon: String) {
    M5("5 分", "短"),
    H1("60 分", "短中"),
    D("日", "中"),
    W("週", "中長"),
    M("月", "長"),
}

enum class Light(val label: String) { BULL("偏多"), NEUTRAL("盤整"), BEAR("偏空"), NONE("資料不足") }

/** 一根 K 棒，只需要收盤與時間標籤 */
data class TfBar(val label: String, val close: Double)

data class TfSignal(
    val tf: Tf,
    val light: Light,
    /** -4～+4，越大越偏多 */
    val score: Int,
    val close: Double?,
    val ma5: Double?,
    val ma10: Double?,
    val ma20: Double?,
    val ma60: Double?,
    /** 最近幾根的交叉、站上跌破等事件 */
    val events: List<String>,
    /** 排列與斜率等狀態 */
    val states: List<String>,
    /** 最後一根 K 棒的時間 */
    val asOf: String?,
    val error: String? = null,
)

data class MtfSummary(val headline: String, val detail: String, val light: Light)

object Mtf {
    /** 交叉事件只看最近幾根，避免太舊的訊號一直掛著 */
    private const val RECENT = 3

    fun failed(tf: Tf, msg: String) =
        TfSignal(tf, Light.NONE, 0, null, null, null, null, null, emptyList(), emptyList(), null, msg)

    fun evaluate(tf: Tf, bars: List<TfBar>): TfSignal {
        if (bars.size < 21) return failed(tf, "K 棒不足 21 根，無法算 MA20")
        val closes = bars.map { it.close }
        val m5 = sma(closes, 5)
        val m10 = sma(closes, 10)
        val m20 = sma(closes, 20)
        val m60 = sma(closes, 60)
        val i = closes.lastIndex
        val c = closes[i]
        val a5 = m5[i]!!; val a10 = m10[i]!!; val a20 = m20[i]!!; val a60 = m60[i]

        var score = 0
        val states = ArrayList<String>()
        val events = ArrayList<String>()

        // 1. 價格在 MA20 之上或之下
        if (c > a20) { score++; states.add("價在 MA20 上") } else if (c < a20) { score--; states.add("價在 MA20 下") }
        // 2. 短均在中均之上（MA5 vs MA20）
        if (a5 > a20) score++ else if (a5 < a20) score--
        // 3. MA20 斜率（和 3 根前比）
        val prev20 = m20.getOrNull(i - RECENT)
        if (prev20 != null) {
            when {
                a20 > prev20 -> { score++; states.add("MA20 上彎") }
                a20 < prev20 -> { score--; states.add("MA20 下彎") }
            }
        }
        // 4. 均線排列
        val bullStack = a5 > a10 && a10 > a20 && (a60 == null || a20 > a60)
        val bearStack = a5 < a10 && a10 < a20 && (a60 == null || a20 < a60)
        if (bullStack) { score++; states.add(if (a60 != null) "多頭排列（5>10>20>60）" else "多頭排列（5>10>20）") }
        if (bearStack) { score--; states.add(if (a60 != null) "空頭排列（5<10<20<60）" else "空頭排列（5<10<20）") }
        if (a60 != null && !bullStack && !bearStack) states.add(if (c > a60) "價在 MA60 上" else "價在 MA60 下")

        // 交叉事件（最近 RECENT 根內）
        val closeN: List<Double?> = closes
        crossEvent(m5, m20, "MA5 上穿 MA20（黃金交叉）", "MA5 下穿 MA20（死亡交叉）")?.let { events.add(it) }
        crossEvent(m5, m10, "MA5 上穿 MA10", "MA5 下穿 MA10")?.let { events.add(it) }
        crossEvent(m20, m60, "MA20 上穿 MA60（中長黃金交叉）", "MA20 下穿 MA60（中長死亡交叉）")?.let { events.add(it) }
        crossEvent(closeN, m20, "收盤站上 MA20", "收盤跌破 MA20")?.let { events.add(it) }

        val light = when {
            score >= 2 -> Light.BULL
            score <= -2 -> Light.BEAR
            else -> Light.NEUTRAL
        }
        return TfSignal(tf, light, score, c, a5, a10, a20, a60, events, states, bars.last().label)
    }

    /** 最近 RECENT 根內最新的一次交叉；沒有就回 null */
    private fun crossEvent(a: List<Double?>, b: List<Double?>, up: String, down: String): String? {
        val n = minOf(a.size, b.size)
        for (i in n - 1 downTo maxOf(1, n - RECENT)) {
            val a0 = a[i - 1]; val b0 = b[i - 1]; val a1 = a[i]; val b1 = b[i]
            if (a0 == null || b0 == null || a1 == null || b1 == null) continue
            val ago = n - 1 - i
            val tag = if (ago == 0) "（最新一根）" else "（$ago 根前）"
            if (a0 <= b0 && a1 > b1) return up + tag
            if (a0 >= b0 && a1 < b1) return down + tag
        }
        return null
    }

    /** 日 K 轉週 K（ISO 週，週一到週五同一根） */
    fun weekly(daily: List<Candle>): List<TfBar> =
        daily.groupBy { it.date.get(IsoFields.WEEK_BASED_YEAR) * 100 + it.date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) }
            .toSortedMap()
            .map { (_, v) -> TfBar(v.first().date.toString().substring(5) + " 週", v.last().close) }

    fun daily(daily: List<Candle>): List<TfBar> = daily.map { TfBar(it.date.toString(), it.close) }

    /**
     * 月 K：用每月收盤；當月還沒收完時用 [live]（盤中價或最新日收盤）補上當月這根。
     */
    fun monthly(months: List<Pair<LocalDate, Double>>, live: Pair<LocalDate, Double>?): List<TfBar> {
        val map = sortedMapOf<Int, Pair<LocalDate, Double>>()
        months.forEach { map[it.first.year * 100 + it.first.monthValue] = it }
        if (live != null) map[live.first.year * 100 + live.first.monthValue] = live
        return map.values.map { TfBar("%d-%02d".format(it.first.year, it.first.monthValue), it.second) }
    }

    /** 日 K 補上今天盤中這根（FinMind 收盤後才會有當天資料） */
    fun withLive(daily: List<Candle>, today: LocalDate, last: Double?): List<Candle> {
        if (last == null || daily.isEmpty()) return daily
        val tail = daily.last()
        return when {
            tail.date == today -> daily.dropLast(1) + tail.copy(close = last, high = maxOf(tail.high, last), low = minOf(tail.low, last))
            tail.date.isBefore(today) -> daily + Candle(today, last, last, last, last, 0)
            else -> daily
        }
    }

    fun summarize(signals: List<TfSignal>): MtfSummary {
        fun l(tf: Tf) = signals.firstOrNull { it.tf == tf }?.light ?: Light.NONE
        val valid = signals.filter { it.light != Light.NONE }
        if (valid.size < 3) return MtfSummary("資料不足", "可用的時區少於 3 個，先不下結論。", Light.NONE)
        val bulls = valid.count { it.light == Light.BULL }
        val bears = valid.count { it.light == Light.BEAR }

        fun group(vararg tfs: Tf): Light {
            val ls = tfs.map { l(it) }.filter { it != Light.NONE }
            return when {
                ls.isEmpty() -> Light.NONE
                ls.all { it == Light.BULL } -> Light.BULL
                ls.all { it == Light.BEAR } -> Light.BEAR
                ls.count { it == Light.BULL } > ls.count { it == Light.BEAR } && ls.none { it == Light.BEAR } -> Light.BULL
                ls.count { it == Light.BEAR } > ls.count { it == Light.BULL } && ls.none { it == Light.BULL } -> Light.BEAR
                else -> Light.NEUTRAL
            }
        }
        val long = group(Tf.W, Tf.M)
        val mid = l(Tf.D)
        val short = group(Tf.M5, Tf.H1)
        val count = "（${valid.size} 個時區：$bulls 多、$bears 空、${valid.size - bulls - bears} 盤整）"

        return when {
            bulls == valid.size -> MtfSummary("全時區偏多 $count", "長中短均線同向向上，趨勢最強；但短線乖離大時別追高，可等 5 分／60 分回測均線再進。", Light.BULL)
            bears == valid.size -> MtfSummary("全時區偏空 $count", "長中短均線同向向下，先避開；等短時區先翻多、日線站回 MA20 再考慮。", Light.BEAR)
            long == Light.BULL && short == Light.BEAR -> MtfSummary("長多短空 $count", "大方向向上、短線在回檔。偏多操作者可等 5 分或 60 分重新轉多（例如 MA5 上穿 MA20）再找買點。", Light.NEUTRAL)
            long == Light.BEAR && short == Light.BULL -> MtfSummary("長空短多 $count", "大方向仍向下，短線只是反彈；要做也以短打為主、快進快出，碰到週／日均線壓力要小心。", Light.NEUTRAL)
            long == Light.BULL && mid == Light.BULL -> MtfSummary("中長線偏多 $count", "週月與日線都向上，短線方向不一；回檔不破日 MA20 都算健康。", Light.BULL)
            long == Light.BEAR && mid == Light.BEAR -> MtfSummary("中長線偏空 $count", "週月與日線都向下，短線反彈先看成逃命波，站回日 MA20 前不急著接。", Light.BEAR)
            bulls >= bears + 2 -> MtfSummary("多數偏多 $count", "多方占優，但時區之間還沒完全同向，可等更多時區翻多確認。", Light.BULL)
            bears >= bulls + 2 -> MtfSummary("多數偏空 $count", "空方占優，持股留意停損，空手先觀望。", Light.BEAR)
            else -> MtfSummary("方向分歧 $count", "各時區方向不一致，盤整機率高，觀望或縮小部位。", Light.NEUTRAL)
        }
    }
}
