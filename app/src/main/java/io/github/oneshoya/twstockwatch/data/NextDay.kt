package io.github.oneshoya.twstockwatch.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 明日勝率：每個交易日收盤後由 GitHub Actions（.github/workflows/nextday.yml）跑 backtest/nextday_today.py，
 * 把結果發布到 Release「nextday-data」的 nextday.json；App 下載後存一份在本機，離線時顯示上次的資料。
 * 機率是「過去出現同樣訊號時，隔天收盤漲／跌的比例」合起來的歷史統計，不是預測。
 */
object NextDayRepo {
    const val URL = "https://github.com/1shoya/tw-stock-watch/releases/download/nextday-data/nextday.json"
    @Volatile private var cache: NextDay? = null
    private fun file(ctx: Context) = File(ctx.filesDir, "nextday.json")

    fun cached(ctx: Context): NextDay? = cache ?: runCatching {
        file(ctx).takeIf { it.exists() }?.readText()?.let { NextDay.parse(it) }
    }.getOrNull()?.also { cache = it }

    /** 先用本機快取；[force] 或快取超過 1 小時就重新下載，下載失敗時退回快取 */
    suspend fun load(ctx: Context, force: Boolean = false): NextDay = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val local = cached(ctx)
        val f = file(ctx)
        val fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < 3600_000L
        if (local != null && fresh && !force) return@withContext local
        try {
            val text = Http.get(URL, minIntervalMs = 0)
            val nd = NextDay.parse(text)
            f.writeText(text)
            cache = nd
            nd
        } catch (e: Exception) {
            local ?: throw e
        }
    }
}

data class NdSignalStat(val n: Int, val days: Int, val up: Double?, val down: Double?)

data class NdFeature(val key: String, val name: String, val levels: Map<Int, String>)

data class NdTop(val hit: Double, val base: Double, val pred: Double, val r1: Double, val ocNet: Double, val ocWin: Double, val gap1: Double, val bottomHit: Double, val limitToday: Double)

data class NdHourly(
    val use: Boolean, val start: String, val end: String, val n: Int, val days: Int,
    val loglossDaily: Double, val loglossHourly: Double, val aucUpDaily: Double, val aucUpHourly: Double,
    val top15LongDaily: Double, val top15LongHourly: Double, val top15ShortDaily: Double, val top15ShortHourly: Double,
    val features: Map<String, NdFeature>, val signals: Map<String, Map<Int, NdSignalStat>>,
)

data class NdStock(
    val code: String, val name: String, val market: String, val close: Double, val change: Double,
    /** 近 20 日平均成交值（億元） */
    val turnover: Double,
    /** 隔天收盤 漲／平／跌 機率（排行榜用的版本） */
    val pUp: Double, val pFlat: Double, val pDown: Double,
    /** 只看日 K 的機率（有 60 分 K 時才和上面不同） */
    val pDaily: List<Double>?,
    val signals: List<Pair<String, Int>>,
    /** 各訊號對「漲 vs 跌」的影響，正數偏多、負數偏空 */
    val weights: Map<String, Double>,
    /** 過去完全相同的 5 項核心線形：次數、交易日數、隔天漲、隔天跌 */
    val coreN: Int, val coreDays: Int, val coreUp: Double?, val coreDown: Double?,
    val hourly: List<Pair<String, Int>>,
)

data class NextDay(
    val date: String, val generated: String, val modelBuilt: String, val start: String, val end: String, val split: String,
    val n: Long, val days: Int, val stocksN: Int, val minN: Int, val baseUp: Double, val baseFlat: Double, val baseDown: Double,
    val features: Map<String, NdFeature>, val signals: Map<String, Map<Int, NdSignalStat>>,
    val valDays: Int, val valBaseUp: Double, val valBaseDown: Double, val aucUp: Double, val aucDown: Double,
    /** 排行榜預設排除今天漲停／跌停；*All 是不排除的版本 */
    val valLong: NdTop, val valShort: NdTop, val valLongAll: NdTop?, val valShortAll: NdTop?, val minTurnover: Double,
    val topLong: List<String>, val topShort: List<String>, val topLongAll: List<String>, val topShortAll: List<String>, val stocks: List<NdStock>, val hourly: NdHourly?,
) {
    val byCode = stocks.associateBy { it.code }
    val coreKeys = listOf("ma", "hl", "vol", "ret", "rsi")

    fun label(key: String, level: Int): String = features[key]?.levels?.get(level) ?: hourly?.features?.get(key)?.levels?.get(level) ?: "$key=$level"
    fun stat(key: String, level: Int): NdSignalStat? = signals[key]?.get(level) ?: hourly?.signals?.get(key)?.get(level)

    /** 這檔的關鍵訊號：依對漲跌影響的大小排序，[forShort] 時看偏空的 */
    fun keySignals(s: NdStock, forShort: Boolean, limit: Int = 4): List<Triple<String, Int, Double>> {
        val lv = s.signals.toMap()
        return s.weights.entries.filter { (k, _) -> k != "px" && k in lv }
            .map { (k, w) -> Triple(k, lv.getValue(k), w) }
            .sortedByDescending { if (forShort) -it.third else it.third }
            .take(limit)
    }

    companion object {
        private fun JSONObject.dn(k: String): Double? = if (!has(k) || isNull(k)) null else optDouble(k).takeIf { !it.isNaN() }

        private fun features(a: JSONArray?): Map<String, NdFeature> = if (a == null) emptyMap() else (0 until a.length()).associate { i ->
            val f = a.getJSONObject(i); val lv = f.getJSONObject("levels")
            f.getString("key") to NdFeature(f.getString("key"), f.getString("name"), lv.keys().asSequence().associate { it.toInt() to lv.getString(it) })
        }

        private fun signals(o: JSONObject?): Map<String, Map<Int, NdSignalStat>> = if (o == null) emptyMap() else o.keys().asSequence().associateWith { k ->
            val m = o.getJSONObject(k)
            m.keys().asSequence().associate { lv ->
                val s = m.getJSONObject(lv)
                lv.toInt() to NdSignalStat(s.optInt("n"), s.optInt("days"), s.dn("up"), s.dn("down"))
            }
        }

        private fun top(o: JSONObject) = NdTop(o.optDouble("hit"), o.optDouble("base"), o.optDouble("pred"), o.optDouble("r1"),
            o.optDouble("oc_net"), o.optDouble("oc_win"), o.optDouble("gap1"), o.optDouble("bottom_hit"), o.optDouble("limit_today", 0.0))

        /** 訊號壓成字串：第 i 個字元是 keys[i] 的類別代碼 */
        private fun pairs(code: String, keys: List<String>): List<Pair<String, Int>> =
            code.mapIndexedNotNull { i, ch -> keys.getOrNull(i)?.let { it to ch.digitToInt() } }

        fun parse(text: String): NextDay {
            val j = JSONObject(text)
            val m = j.getJSONObject("model")
            val v = m.getJSONObject("val")
            val base = m.getJSONArray("base")
            fun strs(k: String) = j.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
            val sigKeys = strs("sig_keys"); val hsKeys = strs("hs_keys")
            val stocks = j.getJSONArray("stocks").let { a ->
                (0 until a.length()).map { i ->
                    val s = a.getJSONObject(i)
                    val p = s.getJSONArray("p")
                    val w = s.optJSONObject("w")
                    val core = s.optJSONArray("core")
                    val pd = s.optJSONArray("pd")
                    NdStock(
                        s.getString("code"), s.getString("name"), s.optString("mk"), s.optDouble("close"), s.optDouble("chg"), s.optDouble("tv"),
                        p.getDouble(0), p.getDouble(1), p.getDouble(2),
                        pd?.let { x -> (0 until x.length()).map { x.getDouble(it) } },
                        pairs(s.optString("sig"), sigKeys),
                        w?.keys()?.asSequence()?.associateWith { w.getDouble(it) } ?: emptyMap(),
                        core?.optInt(0) ?: 0, core?.optInt(1) ?: 0,
                        core?.let { if (it.isNull(2)) null else it.optDouble(2) }, core?.let { if (it.isNull(3)) null else it.optDouble(3) },
                        pairs(s.optString("hs"), hsKeys),
                    )
                }
            }
            val hj = m.optJSONObject("hourly")
            val hourly = hj?.let { h ->
                val hv = h.getJSONObject("val")
                NdHourly(
                    hv.optBoolean("use"), h.optString("start"), h.optString("end"), h.optInt("n"), h.optInt("days"),
                    hv.optDouble("logloss_daily"), hv.optDouble("logloss_hourly"), hv.optDouble("auc_up_daily"), hv.optDouble("auc_up_hourly"),
                    hv.optDouble("top15_long_daily"), hv.optDouble("top15_long_hourly"), hv.optDouble("top15_short_daily"), hv.optDouble("top15_short_hourly"),
                    features(h.optJSONArray("features")), signals(h.optJSONObject("signals")),
                )
            }
            fun codes(k: String) = j.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
            return NextDay(
                j.getString("date"), j.optString("generated"), m.optString("built"), m.optString("start"), m.optString("end"), m.optString("split"),
                m.optLong("n"), m.optInt("days"), m.optInt("stocks"), m.optInt("min_n", 300), base.getDouble(0), base.getDouble(1), base.getDouble(2),
                features(m.optJSONArray("features")), signals(m.optJSONObject("signals")),
                v.optInt("days"), v.optDouble("base_up"), v.optDouble("base_down"), v.optDouble("auc_up"), v.optDouble("auc_down"),
                top(v.getJSONObject("long")), top(v.getJSONObject("short")), v.optJSONObject("long_all")?.let { top(it) }, v.optJSONObject("short_all")?.let { top(it) },
                j.optDouble("min_tv", 0.3),
                codes("top_long"), codes("top_short"), codes("top_long_all"), codes("top_short_all"), stocks, hourly,
            )
        }
    }
}
