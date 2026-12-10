package io.github.oneshoya.twstockwatch.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.floor

data class SectorRow(val name: String, val n: Int, val rs: Int, val r21: Double?, val tt: Int, val leaders: List<String>)

data class RsInfo(val rs: Int, val r21: Double?)

data class ScanResult(val time: String, val rows: List<RadarResult>, val scanned: Int, val failed: Int, val note: String?)

/**
 * 型態雷達：全市場 RS 百分位、族群強弱，再對前段班逐檔看 K 線找型態。
 * 歷史收盤用證交所 MI_INDEX 與櫃買中心 dailyQuotes 的「某一天全部股票」資料，抓過就永久快取。
 */
object Radar {
    private const val store = "radar"
    private fun histDir(ctx: Context) = File(ctx.cacheDir, "hist").apply { mkdirs() }

    private fun num(s: Any?): Double? = s?.toString()?.replace(",", "")?.trim()?.toDoubleOrNull()

    /** 從 {fields, data} 形式的表格找出代號與收盤欄位 */
    private fun parseTable(fields: JSONArray?, data: JSONArray?, out: HashMap<String, Double>) {
        if (fields == null || data == null) return
        val names = (0 until fields.length()).map { fields.optString(it) }
        val ci = names.indexOfFirst { it.contains("代號") }
        val pi = names.indexOfFirst { it.contains("收盤") }
        if (ci < 0 || pi < 0) return
        for (i in 0 until data.length()) {
            val row = data.optJSONArray(i) ?: continue
            val code = row.optString(ci).trim()
            val close = num(row.opt(pi)) ?: continue
            if (code.isNotEmpty() && close > 0) out[code] = close
        }
    }

    private fun parseAny(body: String, out: HashMap<String, Double>) {
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return
        o.optJSONArray("tables")?.let { t -> for (i in 0 until t.length()) t.optJSONObject(i)?.let { parseTable(it.optJSONArray("fields"), it.optJSONArray("data"), out) } }
        // 舊格式：fields9 / data9 這種成對的鍵
        o.keys().asSequence().filter { it.startsWith("fields") }.toList().forEach { k ->
            parseTable(o.optJSONArray(k), o.optJSONArray("data" + k.removePrefix("fields")), out)
        }
        o.optJSONArray("aaData")?.let { a ->
            for (i in 0 until a.length()) {
                val row = a.optJSONArray(i) ?: continue
                val close = num(row.opt(2)) ?: continue
                out[row.optString(0).trim()] = close
            }
        }
    }

    /** 某一天全部股票的收盤價；非交易日回傳空 map（也會快取） */
    private suspend fun closesOn(ctx: Context, d: LocalDate): Map<String, Double> {
        val f = File(histDir(ctx), "$d.json")
        if (f.exists()) runCatching {
            val o = JSONObject(f.readText())
            return o.keys().asSequence().associateWith { o.getDouble(it) }
        }
        val out = HashMap<String, Double>()
        val ymd = d.format(DateTimeFormatter.BASIC_ISO_DATE)
        val tse = Http.get("https://www.twse.com.tw/rwd/zh/afterTrading/MI_INDEX?date=$ymd&type=ALLBUT0999&response=json", minIntervalMs = 2500)
        parseAny(tse, out)
        if (out.isEmpty()) {
            // 假日或抓不到：只有確定是正常回應（有 stat 欄位）才記成非交易日
            if (runCatching { JSONObject(tse).has("stat") }.getOrDefault(false)) f.writeText("{}")
            return out
        }
        val slash = d.format(DateTimeFormatter.ofPattern("yyyy/MM/dd"))
        runCatching { parseAny(Http.get("https://www.tpex.org.tw/www/zh-tw/afterTrading/dailyQuotes?date=$slash&id=&response=json", minIntervalMs = 1500), out) }
        val o = JSONObject(); out.forEach { (k, v) -> o.put(k, v) }
        f.writeText(o.toString())
        return out
    }

    /** 從目標日往前找最近的交易日 */
    private suspend fun closesNear(ctx: Context, target: LocalDate): Map<String, Double> {
        var d = target
        repeat(8) {
            if (d.dayOfWeek != DayOfWeek.SATURDAY && d.dayOfWeek != DayOfWeek.SUNDAY) {
                val m = closesOn(ctx, d)
                if (m.size > 300) return m
            }
            d = d.minusDays(1)
        }
        return emptyMap()
    }

    /** 計算並快取全市場 RS（當天算一次） */
    suspend fun ensureRs(ctx: Context, repo: StockRepository, progress: (String) -> Unit = {}): Map<String, RsInfo> {
        val today = LocalDate.now(TAIPEI).toString()
        val cached = JsonStore(ctx, store).obj("rs")
        if (cached != null && cached.optString("day") == today) return rsMap(cached)
        progress("下載今日全市場行情…")
        val rows = Screener.market(ctx, repo)
        if (rows.isEmpty()) throw IllegalStateException("抓不到全市場資料")
        val now = rows.associate { it.stock.code to it.close }
        val base = LocalDate.now(TAIPEI)
        val offsets = listOf(30L, 91L, 182L, 273L, 365L)
        val hist = offsets.mapIndexed { i, off ->
            progress("下載歷史收盤 ${i + 1}/${offsets.size}（約 $off 天前）…")
            closesNear(ctx, base.minusDays(off))
        }
        if (hist[1].isEmpty()) throw IllegalStateException("抓不到 3 個月前的全市場收盤，RS 無法計算")
        val weights = listOf(0.4, 0.2, 0.2, 0.2)
        val raw = HashMap<String, Double>()
        for ((code, c) in now) {
            if (isEtf(code)) continue
            var s = 0.0; var w = 0.0
            for (k in 0 until 4) {
                val then = hist[k + 1][code] ?: continue
                if (then <= 0) continue
                s += weights[k] * (c / then - 1); w += weights[k]
            }
            if (hist[1][code] == null || w == 0.0) continue
            raw[code] = s / w
        }
        val sorted = raw.entries.sortedBy { it.value }
        val o = JSONObject()
        val denom = (sorted.size - 1).coerceAtLeast(1)
        sorted.forEachIndexed { idx, e ->
            val rs = 1 + floor(idx.toDouble() / denom * 98).toInt()
            val r21 = hist[0][e.key]?.let { then -> (now[e.key]!! / then - 1) * 100 }
            o.put(e.key, JSONArray().put(rs).put(r21 ?: JSONObject.NULL))
        }
        val saved = JSONObject().put("day", today).put("map", o)
        JsonStore(ctx, store).put("rs", saved)
        return rsMap(saved)
    }

    private fun rsMap(o: JSONObject): Map<String, RsInfo> {
        val m = o.optJSONObject("map") ?: return emptyMap()
        return m.keys().asSequence().associateWith { k ->
            val a = m.getJSONArray(k)
            RsInfo(a.getInt(0), if (a.isNull(1)) null else a.getDouble(1))
        }
    }

    /** 最近一次算過的 RS（不一定是今天） */
    fun cachedRs(ctx: Context): Pair<String, Map<String, RsInfo>>? {
        val o = JsonStore(ctx, store).obj("rs") ?: return null
        return o.optString("day") to rsMap(o)
    }

    /** 族群表：RS 中位數，至少 5 檔、當日成交值 ≥ 0.3 億 */
    suspend fun sectors(ctx: Context, repo: StockRepository, rs: Map<String, RsInfo>, scan: ScanResult?): List<SectorRow> {
        val rows = Screener.market(ctx, repo)
        val tt = scan?.rows?.filter { it.ttFull }?.groupingBy { it.industry ?: "其他" }?.eachCount() ?: emptyMap()
        return rows.filter { !isEtf(it.stock.code) && it.valueM >= 30 && rs[it.stock.code] != null }
            .groupBy { Industry.name(it.industry) }
            .filter { it.value.size >= 5 }
            .map { (name, list) ->
                val rsList = list.map { rs[it.stock.code]!!.rs }.sorted()
                val r21 = list.mapNotNull { rs[it.stock.code]?.r21 }.sorted()
                SectorRow(
                    name, list.size, rsList[rsList.size / 2], r21.getOrNull(r21.size / 2), tt[name] ?: 0,
                    list.sortedByDescending { rs[it.stock.code]!!.rs }.take(3).map { "${it.stock.code} ${it.stock.name}" },
                )
            }
            .sortedByDescending { it.rs }
    }

    /**
     * 掃描：RS 前段（且成交值夠）＋成交值前段＋自選與持股，逐檔下載 K 線找型態。
     * [cap] 控制 RS 前段要看幾檔，避免用完 FinMind 額度。
     */
    suspend fun scan(ctx: Context, repo: StockRepository, cap: Int, progress: (String) -> Unit = {}): ScanResult {
        val rs = ensureRs(ctx, repo, progress)
        val rows = Screener.market(ctx, repo)
        val liquid = rows.filter { !isEtf(it.stock.code) && it.valueM >= 30 }
        val byRs = liquid.filter { (rs[it.stock.code]?.rs ?: 0) >= 60 }.sortedByDescending { rs[it.stock.code]!!.rs }.take(cap)
        val byValue = liquid.sortedByDescending { it.valueM }.take(cap / 2)
        val stocks = repo.stockList()
        val industryOf = rows.associate { it.stock.code to Industry.name(it.industry) }
        val pool = (byRs.map { it.stock } + byValue.map { it.stock } + watchAndHeld(ctx, repo, stocks)).distinctBy { it.code }
        val out = ArrayList<RadarResult>()
        var failed = 0
        var note: String? = null
        for ((i, s) in pool.withIndex()) {
            progress("分析 K 線 ${i + 1}/${pool.size}：${s.name}")
            try {
                val c = repo.candles(s, 366 + 90, fallback = false)
                Patterns.analyze(s, industryOf[s.code], c, rs[s.code]?.rs)?.let { out.add(it) }
            } catch (e: Exception) {
                failed++
                if (e is FinMindException && (e.message ?: "").contains("額度")) { note = e.message; break }
            }
        }
        val time = LocalDateTime.now(TAIPEI).withNano(0).toString().replace('T', ' ')
        val result = ScanResult(time, out, pool.size, failed, note)
        JsonStore(ctx, store).put("scan", toJson(result))
        return result
    }

    fun lastScan(ctx: Context): ScanResult? = JsonStore(ctx, store).obj("scan")?.let { runCatching { fromJson(it) }.getOrNull() }

    // ---------- 存檔 ----------
    private fun toJson(r: ScanResult): JSONObject = JSONObject().put("time", r.time).put("scanned", r.scanned).put("failed", r.failed)
        .put("note", r.note ?: JSONObject.NULL).put("rows", JSONArray().apply { r.rows.forEach { put(rowJson(it)) } })

    fun rowJson(x: RadarResult): JSONObject = JSONObject()
        .put("code", x.code).put("name", x.name).put("industry", x.industry ?: JSONObject.NULL).put("close", x.close)
        .put("chg", x.chgPct ?: JSONObject.NULL).put("rs", x.rs ?: JSONObject.NULL)
        .put("tt", JSONArray().apply { x.template.forEach { put(JSONArray().put(it.label).put(it.ok ?: JSONObject.NULL)) } })
        .put("fromHi", x.fromHi ?: JSONObject.NULL).put("toPivot", x.toPivot ?: JSONObject.NULL).put("r21", x.r21 ?: JSONObject.NULL)
        .put("val20", x.val20).put("bo", x.breakout).put("pb", x.pullback).put("ct", x.contraction)
        .put("pats", JSONArray().apply {
            x.patterns.forEach { p ->
                put(JSONObject().put("type", p.type).put("name", p.name).put("status", p.status).put("dir", p.dir)
                    .put("pivot", p.pivot).put("target", p.target).put("note", p.note)
                    .put("stop", if (p.stop.isNaN()) JSONObject.NULL else p.stop).put("next", p.next))
            }
        })

    private fun d(o: JSONObject, k: String): Double? = if (o.isNull(k)) null else o.optDouble(k)

    fun rowFrom(o: JSONObject): RadarResult {
        val tt = o.optJSONArray("tt") ?: JSONArray()
        val pats = o.optJSONArray("pats") ?: JSONArray()
        return RadarResult(
            o.getString("code"), o.optString("name"), if (o.isNull("industry")) null else o.optString("industry"), o.optDouble("close"),
            d(o, "chg"), if (o.isNull("rs")) null else o.optInt("rs"),
            (0 until tt.length()).map { val a = tt.getJSONArray(it); TemplateItem(a.getString(0), if (a.isNull(1)) null else a.getBoolean(1)) },
            d(o, "fromHi"), d(o, "toPivot"), d(o, "r21"), o.optDouble("val20"), o.optBoolean("bo"), o.optBoolean("pb"), o.optBoolean("ct"),
            (0 until pats.length()).map {
                val p = pats.getJSONObject(it)
                Pattern(p.getString("type"), p.optString("name"), p.optString("status"), p.optInt("dir"), p.optDouble("pivot"), p.optDouble("target"), p.optString("note"),
                    stop = p.optDouble("stop", Double.NaN), next = p.optString("next"))
            },
        )
    }

    private fun fromJson(o: JSONObject): ScanResult {
        val a = o.optJSONArray("rows") ?: JSONArray()
        return ScanResult(o.optString("time"), (0 until a.length()).map { rowFrom(a.getJSONObject(it)) }, o.optInt("scanned"), o.optInt("failed"),
            if (o.isNull("note")) null else o.optString("note"))
    }
}

/** 收盤後替自選股與持股跑一次雷達，型態突破／跌破、帶量突破、量縮拉回就通知 */
object RadarWatch {
    suspend fun maybeRun(ctx: Context, repo: StockRepository) {
        if (!Prefs.bool(ctx, "radar_notify", true)) return
        val now = ZonedDateTime.now(TAIPEI)
        if (now.dayOfWeek == DayOfWeek.SATURDAY || now.dayOfWeek == DayOfWeek.SUNDAY) return
        if (now.toLocalTime().isBefore(LocalTime.of(14, 30))) return
        val today = LocalDate.now(TAIPEI).toString()
        if (Prefs.str(ctx, "radar_day", "") == today) return
        Prefs.setStr(ctx, "radar_day", today)
        runNow(ctx, repo)
    }

    suspend fun runNow(ctx: Context, repo: StockRepository): Int {
        val rs = runCatching { Radar.ensureRs(ctx, repo) }.getOrElse { Radar.cachedRs(ctx)?.second ?: emptyMap() }
        val stocks = runCatching { repo.stockList() }.getOrDefault(emptyList())
        val last = JsonStore(ctx, "radar_last")
        var sent = 0
        for (s in watchAndHeld(ctx, repo, stocks)) {
            val c = runCatching { repo.candles(s, 366 + 90) }.getOrNull() ?: continue
            val r = Patterns.analyze(s, null, c, rs[s.code]?.rs) ?: continue
            val msgs = ArrayList<String>()
            if (r.breakout) msgs.add("帶量突破前 40 日高點")
            if (r.pullback) msgs.add("突破後量縮拉回，回測突破價")
            for (p in r.patterns) {
                val key = "${s.code}_${p.type}"
                val prev = last.all().optString(key)
                if (p.dir != 0 && p.status != prev && (p.status == "向上突破" || p.status == "向下跌破")) {
                    msgs.add("${p.name}${p.status}，關鍵價 ${String.format(java.util.Locale.US, "%.2f", p.pivot)}、目標 ${String.format(java.util.Locale.US, "%.2f", p.target)}")
                }
                last.put(key, p.status)
            }
            if (msgs.isNotEmpty()) {
                sent++
                Notifier.notify(ctx, ("radar" + s.code).hashCode(), "📐 型態雷達｜${s.name} ${s.code}",
                    msgs.joinToString("；") + (r.rs?.let { "（RS $it，樣板 ${r.ttScore}/8）" } ?: ""), loud = false)
            }
        }
        return sent
    }
}
