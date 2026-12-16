package io.github.oneshoya.twstockwatch.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.json.JSONArray
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** 背景排程：每 15 分鐘一次的一般工作，加上盤中約每 5 分鐘一次的查價 */
object Background {
    fun schedule(ctx: Context) {
        PreMarket.arm(ctx)
        if (!Prefs.bool(ctx, "bg_on", true)) {
            WorkManager.getInstance(ctx).cancelUniqueWork("tick")
            return
        }
        val req = PeriodicWorkRequestBuilder<TickWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("tick", ExistingPeriodicWorkPolicy.KEEP, req)
        armPriceAlarm(ctx)
    }

    /** 不需要「精準鬧鐘」權限的省電鬧鐘；系統可能稍微延後 */
    fun armPriceAlarm(ctx: Context) {
        if (!isMarketOpen() || !Prefs.bool(ctx, "bg_on", true)) return
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            ctx, 1, Intent(ctx, PriceAlarmReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 5 * 60_000L, pi)
    }

    fun runPriceCheckNow(ctx: Context) {
        val req = OneTimeWorkRequestBuilder<PriceWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("price", ExistingWorkPolicy.KEEP, req)
    }

    fun runTickNow(ctx: Context) {
        WorkManager.getInstance(ctx).enqueueUniqueWork("tick_now", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<TickWorker>().build())
    }

    // ---------- 一天只提醒一次的紀錄 ----------

    private fun fired(ctx: Context) = JsonStore(ctx, "fired")

    fun once(ctx: Context, key: String, maxPerDay: Int = 1): Boolean {
        val today = LocalDate.now(TAIPEI).toString()
        val store = fired(ctx)
        val all = store.all()
        if (all.optString("day") != today) store.replaceAll(org.json.JSONObject().put("day", today))
        val n = store.all().optInt(key, 0)
        if (n >= maxPerDay) return false
        store.put(key, n + 1)
        return true
    }

    fun count(ctx: Context, key: String): Int {
        val all = fired(ctx).all()
        return if (all.optString("day") == LocalDate.now(TAIPEI).toString()) all.optInt(key, 0) else 0
    }
}

class PriceAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Background.runPriceCheckNow(context)
        Background.armPriceAlarm(context)
    }
}

class PriceWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (isMarketOpen()) runCatching { PriceChecks.run(applicationContext, StockRepository(applicationContext)) }
        return Result.success()
    }
}

class TickWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val repo = StockRepository(ctx)
        Background.armPriceAlarm(ctx)
        if (PreMarket.dueNow(ctx)) runCatching { PreMarket.runAndNotify(ctx, repo) }
        runCatching { Tick.news(ctx, repo) }
        runCatching { Tick.brief(ctx, repo) }
        runCatching { Tick.dca(ctx, repo) }
        runCatching { Tick.scan(ctx, repo) }
        runCatching { RadarWatch.maybeRun(ctx, repo) }
        return Result.success()
    }
}

fun watchAndHeld(ctx: Context, repo: StockRepository, stocks: List<StockInfo>): List<StockInfo> {
    val byCode = stocks.associateBy { it.code }
    val codes = (Watchlist.load(ctx) + Portfolio.holdings(ctx).map { it.code }).distinct()
    return codes.map { byCode[it] ?: StockInfo(it, it, Market.TSE) }
}

object PriceChecks {
    suspend fun run(ctx: Context, repo: StockRepository) {
        val stocks = runCatching { repo.stockList() }.getOrDefault(emptyList())
        val list = watchAndHeld(ctx, repo, stocks)
        if (list.isEmpty()) return
        val quotes = repo.quotes(list)
        val names = list.associate { it.code to it.name }
        val watchCodes = Watchlist.load(ctx).toSet()
        val holdings = Portfolio.holdings(ctx).associateBy { it.code }

        // 1. 停利／停損與 AI 目標價
        for (a in Portfolio.alerts(ctx)) {
            if (a.code !in watchCodes && a.code !in holdings) continue
            val q = quotes[a.code] ?: continue
            val last = q.last ?: continue
            val name = names[a.code] ?: a.code
            val rules = holdings[a.code]?.rules?.takeIf { it.isNotEmpty() }?.let { "\n你當初寫的賣出規則：" + it.joinToString("、") } ?: ""
            if (a.takeProfit != null && last >= a.takeProfit && Background.once(ctx, "tp_${a.code}")) {
                val ai = aiHoldView(ctx, repo, a.code, stocks)
                Notifier.notify(ctx, a.code.hashCode() + 1, "$name 到達停利價", "現價 ${fmt(last)} ≥ 停利 ${fmt(a.takeProfit)}${ai?.let { "\nAI：$it" } ?: ""}$rules", loud = true)
            }
            if (a.stopLoss != null && last <= a.stopLoss && Background.once(ctx, "sl_${a.code}")) {
                Notifier.notify(ctx, a.code.hashCode() + 2, "$name 跌破停損價", "現價 ${fmt(last)} ≤ 停損 ${fmt(a.stopLoss)}，跌破代表當初看法可能錯了$rules", loud = true)
            }
            if (a.useAi) {
                val target = Advisor.lastEval(ctx, a.code)?.optDouble("target")?.takeIf { !it.isNaN() }
                if (target != null && last >= target * 0.98 && Background.once(ctx, "ait_${a.code}")) {
                    val ai = aiHoldView(ctx, repo, a.code, stocks)
                    val sell = ai != null && (ai.contains("減碼") || ai.contains("出場"))
                    Notifier.notify(ctx, a.code.hashCode() + 3, "$name 接近 AI 目標價 ${fmt(target)}", "現價 ${fmt(last)}${ai?.let { "\nAI：$it" } ?: ""}$rules", loud = sell)
                }
            }
        }

        // 2. 盤中持股異動
        val threshold = Prefs.int(ctx, "move_pct", 3).toDouble()
        val now = ZonedDateTime.now(TAIPEI).toLocalTime()
        val elapsed = ((now.toSecondOfDay() - LocalTime.of(9, 0).toSecondOfDay()) / 60.0).coerceIn(5.0, 270.0)
        for ((code, _) in holdings) {
            val q = quotes[code] ?: continue
            val pct = q.changePct ?: continue
            if (Background.count(ctx, "mv_$code") >= 3) continue
            val name = names[code] ?: code
            var reason: String? = null
            val level = if (abs(pct) >= threshold * 2) 2 else if (abs(pct) >= threshold) 1 else 0
            if (level >= 1 && Background.once(ctx, "mvl1_$code")) reason = "漲跌幅超過 ±${threshold.toInt()}%"
            else if (level == 2 && Background.once(ctx, "mvl2_$code")) reason = "漲跌幅擴大到 ±${(threshold * 2).toInt()}%"
            var volText = ""
            val vol = q.volumeLots
            if (vol != null && abs(pct) >= 1) {
                val candles = runCatching { repo.candles(stocks.firstOrNull { it.code == code } ?: StockInfo(code, code, Market.TSE), 60) }.getOrNull()
                val avg = candles?.takeLast(20)?.map { it.volumeLots }?.average() ?: 0.0
                val projected = vol / (elapsed / 270.0)
                if (avg > 0 && projected >= avg * 2) {
                    volText = "（預估量 ${String.format(Locale.US, "%.1f", projected / avg)} 倍）"
                    if (reason == null && Background.once(ctx, "mvv_$code")) reason = "爆量"
                }
            }
            if (reason != null) {
                Background.once(ctx, "mv_$code", 3)
                val related = News.forStock(ctx, code, 1).firstOrNull()
                val newsText = related?.let { "\n相關：${it.summary ?: it.title}【${it.verify(false)}${it.sentiment?.let { s -> "・$s" } ?: ""}】" }
                    ?: "\n近 24 小時沒有相關新聞，可能是大盤或產業連動"
                Notifier.notify(ctx, code.hashCode() + 4, "${if (pct >= 0) "📈" else "📉"} 持股異動｜$name $code ${String.format(Locale.US, "%+.1f", pct)}%$volText",
                    reason + newsText, loud = false)
            }
        }

        // 3. 定期定額標的大跌
        for (p in Dca.plans(ctx)) {
            val pct = quotes[p.code]?.changePct ?: continue
            if (pct <= -3 && Background.once(ctx, "dcadip_${p.code}")) {
                Notifier.notify(ctx, p.code.hashCode() + 5, "${names[p.code] ?: p.code} 今天跌 ${String.format(Locale.US, "%.1f", -pct)}%",
                    "定期定額的標的：持續買進，不要停扣。長期邏輯沒變，下跌是用更低價格累積的機會。", loud = false)
            }
        }

        // 4. 集中度（一天最多一次）
        val warn = Concentration.check(ctx, repo, quotes)
        if (warn.isNotEmpty() && Background.once(ctx, "conc")) {
            Notifier.notify(ctx, 9001, "⚖️ 持股集中度提醒", warn.joinToString("\n"), loud = false)
        }
    }

    private fun fmt(v: Double) = String.format(Locale.US, "%.2f", v)

    /** 用「已持有」角度快速問 AI：續抱／減碼／出場，一句話 */
    private suspend fun aiHoldView(ctx: Context, repo: StockRepository, code: String, stocks: List<StockInfo>): String? {
        if (!Ai.isConfigured(ctx)) return null
        val stock = stocks.firstOrNull { it.code == code } ?: StockInfo(code, code, Market.TSE)
        return runCatching {
            val candles = repo.candles(stock, 200)
            val chips = runCatching { repo.chips(code) }.getOrNull()
            val snap = StockSnapshot(stock, repo.quotes(listOf(stock))[code], candles, score(candles, chips), chips, null,
                temperature(candles, chips), Portfolio.holding(ctx, code) ?: Holding(code, 1000, candles.last().close),
                News.forStock(ctx, code, 7).map { News.line(it) })
            val o = Ai.askJson(ctx, AI_BASE_SYSTEM, Advisor.contextText(snap) +
                "\n股價到了提醒價位。站在已持有的角度，回 JSON：{\"action\":\"續抱/減碼/出場\",\"why\":\"30 字內理由\"}")
            o.optString("action") + "，" + o.optString("why")
        }.getOrNull()
    }
}

object Concentration {
    data class Row(val code: String, val value: Double, val weight: Double, val industry: String, val etf: Boolean)

    suspend fun rows(ctx: Context, prices: Map<String, Double?>): List<Row> {
        val holdings = Portfolio.holdings(ctx)
        val ind = runCatching { Industry.map(ctx) }.getOrDefault(emptyMap())
        val values = holdings.map { h -> h.code to (prices[h.code] ?: h.cost) * h.shares }
        val total = values.sumOf { it.second }.takeIf { it > 0 } ?: return emptyList()
        return values.map { (code, v) ->
            Row(code, v, v / total * 100, if (isEtf(code)) "ETF" else Industry.name(ind[code]), isEtf(code))
        }.sortedByDescending { it.value }
    }

    suspend fun check(ctx: Context, repo: StockRepository, quotes: Map<String, Quote>): List<String> {
        val r = rows(ctx, quotes.mapValues { it.value.last })
        if (r.isEmpty()) return emptyList()
        val stockLimit = Prefs.int(ctx, "conc_stock", 30)
        val indLimit = Prefs.int(ctx, "conc_ind", 50)
        val out = ArrayList<String>()
        r.filter { !it.etf && it.weight > stockLimit }.forEach { out.add("${it.code} 佔 ${it.weight.toInt()}%，超過單一個股上限 $stockLimit%") }
        r.filter { !it.etf }.groupBy { it.industry }.forEach { (k, v) ->
            val w = v.sumOf { it.weight }
            if (w > indLimit) out.add("$k 產業合計 ${w.toInt()}%，超過上限 $indLimit%")
        }
        return out
    }
}

object Tick {
    suspend fun news(ctx: Context, repo: StockRepository) {
        val now = ZonedDateTime.now(TAIPEI)
        val freq = Prefs.int(ctx, "news_freq", 30)
        val quiet = now.toLocalTime().isBefore(LocalTime.of(7, 0)) || now.dayOfWeek.value >= 6
        val interval = if (quiet) 90 else freq
        val last = Prefs.str(ctx, "news_last", "0").toLongOrNull() ?: 0L
        if (System.currentTimeMillis() - last < interval * 60_000L - 60_000L) return
        Prefs.setStr(ctx, "news_last", System.currentTimeMillis().toString())
        val stocks = runCatching { repo.stockList() }.getOrDefault(emptyList())
        val watch = watchAndHeld(ctx, repo, stocks)
        val before = News.all(ctx).map { it.id }.toSet()
        News.refresh(ctx, repo, watch)
        if (Ai.isConfigured(ctx)) runCatching { News.analyze(ctx, watch.map { it.code }.toSet(), onlyImportant = Prefs.bool(ctx, "save_quota", true)) }
        if (!Prefs.bool(ctx, "notify_news", true)) return
        val watchCodes = watch.map { it.code }.toSet()
        val fresh = News.all(ctx).filter { it.id !in before }
        val notified = JsonStore(ctx, "notified")
        val done = notified.arr("ids").let { a -> (0 until a.length()).map { a.getString(it) }.toMutableSet() }
        for (n in fresh) {
            if (n.id in done) continue
            val mine = n.codes.any { it in watchCodes }
            if (n.importance == "高" || (mine && (n.kind == "official" || n.importance == "中"))) {
                Notifier.notify(ctx, n.id.hashCode(), (if (mine) "自選股情報" else "重要情報") + (n.sentiment?.let { "｜$it" } ?: ""),
                    (n.summary ?: n.title) + "【${n.verify(News.isConfirmed(n, fresh))}】", loud = false)
                done.add(n.id)
            }
        }
        notified.put("ids", JSONArray(done.toList().takeLast(500)))
    }

    suspend fun brief(ctx: Context, repo: StockRepository) {
        if (!Prefs.bool(ctx, "auto_brief", true) || !Ai.isConfigured(ctx)) return
        val now = ZonedDateTime.now(TAIPEI)
        if (now.toLocalTime().isBefore(LocalTime.of(7, 30)) || now.toLocalTime().isAfter(LocalTime.of(11, 0))) return
        val today = LocalDate.now(TAIPEI).toString()
        if (Prefs.str(ctx, "brief_day", "") == today) return
        Prefs.setStr(ctx, "brief_day", today)
        val stocks = runCatching { repo.stockList() }.getOrDefault(emptyList())
        val b = News.makeBrief(ctx, repo, watchAndHeld(ctx, repo, stocks))
        Notifier.notify(ctx, 9002, "📰 今日 AI 簡報", b.optString("headline"), loud = false)
    }

    suspend fun dca(ctx: Context, repo: StockRepository) {
        val today = LocalDate.now(TAIPEI)
        if (ZonedDateTime.now(TAIPEI).toLocalTime().isBefore(LocalTime.of(8, 30))) return
        for (p in Dca.plans(ctx)) {
            if (Dca.chargeDate(p, today) == today && Background.once(ctx, "dca_${p.id}")) {
                Notifier.notify(ctx, p.id.hashCode(), "📅 今天是 ${p.code} 定期定額扣款日",
                    "每月 ${p.amount} 元。扣款後到「持股」頁按「記錄這次扣款」，股數與成本會自動併入。", loud = false)
            }
        }
    }

    suspend fun scan(ctx: Context, repo: StockRepository) {
        BuyScan.maybeRun(ctx, repo)
    }
}
