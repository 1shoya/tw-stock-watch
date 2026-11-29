package io.github.oneshoya.twstockwatch.data

import android.content.Context
import android.util.Xml
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

data class NewsItem(
    val id: String,
    val title: String,
    val source: String,
    val url: String,
    val time: Long,
    /** official / tw / intl / stock */
    val kind: String,
    val codes: List<String>,
    val sources: List<String>,
    val importance: String? = null,
    val category: String? = null,
    val summary: String? = null,
    val sentiment: String? = null,
    val rumor: Boolean = false,
    val impact: String? = null,
    val detail: String? = null,
) {
    val analyzed get() = importance != null

    /** 查證標籤 */
    fun verify(confirmed: Boolean): String = when {
        kind == "official" -> "官方"
        confirmed -> "已確認"
        sources.distinct().size >= 2 -> "多方報導"
        else -> "未證實"
    }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("title", title).put("source", source).put("url", url)
        .put("time", time).put("kind", kind).put("codes", JSONArray(codes)).put("sources", JSONArray(sources))
        .put("importance", importance ?: JSONObject.NULL).put("category", category ?: JSONObject.NULL)
        .put("summary", summary ?: JSONObject.NULL).put("sentiment", sentiment ?: JSONObject.NULL)
        .put("rumor", rumor).put("impact", impact ?: JSONObject.NULL).put("detail", detail ?: JSONObject.NULL)

    companion object {
        private fun JSONObject.s(k: String): String? = if (isNull(k)) null else optString(k).ifEmpty { null }
        private fun JSONArray?.strings() = if (this == null) emptyList() else (0 until length()).map { getString(it) }
        fun from(o: JSONObject) = NewsItem(
            o.getString("id"), o.getString("title"), o.optString("source"), o.optString("url"), o.optLong("time"),
            o.optString("kind"), o.optJSONArray("codes").strings(), o.optJSONArray("sources").strings(),
            o.s("importance"), o.s("category"), o.s("summary"), o.s("sentiment"), o.optBoolean("rumor"), o.s("impact"), o.s("detail"),
        )
    }
}

object News {
    const val DEFAULT_BLOCK = "PTT,Dcard,Mobile01,爆料,社團,論壇,討論區,YouTube,Facebook,Threads,Instagram,痞客邦"

    private fun store(ctx: Context) = JsonStore(ctx, "news")

    fun all(ctx: Context): List<NewsItem> {
        val a = store(ctx).arr("items")
        return (0 until a.length()).mapNotNull { runCatching { NewsItem.from(a.getJSONObject(it)) }.getOrNull() }
            .sortedByDescending { it.time }
    }

    fun save(ctx: Context, items: List<NewsItem>) {
        val cutoff = System.currentTimeMillis() - 8L * 24 * 3600 * 1000
        val keep = items.filter { it.time >= cutoff }.sortedByDescending { it.time }.take(800)
        store(ctx).put("items", JSONArray(keep.map { it.toJson() }))
    }

    fun blockList(ctx: Context): List<String> =
        Prefs.str(ctx, "news_block", DEFAULT_BLOCK).split(",").map { it.trim() }.filter { it.isNotEmpty() }

    fun block(ctx: Context, source: String) {
        val list = (blockList(ctx) + source).distinct()
        Prefs.setStr(ctx, "news_block", list.joinToString(","))
        save(ctx, all(ctx).filter { !it.source.contains(source) })
    }

    fun forStock(ctx: Context, code: String, days: Int): List<NewsItem> {
        val cutoff = System.currentTimeMillis() - days * 24L * 3600 * 1000
        return all(ctx).filter { code in it.codes && it.time >= cutoff }
    }

    fun isConfirmed(item: NewsItem, all: List<NewsItem>): Boolean {
        if (item.kind == "official" || item.codes.isEmpty()) return false
        return all.any { it.kind == "official" && it.codes.any { c -> c in item.codes } && kotlin.math.abs(it.time - item.time) < 2 * 24 * 3600 * 1000L }
    }

    /** 消息面偏向：利多 +、利空 −；依重要度加權，傳聞與未證實減半 */
    fun bias(items: List<NewsItem>): Double {
        var sum = 0.0
        for (n in items) {
            val sign = when (n.sentiment) { "利多" -> 1.0; "利空" -> -1.0; else -> 0.0 }
            if (sign == 0.0) continue
            val w = when (n.importance) { "高" -> 1.5; "中" -> 1.0; else -> 0.5 }
            val discount = if (n.rumor || (n.kind != "official" && n.sources.distinct().size < 2)) 0.5 else 1.0
            sum += sign * w * discount
        }
        return (sum / 2).coerceIn(-2.0, 2.0)
    }

    fun line(n: NewsItem): String {
        val date = LocalDateTime.ofEpochSecond(n.time / 1000, 0, java.time.ZoneOffset.ofHours(8)).toLocalDate()
        return "$date ${n.title}（${n.source}）" + (n.sentiment?.let { "【$it${if (n.rumor) "・傳聞" else ""}】" } ?: "")
    }

    // ---------- 抓取 ----------

    suspend fun refresh(ctx: Context, repo: StockRepository, watch: List<StockInfo>): Int = coroutineScope {
        val stocks = runCatching { repo.stockList() }.getOrDefault(emptyList())
        val official = async { runCatching { officialNews(stocks) }.getOrDefault(emptyList()) }
        val tw = async { runCatching { googleNews(Prefs.str(ctx, "tw_query", "台股 OR 上市櫃 OR 法說會"), "tw", true) }.getOrDefault(emptyList()) }
        val intl = async {
            runCatching { googleNews(Prefs.str(ctx, "intl_query", "semiconductor OR Nvidia OR TSMC OR \"AI server\" OR Fed rate"), "intl", false) }
                .getOrDefault(emptyList())
        }
        val perStock = watch.take(15).map { s ->
            async { runCatching { googleNews("\"${s.name}\" ${s.code}", "stock", true).map { it.copy(codes = listOf(s.code)) } }.getOrDefault(emptyList()) }
        }
        val fresh = official.await() + tw.await() + intl.await() + perStock.flatMap { it.await() }
        val blocked = blockList(ctx)
        val filtered = fresh.filter { n -> blocked.none { b -> n.source.contains(b, true) || n.title.contains(b, true) } }
            .map { n -> if (n.kind == "official") n else n.copy(codes = (n.codes + detectCodes(n.title, stocks)).distinct()) }
        val merged = merge(all(ctx), filtered)
        save(ctx, merged)
        filtered.size
    }

    private val codeRegex = Regex("(?<![0-9])([0-9]{4})(?![0-9])")

    private fun detectCodes(title: String, stocks: List<StockInfo>): List<String> {
        if (stocks.isEmpty()) return emptyList()
        val byCode = stocks.associateBy { it.code }
        val out = LinkedHashSet<String>()
        codeRegex.findAll(title).forEach { m -> if (byCode.containsKey(m.groupValues[1])) out.add(m.groupValues[1]) }
        for (s in stocks) {
            if (s.name.length >= 3 && title.contains(s.name)) out.add(s.code)
            if (out.size >= 5) break
        }
        return out.toList()
    }

    private fun norm(t: String): String =
        t.substringBeforeLast(" - ").replace(Regex("[\\s\\p{Punct}「」『』（）【】，。、：；！？…‧·]"), "").lowercase()

    private fun bigrams(s: String): Set<String> = if (s.length < 2) setOf(s) else (0 until s.length - 1).map { s.substring(it, it + 2) }.toSet()

    private fun similar(a: String, b: String): Boolean {
        val x = bigrams(norm(a)); val y = bigrams(norm(b))
        if (x.isEmpty() || y.isEmpty()) return false
        val inter = x.intersect(y).size.toDouble()
        return inter / minOf(x.size, y.size) >= 0.6
    }

    /** 同一件事多家報導合併成一則，保留最早的那則並累積來源 */
    fun merge(existing: List<NewsItem>, incoming: List<NewsItem>): List<NewsItem> {
        val list = existing.toMutableList()
        for (n in incoming) {
            val idx = list.indexOfFirst { it.id == n.id || (kotlin.math.abs(it.time - n.time) < 48 * 3600 * 1000L && similar(it.title, n.title)) }
            if (idx < 0) {
                list.add(n)
            } else {
                val e = list[idx]
                list[idx] = e.copy(
                    sources = (e.sources + n.sources).distinct(),
                    codes = (e.codes + n.codes).distinct(),
                    kind = if (n.kind == "official") "official" else e.kind,
                )
            }
        }
        return list
    }

    private fun idOf(s: String) = Integer.toHexString(norm(s).hashCode())

    private suspend fun officialNews(stocks: List<StockInfo>): List<NewsItem> = coroutineScope {
        val names = stocks.associate { it.code to it.name }
        val a = async { runCatching { Http.get("https://openapi.twse.com.tw/v1/opendata/t187ap04_L") }.getOrNull() }
        val b = async { runCatching { Http.get("https://www.tpex.org.tw/openapi/v1/mopsfin_t187ap04_O") }.getOrNull() }
        listOfNotNull(a.await(), b.await()).flatMap { body -> parseOfficial(body, names) }
    }

    private fun pick(o: JSONObject, vararg hints: String): String {
        val keys = o.keys().asSequence().toList()
        for (h in hints) {
            keys.firstOrNull { it.trim() == h }?.let { return o.optString(it).trim() }
        }
        for (h in hints) {
            keys.firstOrNull { it.contains(h, ignoreCase = true) }?.let { return o.optString(it).trim() }
        }
        return ""
    }

    private fun parseOfficial(body: String, names: Map<String, String>): List<NewsItem> {
        val arr = runCatching { JSONArray(body) }.getOrNull() ?: return emptyList()
        val out = ArrayList<NewsItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val code = pick(o, "公司代號", "SecuritiesCompanyCode", "CompanyCode")
            val subject = pick(o, "主旨", "Subject")
            if (code.isEmpty() || subject.isEmpty()) continue
            val name = pick(o, "公司名稱", "CompanyName").ifEmpty { names[code] ?: code }
            val date = pick(o, "發言日期", "SpeechDate", "Date")
            val time = pick(o, "發言時間", "SpeechTime", "Time")
            val ts = parseRocDateTime(date, time) ?: System.currentTimeMillis()
            val title = "$name($code) $subject"
            out.add(
                NewsItem(
                    idOf(title), title, "公開資訊觀測站", "https://mops.twse.com.tw/mops/#/web/t05sr01_1", ts, "official", listOf(code),
                    listOf("公開資訊觀測站"), detail = pick(o, "說明", "Description").take(1500).ifEmpty { null },
                )
            )
        }
        return out
    }

    private fun parseRocDateTime(date: String, time: String): Long? {
        val d = date.filter { it.isDigit() }
        val ld = when (d.length) {
            7 -> runCatching { LocalDate.of(d.substring(0, 3).toInt() + 1911, d.substring(3, 5).toInt(), d.substring(5, 7).toInt()) }.getOrNull()
            8 -> runCatching { LocalDate.of(d.substring(0, 4).toInt(), d.substring(4, 6).toInt(), d.substring(6, 8).toInt()) }.getOrNull()
            else -> null
        } ?: return null
        val t = time.filter { it.isDigit() }.padStart(6, '0')
        val ldt = runCatching { ld.atTime(t.substring(0, 2).toInt(), t.substring(2, 4).toInt()) }.getOrElse { ld.atStartOfDay() }
        return ldt.atZone(TAIPEI).toInstant().toEpochMilli()
    }

    private suspend fun googleNews(query: String, kind: String, chinese: Boolean): List<NewsItem> {
        val q = URLEncoder.encode("$query when:3d", "UTF-8")
        val url = if (chinese) "https://news.google.com/rss/search?q=$q&hl=zh-TW&gl=TW&ceid=TW:zh-Hant"
        else "https://news.google.com/rss/search?q=$q&hl=en-US&gl=US&ceid=US:en"
        return parseRss(Http.get(url, minIntervalMs = 800), kind).take(30)
    }

    private fun parseRss(xml: String, kind: String): List<NewsItem> {
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(xml))
        val out = ArrayList<NewsItem>()
        var inItem = false
        var tag = ""
        var title = ""; var link = ""; var date = ""; var source = ""
        var ev = parser.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> {
                    tag = parser.name
                    if (tag == "item") { inItem = true; title = ""; link = ""; date = ""; source = "" }
                }
                XmlPullParser.TEXT -> if (inItem) {
                    when (tag) {
                        "title" -> title += parser.text
                        "link" -> link += parser.text
                        "pubDate" -> date += parser.text
                        "source" -> source += parser.text
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "item" && inItem) {
                        inItem = false
                        val ts = runCatching { ZonedDateTime.parse(date.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }
                            .getOrDefault(System.currentTimeMillis())
                        val src = source.trim().ifEmpty { title.substringAfterLast(" - ", "新聞") }
                        val clean = title.trim().removeSuffix(" - $src").trim()
                        if (clean.isNotEmpty()) out.add(NewsItem(idOf(clean), clean, src, link.trim(), ts, kind, emptyList(), listOf(src)))
                    }
                    tag = ""
                }
            }
            ev = parser.next()
        }
        return out
    }

    // ---------- AI 標註 ----------

    /**
     * 讓 AI 幫還沒分析的新聞標重要度、分類、40 字重點、利多利空、是否傳聞；英文新聞翻成中文並標出受影響的台灣供應鏈。
     * onlyImportant = true 時（省額度模式）只送官方重訊、自選股相關與營收籌碼新聞。
     */
    suspend fun analyze(ctx: Context, watchCodes: Set<String>, onlyImportant: Boolean, max: Int = 20): Int {
        val items = all(ctx)
        val todo = items.filter { !it.analyzed }.filter { n ->
            !onlyImportant || n.kind == "official" || n.codes.any { it in watchCodes } ||
                listOf("營收", "法人", "外資", "投信").any { n.title.contains(it) }
        }.take(max)
        if (todo.isEmpty()) return 0
        val list = todo.mapIndexed { i, n -> "$i. [${n.kind}] ${n.title}（${n.source}）" }.joinToString("\n")
        val prompt = """
            |以下是新聞標題清單。逐則判斷，回傳 JSON：
            |{"items":[{"i":編號,"importance":"高/中/低","category":"營運/財報/法說/產業/總經/政策/籌碼/其他",
            | "summary":"40 字內中文重點（英文請翻成中文）","sentiment":"利多/利空/中性",
            | "rumor":是否為傳聞或消息人士說法(true/false),"impact":"英文或國際新聞才填：受影響的台灣供應鏈，否則空字串"}]}
            |
            |$list
        """.trimMargin()
        val o = Ai.askJson(ctx, AI_BASE_SYSTEM, prompt)
        val arr = o.optJSONArray("items") ?: return 0
        val updates = HashMap<String, JSONObject>()
        for (k in 0 until arr.length()) {
            val r = arr.optJSONObject(k) ?: continue
            val i = r.optInt("i", -1)
            if (i in todo.indices) updates[todo[i].id] = r
        }
        val merged = items.map { n ->
            val r = updates[n.id] ?: return@map n
            n.copy(
                importance = r.optString("importance", "低"),
                category = r.optString("category").ifEmpty { null },
                summary = r.optString("summary").ifEmpty { null },
                sentiment = r.optString("sentiment", "中性"),
                rumor = r.optBoolean("rumor"),
                impact = r.optString("impact").ifEmpty { null },
            )
        }
        save(ctx, merged)
        return updates.size
    }

    /** 單則深入分析 */
    suspend fun deepDive(ctx: Context, n: NewsItem): String {
        val prompt = "新聞：${n.title}（來源：${n.sources.joinToString("、")}）\n" + (n.detail?.let { "內容：$it\n" } ?: "") +
            "請分析：1. 事件對相關公司與產業的影響 2. 利多或利空與程度 3. 可信度（是否只有單一來源或傳聞）4. 後續該觀察什麼。300 字內，條列。"
        return Ai.ask(ctx, AI_BASE_SYSTEM, prompt, webSearch = true)
    }

    // ---------- 每日簡報 ----------

    private fun briefStore(ctx: Context) = JsonStore(ctx, "brief")

    fun lastBrief(ctx: Context): JSONObject? = briefStore(ctx).obj("last")

    suspend fun makeBrief(ctx: Context, repo: StockRepository, watch: List<StockInfo>): JSONObject {
        val quotes = runCatching { repo.quotes(watch) }.getOrDefault(emptyMap())
        val since = System.currentTimeMillis() - 36L * 3600 * 1000
        val recent = all(ctx).filter { it.time >= since }.sortedWith(compareBy({ rank(it.importance) }, { -it.time })).take(60)
        val watchText = watch.joinToString("\n") { s ->
            val q = quotes[s.code]
            "${s.name}(${s.code}) ${q?.last ?: "—"} ${q?.changePct?.let { String.format(java.util.Locale.US, "%+.2f%%", it) } ?: ""}"
        }
        val newsText = recent.joinToString("\n") { n -> "- " + line(n) + (n.summary?.let { "：$it" } ?: "") + " [${n.verify(isConfirmed(n, recent))}]" }
        val prompt = """
            |今天是 ${LocalDate.now(TAIPEI)}。請根據以下資料寫一份給散戶的每日台股簡報，繁體中文，不用 Markdown 符號。
            |回傳 JSON：{"headline":"一句話今日重點","sections":[{"title":"今日重點","points":["..."]},
            |{"title":"自選股逐檔","points":["股票：一句話"]},{"title":"產業與國際","points":["..."]},
            |{"title":"籌碼與營收","points":["..."]},{"title":"待查證","points":["傳聞或單一來源的消息"]},
            |{"title":"明日觀察","points":["..."]}]}
            |
            |自選股：
            |$watchText
            |
            |近 36 小時情報：
            |$newsText
        """.trimMargin()
        val o = Ai.askJson(ctx, AI_BASE_SYSTEM, prompt)
        o.put("time", LocalDateTime.now(TAIPEI).withNano(0).toString().replace('T', ' '))
        briefStore(ctx).put("last", o)
        return o
    }

    fun rank(importance: String?) = when (importance) { "高" -> 0; "中" -> 1; "低" -> 2; else -> 3 }

    // ---------- 大盤法人 ----------

    /** 證交所三大法人買賣金額統計（億元） */
    suspend fun marketInstitutional(): List<Pair<String, Double>> {
        val o = JSONObject(Http.get("https://www.twse.com.tw/rwd/zh/fund/BFI82U?response=json"))
        if (o.optString("stat") != "OK") return emptyList()
        val data = o.optJSONArray("data") ?: return emptyList()
        return (0 until data.length()).mapNotNull { i ->
            val r = data.getJSONArray(i)
            val net = r.optString(3).replace(",", "").toDoubleOrNull() ?: return@mapNotNull null
            r.optString(0) to net / 1e8
        }
    }
}
