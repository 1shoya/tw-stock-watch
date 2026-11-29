package io.github.oneshoya.twstockwatch.data

import android.content.Context
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.Locale

/** 全市場一檔的當日資料（官方 OpenAPI） */
data class MarketRow(
    val stock: StockInfo,
    val close: Double,
    val changePct: Double?,
    val valueM: Double,
    val pe: Double?,
    val pb: Double?,
    val yieldPct: Double?,
    val revYoy: Double?,
    val revCumYoy: Double?,
    val industry: String?,
) {
    val roe get() = if (pe != null && pb != null && pe > 0) pb / pe * 100 else null
}

data class Candidate(val row: MarketRow, val points: Double, val notes: List<String>)

val HORIZONS = listOf("long" to "長期", "mid" to "中期", "short" to "短期")

object Screener {
    private fun num(s: String?): Double? = s?.replace(",", "")?.replace("%", "")?.trim()?.toDoubleOrNull()

    private fun pick(o: JSONObject, vararg hints: String): String {
        val keys = o.keys().asSequence().toList()
        for (h in hints) keys.firstOrNull { it.trim() == h }?.let { return o.optString(it) }
        for (h in hints) keys.firstOrNull { it.contains(h, true) }?.let { return o.optString(it) }
        return ""
    }

    private suspend fun arr(url: String): JSONArray = runCatching { JSONArray(Http.get(url)) }.getOrDefault(JSONArray())

    /** 全市場資料，同一天快取 */
    suspend fun market(ctx: Context, repo: StockRepository): List<MarketRow> = coroutineScope {
        val f = File(ctx.cacheDir, "market.json")
        val today = LocalDate.now(TAIPEI).toString()
        val stocks = repo.stockList()
        val byCode = stocks.associateBy { it.code }
        val industry = async { runCatching { Industry.map(ctx) }.getOrDefault(emptyMap()) }
        val cached = runCatching { JSONObject(f.readText()) }.getOrNull()
        val raw: JSONObject = if (cached != null && cached.optString("day") == today) cached else {
            val a = async { arr("https://openapi.twse.com.tw/v1/exchangeReport/STOCK_DAY_ALL") }
            val b = async { arr("https://openapi.twse.com.tw/v1/exchangeReport/BWIBBU_ALL") }
            val c = async { arr("https://www.tpex.org.tw/openapi/v1/tpex_mainboard_daily_close_quotes") }
            val d = async { arr("https://www.tpex.org.tw/openapi/v1/tpex_mainboard_peratio_analysis") }
            val e = async { arr("https://openapi.twse.com.tw/v1/opendata/t187ap05_L") }
            val g = async { arr("https://www.tpex.org.tw/openapi/v1/mopsfin_t187ap05_O") }
            val o = JSONObject().put("day", today).put("tseDay", a.await()).put("tsePe", b.await()).put("otcDay", c.await())
                .put("otcPe", d.await()).put("tseRev", e.await()).put("otcRev", g.await())
            runCatching { f.writeText(o.toString()) }
            o
        }
        val price = HashMap<String, Triple<Double, Double?, Double>>()
        fun dayRows(a: JSONArray) {
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val code = pick(o, "Code", "SecuritiesCompanyCode").trim()
                val close = num(pick(o, "ClosingPrice", "Close")) ?: continue
                val change = num(pick(o, "Change"))
                val value = num(pick(o, "TradeValue", "TransactionAmount", "TradeAmount")) ?: 0.0
                val prev = if (change != null) close - change else null
                price[code] = Triple(close, if (prev != null && prev > 0) change!! / prev * 100 else null, value / 1e6)
            }
        }
        dayRows(raw.optJSONArray("tseDay") ?: JSONArray()); dayRows(raw.optJSONArray("otcDay") ?: JSONArray())
        val pe = HashMap<String, Triple<Double?, Double?, Double?>>()
        fun peRows(a: JSONArray) {
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val code = pick(o, "Code", "SecuritiesCompanyCode").trim()
                pe[code] = Triple(num(pick(o, "PEratio", "PriceEarningRatio")), num(pick(o, "PBratio", "PriceBookRatio")), num(pick(o, "DividendYield", "YieldRatio")))
            }
        }
        peRows(raw.optJSONArray("tsePe") ?: JSONArray()); peRows(raw.optJSONArray("otcPe") ?: JSONArray())
        val rev = HashMap<String, Pair<Double?, Double?>>()
        fun revRows(a: JSONArray) {
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val code = pick(o, "公司代號", "SecuritiesCompanyCode").trim()
                rev[code] = num(pick(o, "去年同月增減", "當月營收-去年同月增減")) to num(pick(o, "前期比較增減", "累計營業收入-前期比較增減"))
            }
        }
        revRows(raw.optJSONArray("tseRev") ?: JSONArray()); revRows(raw.optJSONArray("otcRev") ?: JSONArray())
        val ind = industry.await()
        price.mapNotNull { (code, p) ->
            val s = byCode[code] ?: return@mapNotNull null
            val v = pe[code]; val r = rev[code]
            MarketRow(s, p.first, p.second, p.third, v?.first?.takeIf { it > 0 }, v?.second?.takeIf { it > 0 }, v?.third, r?.first, r?.second, ind[code])
        }
    }

    /** 第一輪規則篩選（只用官方全市場資料），排除成交太少的冷門股 */
    fun rank(rows: List<MarketRow>, group: String, horizon: String): List<Candidate> {
        val inds = SECTOR_GROUPS[group] ?: emptySet()
        val pool = rows.filter { !isEtf(it.stock.code) && it.valueM >= 50 && (inds.isEmpty() || it.industry in inds) }
        return pool.map { r ->
            var p = 0.0
            val notes = ArrayList<String>()
            when (horizon) {
                "long" -> {
                    r.roe?.let { p += (it.coerceIn(0.0, 30.0) / 3); notes.add("ROE 約 ${f1(it)}%") }
                    r.pe?.let { if (it in 8.0..22.0) { p += 3; notes.add("本益比 ${f1(it)} 合理") } else if (it > 40) p -= 2 }
                    r.yieldPct?.let { p += it.coerceIn(0.0, 7.0) / 1.5; if (it >= 3) notes.add("殖利率 ${f1(it)}%") }
                    r.revCumYoy?.let { p += (it.coerceIn(-30.0, 40.0) / 10); notes.add("累計營收年增 ${f1(it)}%") }
                }
                "mid" -> {
                    r.revYoy?.let { p += it.coerceIn(-30.0, 60.0) / 8; notes.add("月營收年增 ${f1(it)}%") }
                    r.revCumYoy?.let { p += it.coerceIn(-30.0, 60.0) / 10 }
                    r.roe?.let { p += it.coerceIn(0.0, 30.0) / 6 }
                    r.pe?.let { if (it > 45) p -= 2 else if (it in 8.0..25.0) p += 1 }
                }
                else -> {
                    p += (kotlin.math.ln(r.valueM.coerceAtLeast(1.0)) / 2)
                    r.changePct?.let { p += it.coerceIn(-5.0, 7.0) / 2; notes.add("今日 ${String.format(Locale.US, "%+.1f", it)}%") }
                    r.revYoy?.let { p += it.coerceIn(-30.0, 50.0) / 20 }
                    notes.add("成交值 ${f1(r.valueM / 100)} 億")
                }
            }
            Candidate(r, p, notes)
        }.sortedByDescending { it.points }
    }

    private fun f1(v: Double) = String.format(Locale.US, "%.1f", v)

    /** 第二輪：前段班再看財報或 K 線，最後交給 AI 挑出 n 檔 */
    suspend fun run(ctx: Context, repo: StockRepository, group: String, horizon: String, n: Int, progress: (String) -> Unit = {}): JSONObject {
        progress("下載全市場資料…")
        val rows = market(ctx, repo)
        if (rows.isEmpty()) throw IllegalStateException("抓不到全市場資料")
        val first = rank(rows, group, horizon).take(14)
        if (first.isEmpty()) throw IllegalStateException("這個類股沒有符合條件的股票")
        val detailed = ArrayList<String>()
        for ((i, c) in first.withIndex()) {
            progress("深入檢查 ${i + 1}/${first.size}：${c.row.stock.name}")
            val extra = StringBuilder()
            var adj = 0.0
            if (horizon == "long") {
                runCatching { repo.fundamentals(c.row.stock.code, c.row.close) }.getOrNull()?.let { f ->
                    val losses = f.quarters.count { (it.eps ?: 0.0) < 0 }
                    if (losses > 0) { adj -= losses * 2; extra.append("近 ${f.quarters.size} 季有 $losses 季虧損；") }
                    extra.append("近季 EPS ").append(f.quarters.takeLast(4).joinToString("/") { String.format(Locale.US, "%.2f", it.eps ?: 0.0) }).append("；")
                    f.quarters.lastOrNull()?.grossMargin?.let { extra.append("毛利率 ${f1(it)}%；") }
                }
            } else {
                runCatching { repo.candles(c.row.stock, 200) }.getOrNull()?.let { cs ->
                    val closes = cs.map { it.close }
                    val ma60 = sma(closes, 60).last()
                    if (ma60 != null && closes.last() < ma60) { adj -= 2; extra.append("在季線之下；") }
                    if (horizon == "short") {
                        val sc = score(cs, null, News.bias(News.forStock(ctx, c.row.stock.code, 7)))
                        adj += sc.total
                        extra.append("技術 ${sc.verdict}，支撐 ${sc.support?.let { f1(it) }} 壓力 ${sc.resistance?.let { f1(it) }}；")
                        val r = rsi(closes).last(); if (r != null) extra.append("RSI ${r.toInt()}；")
                    }
                }
            }
            val r = c.row
            detailed.add(
                "${r.stock.name}(${r.stock.code}) ${Industry.name(r.industry)} 收 ${f1(r.close)} 本益比 ${r.pe?.let { f1(it) } ?: "無"} " +
                    "淨值比 ${r.pb?.let { f1(it) } ?: "無"} 殖利率 ${r.yieldPct?.let { f1(it) } ?: "無"}% 月營收年增 ${r.revYoy?.let { f1(it) } ?: "無"}% " +
                    "；規則分 ${f1(c.points + adj)}；${c.notes.joinToString("、")}；$extra"
            )
        }
        val label = HORIZONS.first { it.first == horizon }.second
        progress("AI 挑選中…")
        val prompt = """
            |類股：$group，期間：$label。以下是規則篩選後的名單（上市＋上櫃，已排除冷門股）：
            |${detailed.joinToString("\n")}
            |
            |請只從名單中挑出最多 $n 檔，可以上網查產業最新動態。回 JSON：
            |{"summary":"一句話說明這次挑選的邏輯","picks":[{"code":"代號","name":"名稱","role":"核心持股/成長股/存股配息/強勢突破/轉機股…",
            | "reason":"選它的理由 50 字","risk":"主要風險 40 字","entry":"觀察或進場條件 40 字","data":"關鍵數據一句"}]}
        """.trimMargin()
        val o = Ai.askJson(ctx, AI_BASE_SYSTEM, prompt, webSearch = true)
        o.put("time", LocalDateTime.now(TAIPEI).withNano(0).toString().replace('T', ' ')).put("group", group).put("horizon", horizon)
        JsonStore(ctx, "picks").put("${group}_$horizon", o)
        return o
    }

    fun last(ctx: Context, group: String, horizon: String): JSONObject? = JsonStore(ctx, "picks").obj("${group}_$horizon")
}

/** 每日 AI 買點掃描：時間到就選股，再逐檔做「適不適合買」評估 */
object BuyScan {
    val TIMES = listOf("09:30", "11:00", "12:45", "14:00", "20:00")

    suspend fun maybeRun(ctx: Context, repo: StockRepository) {
        if (!Prefs.bool(ctx, "scan_on", false) || !Ai.isConfigured(ctx)) return
        val now = ZonedDateTime.now(TAIPEI)
        if (now.dayOfWeek == DayOfWeek.SATURDAY || now.dayOfWeek == DayOfWeek.SUNDAY) return
        val t = LocalTime.parse(Prefs.str(ctx, "scan_time", "12:45"))
        if (now.toLocalTime().isBefore(t)) return
        val today = LocalDate.now(TAIPEI).toString()
        if (Prefs.str(ctx, "scan_day", "") == today) return
        Prefs.setStr(ctx, "scan_day", today)
        runNow(ctx, repo)
    }

    suspend fun runNow(ctx: Context, repo: StockRepository): Int {
        val group = Prefs.str(ctx, "scan_group", "全部產業")
        val horizons = Prefs.str(ctx, "scan_horizons", "mid").split(",").filter { it.isNotBlank() }
        val stocks = repo.stockList()
        var found = 0
        for (h in horizons) {
            val picks = Screener.run(ctx, repo, group, h, 3).optJSONArray("picks") ?: continue
            for (i in 0 until picks.length()) {
                val code = picks.getJSONObject(i).optString("code")
                val stock = stocks.firstOrNull { it.code == code } ?: continue
                val candles = runCatching { repo.candles(stock, 456) }.getOrNull() ?: continue
                val chips = runCatching { repo.chips(code) }.getOrNull()
                val newsItems = News.forStock(ctx, code, 7)
                val bias = News.bias(newsItems)
                val snap = StockSnapshot(stock, repo.quotes(listOf(stock))[code], candles, score(candles, chips, bias), chips,
                    runCatching { repo.fundamentals(code, candles.last().close) }.getOrNull(), temperature(candles, chips, bias), null,
                    newsItems.map { News.line(it) })
                val e = runCatching { Advisor.evaluate(ctx, snap) }.getOrNull() ?: continue
                val verdict = e.optString("verdict")
                if (verdict.startsWith("適合買進") || verdict.startsWith("可分批布局")) {
                    found++
                    val label = HORIZONS.firstOrNull { it.first == h }?.second ?: h
                    Notifier.notify(ctx, code.hashCode() + 7, "🎯 $label 買點｜${stock.name} $code：$verdict",
                        "買進 ${e.opt("buy_low")}～${e.opt("buy_high")}，停損 ${e.opt("stop")}，目標 ${e.opt("target")}。${e.optString("tech")}", loud = true)
                }
            }
        }
        if (found == 0) Notifier.notify(ctx, 9003, "AI 買點掃描完成", "今天沒有達到門檻的標的，先觀望。", loud = false)
        return found
    }
}
