package io.github.oneshoya.twstockwatch.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 資料來源（依優先順序）：
 * - 股票清單：證交所 OpenAPI、櫃買中心 OpenAPI（官方開放資料），每天快取一次
 * - 盤中報價：證交所基本市況報導 MIS（上市與上櫃都適用）
 * - 日 K 線：FinMind（上市與上櫃都適用，可選填 token 提高額度）；上市股票失敗時改用證交所個股日成交資訊
 */
class StockRepository(private val ctx: Context) {

    private val listFile = File(ctx.filesDir, "stock_list.json")

    @Volatile
    private var memoryList: List<StockInfo>? = null

    // ---------- 股票清單 ----------

    suspend fun stockList(force: Boolean = false): List<StockInfo> = withContext(Dispatchers.IO) {
        val today = LocalDate.now(TAIPEI).toString()
        memoryList?.let { if (!force) return@withContext it }
        val cached = readListCache()
        if (!force && cached != null && cached.first == today) {
            memoryList = cached.second
            return@withContext cached.second
        }
        try {
            val fresh = fetchStockList()
            if (fresh.isEmpty()) throw IllegalStateException("股票清單是空的")
            writeListCache(today, fresh)
            memoryList = fresh
            fresh
        } catch (e: Exception) {
            if (cached != null) {
                memoryList = cached.second
                cached.second
            } else {
                throw e
            }
        }
    }

    private suspend fun fetchStockList(): List<StockInfo> = coroutineScope {
        val tse = async {
            runCatching {
                parseList(Http.get("https://openapi.twse.com.tw/v1/exchangeReport/STOCK_DAY_ALL"), Market.TSE)
            }
        }
        val otc = async {
            runCatching {
                parseList(Http.get("https://www.tpex.org.tw/openapi/v1/tpex_mainboard_daily_close_quotes"), Market.OTC)
            }
        }
        val a = tse.await()
        val b = otc.await()
        if (a.isFailure && b.isFailure) throw a.exceptionOrNull()!!
        (a.getOrDefault(emptyList()) + b.getOrDefault(emptyList())).distinctBy { it.code }.sortedBy { it.code }
    }

    private val codePattern = Regex("^[0-9]{4}[0-9A-Z]{0,2}$")

    private fun parseList(body: String, market: Market): List<StockInfo> {
        val arr = JSONArray(body)
        val out = ArrayList<StockInfo>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val code = firstOf(o, "Code", "SecuritiesCompanyCode").trim()
            val name = firstOf(o, "Name", "CompanyName").trim()
            if (codePattern.matches(code) && name.isNotEmpty()) out.add(StockInfo(code, name, market))
        }
        return out
    }

    private fun firstOf(o: JSONObject, vararg keys: String): String {
        for (k in keys) {
            val v = o.optString(k, "")
            if (v.isNotEmpty()) return v
        }
        return ""
    }

    private fun readListCache(): Pair<String, List<StockInfo>>? = try {
        if (!listFile.exists()) null else {
            val o = JSONObject(listFile.readText())
            val arr = o.getJSONArray("stocks")
            val list = (0 until arr.length()).map {
                val s = arr.getJSONArray(it)
                StockInfo(s.getString(0), s.getString(1), Market.valueOf(s.getString(2)))
            }
            o.getString("date") to list
        }
    } catch (e: Exception) {
        null
    }

    private fun writeListCache(date: String, list: List<StockInfo>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONArray().put(it.code).put(it.name).put(it.market.name)) }
        listFile.writeText(JSONObject().put("date", date).put("stocks", arr).toString())
    }

    // ---------- 盤中報價 ----------

    /** 這次開 App 以來每檔最後一筆真正成交價 */
    private val lastTrade = java.util.concurrent.ConcurrentHashMap<String, Double>()

    suspend fun quotes(stocks: List<StockInfo>): Map<String, Quote> {
        val out = HashMap<String, Quote>()
        for (chunk in stocks.chunked(40)) {
            val exCh = chunk.joinToString("|") { "${it.market.misPrefix}_${it.code}.tw" }
            val url = "https://mis.twse.com.tw/stock/api/getStockInfo.jsp?ex_ch=" +
                URLEncoder.encode(exCh, "UTF-8") + "&json=1&delay=0&_=" + System.currentTimeMillis()
            val body = Http.get(url, minIntervalMs = 2000)
            val arr = JSONObject(body).optJSONArray("msgArray") ?: continue
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val code = o.optString("c")
                if (code.isEmpty()) continue
                val traded = num(o.optString("z"))
                if (traded != null) lastTrade[code] = traded
                val bid = o.optString("b").split("_").firstOrNull()?.let { num(it) }
                val ask = o.optString("a").split("_").firstOrNull()?.let { num(it) }
                val high = num(o.optString("h")); val low = num(o.optString("l"))
                val limitUp = num(o.optString("u")); val limitDown = num(o.optString("w"))
                // 成交價「-」很常見（這一筆剛好沒有成交，或漲跌停鎖住），依序找替代價格
                val fallback = lastTrade[code]
                    ?: num(o.optString("pz"))
                    ?: (if (bid != null && ask != null) (bid + ask) / 2 else null)
                    ?: (if (limitUp != null && high != null && high >= limitUp) limitUp else null)
                    ?: (if (limitDown != null && low != null && low <= limitDown) limitDown else null)
                    ?: bid ?: ask
                out[code] = Quote(
                    code = code,
                    name = o.optString("n"),
                    last = traded ?: fallback,
                    prevClose = num(o.optString("y")),
                    open = num(o.optString("o")),
                    high = num(o.optString("h")),
                    low = num(o.optString("l")),
                    volumeLots = o.optString("v").toLongOrNull(),
                    time = o.optString("t").ifEmpty { null },
                    lastIsBid = traded == null && fallback != null,
                )
            }
        }
        return out
    }

    private fun num(s: String?): Double? {
        val v = s?.replace(",", "")?.trim()?.toDoubleOrNull() ?: return null
        return if (v > 0) v else null
    }

    // ---------- 日 K 線 ----------

    suspend fun candles(stock: StockInfo, days: Long, fallback: Boolean = true): List<Candle> {
        val start = LocalDate.now(TAIPEI).minusDays(days)
        return try {
            finMindCandles(stock.code, start)
        } catch (e: Exception) {
            if (fallback && stock.market == Market.TSE) twseCandles(stock.code, start) else throw e
        }
    }

    val finMind = FinMind(ctx)

    private suspend fun finMindCandles(code: String, start: LocalDate): List<Candle> {
        val arr = finMind.data("TaiwanStockPrice", code, start)
        val out = ArrayList<Candle>(arr.length())
        for (i in 0 until arr.length()) {
            val d = arr.getJSONObject(i)
            val close = d.optDouble("close", 0.0)
            if (close <= 0) continue
            out.add(
                Candle(
                    date = LocalDate.parse(d.getString("date")),
                    open = d.optDouble("open", close),
                    high = d.optDouble("max", close),
                    low = d.optDouble("min", close),
                    close = close,
                    volumeLots = d.optLong("Trading_Volume", 0L) / 1000,
                )
            )
        }
        if (out.isEmpty()) throw IllegalStateException("FinMind 沒有資料")
        return out.sortedBy { it.date }
    }

    // ---------- 籌碼 ----------

    suspend fun chips(code: String): Chips = coroutineScope {
        val start = LocalDate.now(TAIPEI).minusDays(45)
        val instA = async { runCatching { finMind.data("TaiwanStockInstitutionalInvestorsBuySell", code, start) } }
        val marA = async { runCatching { finMind.data("TaiwanStockMarginPurchaseShortSale", code, start) } }
        val shA = async { runCatching { finMind.data("TaiwanStockShareholding", code, start) } }
        val instR = instA.await(); val marR = marA.await(); val shR = shA.await()
        if (instR.isFailure && marR.isFailure) throw instR.exceptionOrNull()!!

        val byDate = java.util.TreeMap<LocalDate, LongArray>()
        instR.getOrNull()?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val date = LocalDate.parse(o.getString("date"))
                val net = (o.optLong("buy") - o.optLong("sell")) / 1000
                val slot = byDate.getOrPut(date) { LongArray(3) }
                when (o.optString("name")) {
                    "Foreign_Investor", "Foreign_Dealer_Self" -> slot[0] += net
                    "Investment_Trust" -> slot[1] += net
                    "Dealer_self", "Dealer_Hedging", "Dealer" -> slot[2] += net
                }
            }
        }
        val inst = byDate.map { (d, v) -> InstDay(d, v[0], v[1], v[2]) }
        val margin = marR.getOrNull()?.let { arr ->
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                MarginDay(LocalDate.parse(o.getString("date")), o.optLong("MarginPurchaseTodayBalance"), o.optLong("ShortSaleTodayBalance"))
            }.sortedBy { it.date }
        } ?: emptyList()
        val ratio = shR.getOrNull()?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                val r = o.optDouble("ForeignInvestmentSharesRatio", Double.NaN)
                if (r.isNaN()) null else LocalDate.parse(o.getString("date")) to r
            }.sortedBy { it.first }
        } ?: emptyList()
        Chips(inst, margin, ratio)
    }

    // ---------- 財報 ----------

    suspend fun fundamentals(code: String, price: Double?): Fundamentals = coroutineScope {
        val now = LocalDate.now(TAIPEI)
        val perA = async { runCatching { finMind.data("TaiwanStockPER", code, now.minusDays(14)) } }
        val fsA = async { runCatching { finMind.data("TaiwanStockFinancialStatements", code, now.minusYears(3)) } }
        val revA = async { runCatching { finMind.data("TaiwanStockMonthRevenue", code, now.minusMonths(26)) } }
        val perR = perA.await(); val fsR = fsA.await(); val revR = revA.await()
        if (perR.isFailure && fsR.isFailure && revR.isFailure) throw perR.exceptionOrNull()!!

        val valuation = perR.getOrNull()?.let { arr ->
            if (arr.length() == 0) null else {
                val o = arr.getJSONObject(arr.length() - 1)
                Valuation(
                    LocalDate.parse(o.getString("date")),
                    o.optDouble("PER").takeIf { !it.isNaN() && it > 0 },
                    o.optDouble("PBR").takeIf { !it.isNaN() && it > 0 },
                    o.optDouble("dividend_yield").takeIf { !it.isNaN() },
                )
            }
        }
        val quarters = fsR.getOrNull()?.let { arr ->
            val m = java.util.TreeMap<LocalDate, HashMap<String, Double>>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val v = o.optDouble("value", Double.NaN)
                if (v.isNaN()) continue
                m.getOrPut(LocalDate.parse(o.getString("date"))) { HashMap() }[o.optString("type")] = v
            }
            m.map { (d, t) ->
                QuarterRow(d, t["Revenue"], t["GrossProfit"], t["OperatingIncome"], t["IncomeAfterTaxes"] ?: t["NetIncome"], t["EPS"])
            }.takeLast(8)
        } ?: emptyList()
        val months = revR.getOrNull()?.let { arr ->
            val all = (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Triple(o.optInt("revenue_year"), o.optInt("revenue_month"), o.optDouble("revenue", 0.0))
            }.filter { it.first > 0 && it.third > 0 }.sortedBy { it.first * 100 + it.second }
            val map = all.associate { (it.first * 100 + it.second) to it.third }
            all.map { (y, mo, r) ->
                val prev = map[(y - 1) * 100 + mo]
                MonthRev(y, mo, r, if (prev != null && prev > 0) (r - prev) / prev * 100 else null)
            }.takeLast(12)
        } ?: emptyList()
        Fundamentals(valuation, quarters, months, estimate(quarters, months, price))
    }

    /** 月收盤價（用每月最後一個交易日），給定期定額試算用 */
    suspend fun monthlyCloses(code: String, years: Int): List<Pair<LocalDate, Double>> {
        val arr = runCatching {
            finMind.data("TaiwanStockMonthPrice", code, LocalDate.now(TAIPEI).minusYears(years.toLong()))
        }.getOrNull() ?: JSONArray()
        val out = (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val c = o.optDouble("close", 0.0)
            if (c > 0) LocalDate.parse(o.getString("date")) to c else null
        }.sortedBy { it.first }
        if (out.isNotEmpty()) return out
        // 備援：用日線取每月最後一天
        return finMindCandles(code, LocalDate.now(TAIPEI).minusYears(years.toLong()))
            .groupBy { it.date.year * 100 + it.date.monthValue }
            .map { (_, v) -> v.last().date to v.last().close }
            .sortedBy { it.first }
    }

    /** 證交所個股日成交資訊：一次一個月，請求之間間隔 2 秒以符合流量限制 */
    private suspend fun twseCandles(code: String, start: LocalDate): List<Candle> {
        val fmt = DateTimeFormatter.ofPattern("yyyyMMdd")
        val out = ArrayList<Candle>()
        var month = start.withDayOfMonth(1)
        val end = LocalDate.now(TAIPEI)
        var count = 0
        while (!month.isAfter(end) && count < 13) {
            val url = "https://www.twse.com.tw/rwd/zh/afterTrading/STOCK_DAY?date=" + month.format(fmt) +
                "&stockNo=" + URLEncoder.encode(code, "UTF-8") + "&response=json"
            val o = JSONObject(Http.get(url, minIntervalMs = 2000))
            if (o.optString("stat") == "OK") {
                val data = o.optJSONArray("data") ?: JSONArray()
                for (i in 0 until data.length()) {
                    val row = data.getJSONArray(i)
                    val date = rocDate(row.getString(0)) ?: continue
                    val open = num(row.getString(3)) ?: continue
                    val high = num(row.getString(4)) ?: continue
                    val low = num(row.getString(5)) ?: continue
                    val close = num(row.getString(6)) ?: continue
                    val shares = row.getString(1).replace(",", "").toLongOrNull() ?: 0L
                    if (!date.isBefore(start)) out.add(Candle(date, open, high, low, close, shares / 1000))
                }
            }
            month = month.plusMonths(1)
            count++
        }
        if (out.isEmpty()) throw IllegalStateException("查不到 K 線資料")
        return out.sortedBy { it.date }
    }

    /** 民國日期，例如 115/11/27 */
    private fun rocDate(s: String): LocalDate? {
        val p = s.trim().split("/")
        if (p.size != 3) return null
        val y = p[0].toIntOrNull() ?: return null
        val m = p[1].toIntOrNull() ?: return null
        val d = p[2].toIntOrNull() ?: return null
        return runCatching { LocalDate.of(y + 1911, m, d) }.getOrNull()
    }
}
