@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package io.github.oneshoya.twstockwatch.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.oneshoya.twstockwatch.data.Advisor
import io.github.oneshoya.twstockwatch.data.Ai
import io.github.oneshoya.twstockwatch.data.Backtest
import io.github.oneshoya.twstockwatch.data.BtStats
import io.github.oneshoya.twstockwatch.data.ExtraData
import io.github.oneshoya.twstockwatch.data.Market
import io.github.oneshoya.twstockwatch.data.News
import io.github.oneshoya.twstockwatch.data.Portfolio
import io.github.oneshoya.twstockwatch.data.Prefs
import io.github.oneshoya.twstockwatch.data.Research
import io.github.oneshoya.twstockwatch.data.ResearchTool
import io.github.oneshoya.twstockwatch.data.StockInfo
import io.github.oneshoya.twstockwatch.data.StockRepository
import io.github.oneshoya.twstockwatch.data.StockSnapshot
import io.github.oneshoya.twstockwatch.data.Strategy
import io.github.oneshoya.twstockwatch.data.isEtf
import io.github.oneshoya.twstockwatch.data.score
import io.github.oneshoya.twstockwatch.data.temperature
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 個股（stock 不為 null）或投資組合的 AI 研究工具 */
@Composable
fun ResearchScreen(repo: StockRepository, stock: StockInfo?, stocks: List<StockInfo>, onBack: () -> Unit) {
    var tool by remember { mutableStateOf<ResearchTool?>(null) }
    BackHandler { if (tool != null) tool = null else onBack() }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("🔬 " + (tool?.let { "${it.no}. ${it.title}" } ?: (stock?.let { "AI 研究：${it.name}" } ?: "AI 研究：投資組合"))) },
            navigationIcon = { IconButton(onClick = { if (tool != null) tool = null else onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
        )
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val t = tool
            if (t == null) ToolList(stock) { tool = it } else ToolRun(repo, stock, stocks, t)
        }
    }
}

@Composable
private fun ToolList(stock: StockInfo?, onPick: (ResearchTool) -> Unit) {
    val ctx = LocalContext.current
    if (!Ai.isConfigured(ctx)) Text("⚠️ 還沒設定 AI 金鑰，除了「策略回測」的本機計算以外都需要金鑰。到「設定 → ① AI 設定」貼上 Gemini 金鑰（免費）。沒有金鑰也可以用「複製提示詞」貼到 Muse 問。",
        color = MaterialTheme.colorScheme.error)
    Text(
        if (stock == null) "針對你的持股與自選股。" else "App 會自動把報價、K 線、指標、籌碼、財報整理好交給 AI，數字由程式計算，AI 只負責解讀。",
        style = MaterialTheme.typography.bodySmall,
    )
    ResearchTool.entries.filter { it.portfolio == (stock == null) }.forEach { t ->
        if (stock != null && isEtf(stock.code) && t in listOf(ResearchTool.FUND, ResearchTool.PEER, ResearchTool.SCENARIO)) return@forEach
        Card(Modifier.fillMaxWidth().clickable { onPick(t) }) {
            Column(Modifier.padding(12.dp)) {
                Text("${t.no}. ${t.title}", fontWeight = FontWeight.Bold)
                Text(t.desc, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ToolRun(repo: StockRepository, stock: StockInfo?, stocks: List<StockInfo>, tool: ResearchTool) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val code = stock?.code
    var result by remember(tool) { mutableStateOf(Research.last(ctx, tool, code)) }
    var input by remember(tool) {
        mutableStateOf(
            when (tool) {
                ResearchTool.IDEA -> Prefs.str(ctx, "idea_cond", "總資金：\n單筆最多可虧：\n持有期：波段")
                ResearchTool.THESIS -> code?.let { Portfolio.holding(ctx, it)?.reason } ?: ""
                else -> ""
            }
        )
    }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var elapsed by remember { mutableIntStateOf(0) }
    var job by remember { mutableStateOf<Job?>(null) }
    // 回測參數
    var strategy by remember { mutableStateOf(Strategy.MA) }
    var n by remember { mutableIntStateOf(20) }
    var stop by remember { mutableStateOf<Double?>(null) }
    var years by remember { mutableIntStateOf(3) }
    var discount by remember { mutableIntStateOf(Research.feeDiscount(ctx)) }
    var bt by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(busy) { elapsed = 0; while (busy != null) { delay(1000); elapsed++ } }

    Text(tool.desc, style = MaterialTheme.typography.bodyMedium)

    if (tool == ResearchTool.BACKTEST && stock != null) {
        Text("策略", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Strategy.entries.forEach { s -> FilterChip(s == strategy, { strategy = s }, { Text(s.label) }) } }
        Text(strategy.rule, style = MaterialTheme.typography.bodySmall)
        if (strategy == Strategy.MA || strategy == Strategy.BREAKOUT) {
            Text("均線 N", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(10, 20, 60).forEach { v -> FilterChip(v == n, { n = v }, { Text("$v 日") }) } }
        }
        Text("停損", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf<Pair<Double?, String>>(null to "不設", 0.08 to "8%", 0.15 to "15%").forEach { (v, l) -> FilterChip(v == stop, { stop = v }, { Text(l) }) }
        }
        Text("期間與手續費折扣", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(1, 3, 5).forEach { v -> FilterChip(v == years, { years = v }, { Text("$v 年") }) }
            listOf(100 to "無折扣", 60 to "6 折", 28 to "2.8 折").forEach { (v, l) -> FilterChip(v == discount, { discount = v; Prefs.setInt(ctx, "fee_discount", v) }, { Text(l) }) }
        }
        Button(enabled = busy == null, modifier = Modifier.fillMaxWidth(), onClick = {
            error = null
            job = scope.launch {
                busy = "下載日 K 並回測…"
                try {
                    val c = repo.candles(stock, 366L * years + 10)
                    val bench = runCatching { repo.candles(stocks.firstOrNull { it.code == "0050" } ?: StockInfo("0050", "元大台灣50", Market.TSE), 366L * years + 10) }.getOrNull()
                    val fee = Research.feeRate(ctx)
                    val r: BtStats = Backtest.run(c, bench, strategy, n, stop, fee, 0.001)
                    bt = r.text(stock, strategy, n, stop, fee, 0.001)
                } catch (e: Exception) { error = e.message ?: e.javaClass.simpleName }
                busy = null
            }
        }) { Text("在手機上回測") }
        bt?.let { SelectionContainer { Text(it, style = MaterialTheme.typography.bodySmall) } }
    }

    if (tool.input != null) {
        OutlinedTextField(input, { input = it }, label = { Text(tool.input) }, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp))
    }

    val canAi = tool != ResearchTool.BACKTEST || bt != null
    // 今天已用同樣內容分析過：上面的結果就是今天的，要重跑得明確按「重新分析」
    val doneToday = result != null && Research.doneToday(ctx, tool, code, input)
    val start = {
        error = null
        if (tool == ResearchTool.IDEA) Prefs.setStr(ctx, "idea_cond", input)
        job = scope.launch {
            try {
                busy = "整理資料…"
                val data = collect(repo, stock, stocks, tool, bt, ctx)
                busy = "AI 分析中…"
                Research.run(ctx, tool, code, data, input)
                result = Research.last(ctx, tool, code)
            } catch (e: Exception) { error = e.message ?: e.javaClass.simpleName }
            busy = null
        }
    }
    if (canAi && doneToday) {
        Text("今天已經用同樣內容分析過，下面是今天的結果（不另用額度）。", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(enabled = busy == null && Ai.isConfigured(ctx), modifier = Modifier.fillMaxWidth(), onClick = { start() }) {
            Text("重新分析（會再用一次額度）")
        }
    } else if (canAi) Button(enabled = busy == null && Ai.isConfigured(ctx), modifier = Modifier.fillMaxWidth(), onClick = { start() }) {
        Text(if (tool == ResearchTool.BACKTEST) "請 AI 檢查回測偏誤" else "開始分析")
    }
    if (canAi) OutlinedButton(enabled = busy == null, modifier = Modifier.fillMaxWidth(), onClick = {
        error = null
        if (tool == ResearchTool.IDEA) Prefs.setStr(ctx, "idea_cond", input)
        job = scope.launch {
            try {
                busy = "整理資料…"
                val data = collect(repo, stock, stocks, tool, bt, ctx)
                copyPromptToClipboard(ctx, Research.copyPrompt(ctx, tool, data, input))
            } catch (e: Exception) { error = e.message ?: e.javaClass.simpleName }
            busy = null
        }
    }) { Text("複製提示詞（貼到 Muse，不用 App 額度）") }

    busy?.let {
        Row { Text("$it（$elapsed 秒）", Modifier.weight(1f)); OutlinedButton(onClick = { job?.cancel(); busy = null }) { Text("取消") } }
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    result?.let { (time, text) ->
        HorizontalDivider()
        Text("分析時間 $time", style = MaterialTheme.typography.bodySmall)
        MarkdownText(text)
        Text("AI 的判斷可能出錯，僅供研究參考，不構成投資建議。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private suspend fun collect(repo: StockRepository, stock: StockInfo?, stocks: List<StockInfo>, tool: ResearchTool, bt: String?, ctx: android.content.Context): String {
    if (stock == null) {
        return when (tool) {
            ResearchTool.RISK -> Research.portfolioData(ctx, repo)
            else -> Research.calendarData(ctx, repo, stocks)
        }
    }
    val code = stock.code
    val candles = runCatching { repo.candles(stock, if (tool == ResearchTool.TECH) 400 else 456) }.getOrDefault(emptyList())
    val quote = runCatching { repo.quotes(listOf(stock))[code] }.getOrNull()
    val chips = runCatching { repo.chips(code) }.getOrNull()
    val fund = if (isEtf(code)) null else runCatching { repo.fundamentals(code, quote?.last ?: candles.lastOrNull()?.close) }.getOrNull()
    val newsItems = News.forStock(ctx, code, 14)
    val bias = News.bias(newsItems)
    val snap = StockSnapshot(stock, quote, candles, if (candles.size >= 20) score(candles, chips, bias) else null, chips, fund,
        temperature(candles, chips, bias), Portfolio.holding(ctx, code), newsItems.map { News.line(it) })
    val base = Advisor.contextText(snap)
    return when (tool) {
        ResearchTool.TECH -> base + "\n" + Research.techData(candles)
        ResearchTool.CHIPS -> base + "\n" + Research.chipsData(chips) + "\n" + ExtraData.chipsText(runCatching { ExtraData.chips(ctx, repo, code) }.getOrNull())
        ResearchTool.FUND -> base + "\n" + Research.fundData(fund) + "\n" + ExtraData.statementsText(runCatching { ExtraData.statements(repo, code) }.getOrDefault(emptyList()))
        ResearchTool.SCENARIO -> base + "\n" + Research.fundData(fund) + "\n" + ExtraData.statementsText(runCatching { ExtraData.statements(repo, code) }.getOrDefault(emptyList())) + "\n" + Research.sensitivity(fund)
        ResearchTool.PEER -> base + "\n" + Research.peerData(ctx, repo, code)
        ResearchTool.BACKTEST -> "回測結果：\n" + (bt ?: "")
        ResearchTool.IDEA -> base + "\n" + Research.techData(candles) + "\n" + Research.chipsData(chips)
        else -> base
    }
}

/** 簡單的 Markdown 顯示：標題、粗體、條列、表格 */
@Composable
fun MarkdownText(text: String) {
    val lines = text.lines()
    var i = 0
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            while (i < lines.size) {
                val line = lines[i].trimEnd()
                if (line.trimStart().startsWith("|")) {
                    val rows = ArrayList<List<String>>()
                    while (i < lines.size && lines[i].trimStart().startsWith("|")) {
                        val cells = lines[i].trim().trim('|').split("|").map { clean(it.trim()) }
                        if (!cells.all { it.matches(Regex(":?-{2,}:?")) || it.isEmpty() }) rows.add(cells)
                        i++
                    }
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.horizontalScroll(rememberScrollState()).padding(8.dp)) {
                            rows.forEachIndexed { r, cells ->
                                Row {
                                    cells.forEach { c ->
                                        Text(c, Modifier.width(110.dp).padding(end = 6.dp), style = MaterialTheme.typography.bodySmall,
                                            fontWeight = if (r == 0) FontWeight.Bold else FontWeight.Normal)
                                    }
                                }
                                if (r == 0) HorizontalDivider()
                            }
                        }
                    }
                    continue
                }
                when {
                    line.isBlank() -> {}
                    line.startsWith("#") -> Text(clean(line.trimStart('#').trim()), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    line.trim() == "---" || line.trim() == "***" -> HorizontalDivider()
                    else -> {
                        val t = line.trimStart()
                        val bullet = t.startsWith("- ") || t.startsWith("* ")
                        Text((if (bullet) "• " + clean(t.drop(2)) else clean(line)),
                            Modifier.padding(start = if (line.length - t.length >= 2) 12.dp else 0.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (t.startsWith("**") && t.endsWith("**")) FontWeight.Bold else FontWeight.Normal)
                    }
                }
                i++
            }
        }
    }
}

private fun clean(s: String) = s.replace("**", "").replace("__", "").replace("`", "").replace("<br>", "\n").replace("<br/>", "\n")
