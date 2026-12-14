package io.github.oneshoya.twstockwatch.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 盤前四步：開盤前 15 分鐘看美股、VIX、試撮漲跌家數、台指期夜盤，判斷今天偏多還是偏空。
 *
 * 1. 美股：那斯達克、道瓊都收漲 → 偏開高；都收跌 → 偏開低
 * 2. VIX：高於 20 → 波動大；低於 20 → 相對穩定（只看波動，不算多空）
 * 3. 試撮（08:30～09:00）：上市普通股模擬成交價相對昨收的漲跌家數
 * 4. 台指期夜盤：近月台指期夜盤相對日盤收盤的漲跌
 *
 * 只整理公開資訊，不構成投資建議。
 */
object PreMarket {
    private val store = { ctx: Context -> JsonStore(ctx, "premarket") }

    fun last(ctx: Context): JSONObject? = store(ctx).obj("last")

    /** 1 偏多、-1 偏空、0 中性 */
    private fun lean(score: Int) = when { score > 0 -> "偏多"; score < 0 -> "偏空"; else -> "中性" }

    private fun pct(v: Double) = String.format(Locale.US, "%+.2f%%", v)
    private fun num2(v: Double) = String.format(Locale.US, "%,.2f", v)

    // ---------- 1、2：美股與 VIX（Yahoo Finance） ----------

    private val US = listOf(
        "^IXIC" to "那斯達克", "^DJI" to "道瓊", "^GSPC" to "標普500", "^SOX" to "費半", "TSM" to "台積電ADR", "^VIX" to "VIX",
    )

    data class UsRow(val symbol: String, val name: String, val close: Double, val changePct: Double)

    /** 每檔取最近兩個交易日收盤算漲跌；早上 8 點多美股已收盤，所以是昨晚的收盤 */
    suspend fun usMarket(): List<UsRow> {
        val syms = URLEncoder.encode(US.joinToString(",") { it.first }, "UTF-8")
        val path = "/v7/finance/spark?symbols=$syms&range=5d&interval=1d"
        // Yahoo 會擋非瀏覽器的 User-Agent（回 429）
        val headers = mapOf("User-Agent" to "Mozilla/5.0")
        val body = runCatching { Http.get("https://query1.finance.yahoo.com$path", headers, minIntervalMs = 1000) }
            .getOrElse { Http.get("https://query2.finance.yahoo.com$path", headers, minIntervalMs = 1000) }
        val result = JSONObject(body).optJSONObject("spark")?.optJSONArray("result") ?: return emptyList()
        val names = US.toMap()
        val out = ArrayList<UsRow>()
        for (i in 0 until result.length()) {
            val r = result.optJSONObject(i) ?: continue
            val sym = r.optString("symbol")
            val resp = r.optJSONArray("response")?.optJSONObject(0) ?: continue
            val closes = resp.optJSONObject("indicators")?.optJSONArray("quote")?.optJSONObject(0)?.optJSONArray("close") ?: continue
            val list = (0 until closes.length()).mapNotNull { k -> closes.optDouble(k).takeIf { !it.isNaN() && it > 0 } }
            if (list.size < 2) continue
            val last = list[list.size - 1]; val prev = list[list.size - 2]
            out.add(UsRow(sym, names[sym] ?: sym, last, (last - prev) / prev * 100))
        }
        return out.sortedBy { row -> US.indexOfFirst { it.first == row.symbol } }
    }

    // ---------- 3：試撮漲跌家數（證交所 MIS） ----------

    data class Breadth(val up: Int, val down: Int, val flat: Int, val phase: String) {
        val total get() = up + down + flat
    }

    /** 08:30～09:00 是試撮，09:00 之後是盤中實際漲跌，08:30 前還沒有資料 */
    fun breadthPhase(now: ZonedDateTime = ZonedDateTime.now(TAIPEI)): String? {
        if (now.dayOfWeek == DayOfWeek.SATURDAY || now.dayOfWeek == DayOfWeek.SUNDAY) return null
        val t = now.toLocalTime()
        return when {
            t.isBefore(LocalTime.of(8, 30)) -> null
            t.isBefore(LocalTime.of(9, 0)) -> "試撮"
            !t.isAfter(LocalTime.of(13, 35)) -> "盤中"
            else -> "收盤"
        }
    }

    private fun n(s: String?): Double? = s?.replace(",", "")?.trim()?.toDoubleOrNull()?.takeIf { it > 0 }

    suspend fun breadth(repo: StockRepository, phase: String, onProgress: (Int, Int) -> Unit = { _, _ -> }): Breadth {
        val codes = repo.stockList().filter { it.market == Market.TSE && Regex("^[1-9]\\d{3}$").matches(it.code) }
        var up = 0; var down = 0; var flat = 0
        val chunks = codes.chunked(50)
        chunks.forEachIndexed { idx, chunk ->
            onProgress(idx, chunks.size)
            val exCh = URLEncoder.encode(chunk.joinToString("|") { "tse_${it.code}.tw" }, "UTF-8")
            val body = runCatching {
                Http.get("https://mis.twse.com.tw/stock/api/getStockInfo.jsp?ex_ch=$exCh&json=1&delay=0&_=" + System.currentTimeMillis(), minIntervalMs = 1500)
            }.getOrNull() ?: return@forEachIndexed
            val arr = runCatching { JSONObject(body).optJSONArray("msgArray") }.getOrNull() ?: return@forEachIndexed
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val y = n(o.optString("y")) ?: continue
                val bid = n(o.optString("b").split("_").firstOrNull())
                val ask = n(o.optString("a").split("_").firstOrNull())
                // 試撮時段的模擬成交價可能放在 z 或 pz；都沒有就用最佳買賣價中間值
                val p = n(o.optString("z")) ?: n(o.optString("pz"))
                    ?: (if (bid != null && ask != null) (bid + ask) / 2 else null) ?: bid ?: ask ?: continue
                when {
                    p > y + 1e-9 -> up++
                    p < y - 1e-9 -> down++
                    else -> flat++
                }
            }
        }
        return Breadth(up, down, flat, phase)
    }

    // ---------- 組合報告 ----------

    suspend fun build(ctx: Context, repo: StockRepository, onProgress: (String) -> Unit = {}): JSONObject = coroutineScope {
        val now = ZonedDateTime.now(TAIPEI)
        onProgress("抓美股、VIX 與台指期夜盤…")
        val usJob = async { runCatching { usMarket() } }
        val nightJob = async { runCatching { MarketIndex.future("TXF", "台指期", night = true) } }
        val phase = breadthPhase(now)
        val br = if (phase != null) {
            runCatching { breadth(repo, phase) { i, total -> onProgress("算${phase}漲跌家數…（${i + 1}/$total）") } }
        } else null
        val us = usJob.await()
        val night = nightJob.await()

        val steps = JSONArray()
        var bull = 0; var bear = 0

        // 1. 美股
        run {
            val rows = us.getOrNull().orEmpty().filter { it.symbol != "^VIX" }
            val nas = rows.firstOrNull { it.symbol == "^IXIC" }
            val dow = rows.firstOrNull { it.symbol == "^DJI" }
            val score = when {
                nas == null || dow == null -> 0
                nas.changePct > 0 && dow.changePct > 0 -> 1
                nas.changePct < 0 && dow.changePct < 0 -> -1
                else -> 0
            }
            val verdict = when {
                nas == null || dow == null -> "抓不到"
                score > 0 -> "偏開高"
                score < 0 -> "偏開低"
                else -> "漲跌互見"
            }
            if (nas != null && dow != null) { if (score > 0) bull++; if (score < 0) bear++ }
            steps.put(
                JSONObject().put("title", "① 美股收盤").put("verdict", verdict).put("score", score)
                    .put("lines", JSONArray(rows.map { "${it.name} ${num2(it.close)}（${pct(it.changePct)}）" }.ifEmpty {
                        listOf("美股資料抓取失敗：" + (us.exceptionOrNull()?.message ?: "沒有資料"))
                    }))
                    .put("rule", "那斯達克、道瓊都收漲偏開高；都收跌偏開低"),
            )
        }

        // 2. VIX
        run {
            val vix = us.getOrNull()?.firstOrNull { it.symbol == "^VIX" }
            val verdict = when {
                vix == null -> "抓不到"
                vix.close > 20 -> "波動大"
                else -> "相對穩定"
            }
            steps.put(
                JSONObject().put("title", "② VIX 恐慌指數").put("verdict", verdict).put("score", 0)
                    .put("lines", JSONArray(listOf(vix?.let { "VIX ${num2(it.close)}（${pct(it.changePct)}）" } ?: "VIX 抓取失敗")))
                    .put("rule", "高於 20 當天波動會比較大，只看波動、不算多空；20 是常見經驗值，不是嚴格門檻"),
            )
        }

        // 3. 試撮
        run {
            val b = br?.getOrNull()
            val score = when {
                b == null || b.total == 0 -> 0
                b.up > b.down * 1.2 -> 1
                b.down > b.up * 1.2 -> -1
                else -> 0
            }
            if (score > 0) bull++; if (score < 0) bear++
            val title = when (phase) { "試撮" -> "③ 試撮漲跌家數"; null -> "③ 試撮漲跌家數"; else -> "③ 上市漲跌家數（$phase）" }
            val verdict = when {
                phase == null -> "08:30 後才有"
                b == null -> "抓不到"
                b.total == 0 -> "沒有資料（可能休市）"
                score > 0 -> "氣氛偏多"
                score < 0 -> "氣氛偏空"
                else -> "多空相當"
            }
            val lines = when {
                phase == null -> listOf("證交所 08:30 開始收單並揭示模擬成交價，08:30～09:00 再更新就看得到")
                b == null -> listOf("抓取失敗：" + (br?.exceptionOrNull()?.message ?: ""))
                else -> listOf("上漲 ${b.up}　下跌 ${b.down}　平盤 ${b.flat}（上市普通股 ${b.total} 檔）")
            }
            steps.put(
                JSONObject().put("title", title).put("verdict", verdict).put("score", score).put("lines", JSONArray(lines))
                    .put("rule", "上漲比下跌多偏多，反之偏空。9:00 前委託還能刪改，試撮只是參考"),
            )
        }

        // 4. 夜盤
        run {
            val q = night.getOrNull()
            val p = q?.changePct
            val score = when { p == null -> 0; p > 0.2 -> 1; p < -0.2 -> -1; else -> 0 }
            if (score > 0) bull++; if (score < 0) bear++
            val verdict = when { p == null -> "抓不到"; score > 0 -> "收紅"; score < 0 -> "收黑"; else -> "平盤附近" }
            val lastPx = q?.last
            val line = if (q != null && lastPx != null && p != null) {
                "台指期夜盤 ${String.format(Locale.US, "%,.0f", lastPx)}（${String.format(Locale.US, "%+.0f", q.change ?: 0.0)} 點，${pct(p)}）" +
                    (q.time?.let { "　$it" } ?: "")
            } else "夜盤報價抓取失敗：" + (night.exceptionOrNull()?.message ?: "沒有資料")
            steps.put(
                JSONObject().put("title", "④ 台指期夜盤").put("verdict", verdict).put("score", score).put("lines", JSONArray(listOf(line)))
                    .put("rule", "夜盤 15:00～05:00，已反映大部分美股走勢，和第 ① 步常常同向"),
            )
        }

        val overall = lean(bull - bear)
        val vixRow = us.getOrNull()?.firstOrNull { it.symbol == "^VIX" }
        val headline = buildString {
            append(overall).append("：").append(bull).append(" 項偏多、").append(bear).append(" 項偏空")
            vixRow?.let { append("｜VIX ").append(String.format(Locale.US, "%.1f", it.close)).append(if (it.close > 20) " 波動大" else " 穩定") }
        }
        val report = JSONObject()
            .put("time", now.format(DateTimeFormatter.ofPattern("MM/dd HH:mm")))
            .put("day", now.toLocalDate().toString())
            .put("phase", phase ?: "")
            .put("overall", overall)
            .put("headline", headline)
            .put("steps", steps)
            .put("breadthTotal", br?.getOrNull()?.total ?: -1)
        store(ctx).put("last", report)
        report
    }

    /** 通知內文：每步一行 */
    fun summary(report: JSONObject): String {
        val steps = report.optJSONArray("steps") ?: return ""
        return (0 until steps.length()).joinToString("\n") { i ->
            val s = steps.getJSONObject(i)
            val first = s.optJSONArray("lines")?.optString(0) ?: ""
            "${s.optString("title")}｜${s.optString("verdict")}：$first"
        }
    }

    // ---------- 排程：每個平日 08:46 ----------

    fun enabled(ctx: Context) = Prefs.bool(ctx, "premarket_on", true) && Prefs.bool(ctx, "bg_on", true)

    fun nextRun(now: ZonedDateTime = ZonedDateTime.now(TAIPEI)): ZonedDateTime {
        var t = now.toLocalDate().atTime(8, 46).atZone(TAIPEI)
        if (!t.isAfter(now)) t = t.plusDays(1)
        while (t.dayOfWeek == DayOfWeek.SATURDAY || t.dayOfWeek == DayOfWeek.SUNDAY) t = t.plusDays(1)
        return t
    }

    fun arm(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            ctx, 2, Intent(ctx, PreMarketAlarmReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (!enabled(ctx)) { am.cancel(pi); return }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextRun().toInstant().toEpochMilli(), pi)
    }

    fun runNow(ctx: Context) {
        val req = OneTimeWorkRequestBuilder<PreMarketWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("premarket", ExistingWorkPolicy.KEEP, req)
    }

    /** 鬧鐘被系統延後或沒觸發時，背景定時工作在 08:40～09:00 補跑 */
    fun dueNow(ctx: Context, now: ZonedDateTime = ZonedDateTime.now(TAIPEI)): Boolean {
        if (!enabled(ctx)) return false
        if (now.dayOfWeek == DayOfWeek.SATURDAY || now.dayOfWeek == DayOfWeek.SUNDAY) return false
        val t = now.toLocalTime()
        if (t.isBefore(LocalTime.of(8, 40)) || !t.isBefore(LocalTime.of(9, 0))) return false
        return Prefs.str(ctx, "premarket_day", "") != LocalDate.now(TAIPEI).toString()
    }

    suspend fun runAndNotify(ctx: Context, repo: StockRepository) {
        val today = LocalDate.now(TAIPEI).toString()
        if (Prefs.str(ctx, "premarket_day", "") == today) return
        val r = build(ctx, repo)
        // 試撮時段卻一檔都沒有資料，多半是國定假日，不推播
        if (r.optString("phase") == "試撮" && r.optInt("breadthTotal", -1) == 0) return
        Prefs.setStr(ctx, "premarket_day", today)
        Notifier.notify(ctx, 9003, "☀️ 盤前四步｜" + r.optString("headline"), summary(r), loud = false)
    }
}

class PreMarketAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        PreMarket.runNow(context)
        PreMarket.arm(context)
    }
}

class PreMarketWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (PreMarket.enabled(applicationContext)) {
            runCatching { PreMarket.runAndNotify(applicationContext, StockRepository(applicationContext)) }
        }
        return Result.success()
    }
}
