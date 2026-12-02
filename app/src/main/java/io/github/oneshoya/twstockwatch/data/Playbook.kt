package io.github.oneshoya.twstockwatch.data

import android.content.Context
import org.json.JSONObject

/**
 * 「這支股票怎麼玩」的回測結果。資料由 backtest/export_app.py 產生，打包在 assets/playbook.json。
 * 全部上市櫃普通股 × 19 種方法，2016 起（較晚上市的從上市日起）還原權息日 K，已扣手續費與證交稅。
 */
data class PlayMethod(
    val key: String, val name: String, val group: String,
    val entry: String, val stop: String, val target: String, val exit: String, val maxHold: String,
    val n: Int, val win: Double, val avg: Double, val pf: Double, val days: Double,
    val isAvg: Double, val oosAvg: Double, val cagrMed: Double, val mddMed: Double,
)

data class PlayStat(
    val n: Int, val win: Double?, val avg: Double?, val pf: Double?, val days: Double?,
    val mdd: Double, val cagr: Double, val isN: Int, val isAvg: Double?, val oosN: Int, val oosAvg: Double?,
    val score: Double, val stopPct: Double?, val targetPct: Double?, val eligible: Boolean,
    /** 同產業所有股票用這個方法的合計 */
    val indN: Int, val indWin: Double?, val indAvg: Double?,
)

data class PlaySignal(val date: String, val close: Double, val stop: Double?, val target: Double?)

data class PlayStock(
    val code: String, val name: String, val market: String, val industry: String,
    /** 近 60 日平均成交值（億元） */
    val turnover: Double, val start: String, val industryStocks: Int,
    /** 已發行股數（張） */
    val lots: Long, val bhCagr: Double, val bhMdd: Double,
    val randWin: Double, val randAvg: Double, val best: List<String>,
    val stats: Map<String, PlayStat>, val signals: Map<String, PlaySignal>,
)

data class PlayBook(
    val universe: String, val minN: Int, val split: String, val start: String, val end: String, val randWin: Double, val randAvg: Double,
    val bhCagrMed: Double, val bhMddMed: Double,
    val methods: List<PlayMethod>, val stocks: List<PlayStock>,
) {
    val methodByKey = methods.associateBy { it.key }
    fun periodA() = "${start.take(4)}～${split.take(4).toInt() - 1}"
    fun periodB() = "${split.take(4)}～"
    val stockByCode = stocks.associateBy { it.code }

    /** 某方法在各股票的表現，依推薦分數排序（符合條件的在前） */
    fun rankFor(key: String, minTurnover: Double = 0.0): List<Pair<PlayStock, PlayStat>> =
        stocks.filter { it.turnover >= minTurnover }.mapNotNull { s -> s.stats[key]?.let { s to it } }
            .sortedWith(compareByDescending<Pair<PlayStock, PlayStat>> { it.second.eligible }.thenByDescending { it.second.score })

    companion object {
        @Volatile private var cache: PlayBook? = null

        fun cached(): PlayBook? = cache

        fun load(ctx: Context): PlayBook = cache ?: synchronized(this) {
            cache ?: parse(ctx.assets.open("playbook.json").bufferedReader(Charsets.UTF_8).use { it.readText() }).also { cache = it }
        }

        private fun JSONObject.d(k: String): Double? = if (isNull(k) || !has(k)) null else optDouble(k)

        fun parse(text: String): PlayBook {
            val j = JSONObject(text)
            val period = j.getJSONObject("period")
            val methods = j.getJSONArray("methods").let { a ->
                (0 until a.length()).map { i ->
                    val m = a.getJSONObject(i); val p = m.getJSONObject("pooled")
                    PlayMethod(
                        m.getString("key"), m.getString("name"), m.getString("group"), m.getString("entry"),
                        m.optString("stop"), m.optString("target"), m.optString("exit"), m.optString("max"),
                        p.optInt("n"), p.optDouble("win"), p.optDouble("avg"), p.optDouble("pf"), p.optDouble("days"),
                        p.optDouble("is_avg"), p.optDouble("oos_avg"), p.optDouble("cagr_med"), p.optDouble("mdd_med"),
                    )
                }
            }
            val fields = j.getJSONArray("fields").let { a -> (0 until a.length()).associate { a.getString(it) to it } }
            fun idx(name: String) = fields.getValue(name)
            val stocks = j.getJSONArray("stocks").let { a ->
                (0 until a.length()).map { i ->
                    val s = a.getJSONObject(i)
                    val bh = s.getJSONArray("bh"); val r20 = s.getJSONArray("r20")
                    val mo = s.getJSONObject("m")
                    val stats = mo.keys().asSequence().associateWith { k ->
                        val r = mo.getJSONArray(k)
                        fun dn(f: String) = if (r.isNull(idx(f))) null else r.getDouble(idx(f))
                        PlayStat(
                            r.optInt(idx("n")), dn("win"), dn("avg"), dn("pf"), dn("days"),
                            dn("mdd") ?: 0.0, dn("cagr") ?: 0.0, r.optInt(idx("is_n")), dn("is_avg"),
                            r.optInt(idx("oos_n")), dn("oos_avg"), dn("score") ?: 0.0, dn("stop_pct"), dn("target_pct"),
                            r.optInt(idx("eligible")) == 1,
                            fields["ind_n"]?.let { r.optInt(it) } ?: 0,
                            fields["ind_win"]?.let { if (r.isNull(it)) null else r.getDouble(it) },
                            fields["ind_avg"]?.let { if (r.isNull(it)) null else r.getDouble(it) },
                        )
                    }
                    val so = s.optJSONObject("sig")
                    val sig = so?.keys()?.asSequence()?.associateWith { k ->
                        val x = so.getJSONObject(k)
                        PlaySignal(x.getString("date"), x.optDouble("close"), x.d("stop"), x.d("target"))
                    } ?: emptyMap()
                    val best = s.getJSONArray("best").let { b -> (0 until b.length()).map { b.getString(it) } }
                    PlayStock(
                        s.getString("code"), s.getString("name"), s.optString("mk"), s.optString("ind"),
                        s.optDouble("tv", 0.0), s.optString("start", period.getString("start")), s.optInt("ind_k"), s.optLong("lots"), bh.optDouble(0), bh.optDouble(1),
                        r20.optDouble(0), r20.optDouble(1), best, stats, sig,
                    )
                }
            }
            val r20 = j.getJSONObject("rand20"); val bh = j.getJSONObject("bh")
            return PlayBook(
                j.optString("universe", "台灣50新舊成分股"), j.optInt("min_n", 5), j.optString("split", "2021-01-01"), period.getString("start"), period.getString("end"), r20.optDouble("win"), r20.optDouble("avg"),
                bh.optDouble("cagr_med"), bh.optDouble("mdd_med"), methods, stocks,
            )
        }
    }
}
