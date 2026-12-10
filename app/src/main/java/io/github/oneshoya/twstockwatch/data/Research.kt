package io.github.oneshoya.twstockwatch.data

import android.content.Context
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.IsoFields
import java.util.Locale

/** AI 研究工具，對應研究提示詞 1～13（不含 6 交易日誌） */
enum class ResearchTool(
    val no: Int,
    val title: String,
    val desc: String,
    val portfolio: Boolean = false,
    val input: String? = null,
    val web: Boolean = false,
) {
    IDEA(1, "交易點子", "最多 5 個交易情境，含進場、停損、股數與反對理由", input = "你的條件"),
    TECH(2, "技術分析", "週線定方向、日線找位置，關鍵價位與三情境"),
    NEWS(3, "新聞轉研究", "把新聞拆成時間軸、影響路徑與待驗證指標", input = "貼上新聞原文（可留空，只用 App 收集的新聞）", web = true),
    BACKTEST(4, "策略回測", "在手機上回測固定規則，含台股成本與漲跌停限制"),
    RISK(5, "組合風險", "持股集中度、beta、壓力測試與再平衡方案", portfolio = true, input = "補充：現金比例、有沒有融資、可承受最大虧損"),
    FUND(7, "財報基本面", "營收、三率、EPS 趨勢與台股常見地雷"),
    THESIS(8, "反方審查", "拆解你的買進理由，事前驗屍與失效條件", input = "你的投資論點（買進理由、持有期、目標價）"),
    PEER(9, "同業估值", "同產業公司比較表與估值差異原因"),
    SCENARIO(10, "情境敏感度", "保守／基準／樂觀三情境，毛利率 × 營收成長敏感度表"),
    CALENDAR(11, "事件日曆", "自選與持股未來 8 週的月營收、財報、法說、除權息", portfolio = true, input = "想一起追蹤的產業事件（選填）", web = true),
    FACT(12, "資料查核", "核對研究內容的數字、單位、期間與推論", input = "貼上要查核的研究內容與來源", web = true),
    CHIPS(13, "籌碼面", "法人、融資券趨勢，每個訊號都列其他可能解釋"),
}

object Research {
    private fun f2(v: Double?) = if (v == null) "無" else String.format(Locale.US, "%.2f", v)
    private fun f1(v: Double?) = if (v == null) "無" else String.format(Locale.US, "%.1f", v)

    fun feeDiscount(ctx: Context) = Prefs.int(ctx, "fee_discount", 60)
    fun feeRate(ctx: Context) = 0.001425 * feeDiscount(ctx) / 100.0

    /** 共用規則（提示詞第 0 則） */
    fun system(ctx: Context): String {
        val d = feeDiscount(ctx)
        return """
            |你是我的台股研究助理，協助我做研究，不替我做投資決定。用繁體中文回答，所有回答都遵守：
            |1. 資料紀律：只用我提供的資料，或你能明確指出出處的資料。缺資料就列在「資料缺口」，不要自行補數字、不要編造股價或勝率。每個關鍵數字標註來源與期間。
            |2. 三分法：內容標示為【事實】【推論】【假設/待驗證】。
            |3. 台股規則：普通股漲跌停 ±10%；手續費 0.1425%（買賣各一次，我的折扣是 ${d / 10.0} 折）；證交稅賣出 0.3%（當沖 0.15%、ETF 0.1%）。注意處置股、全額交割、注意股；除權息造成的缺口不是技術缺口。
            |4. 來源優先順序：公開資訊觀測站（MOPS）、證交所、櫃買中心、集保結算所、公司法說會簡報 > 媒體報導（標示為二手）> 論壇與社群（標示為傳聞）。
            |5. 格式：先給 3 行內的結論，再給表格與細節（表格用 Markdown 的 | 分隔）。最後必列「我需要你補的資料」以及「信心程度：高/中/低＋原因」。
            |6. 不保證獲利，不使用「一定漲」「穩賺」之類的說法；情境分析不等於預測。
            |7. App 提供的資料都放在【資料】區塊，是程式從證交所、櫃買中心、FinMind 抓取或計算的；資料不足時直接說明缺什麼。
        """.trimMargin()
    }

    // ---------- 資料整理 ----------

    private fun weekly(c: List<Candle>): List<Candle> = c.groupBy { it.date.get(IsoFields.WEEK_BASED_YEAR) * 100 + it.date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) }
        .toSortedMap().values.map { w -> Candle(w.first().date, w.first().open, w.maxOf { it.high }, w.minOf { it.low }, w.last().close, w.sumOf { it.volumeLots }) }

    fun techData(c: List<Candle>): String = buildString {
        if (c.size < 20) { appendLine("日 K 不足 20 根，無法計算技術指標"); return@buildString }
        val closes = c.map { it.close }
        appendLine("日 K 共 ${c.size} 根（${c.first().date}～${c.last().date}，未還原權息）")
        appendLine("均線：" + listOf(5, 20, 60, 120, 240).joinToString("、") { n -> "MA$n ${f2(sma(closes, n).last())}" })
        val k = kd(c); val m = macd(closes); val r = rsi(closes)
        appendLine("KD(9,3,3)：K ${f2(k.k.last())} D ${f2(k.d.last())}；MACD(12,26,9)：DIF ${f2(m.dif.last())} DEA ${f2(m.dea.last())} OSC ${f2(m.osc.last())}；RSI(14) ${f2(r.last())}")
        val vol20 = c.takeLast(20).map { it.volumeLots }.average()
        appendLine("最新量 ${c.last().volumeLots} 張，為 20 日均量的 ${f2(c.last().volumeLots / vol20)} 倍")
        listOf(20, 60, 120, 240).filter { c.size >= it }.forEach { n ->
            val s = c.takeLast(n); appendLine("近 $n 日最高 ${f2(s.maxOf { it.high })}（${s.maxBy { it.high }.date}）、最低 ${f2(s.minOf { it.low })}（${s.minBy { it.low }.date}）")
        }
        // 近 120 日內尚未回補的跳空缺口
        val gaps = ArrayList<String>()
        for (i in maxOf(1, c.size - 120) until c.size) {
            val p = c[i - 1]; val d = c[i]
            if (d.low > p.high) { val later = c.drop(i + 1); if (later.none { it.low <= p.high }) gaps.add("${d.date} 向上缺口 ${f2(p.high)}～${f2(d.low)}") }
            if (d.high < p.low) { val later = c.drop(i + 1); if (later.none { it.high >= p.low }) gaps.add("${d.date} 向下缺口 ${f2(d.high)}～${f2(p.low)}") }
        }
        appendLine("未回補缺口（可能含除權息造成的假缺口）：" + gaps.takeLast(6).joinToString("；").ifEmpty { "無" })
        // 成交量最大的價格區
        val bins = c.takeLast(120).groupBy { (it.close / (closes.last() * 0.02)).toInt() }
            .mapValues { e -> e.value.sumOf { it.volumeLots } }.entries.sortedByDescending { it.value }.take(3)
        appendLine("近 120 日大量成交價區：" + bins.joinToString("、") { f2(it.key * closes.last() * 0.02) + " 附近" })
        val w = weekly(c).takeLast(52)
        appendLine("週 K（${w.size} 週，開/高/低/收/量）：" + w.takeLast(26).joinToString(" ") { "${it.date.monthValue}/${it.date.dayOfMonth}:${f2(it.open)}/${f2(it.high)}/${f2(it.low)}/${f2(it.close)}/${it.volumeLots}" })
        val wc = w.map { it.close }
        appendLine("週線 MA10 ${f2(sma(wc, 10).last())}、MA26 ${f2(sma(wc, 26).last())}、MA52 ${f2(sma(wc, 52).last())}")
        appendLine("近 40 日日 K（日期:開/高/低/收/量）：" + c.takeLast(40).joinToString(" ") { "${it.date.monthValue}/${it.date.dayOfMonth}:${f2(it.open)}/${f2(it.high)}/${f2(it.low)}/${f2(it.close)}/${it.volumeLots}" })
    }

    fun chipsData(ch: Chips?): String = buildString {
        if (ch == null) { appendLine("籌碼資料抓取失敗"); return@buildString }
        appendLine("三大法人買賣超（張）近 20 日：日期 外資/投信/自營商")
        ch.inst.takeLast(20).forEach { appendLine("  ${it.date} ${it.foreign}/${it.trust}/${it.dealer}") }
        appendLine("外資連續 ${ch.streak { it.foreign }} 日、投信連續 ${ch.streak { it.trust }} 日（正數連買、負數連賣）")
        appendLine("融資／融券餘額（張）近 20 日：")
        ch.margin.takeLast(20).forEach { appendLine("  ${it.date} 資 ${it.margin} 券 ${it.short}" + if (it.margin > 0) " 券資比 ${f1(it.short * 100.0 / it.margin)}%" else "") }
        if (ch.foreignRatio.isNotEmpty()) appendLine("外資持股比例：" + ch.foreignRatio.takeLast(10).joinToString(" ") { "${it.first}:${f2(it.second)}%" })
    }

    fun fundData(f: Fundamentals?): String = buildString {
        if (f == null) { appendLine("財報資料抓取失敗"); return@buildString }
        f.valuation?.let { appendLine("估值（${it.date}）：本益比 ${f2(it.per)}、股價淨值比 ${f2(it.pbr)}、殖利率 ${f2(it.yieldPct)}%") }
        if (f.quarters.isNotEmpty()) {
            appendLine("單季損益（新台幣元，FinMind 財報）：季度｜營收｜毛利率｜營益率｜稅後淨利｜EPS")
            f.quarters.forEach { q -> appendLine("  ${q.label}｜${f2(q.revenue?.div(1e8))} 億｜${f1(q.grossMargin)}%｜${f1(q.opMargin)}%｜${f2(q.netIncome?.div(1e8))} 億｜${f2(q.eps)}") }
        }
        if (f.months.isNotEmpty()) {
            appendLine("月營收（億元，年增率）：")
            f.months.takeLast(24).forEach { appendLine("  ${it.year}/${it.month}：${f2(it.revenue / 1e8)}（${f1(it.yoy)}%）") }
        }
        f.estimate?.let { appendLine("App 規則推算：${it.year} 全年 EPS ${f2(it.yearLow)}～${f2(it.yearHigh)}") }
        appendLine("App 目前沒有：股利政策、業外收支明細（請列為資料缺口）")
    }

    /** 毛利率 ±2 個百分點 × 營收成長 ±5 個百分點的 EPS 敏感度表（手機計算） */
    fun sensitivity(f: Fundamentals?): String = buildString {
        val q = f?.quarters?.takeLast(4) ?: emptyList()
        if (q.size < 4 || q.any { it.revenue == null || it.grossProfit == null || it.operatingIncome == null || it.netIncome == null || it.eps == null }) {
            appendLine("近四季財報不完整，App 無法計算敏感度表"); return@buildString
        }
        val r = q.sumOf { it.revenue!! }; val gp = q.sumOf { it.grossProfit!! }; val oi = q.sumOf { it.operatingIncome!! }
        val ni = q.sumOf { it.netIncome!! }; val eps = q.sumOf { it.eps!! }
        if (r <= 0 || oi == 0.0 || eps == 0.0) { appendLine("近四季營業利益或 EPS 為 0，無法計算"); return@buildString }
        val gm = gp / r; val opex = (gp - oi) / r; val conv = ni / oi; val shares = ni / eps
        val months = f!!.months
        val g0 = months.lastOrNull()?.let { last -> months.filter { it.year == last.year }.let { ys -> ys.mapNotNull { it.yoy }.takeIf { it.isNotEmpty() }?.average() } }?.div(100) ?: 0.0
        appendLine("計算基礎（近四季）：營收 ${f2(r / 1e8)} 億、毛利率 ${f1(gm * 100)}%、營業費用率 ${f1(opex * 100)}%、稅後淨利／營業利益 ${f2(conv)}、EPS ${f2(eps)}；基準成長率取今年月營收平均年增 ${f1(g0 * 100)}%")
        appendLine("公式：EPS = 營收 ×（1＋成長率）×（毛利率 − 營業費用率）× 淨利轉換率 ÷ 股數；費用率與業外比例假設不變")
        appendLine("| 營收成長 \\ 毛利率 | ${f1((gm - 0.02) * 100)}% | ${f1(gm * 100)}% | ${f1((gm + 0.02) * 100)}% |")
        appendLine("|---|---|---|---|")
        for (dg in listOf(-0.05, 0.0, 0.05)) {
            val g = g0 + dg
            appendLine("| ${f1(g * 100)}% | " + listOf(-0.02, 0.0, 0.02).joinToString(" | ") { dm -> f2(r * (1 + g) * (gm + dm - opex) * conv / shares) } + " |")
        }
    }

    suspend fun peerData(ctx: Context, repo: StockRepository, code: String): String = buildString {
        val rows = Screener.market(ctx, repo)
        val me = rows.firstOrNull { it.stock.code == code } ?: run { appendLine("全市場資料找不到這檔"); return@buildString }
        val peers = (listOf(me) + rows.filter { it.industry == me.industry && it.stock.code != code && !isEtf(it.stock.code) }.sortedByDescending { it.valueM }.take(8))
        appendLine("產業：${Industry.name(me.industry)}（證交所／櫃買中心產業分類），成交值前 8 大同業，資料日 ${LocalDate.now(TAIPEI)}")
        appendLine("| 公司 | 收盤 | 本益比 | 股價淨值比 | 殖利率% | ROE%（PB÷PE 推算） | 月營收年增% | 累計營收年增% | 當日成交值（億） |")
        appendLine("|---|---|---|---|---|---|---|---|---|")
        peers.forEach { p ->
            appendLine("| ${p.stock.name} ${p.stock.code} | ${f2(p.close)} | ${f1(p.pe)} | ${f2(p.pb)} | ${f1(p.yieldPct)} | ${f1(p.roe)} | ${f1(p.revYoy)} | ${f1(p.revCumYoy)} | ${f2(p.valueM / 100)} |")
        }
        appendLine("App 目前沒有同業的毛利率、營益率、負債比與預估本益比（請列為資料缺口，或上網查並標來源）")
    }

    suspend fun portfolioData(ctx: Context, repo: StockRepository): String = buildString {
        val hs = Portfolio.holdings(ctx)
        if (hs.isEmpty()) { appendLine("目前沒有持股紀錄"); return@buildString }
        val stocks = repo.stockList(); val byCode = stocks.associateBy { it.code }
        val infos = hs.map { byCode[it.code] ?: StockInfo(it.code, it.code, Market.TSE) }
        val quotes = runCatching { repo.quotes(infos) }.getOrDefault(emptyMap())
        val bench = runCatching { repo.candles(byCode["0050"] ?: StockInfo("0050", "元大台灣50", Market.TSE), 366) }.getOrNull()
        val prices = hs.associate { h -> h.code to (quotes[h.code]?.last) }
        val rows = Concentration.rows(ctx, prices)
        val total = rows.sumOf { it.value }
        appendLine("持股（現價取證交所即時報價；beta 與年化波動用近一年日 K 對 0050 計算）：")
        appendLine("| 代號 | 名稱 | 股數 | 成本 | 現價 | 市值 | 占比% | 產業 | beta | 年化波動% | 損益% |")
        appendLine("|---|---|---|---|---|---|---|---|---|---|---|")
        var betaSum = 0.0
        for (h in hs) {
            val info = byCode[h.code]
            val px = prices[h.code]
            val row = rows.firstOrNull { it.code == h.code }
            val c = runCatching { repo.candles(info ?: StockInfo(h.code, h.code, Market.TSE), 366) }.getOrNull()
            val price = px ?: c?.lastOrNull()?.close
            val b = if (c != null && bench != null) Backtest.beta(c, bench) else null
            val v = c?.let { Backtest.vol(it) }
            if (row != null && b != null) betaSum += b * row.value
            appendLine("| ${h.code} | ${info?.name ?: ""} | ${h.shares} | ${f2(h.cost)} | ${f2(price)} | ${f2(row?.value)} | ${f1(row?.weight)} | ${row?.industry ?: ""} | ${f2(b)} | ${f1(v?.times(100))} | ${f1(price?.let { (it / h.cost - 1) * 100 })} |")
        }
        appendLine("股票市值合計 ${f2(total)} 元")
        if (total > 0) {
            val pBeta = betaSum / total
            appendLine("組合加權 beta 約 ${f2(pBeta)}")
            appendLine("壓力測試（App 計算）：")
            appendLine("  (a) 大盤（0050）下跌 20%：估計虧損約 ${f2(total * pBeta * 0.20)} 元（市值 × beta × 20%）")
            rows.maxByOrNull { it.value }?.let { top -> appendLine("  (b) 最大部位 ${top.code} 連續 2 根跌停（約 −19%）：虧損約 ${f2(top.value * 0.19)} 元") }
            rows.groupBy { it.industry }.maxByOrNull { e -> e.value.sumOf { it.value } }?.let { (ind, list) ->
                appendLine("  (c) 最大產業「$ind」占 ${f1(list.sumOf { it.weight })}%；若該產業股價同步下跌 20%，虧損約 ${f2(list.sumOf { it.value } * 0.2)} 元（營收衰退對股價的影響請你推論並標示為假設）")
            }
        }
    }

    fun calendarData(ctx: Context, repo: StockRepository, stocks: List<StockInfo>): String = buildString {
        val list = watchAndHeld(ctx, repo, stocks)
        val today = LocalDate.now(TAIPEI)
        appendLine("今天 $today。觀察名單（自選＋持股）：" + list.joinToString("、") { "${it.code} ${it.name}" })
        appendLine("App 依法規推算的固定日期（未來 8 週）：")
        var d = today.withDayOfMonth(1)
        while (d.isBefore(today.plusWeeks(8))) {
            val due = d.withDayOfMonth(10)
            if (!due.isBefore(today) && due.isBefore(today.plusWeeks(8))) appendLine("  ${due}：上月（${due.minusMonths(1).monthValue} 月）營收公布期限")
            d = d.plusMonths(1)
        }
        listOf(LocalDate.of(today.year, 3, 31) to "年報", LocalDate.of(today.year, 5, 15) to "Q1 財報", LocalDate.of(today.year, 8, 14) to "Q2 財報",
            LocalDate.of(today.year, 11, 14) to "Q3 財報", LocalDate.of(today.year + 1, 3, 31) to "年報", LocalDate.of(today.year + 1, 5, 15) to "Q1 財報")
            .filter { !it.first.isBefore(today) && it.first.isBefore(today.plusWeeks(8)) }.forEach { appendLine("  ${it.first}：一般上市櫃公司${it.second}公告期限") }
        var w = today
        while (w.dayOfWeek != DayOfWeek.FRIDAY) w = w.plusDays(1)
        appendLine("  每週五：集保股權分散表更新（例如 $w）")
        appendLine("央行理監事會在 3、6、9、12 月；FOMC、美國 CPI、法說會、除權息、股東會日期請上網查證並附來源，查不到標「待確認」")
    }

    // ---------- 組合提示詞 ----------

    fun task(tool: ResearchTool, ctx: Context): String = when (tool) {
        ResearchTool.IDEA -> """
            |【任務】根據以下資料，提出最多 5 個值得進一步研究的交易情境。證據不足就少列，寧缺勿濫。
            |【每個情境用表格列出】觸發條件｜參考進場區間｜目標區間｜失效（停損）條件｜風險報酬比（扣除手續費與證交稅後）｜建議股數（= 單筆可虧金額 ÷ 每股風險，換算成張與零股）｜技術面理由｜基本面／籌碼面理由｜最大的反對理由
            |【最後】依「證據強度」排序，並指出哪一個最不值得做、為什麼。若停損價距離進場價超過一個跌停（10%），提醒跳空跌停可能賣不掉的風險。我的條件沒填就先用假設並標示。
        """.trimMargin()
        ResearchTool.TECH -> """
            |【任務】分析這檔股票的週線與日線結構：先用週線判斷方向，再用日線找位置。指標數值 App 已經算好，請直接引用，不要重算或改數字。
            |1. 趨勢：均線排列（5／20／60／120／240 日）、高低點結構（是否高高低低）。
            |2. 關鍵價位表：價位｜支撐或壓力｜依據（前高低、跳空缺口、均線、大量成交區）｜重要性。
            |3. 動能與量能：RSI、MACD、KD、成交量相對 20 日均量；指出價量或指標背離。
            |4. 三情境：偏多／盤整／偏空，各自列出成立條件｜失效條件｜需要追蹤的訊號。
            |【限制】資料不足以計算的指標寫「無法計算（缺……）」；除權息造成的缺口不算技術缺口；情境分析不是預測。
        """.trimMargin()
        ResearchTool.NEWS -> """
            |【任務】把以下新聞轉成可驗證的研究筆記。可以上網查證，查到的要附來源。
            |1. 事件時間軸表：日期｜來源類型（公司公告／法說會／媒體／傳聞）｜內容｜可信度
            |2. 新資訊 vs 市場已知：哪些是第一次出現？公司是否已在公開資訊觀測站發重大訊息證實或澄清？
            |3. 影響路徑：會影響營收、毛利率、費用、資本支出或股本的哪一項？分短期（1 個月內）與長期（1 年以上）。
            |4. 利多｜利空｜可能推翻判斷的後續事件（附預計日期，例如下次月營收公布日）。
            |5. 接下來要追蹤的驗證指標。
            |【限制】不預測漲跌幅。
        """.trimMargin()
        ResearchTool.BACKTEST -> """
            |【任務】以下是 App 在手機上跑完的回測結果（數字是程式算的，不要改）。請檢查：
            |1. 規則是否有歧義或前視偏誤；2. 存活者偏誤（只測一檔、目前仍上市）；3. 過度擬合（參數數量 vs 交易次數）；
            |4. 樣本內 vs 樣本外是否一致；5. 未還原權息對結果的影響方向；6. 與買進持有、0050 相比是否值得；
            |7. 建議下一步可以測的變化（最多 3 個），並說明交易次數少於 30 次時結論的可信度。
        """.trimMargin()
        ResearchTool.RISK -> """
            |【任務】分析我的投資組合風險（數字是 App 計算，請直接引用）。
            |1. 集中度：個股、產業、供應鏈（例如同屬輝達或蘋果鏈）、題材的占比，標出單一部位超過 20% 者。
            |2. 共同風險因子：大盤 beta、新台幣匯率（升值對出口股）、利率、單一大客戶。
            |3. 壓力測試：引用 App 的 (a)(b)(c) 結果並補充說明；我有融資時計算整戶維持率是否跌破 130%（追繳線），沒說就當沒有融資。
            |4. 再平衡方案比較表：方案｜調整內容｜交易成本｜降低了哪個風險｜代價。
            |【限制】說明估算方法的限制，不保證能避開虧損。
        """.trimMargin()
        ResearchTool.FUND -> """
            |【任務】做財報與基本面研究。
            |1. 營收：月營收年增、月增、累計年增；成長來源（產品／地區／客戶，可上網查法說會資料並附來源）。注意工作天數與春節的季節性。
            |2. 獲利能力：毛利率、營益率、淨利率、EPS 的季趨勢；業外收支佔稅前淨利比例（超過 30% 請標示，資料不足就說明）。
            |3. 現金流與資產、負債與股本、股利：App 沒有的資料列為缺口，不要自行補數字。
            |4. 一次性項目、潛在風險，以及法說會可以問經營層的 5 個問題。
            |【格式】趨勢用表格；每個數字標註期間（單季或累計）、單位與來源。
        """.trimMargin()
        ResearchTool.THESIS -> """
            |請擔任嚴格但公正的反方研究員，審查我的投資論點：
            |1. 拆解論點：列出它依賴的每個前提，標示【事實】或【假設】。
            |2. 最有力的 3 個反對理由，各自的證據強度。
            |3. 事前驗屍：假設一年後這筆投資虧損 30%，最可能的 3 個原因。
            |4. 替代解釋：同樣的數據還能怎麼讀？（例如營收成長來自塞貨、匯率或一次性訂單）
            |5. 失效條件：出現哪些具體數字或事件時，就該放棄原論點？
            |6. 追蹤清單：指標｜目前值｜警戒值｜資料來源｜更新頻率。
            |不要為反對而捏造問題；論點沒有明顯漏洞也請直說。我沒寫論點時，就審查 App 資料裡的買進理由或規則評分。
        """.trimMargin()
        ResearchTool.PEER -> """
            |【任務】同業估值比較（比較表是 App 從證交所／櫃買中心抓的，請直接引用）。
            |1. 可比性：商業模式、產品組合、主要客戶、成長階段。排除不可比者並說明原因。
            |2. 估值指標（說明為何選它）：成長股看本益比與 PEG；景氣循環股（航運、記憶體、面板、鋼鐵、塑化）看股價淨值比與景氣位置；金融股看股價淨值比與 ROE；高股息股看殖利率與配息穩定度。
            |3. 估值差異的可能原因，與需要進一步查證的問題。
            |【限制】不要只因本益比低就判定便宜：景氣循環股常在本益比最低時是獲利高點。缺資料的欄位留空並標示。
        """.trimMargin()
        ResearchTool.SCENARIO -> """
            |【任務】財報情境與敏感度分析（敏感度表是 App 依近四季財報算的，請直接引用）。
            |1. 保守／基準／樂觀三情境：營收成長、毛利率、營業費用率、業外、稅率、股數的假設，每項附依據。
            |2. 推算各情境的 EPS，再用合理的本益比區間得出估值範圍（說明本益比區間的依據）。
            |3. 解讀敏感度表，指出最敏感的變數。
            |4. 每個情境的觸發訊號：哪些月營收或季報數字出現時，代表正朝該情境發展。
            |【限制】情境不是價格預測，也不要替三個情境指定機率。
        """.trimMargin()
        ResearchTool.CALENDAR -> """
            |【任務】整理觀察名單未來 8 週的事件日曆，可以上網查證。
            |表格：日期｜代號｜事件｜官方來源｜要驗證的投資假設｜事件前要準備的資料｜事件後要更新的資料｜狀態（已確認／待確認）
            |納入：月營收、財報期限、法說會、股東會、董事會（股利決議）、除權息交易日與發放日、集保股權分散表、美國 CPI、FOMC、台灣央行理監事會，以及我列的產業事件。
            |【限制】未確認日期標「待確認」，不要猜。最後產生每週檢查清單，區分【事實更新】與【市場猜測】。不要預設事件是利多，也不預測價格反應。
        """.trimMargin()
        ResearchTool.FACT -> """
            |請查核這份研究（可上網核對並附來源）：
            |1. 逐項核對：數字、日期、單位（千元／百萬元／億元、張／股）、財報期間（單季 vs 累計）、幣別、EPS 口徑。
            |2. 找出：過期資料、前後矛盾、沒有支持的推論、把相關當成因果、只挑對自己有利的期間。
            |3. 結果表：項目｜原文說法｜核對結果（已核實／待核實／有誤）｜正確值與出處｜嚴重程度（高／中／低）。
            |4. 修正清單，依嚴重程度排序。
            |「查不到」不等於「錯誤」，要歸為待核實。可以用 App 提供的資料交叉比對。
        """.trimMargin()
        ResearchTool.CHIPS -> """
            |【任務】籌碼面分析。
            |1. 表格整理各項趨勢、連續買賣天數、買賣超佔成交量比例，標出異常。
            |2. 每個籌碼訊號都列出【常見解讀】與【其他可能】，例如：外資買賣可能是避險或指數調整；季底投信作帳；融券在股東會或除權息前會被強制回補；融資增加不一定代表散戶看多。
            |3. 籌碼與價格是否一致（價漲法人買 vs 價漲法人賣）。
            |4. 列出接下來要觀察的 3 個籌碼指標與警戒值。
            |【限制】籌碼只是輔助證據，不要當成預測漲跌的唯一依據；分點資料無法證明「主力」身分，要標示為推論。
        """.trimMargin()
    }

    fun key(tool: ResearchTool, code: String?) = "${tool.name}_${code ?: "portfolio"}"

    fun last(ctx: Context, tool: ResearchTool, code: String?): Pair<String, String>? =
        JsonStore(ctx, "research").obj(key(tool, code))?.let { it.optString("time") to it.optString("text") }

    private fun now() = LocalDateTime.now(TAIPEI).withNano(0).toString().replace('T', ' ')

    private fun prompt(ctx: Context, tool: ResearchTool, data: String, userInput: String) = buildString {
        appendLine(task(tool, ctx))
        appendLine()
        appendLine("【資料】（截至 ${now()}）")
        appendLine(data)
        if (userInput.isNotBlank()) { appendLine(); appendLine("【我補充的內容】"); appendLine(userInput) }
    }

    /** 給外部 AI（例如 Muse）用的完整提示詞：共用規則＋任務＋資料，複製貼上即可，不用 App 的額度 */
    fun copyPrompt(ctx: Context, tool: ResearchTool, data: String, userInput: String): String =
        "【共用規則】\n" + system(ctx) + "\n\n" + prompt(ctx, tool, data, userInput) +
            (if (tool.web) "\n（這項需要上網查證，請附來源。）" else "")

    /** 今天（台北時間）已用同樣的補充內容分析過；是的話就直接看上次結果，不必再花額度 */
    fun doneToday(ctx: Context, tool: ResearchTool, code: String?, userInput: String): Boolean {
        if (tool == ResearchTool.BACKTEST) return false
        val o = JsonStore(ctx, "research").obj(key(tool, code)) ?: return false
        return o.optString("time").startsWith(LocalDate.now(TAIPEI).toString()) &&
            (!o.has("in") || o.optInt("in") == userInput.trim().hashCode())
    }

    suspend fun run(ctx: Context, tool: ResearchTool, code: String?, data: String, userInput: String): String {
        val text = Ai.ask(ctx, system(ctx), prompt(ctx, tool, data, userInput), webSearch = tool.web)
        JsonStore(ctx, "research").put(key(tool, code), JSONObject().put("time", now()).put("text", text).put("in", userInput.trim().hashCode()))
        return text
    }
}
