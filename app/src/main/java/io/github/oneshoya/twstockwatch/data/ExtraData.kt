package io.github.oneshoya.twstockwatch.data

import android.content.Context
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.util.Locale

/** 借券賣出（信用額度總量管制餘額表），單位：張 */
data class SblDay(val date: LocalDate, val balance: Long, val sell: Long, val ret: Long, val shortBalance: Long)

/** 借券成交（同一天加總），單位：張 */
data class LendDay(val date: LocalDate, val volume: Long, val avgFee: Double?)

/** 集保股權分散：千張以上、400 張以上大戶比例與總人數 */
data class BigHolder(val date: LocalDate, val p1000: Double, val p400: Double, val holders: Long)

data class ChipsExtra(val sbl: List<SblDay>, val lend: List<LendDay>, val holders: List<BigHolder>) {
    val sblChange20 get() = if (sbl.size >= 2) sbl.last().balance - sbl[maxOf(0, sbl.size - 21)].balance else null
}

/** 單季的資產負債與現金流量（新台幣元；現金流已從年度累計換算成單季） */
data class StatementRow(
    val date: LocalDate,
    val totalAssets: Double?, val liabilities: Double?, val currentAssets: Double?, val currentLiab: Double?,
    val inventory: Double?, val receivable: Double?, val equity: Double?,
    val ocf: Double?, val capex: Double?,
) {
    val label get() = "${date.year}Q${(date.monthValue - 1) / 3 + 1}"
    val debtRatio get() = if (totalAssets != null && liabilities != null && totalAssets > 0) liabilities / totalAssets * 100 else null
    val currentRatio get() = if (currentAssets != null && currentLiab != null && currentLiab > 0) currentAssets / currentLiab * 100 else null
    val fcf get() = if (ocf != null && capex != null) ocf + capex else null
}

object ExtraData {
    private fun lots(v: Long) = v / 1000

    suspend fun chips(ctx: Context, repo: StockRepository, code: String): ChipsExtra = coroutineScope {
        val start = LocalDate.now(TAIPEI).minusDays(45)
        val sA = async { runCatching { repo.finMind.data("TaiwanDailyShortSaleBalances", code, start) }.getOrNull() }
        val lA = async { runCatching { repo.finMind.data("TaiwanStockSecuritiesLending", code, start) }.getOrNull() }
        val hA = async { runCatching { Tdcc.history(ctx, code) }.getOrDefault(emptyList()) }
        val sbl = sA.await()?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
                SblDay(LocalDate.parse(o.getString("date")), lots(o.optLong("SBLShortSalesCurrentDayBalance")), lots(o.optLong("SBLShortSalesShortSales")),
                    lots(o.optLong("SBLShortSalesReturns")), lots(o.optLong("MarginShortSalesCurrentDayBalance")))
            }.sortedBy { it.date }
        } ?: emptyList()
        val lend = lA.await()?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.groupBy { it.getString("date") }.map { (d, list) ->
                val vol = list.sumOf { it.optLong("volume") }
                val fees = list.mapNotNull { o -> o.optDouble("fee_rate", Double.NaN).takeIf { !it.isNaN() }?.let { it to o.optLong("volume") } }
                val w = fees.sumOf { it.second }
                LendDay(LocalDate.parse(d), lots(vol), if (w > 0) fees.sumOf { it.first * it.second } / w else fees.map { it.first }.average().takeIf { !it.isNaN() })
            }.sortedBy { it.date }
        } ?: emptyList()
        ChipsExtra(sbl, lend, hA.await())
    }

    private fun pickValue(rows: List<JSONObject>, types: List<String>, names: List<String>): Double? {
        rows.firstOrNull { it.optString("type") in types }?.let { return it.optDouble("value") }
        rows.firstOrNull { o -> !o.optString("type").endsWith("_per") && names.any { o.optString("origin_name").replace(" ", "") == it } }?.let { return it.optDouble("value") }
        return null
    }

    suspend fun statements(repo: StockRepository, code: String): List<StatementRow> = coroutineScope {
        val start = LocalDate.now(TAIPEI).minusYears(3)
        val bA = async { runCatching { repo.finMind.data("TaiwanStockBalanceSheet", code, start) }.getOrNull() }
        val cA = async { runCatching { repo.finMind.data("TaiwanStockCashFlowsStatement", code, start) }.getOrNull() }
        fun group(a: JSONArray?) = a?.let { arr -> (0 until arr.length()).map { arr.getJSONObject(it) }.groupBy { LocalDate.parse(it.getString("date")) } } ?: emptyMap()
        val bs = group(bA.await()); val cf = group(cA.await())
        // 現金流是年度累計：Q1 直接用，Q2～Q4 減掉前一季
        val ocfCum = cf.mapValues { pickValue(it.value, listOf("CashFlowsFromOperatingActivities", "NetCashInflowFromOperatingActivities"), listOf("營業活動之淨現金流入（流出）", "營業活動之淨現金流入(流出)")) }
        val capCum = cf.mapValues { pickValue(it.value, listOf("PropertyAndPlantAndEquipment", "AcquisitionOfPropertyPlantAndEquipment"), listOf("取得不動產、廠房及設備")) }
        fun quarterly(m: Map<LocalDate, Double?>, d: LocalDate): Double? {
            val v = m[d] ?: return null
            if (d.monthValue <= 3) return v
            val prev = m.entries.firstOrNull { it.key.year == d.year && it.key.monthValue == d.monthValue - 3 }?.value ?: return null
            return v - prev
        }
        (bs.keys + cf.keys).toSortedSet().map { d ->
            val b = bs[d] ?: emptyList()
            StatementRow(
                d,
                pickValue(b, listOf("TotalAssets"), listOf("資產總計", "資產總額")),
                pickValue(b, listOf("Liabilities", "TotalLiabilities"), listOf("負債總計", "負債總額")),
                pickValue(b, listOf("CurrentAssets"), listOf("流動資產合計")),
                pickValue(b, listOf("CurrentLiabilities"), listOf("流動負債合計")),
                pickValue(b, listOf("Inventories"), listOf("存貨")),
                pickValue(b, listOf("AccountsReceivableNet"), listOf("應收帳款淨額")),
                pickValue(b, listOf("Equity", "TotalEquity"), listOf("權益總計", "權益總額")),
                quarterly(ocfCum, d), quarterly(capCum, d),
            )
        }.takeLast(8)
    }

    private fun f1(v: Double?) = if (v == null) "無" else String.format(Locale.US, "%.1f", v)
    private fun yi(v: Double?) = if (v == null) "無" else String.format(Locale.US, "%.2f", v / 1e8)

    fun chipsText(x: ChipsExtra?): String = buildString {
        if (x == null) { appendLine("借券與大戶資料抓取失敗"); return@buildString }
        if (x.sbl.isNotEmpty()) {
            appendLine("借券賣出餘額（張，FinMind／證交所信用額度總量管制餘額表）近 20 日：")
            x.sbl.takeLast(20).forEach { appendLine("  ${it.date} 借券賣出餘額 ${it.balance}（賣出 ${it.sell}、還券 ${it.ret}），融券餘額 ${it.shortBalance}") }
        } else appendLine("借券賣出餘額：無資料")
        if (x.lend.isNotEmpty()) {
            appendLine("借券成交（張，同日加總，平均費率%）：" + x.lend.takeLast(10).joinToString(" ") { "${it.date}:${it.volume}張/${f1(it.avgFee)}" })
        }
        if (x.holders.isNotEmpty()) {
            appendLine("集保股權分散（集保結算所開放資料，每週）：日期｜千張以上大戶%｜400 張以上%｜總人數")
            x.holders.takeLast(8).forEach { appendLine("  ${it.date}｜${String.format(Locale.US, "%.2f", it.p1000)}｜${String.format(Locale.US, "%.2f", it.p400)}｜${it.holders}") }
            if (x.holders.size < 4) appendLine("  （App 從第一次開啟起每週累積一筆，目前週數還少）")
        } else appendLine("集保大戶：尚無資料")
        appendLine("分點進出需要 FinMind 付費方案，App 沒有（請列為資料缺口）")
    }

    fun statementsText(rows: List<StatementRow>): String = buildString {
        if (rows.isEmpty()) { appendLine("資產負債表、現金流量表：無資料"); return@buildString }
        appendLine("資產負債與現金流（億元，FinMind；現金流已換算成單季）：季度｜總資產｜負債比%｜流動比%｜存貨｜應收帳款｜權益｜營業現金流｜資本支出｜自由現金流")
        rows.forEach { r ->
            appendLine("  ${r.label}｜${yi(r.totalAssets)}｜${f1(r.debtRatio)}｜${f1(r.currentRatio)}｜${yi(r.inventory)}｜${yi(r.receivable)}｜${yi(r.equity)}｜${yi(r.ocf)}｜${yi(r.capex)}｜${yi(r.fcf)}")
        }
    }
}

/** 集保結算所開放資料：股權分散表只有最新一週，App 每週存一份，慢慢累積歷史 */
object Tdcc {
    private fun dir(ctx: Context) = File(ctx.filesDir, "tdcc").apply { mkdirs() }

    /** 超過 6 天沒抓就抓一次；只留每檔需要的欄位 */
    suspend fun ensure(ctx: Context) {
        val last = Prefs.str(ctx, "tdcc_fetch", "")
        if (last.isNotEmpty() && LocalDate.parse(last).isAfter(LocalDate.now(TAIPEI).minusDays(6))) return
        val csv = Http.get("https://opendata.tdcc.com.tw/getOD.ashx?id=1-5", minIntervalMs = 1000).removePrefix("﻿")
        val per = HashMap<String, DoubleArray>() // [p1000, p400, holders]
        var date: String? = null
        for (line in csv.lineSequence().drop(1)) {
            val f = line.split(",")
            if (f.size < 6) continue
            val code = f[1].trim(); val level = f[2].trim().toIntOrNull() ?: continue
            date = date ?: f[0].trim()
            val pct = f[5].trim().toDoubleOrNull() ?: 0.0
            val a = per.getOrPut(code) { DoubleArray(3) }
            if (level == 15) a[0] += pct
            if (level in 12..15) a[1] += pct
            if (level == 17) a[2] = f[3].trim().toDoubleOrNull() ?: 0.0
        }
        val d = date ?: return
        val digits = d.filter { it.isDigit() }
        val iso = if (digits.length == 8) "${digits.substring(0, 4)}-${digits.substring(4, 6)}-${digits.substring(6, 8)}" else return
        val o = JSONObject()
        per.forEach { (k, v) -> o.put(k, JSONArray().put(v[0]).put(v[1]).put(v[2].toLong())) }
        File(dir(ctx), "$iso.json").writeText(o.toString())
        dir(ctx).listFiles()?.sortedBy { it.name }?.dropLast(26)?.forEach { it.delete() }
        Prefs.setStr(ctx, "tdcc_fetch", LocalDate.now(TAIPEI).toString())
    }

    suspend fun history(ctx: Context, code: String): List<BigHolder> {
        runCatching { ensure(ctx) }
        return dir(ctx).listFiles()?.sortedBy { it.name }?.mapNotNull { f ->
            val a = runCatching { JSONObject(f.readText()).optJSONArray(code) }.getOrNull() ?: return@mapNotNull null
            BigHolder(LocalDate.parse(f.name.removeSuffix(".json")), a.getDouble(0), a.getDouble(1), a.getLong(2))
        } ?: emptyList()
    }
}
