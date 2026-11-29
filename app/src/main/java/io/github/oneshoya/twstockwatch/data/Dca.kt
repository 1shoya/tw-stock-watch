package io.github.oneshoya.twstockwatch.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate

data class DcaPlan(val id: String, val code: String, val amount: Int, val day: Int)
data class DcaRecord(val id: String, val code: String, val date: String, val price: Double, val amount: Double, val shares: Long)

object Dca {
    private fun store(ctx: Context) = JsonStore(ctx, "dca")

    fun plans(ctx: Context): List<DcaPlan> {
        val a = store(ctx).arr("plans")
        return (0 until a.length()).map { val o = a.getJSONObject(it); DcaPlan(o.getString("id"), o.getString("code"), o.optInt("amount"), o.optInt("day")) }
    }

    fun savePlans(ctx: Context, list: List<DcaPlan>) =
        store(ctx).put("plans", JSONArray(list.map { JSONObject().put("id", it.id).put("code", it.code).put("amount", it.amount).put("day", it.day) }))

    fun records(ctx: Context): List<DcaRecord> {
        val a = store(ctx).arr("records")
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            DcaRecord(o.getString("id"), o.getString("code"), o.getString("date"), o.optDouble("price"), o.optDouble("amount"), o.optLong("shares"))
        }.sortedByDescending { it.date }
    }

    private fun saveRecords(ctx: Context, list: List<DcaRecord>) =
        store(ctx).put("records", JSONArray(list.map {
            JSONObject().put("id", it.id).put("code", it.code).put("date", it.date).put("price", it.price).put("amount", it.amount).put("shares", it.shares)
        }))

    /** 記錄一次扣款，股數與平均成本自動併入持股（零股，無條件捨去） */
    fun record(ctx: Context, code: String, amount: Double, price: Double): DcaRecord {
        val shares = (amount / price).toLong()
        val r = DcaRecord(System.currentTimeMillis().toString(), code, LocalDate.now(TAIPEI).toString(), price, amount, shares)
        saveRecords(ctx, records(ctx) + r)
        val h = Portfolio.holding(ctx, code)
        if (shares > 0) {
            val newShares = (h?.shares ?: 0) + shares
            val newCost = ((h?.cost ?: 0.0) * (h?.shares ?: 0) + price * shares) / newShares
            Portfolio.saveHolding(ctx, (h ?: Holding(code, 0, 0.0)).copy(shares = newShares, cost = newCost))
        }
        return r
    }

    fun deleteRecord(ctx: Context, id: String) = saveRecords(ctx, records(ctx).filter { it.id != id })

    /** 這個月實際扣款日：遇週末順延到週一 */
    fun chargeDate(plan: DcaPlan, month: LocalDate): LocalDate {
        var d = month.withDayOfMonth(plan.day.coerceIn(1, 28))
        while (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY) d = d.plusDays(1)
        return d
    }
}

data class BacktestResult(
    val months: Int,
    val invested: Double,
    val dcaValue: Double,
    val waitValue: Double,
    val waitCash: Double,
    val waitBuys: Int,
)

/**
 * 每月固定買 vs 等跌 10% 才買。每個月只用當時已知的價格（不偷看未來），未計手續費與股利。
 * 「等低點」：每月存下金額，收盤價比過去最高收盤低 10% 以上時，一次把現金全部買進。
 */
fun backtest(closes: List<Pair<LocalDate, Double>>, monthly: Double): BacktestResult? {
    if (closes.size < 12) return null
    var dcaShares = 0.0
    var waitShares = 0.0
    var cash = 0.0
    var peak = 0.0
    var buys = 0
    for ((_, p) in closes) {
        peak = maxOf(peak, p)
        dcaShares += monthly / p
        cash += monthly
        if (p <= peak * 0.9 && cash > 0) {
            waitShares += cash / p
            cash = 0.0
            buys++
        }
    }
    val last = closes.last().second
    return BacktestResult(closes.size, monthly * closes.size, dcaShares * last, waitShares * last + cash, cash, buys)
}

val DISCIPLINES = listOf(
    "持續投入比挑時機重要：固定金額、固定日期買，讓時間幫你平均成本。",
    "等低點常常等不到：現金放著不買，錯過的上漲往往比躲過的下跌多。",
    "分散是免費的保險：單一個股不要押太重，核心資產可以用指數型 ETF。",
    "進場前先寫好出場規則：什麼情況會賣，買之前就決定，不要臨時被情緒帶著走。",
    "大跌是持續買進的機會，不是停扣的理由：只要長期邏輯沒變，就照計畫扣款。",
    "定期再平衡：比重偏離太多時調回來，等於自動賣高買低。",
)
