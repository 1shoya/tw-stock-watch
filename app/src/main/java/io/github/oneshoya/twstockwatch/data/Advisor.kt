package io.github.oneshoya.twstockwatch.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale

fun isEtf(code: String) = code.startsWith("00")

/** 一檔股票目前掌握的全部資料，給畫面與 AI 共用 */
data class StockSnapshot(
    val stock: StockInfo,
    val quote: Quote?,
    val candles: List<Candle>,
    val score: Score?,
    val chips: Chips?,
    val fundamentals: Fundamentals?,
    val temperature: Temperature?,
    val holding: Holding?,
    val news: List<String> = emptyList(),
)

private fun f2(v: Double?) = if (v == null) "無" else String.format(Locale.US, "%.2f", v)

object Advisor {
    private fun evals(ctx: Context) = JsonStore(ctx, "evals")
    private fun chats(ctx: Context) = JsonStore(ctx, "chats")

    fun contextText(s: StockSnapshot): String = buildString {
        val price = s.quote?.last ?: s.candles.lastOrNull()?.close
        appendLine("股票：${s.stock.name}（${s.stock.code}，${s.stock.market.label}${if (isEtf(s.stock.code)) "，ETF" else ""}）")
        appendLine("現價：${f2(price)}，漲跌 ${f2(s.quote?.change)}（${f2(s.quote?.changePct)}%），時間 ${s.quote?.time ?: "收盤"}")
        if (s.candles.size >= 20) {
            val closes = s.candles.map { it.close }
            val k = kd(s.candles); val m = macd(closes); val r = rsi(closes)
            appendLine(
                "技術：MA5 ${f2(sma(closes, 5).last())} MA10 ${f2(sma(closes, 10).last())} MA20 ${f2(sma(closes, 20).last())} " +
                    "MA60 ${f2(sma(closes, 60).last())}；K ${f2(k.k.last())} D ${f2(k.d.last())}；" +
                    "MACD DIF ${f2(m.dif.last())} DEA ${f2(m.dea.last())} OSC ${f2(m.osc.last())}；RSI14 ${f2(r.last())}"
            )
            val last20 = s.candles.takeLast(20)
            appendLine("近 20 日：最高 ${f2(last20.maxOf { it.high })} 最低 ${f2(last20.minOf { it.low })}，均量 ${last20.map { it.volumeLots }.average().toLong()} 張，最新量 ${s.candles.last().volumeLots} 張")
            appendLine("近 10 日收盤：" + s.candles.takeLast(10).joinToString(" ") { f2(it.close) })
        }
        s.score?.let { sc ->
            appendLine("規則評分：${f2(sc.total)} 分，${sc.verdict}；支撐 ${f2(sc.support)}，壓力 ${f2(sc.resistance)}")
            sc.items.forEach { appendLine("  - [${it.group}] ${it.text}（${String.format(Locale.US, "%+.1f", it.points)}）") }
        }
        s.temperature?.let { t ->
            appendLine("市場信心溫度：${t.value}（${t.level}）；" + t.parts.joinToString("；") { "${it.name} ${it.detail}" })
        }
        s.chips?.let { c ->
            if (c.inst.isNotEmpty()) {
                appendLine(
                    "籌碼：外資 5 日 ${c.sum(5) { it.foreign }} 張、20 日 ${c.sum(20) { it.foreign }} 張；" +
                        "投信 5 日 ${c.sum(5) { it.trust }} 張、20 日 ${c.sum(20) { it.trust }} 張；自營商 5 日 ${c.sum(5) { it.dealer }} 張"
                )
            }
            c.margin.lastOrNull()?.let { appendLine("融資餘額 ${it.margin} 張（20 日變化 ${c.marginChange(20) ?: "無"} 張），融券 ${it.short} 張") }
            c.foreignRatio.lastOrNull()?.let { appendLine("外資持股比例 ${f2(it.second)}%") }
        }
        s.fundamentals?.let { f ->
            f.valuation?.let { appendLine("估值：本益比 ${f2(it.per)}、股價淨值比 ${f2(it.pbr)}、殖利率 ${f2(it.yieldPct)}%") }
            if (f.quarters.isNotEmpty()) appendLine("近季 EPS：" + f.quarters.joinToString(" ") { "${it.label} ${f2(it.eps)}" })
            if (f.months.isNotEmpty()) appendLine("月營收年增：" + f.months.takeLast(6).joinToString(" ") { "${it.year}/${it.month} ${f2(it.yoy)}%" })
            f.estimate?.let { appendLine("規則推算 ${it.year} 全年 EPS ${f2(it.yearLow)}～${f2(it.yearHigh)}，下一季 ${f2(it.nextQLow)}～${f2(it.nextQHigh)}，預估本益比 ${f2(it.forwardPe)}") }
        }
        if (s.holding != null) {
            val h = s.holding
            appendLine("使用者已持有 ${h.shares} 股，平均成本 ${f2(h.cost)}，停損 ${f2(h.stopLoss)}；賣出規則：${h.rules.joinToString("、").ifEmpty { "未設定" }}；買進理由：${h.reason.ifEmpty { "未填" }}")
        } else {
            appendLine("使用者目前沒有持有")
        }
        if (s.news.isNotEmpty()) {
            appendLine("近 7 天相關消息：")
            s.news.take(12).forEach { appendLine("  - $it") }
        }
    }

    private fun evalPrompt(s: StockSnapshot, forCopy: Boolean): String {
        val held = s.holding != null
        val options = if (held) "可加碼／續抱／續抱但設好停損／建議減碼／建議出場" else "適合買進／可分批布局／等回檔再買／觀望／不建議買進"
        val discipline = if (isEtf(s.stock.code)) "這是 ETF：提醒使用者持續買進、不必刻意等低點。"
        else "若你判斷偏中長線，請在${if (forCopy) "最後" else " note "}補一句：長期資金也可以考慮以指數型 ETF 定期定額為核心。"
        val format = if (forCopy) """
            |請用條列回答以下項目：
            |1. 結論（從 $options 選一個）、信心（高/中/低）、操作週期（短線/波段/中長線）
            |2. 建議買進區間、停損價、目標價，並算出報酬／風險比
            |3. 技術面判讀、消息與籌碼面判讀
            |4. 支持理由（最多 4 點）、風險（最多 4 點）
            |5. 什麼情況結論會改變、其他提醒
        """.trimMargin() else """
            |回傳 JSON：
            |{"verdict":"從 $options 選一個","confidence":"高/中/低","horizon":"短線/波段/中長線",
            | "buy_low":數字或null,"buy_high":數字或null,"stop":數字,"target":數字,
            | "tech":"技術面判讀 60 字內","news":"消息與籌碼面判讀 60 字內",
            | "reasons":["支持理由，最多 4 點"],"risks":["風險，最多 4 點"],
            | "change_if":"什麼情況結論會改變","note":"其他提醒"}
        """.trimMargin()
        return """
            |${contextText(s)}
            |
            |請評估${if (held) "已持有的人現在該怎麼做" else "現在適不適合買進"}。$discipline
            |若使用者寫了賣出規則，判斷時要尊重那些規則。溫度過熱時要提醒追高風險，但不能只因溫度下結論。
            |
        """.trimMargin() + format
    }

    /** 給外部 AI（例如 Muse）用的完整提示詞：角色設定＋資料＋任務，複製貼上即可，不用 App 的額度 */
    fun copyPrompt(s: StockSnapshot): String =
        "【角色】$AI_BASE_SYSTEM\n\n【資料截至 ${now()}】\n" + evalPrompt(s, forCopy = true)

    private fun now() = LocalDateTime.now(TAIPEI).withNano(0).toString().replace('T', ' ')

    /** 今天（台北時間）已經做過、且持有狀態相同的評估；有的話就不必再花額度 */
    fun todayEval(ctx: Context, s: StockSnapshot): JSONObject? = lastEval(ctx, s.stock.code)?.takeIf {
        it.optString("time").startsWith(LocalDate.now(TAIPEI).toString()) && it.optBoolean("held") == (s.holding != null)
    }

    /** force = false 時，同一檔股票同一天只會真的呼叫 AI 一次 */
    suspend fun evaluate(ctx: Context, s: StockSnapshot, force: Boolean = false): JSONObject {
        if (!force) todayEval(ctx, s)?.let { return it }
        val held = s.holding != null
        val prompt = evalPrompt(s, forCopy = false)
        val o = Ai.askJson(ctx, AI_BASE_SYSTEM, prompt)
        val target = o.optDouble("target", Double.NaN)
        val stop = o.optDouble("stop", Double.NaN)
        val entry = s.quote?.last ?: s.candles.lastOrNull()?.close
        if (!target.isNaN() && !stop.isNaN() && entry != null && entry > stop) {
            o.put("rr", (target - entry) / (entry - stop))
        }
        o.put("time", now())
        o.put("held", held)
        evals(ctx).put(s.stock.code, o)
        return o
    }

    fun lastEval(ctx: Context, code: String): JSONObject? = evals(ctx).obj(code)

    fun history(ctx: Context, code: String): List<ChatMsg> {
        val a = chats(ctx).arr(code)
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            ChatMsg(o.optBoolean("u"), o.optString("t"))
        }
    }

    fun clearHistory(ctx: Context, code: String) = chats(ctx).remove(code)

    suspend fun askAbout(ctx: Context, s: StockSnapshot, question: String): String {
        val past = history(ctx, s.stock.code).takeLast(12)
        val evalText = lastEval(ctx, s.stock.code)?.let { "\n先前 AI 評估：${it.optString("verdict")}，停損 ${it.opt("stop")}，目標 ${it.opt("target")}（${it.optString("time")}）" } ?: ""
        val system = AI_BASE_SYSTEM + "\n以下是這檔股票的最新資料，回答時優先引用：\n" + contextText(s) + evalText +
            "\n資料裡沒有的資訊可以上網查，查到的要註明是查到的與來源。回答 300 字內，條列重點。"
        val answer = Ai.chat(ctx, system, past + ChatMsg(true, question), webSearch = true)
        val updated = JSONArray()
        (past + ChatMsg(true, question) + ChatMsg(false, answer)).takeLast(30).forEach {
            updated.put(JSONObject().put("u", it.fromUser).put("t", it.text))
        }
        chats(ctx).put(s.stock.code, updated)
        return answer
    }
}
