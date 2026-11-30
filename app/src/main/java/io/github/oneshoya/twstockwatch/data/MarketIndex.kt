package io.github.oneshoya.twstockwatch.data

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONObject
import java.net.URLEncoder
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime

/** 大盤指數或期貨的一筆即時報價 */
data class MarketQuote(
    val name: String,
    val last: Double?,
    val prev: Double?,
    val time: String?,
    val note: String? = null,
) {
    val change get() = if (last != null && prev != null) last - prev else null
    val changePct get() = if (last != null && prev != null && prev != 0.0) (last - prev) / prev * 100 else null
}

/**
 * 加權指數、櫃買指數（證交所 MIS），台指期與電子期（期交所 MIS，日盤／夜盤自動切換）。
 */
object MarketIndex {
    private fun num(s: String?): Double? = s?.replace(",", "")?.trim()?.toDoubleOrNull()?.takeIf { it > 0 }

    /** 期貨夜盤：15:00～隔天 05:00（週六清晨仍是週五夜盤） */
    fun isNightSession(now: ZonedDateTime = ZonedDateTime.now(TAIPEI)): Boolean {
        val t = now.toLocalTime()
        val night = !t.isBefore(LocalTime.of(15, 0)) || t.isBefore(LocalTime.of(5, 0))
        if (!night) return false
        val d = if (t.isBefore(LocalTime.of(5, 0))) now.minusDays(1).dayOfWeek else now.dayOfWeek
        return d != DayOfWeek.SATURDAY && d != DayOfWeek.SUNDAY
    }

    /** 日盤 08:45～13:45 或夜盤時段，期貨報價才會跳動 */
    fun isFuturesActive(now: ZonedDateTime = ZonedDateTime.now(TAIPEI)): Boolean {
        if (isNightSession(now)) return true
        if (now.dayOfWeek == DayOfWeek.SATURDAY || now.dayOfWeek == DayOfWeek.SUNDAY) return false
        val t = now.toLocalTime()
        return !t.isBefore(LocalTime.of(8, 45)) && !t.isAfter(LocalTime.of(13, 50))
    }

    private val lastIdx = java.util.concurrent.ConcurrentHashMap<String, Double>()

    suspend fun indices(): List<MarketQuote> {
        val exCh = URLEncoder.encode("tse_t00.tw|otc_o00.tw", "UTF-8")
        val body = Http.get("https://mis.twse.com.tw/stock/api/getStockInfo.jsp?ex_ch=$exCh&json=1&delay=0&_=" + System.currentTimeMillis(), minIntervalMs = 2000)
        val arr = JSONObject(body).optJSONArray("msgArray") ?: return emptyList()
        val out = ArrayList<MarketQuote>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = when (o.optString("c")) { "t00" -> "加權指數"; "o00" -> "櫃買指數"; else -> continue }
            val prev = num(o.optString("y"))
            val z = num(o.optString("z"))
            if (z != null) lastIdx[name] = z
            val last = z ?: lastIdx[name]
            out.add(MarketQuote(name, last ?: prev, prev, o.optString("t").ifEmpty { null }, if (last == null) "昨收" else null))
        }
        return out.sortedBy { if (it.name == "加權指數") 0 else 1 }
    }

    /** 近月期貨：排除價差單，取到期月最早而且有價格的契約 */
    suspend fun future(cid: String, label: String, night: Boolean): MarketQuote? {
        val req = JSONObject().put("MarketType", if (night) "1" else "0").put("SymbolType", "F").put("KindID", "1").put("CID", cid)
            .put("ExpireMonth", "").put("RowSize", "全部").put("PageNo", "").put("SortColumn", "").put("AscDesc", "A")
        val body = Http.postJson(
            "https://mis.taifex.com.tw/futures/api/getQuoteList", req.toString(),
            mapOf("Origin" to "https://mis.taifex.com.tw", "Referer" to "https://mis.taifex.com.tw/futures/"), readTimeoutMs = 15_000,
        )
        val list = JSONObject(body).optJSONObject("RtData")?.optJSONArray("QuoteList") ?: return null
        val re = Regex("^${cid}([A-L])(\\d)")
        var best: JSONObject? = null
        var bestKey = Int.MAX_VALUE
        val year = ZonedDateTime.now(TAIPEI).year
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            val sid = o.optString("SymbolID").uppercase()
            if ("/" in sid) continue
            val m = re.find(sid) ?: continue
            if (num(o.optString("CLastPrice")) == null && num(o.optString("CRefPrice")) == null) continue
            var y = year - year % 10 + m.groupValues[2].toInt()
            if (y < year - 1) y += 10
            val key = y * 12 + "ABCDEFGHIJKL".indexOf(m.groupValues[1])
            if (key < bestKey) { bestKey = key; best = o }
        }
        val o = best ?: return null
        val t = o.optString("CTime")
        val time = if (t.length == 6) "${t.substring(0, 2)}:${t.substring(2, 4)}:${t.substring(4, 6)}" else t.ifEmpty { null }
        val last = num(o.optString("CLastPrice"))
        return MarketQuote("$label${if (night) "夜盤" else ""}", last ?: num(o.optString("CRefPrice")), num(o.optString("CRefPrice")), time,
            if (last == null) "尚未成交" else null)
    }

    /** 一次抓齊：加權、櫃買、台指期、電子期 */
    suspend fun all(): List<MarketQuote> = coroutineScope {
        val night = isNightSession()
        val idx = async { runCatching { indices() }.getOrDefault(emptyList()) }
        val tx = async { runCatching { future("TXF", "台指期", night) }.getOrNull() }
        val te = async { runCatching { future("EXF", "電子期", night) }.getOrNull() }
        idx.await() + listOfNotNull(tx.await(), te.await())
    }
}
