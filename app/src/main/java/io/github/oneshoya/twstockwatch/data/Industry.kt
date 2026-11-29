package io.github.oneshoya.twstockwatch.data

import android.content.Context
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/** 證交所產業別代碼 */
val INDUSTRY_NAMES = mapOf(
    "01" to "水泥工業", "02" to "食品工業", "03" to "塑膠工業", "04" to "紡織纖維", "05" to "電機機械",
    "06" to "電器電纜", "08" to "玻璃陶瓷", "09" to "造紙工業", "10" to "鋼鐵工業", "11" to "橡膠工業",
    "12" to "汽車工業", "14" to "建材營造", "15" to "航運業", "16" to "觀光餐旅", "17" to "金融保險",
    "18" to "貿易百貨", "19" to "綜合", "20" to "其他", "21" to "化學工業", "22" to "生技醫療",
    "23" to "油電燃氣", "24" to "半導體", "25" to "電腦及週邊設備", "26" to "光電", "27" to "通信網路",
    "28" to "電子零組件", "29" to "電子通路", "30" to "資訊服務", "31" to "其他電子", "32" to "文化創意",
    "33" to "農業科技", "34" to "電子商務", "35" to "綠能環保", "36" to "數位雲端", "37" to "運動休閒",
    "38" to "居家生活",
)

/** 選股用的類股群組 */
val SECTOR_GROUPS: Map<String, Set<String>> = mapOf(
    "全部產業" to emptySet(),
    "電子全部" to setOf("24", "25", "26", "27", "28", "29", "30", "31"),
    "半導體" to setOf("24"),
    "電腦週邊" to setOf("25"),
    "光電" to setOf("26"),
    "通信網路" to setOf("27"),
    "電子零組件" to setOf("28"),
    "電子通路／資訊服務" to setOf("29", "30"),
    "金融保險" to setOf("17"),
    "生技醫療" to setOf("22"),
    "航運" to setOf("15"),
    "綠能環保" to setOf("35"),
    "傳產" to setOf("01", "02", "03", "04", "05", "06", "08", "09", "10", "11", "12", "14", "16", "18", "21", "23"),
)

object Industry {
    private fun file(ctx: Context) = File(ctx.filesDir, "industry.json")

    /** 股票代號 → 產業別代碼，每 7 天更新一次 */
    suspend fun map(ctx: Context): Map<String, String> {
        val f = file(ctx)
        val cached = runCatching { JSONObject(f.readText()) }.getOrNull()
        if (cached != null && runCatching { LocalDate.parse(cached.getString("date")) }.getOrNull()
                ?.isAfter(LocalDate.now(TAIPEI).minusDays(7)) == true
        ) return toMap(cached.getJSONObject("map"))
        return try {
            val fresh = fetch()
            if (fresh.isEmpty()) throw IllegalStateException("empty")
            val o = JSONObject()
            fresh.forEach { (k, v) -> o.put(k, v) }
            f.writeText(JSONObject().put("date", LocalDate.now(TAIPEI).toString()).put("map", o).toString())
            fresh
        } catch (e: Exception) {
            cached?.let { toMap(it.getJSONObject("map")) } ?: emptyMap()
        }
    }

    private fun toMap(o: JSONObject): Map<String, String> = o.keys().asSequence().associateWith { o.getString(it) }

    private suspend fun fetch(): Map<String, String> = coroutineScope {
        val a = async { runCatching { Http.get("https://openapi.twse.com.tw/v1/opendata/t187ap03_L") }.getOrNull() }
        val b = async { runCatching { Http.get("https://www.tpex.org.tw/openapi/v1/mopsfin_t187ap03_O") }.getOrNull() }
        val out = HashMap<String, String>()
        listOfNotNull(a.await(), b.await()).forEach { body ->
            val arr = runCatching { JSONArray(body) }.getOrNull() ?: return@forEach
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val keys = o.keys().asSequence().toList()
                val code = keys.firstOrNull { it.contains("公司代號") || it == "SecuritiesCompanyCode" }?.let { o.optString(it).trim() } ?: continue
                val ind = keys.firstOrNull { it.contains("產業") || it.contains("Industry", true) }?.let { o.optString(it).trim() } ?: continue
                if (code.isNotEmpty() && ind.isNotEmpty()) out[code] = ind.padStart(2, '0').take(2)
            }
        }
        out
    }

    fun name(code: String?): String = INDUSTRY_NAMES[code] ?: "其他"
}
