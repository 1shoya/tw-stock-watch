package io.github.oneshoya.twstockwatch.data

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap

/**
 * 5 分、60 分 K 棒：證交所與 FinMind 免費資料沒有分 K，改用 Yahoo Finance 公開圖表資料
 * （上市 2330.TW、上櫃 6488.TWO）。月 K 也先用 Yahoo（FinMind 月 K 要付費），日／週用 App 原本的 FinMind 日 K。
 */
object MtfData {
    /** Yahoo 擋非瀏覽器的 User-Agent，所以這裡帶一般手機瀏覽器字串 */
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
    private val HOSTS = listOf("https://query1.finance.yahoo.com", "https://query2.finance.yahoo.com")
    private val fmt = DateTimeFormatter.ofPattern("MM-dd HH:mm")

    /** 同一檔同一週期 90 秒內不重抓 */
    private val cache = ConcurrentHashMap<String, Pair<Long, List<Pair<ZonedDateTime, Double>>>>()

    fun symbol(stock: StockInfo) = stock.code + if (stock.market == Market.OTC) ".TWO" else ".TW"

    suspend fun intraday(stock: StockInfo, tf: Tf): List<TfBar> {
        val (interval, range) = when (tf) {
            Tf.M5 -> "5m" to "5d"
            Tf.H1 -> "60m" to "3mo"
            else -> throw IllegalArgumentException("只支援 5 分與 60 分")
        }
        return fetch(stock, interval, range, 90_000).map { TfBar(fmt.format(it.first), it.second) }
    }

    /** 月 K 收盤（Yahoo 10 年），當月那根可能出現兩次，交給 Mtf.monthly 去重 */
    suspend fun monthly(stock: StockInfo): List<Pair<LocalDate, Double>> =
        fetch(stock, "1mo", "10y", 6 * 3600_000L).map { it.first.toLocalDate() to it.second }

    private suspend fun fetch(stock: StockInfo, interval: String, range: String, ttlMs: Long): List<Pair<ZonedDateTime, Double>> {
        val key = symbol(stock) + interval
        cache[key]?.let { (t, bars) -> if (System.currentTimeMillis() - t < ttlMs) return bars }
        var last: Exception = IllegalStateException("Yahoo 沒有回應")
        for (host in HOSTS) {
            try {
                val body = Http.get(
                    "$host/v8/finance/chart/${symbol(stock)}?interval=$interval&range=$range",
                    headers = mapOf("User-Agent" to UA),
                    minIntervalMs = 800,
                )
                val bars = parse(body)
                if (bars.isEmpty()) throw IllegalStateException("Yahoo 沒有 $interval 資料")
                cache[key] = System.currentTimeMillis() to bars
                return bars
            } catch (e: HttpError) {
                last = if (e.code == 429) IllegalStateException("Yahoo 暫時限流，稍後再試") else e
            } catch (e: Exception) {
                last = e
            }
        }
        throw last
    }

    private fun parse(body: String): List<Pair<ZonedDateTime, Double>> {
        val chart = JSONObject(body).getJSONObject("chart")
        val result = chart.optJSONArray("result")?.optJSONObject(0)
            ?: throw IllegalStateException(chart.optJSONObject("error")?.optString("description") ?: "Yahoo 查無此代號")
        val ts = result.optJSONArray("timestamp") ?: return emptyList()
        val closes = result.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0).optJSONArray("close")
            ?: return emptyList()
        val out = ArrayList<Pair<ZonedDateTime, Double>>(ts.length())
        for (i in 0 until ts.length()) {
            if (closes.isNull(i)) continue
            val c = closes.optDouble(i, Double.NaN)
            if (c.isNaN() || c <= 0) continue
            val t = Instant.ofEpochSecond(ts.getLong(i)).atZone(TAIPEI)
            out.add(t to c)
        }
        return out
    }
}
