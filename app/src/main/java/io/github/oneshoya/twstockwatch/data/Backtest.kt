package io.github.oneshoya.twstockwatch.data

import java.time.LocalDate
import java.util.Locale
import kotlin.math.pow
import kotlin.math.sqrt

/** 回測策略（規則固定、沒有歧義，全部在手機上計算） */
enum class Strategy(val label: String, val rule: String) {
    MA("均線突破", "收盤站上 N 日均線，隔天開盤買進；收盤跌破 N 日均線，隔天開盤賣出"),
    KD("KD 交叉", "K 由下往上穿越 D 且 K < 50，隔天開盤買進；K 由上往下穿越 D 且 K > 50，隔天開盤賣出"),
    BREAKOUT("帶量突破", "收盤站上前 40 日最高價且量 ≥ 50 日均量 1.5 倍，隔天開盤買進；收盤跌破 N 日均線，隔天開盤賣出"),
    RSI("RSI 逆勢", "RSI(14) 低於 30，隔天開盤買進；RSI(14) 高於 70，隔天開盤賣出"),
}

data class BtTrade(val buyDate: LocalDate, val buy: Double, val sellDate: LocalDate, val sell: Double, val ret: Double, val open: Boolean)

data class BtStats(
    val trades: List<BtTrade>,
    val totalRet: Double,
    val annual: Double?,
    val winRate: Double?,
    val avgWin: Double?,
    val avgLoss: Double?,
    val profitFactor: Double?,
    val maxDd: Double,
    val ddRecoverDays: Int?,
    val holdRet: Double,
    val benchRet: Double?,
    val inSample: Double?,
    val outSample: Double?,
    val blockedBuys: Int,
    val blockedSells: Int,
    val start: LocalDate,
    val end: LocalDate,
    val costPct: Double,
) {
    fun text(stock: StockInfo, s: Strategy, n: Int, stop: Double?, fee: Double, slip: Double): String = buildString {
        fun p(v: Double?) = if (v == null) "無" else String.format(Locale.US, "%+.1f%%", v * 100)
        appendLine("標的：${stock.name}（${stock.code}），期間 $start ～ $end，未還原權息日 K（FinMind）")
        appendLine("策略：${s.label}（${listOfNotNull(if (s == Strategy.MA || s == Strategy.BREAKOUT) "N=$n" else null, stop?.let { "停損 ${(it * 100).toInt()}%" }).joinToString("，").ifEmpty { "無停損" }}）— ${s.rule}")
        appendLine("成本：手續費 ${String.format(Locale.US, "%.4f", fee * 100)}% 買賣各一次、證交稅 0.3%、滑價每邊 ${slip * 100}%，來回合計約 ${String.format(Locale.US, "%.2f", costPct * 100)}%")
        appendLine("開盤漲停視為買不到（${blockedBuys} 次）、跌停鎖死視為賣不掉順延（${blockedSells} 次）")
        appendLine("結果：總報酬 ${p(totalRet)}，年化 ${p(annual)}，交易 ${trades.size} 次，勝率 ${winRate?.let { String.format(Locale.US, "%.0f%%", it * 100) } ?: "無"}，" +
            "平均獲利 ${p(avgWin)}、平均虧損 ${p(avgLoss)}，獲利因子 ${profitFactor?.let { String.format(Locale.US, "%.2f", it) } ?: "無"}")
        appendLine("最大回撤 ${p(-maxDd)}，回復期 ${ddRecoverDays?.let { "$it 個交易日" } ?: "尚未回復"}")
        appendLine("同期買進持有本股 ${p(holdRet)}；同期 0050 ${p(benchRet)}")
        appendLine("樣本內（前 70%）${p(inSample)}；樣本外（後 30%）${p(outSample)}")
        if (trades.size < 30) appendLine("⚠️ 交易次數少於 30 次，統計意義不足")
        appendLine("最近交易：")
        trades.takeLast(8).forEach {
            appendLine("  ${it.buyDate} 買 ${String.format(Locale.US, "%.2f", it.buy)} → ${it.sellDate} ${if (it.open) "（尚未出場）" else "賣"} ${String.format(Locale.US, "%.2f", it.sell)}　${p(it.ret)}")
        }
    }
}

object Backtest {
    /** 依策略算每天的買賣訊號（收盤後判斷） */
    private fun signals(c: List<Candle>, s: Strategy, n: Int): Pair<BooleanArray, BooleanArray> {
        val size = c.size
        val buy = BooleanArray(size); val sell = BooleanArray(size)
        val closes = c.map { it.close }
        val ma = sma(closes, n)
        when (s) {
            Strategy.MA -> for (i in 1 until size) {
                val m = ma[i] ?: continue; val pm = ma[i - 1] ?: continue
                buy[i] = closes[i] > m && closes[i - 1] <= pm
                sell[i] = closes[i] < m
            }
            Strategy.KD -> {
                val k = kd(c)
                for (i in 1 until size) {
                    val k0 = k.k[i - 1] ?: continue; val d0 = k.d[i - 1] ?: continue
                    val k1 = k.k[i] ?: continue; val d1 = k.d[i] ?: continue
                    buy[i] = k0 <= d0 && k1 > d1 && k1 < 50
                    sell[i] = k0 >= d0 && k1 < d1 && k1 > 50
                }
            }
            Strategy.BREAKOUT -> for (i in 50 until size) {
                buy[i] = Patterns.isBreakout(c, i)
                sell[i] = ma[i]?.let { closes[i] < it } ?: false
            }
            Strategy.RSI -> {
                val r = rsi(closes)
                for (i in 0 until size) { buy[i] = (r[i] ?: 50.0) < 30; sell[i] = (r[i] ?: 50.0) > 70 }
            }
        }
        return buy to sell
    }

    private fun annualize(ret: Double, days: Int) = if (days < 60) null else (1 + ret).pow(252.0 / days) - 1

    /**
     * 隔天開盤成交。[stop] 例如 0.08 代表收盤跌破成本 8% 隔天賣出。
     * [fee] 單邊手續費比例（已含折扣），證交稅 0.3% 於賣出時扣。
     */
    fun run(c: List<Candle>, bench: List<Candle>?, s: Strategy, n: Int, stop: Double?, fee: Double, slip: Double): BtStats {
        val (buySig, sellSig) = signals(c, s, n)
        val tax = 0.003
        val trades = ArrayList<BtTrade>()
        val equity = DoubleArray(c.size) { 1.0 }
        var cash = 1.0
        var shares = 0.0
        var entry = 0.0; var entryDate: LocalDate? = null; var entryCost = 0.0
        var pendingBuy = false; var pendingSell = false
        var blockedBuys = 0; var blockedSells = 0
        for (i in c.indices) {
            val d = c[i]
            val prev = if (i > 0) c[i - 1].close else d.open
            if (pendingBuy && shares == 0.0) {
                if (d.open >= prev * 1.095) { blockedBuys++ } else {
                    val px = d.open * (1 + slip)
                    entryCost = cash
                    shares = cash / (px * (1 + fee)); cash = 0.0
                    entry = px; entryDate = d.date
                }
                pendingBuy = false
            } else if (pendingSell && shares > 0) {
                if (d.open <= prev * 0.905 && d.high == d.low) { blockedSells++ } else {
                    val px = d.open * (1 - slip)
                    cash = shares * px * (1 - fee - tax); shares = 0.0
                    trades.add(BtTrade(entryDate!!, entry, d.date, px, cash / entryCost - 1, false))
                    pendingSell = false
                }
            }
            equity[i] = cash + shares * d.close
            if (shares == 0.0 && buySig[i]) pendingBuy = true
            if (shares > 0 && (sellSig[i] || (stop != null && d.close < entry * (1 - stop)))) pendingSell = true
        }
        if (shares > 0) {
            val last = c.last()
            val v = shares * last.close * (1 - fee - tax)
            trades.add(BtTrade(entryDate!!, entry, last.date, last.close, v / entryCost - 1, true))
        }
        // 最大回撤與回復期
        var peak = equity[0]; var peakIdx = 0; var maxDd = 0.0; var ddPeakIdx = 0; var ddTroughIdx = 0
        for (i in equity.indices) {
            if (equity[i] > peak) { peak = equity[i]; peakIdx = i }
            val dd = 1 - equity[i] / peak
            if (dd > maxDd) { maxDd = dd; ddPeakIdx = peakIdx; ddTroughIdx = i }
        }
        val recover = (ddTroughIdx until equity.size).firstOrNull { equity[it] >= equity[ddPeakIdx] }?.let { it - ddTroughIdx }
        val total = equity.last() - 1
        val wins = trades.filter { it.ret > 0 }; val losses = trades.filter { it.ret <= 0 }
        val split = (c.size * 0.7).toInt().coerceIn(1, c.size - 1)
        val benchRet = bench?.let { b ->
            val s0 = b.firstOrNull { !it.date.isBefore(c.first().date) }; val s1 = b.lastOrNull()
            if (s0 != null && s1 != null && s0.close > 0) s1.close / s0.close - 1 else null
        }
        return BtStats(
            trades, total, annualize(total, c.size),
            if (trades.isEmpty()) null else wins.size.toDouble() / trades.size,
            wins.takeIf { it.isNotEmpty() }?.map { it.ret }?.average(),
            losses.takeIf { it.isNotEmpty() }?.map { it.ret }?.average(),
            if (losses.isEmpty() || losses.sumOf { it.ret } == 0.0) null else wins.sumOf { it.ret } / -losses.sumOf { it.ret },
            maxDd, recover, c.last().close / c.first().close - 1, benchRet,
            equity[split - 1] - 1, equity.last() / equity[split - 1] - 1,
            blockedBuys, blockedSells, c.first().date, c.last().date, fee * 2 + tax + slip * 2,
        )
    }

    /** 日報酬對 0050 的 beta（給組合風險用） */
    fun beta(c: List<Candle>, bench: List<Candle>): Double? {
        val bm = bench.associate { it.date to it.close }
        val pairs = ArrayList<Pair<Double, Double>>()
        for (i in 1 until c.size) {
            val b0 = bm[c[i - 1].date] ?: continue; val b1 = bm[c[i].date] ?: continue
            pairs.add((c[i].close / c[i - 1].close - 1) to (b1 / b0 - 1))
        }
        if (pairs.size < 60) return null
        val mx = pairs.map { it.second }.average(); val my = pairs.map { it.first }.average()
        val cov = pairs.sumOf { (it.first - my) * (it.second - mx) }
        val v = pairs.sumOf { (it.second - mx) * (it.second - mx) }
        return if (v == 0.0) null else cov / v
    }

    fun vol(c: List<Candle>): Double? {
        if (c.size < 30) return null
        val r = (1 until c.size).map { c[it].close / c[it - 1].close - 1 }
        val m = r.average()
        return sqrt(r.sumOf { (it - m) * (it - m) } / (r.size - 1)) * sqrt(252.0)
    }
}
