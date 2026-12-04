@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package io.github.oneshoya.twstockwatch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.oneshoya.twstockwatch.data.Market
import io.github.oneshoya.twstockwatch.data.PlayBook
import io.github.oneshoya.twstockwatch.data.PlayStat
import io.github.oneshoya.twstockwatch.data.PlayStock
import io.github.oneshoya.twstockwatch.data.Prefs
import io.github.oneshoya.twstockwatch.data.StockInfo
import java.util.Locale

private fun p1(v: Double?) = if (v == null) "—" else String.format(Locale.US, "%+.1f%%", v * 100)
private fun p0(v: Double?) = if (v == null) "—" else String.format(Locale.US, "%.0f%%", v * 100)
private fun signColor(v: Double?) = changeColor(v)
private fun fmtTurnover(yi: Double) = if (yi >= 1) String.format(Locale.US, "%.1f 億", yi) else String.format(Locale.US, "%.0f 萬", yi * 1e4)

/**
 * 這支股票怎麼玩：用回測結果回答兩個問題
 *  1. 搜尋個股 → 這檔用哪種型態／指標勝率最好、怎麼進出場、停損停利設哪
 *  2. 選型態 → 這個方法在哪些股票最有效
 */
@Composable
fun PlaybookScreen(initialCode: String?, onOpen: (StockInfo) -> Unit, initialNextDay: Boolean = false) {
    val ctx = LocalContext.current
    var book by remember { mutableStateOf(PlayBook.cached()) }
    var loading by remember { mutableStateOf(book == null) }
    LaunchedEffect(Unit) {
        if (book == null) {
            book = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { runCatching { PlayBook.load(ctx) }.getOrNull() }
            loading = false
        }
    }
    var byStock by remember { mutableStateOf(Prefs.bool(ctx, "play_by_stock", true)) }
    // 0 個股、1 型態、2 明日勝率
    var mode by remember { mutableStateOf(if (initialNextDay) 2 else Prefs.int(ctx, "play_mode", if (Prefs.bool(ctx, "play_by_stock", true)) 0 else 1)) }
    LaunchedEffect(initialNextDay) { if (initialNextDay) mode = 2 }
    var code by remember { mutableStateOf(initialCode ?: Prefs.str(ctx, "play_code", "2330")) }
    var method by remember { mutableStateOf(Prefs.str(ctx, "play_method", "donchian")) }
    var notCovered by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(initialCode, book) {
        if (initialCode != null) {
            if (initialNextDay) return@LaunchedEffect
            if (book?.stockByCode?.containsKey(initialCode) == true) { code = initialCode; byStock = true; mode = 0; notCovered = null; Prefs.setStr(ctx, "play_code", initialCode) }
            else { byStock = true; mode = 0; notCovered = initialCode }
        }
    }

    Scaffold(topBar = { TopAppBar(title = { Text(if (mode == 2) "明日勝率" else "這支股票怎麼玩") }) }) { padding ->
        val book = book
        if (mode == 2) {
            Column(
                Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ModeRow(mode) { mode = it; Prefs.setInt(ctx, "play_mode", it); if (it < 2) { byStock = it == 0; Prefs.setBool(ctx, "play_by_stock", byStock) } }
                NextDayPanel(if (initialNextDay) initialCode else null, onOpen)
            }
            return@Scaffold
        }
        if (book == null) {
            if (loading) Text("讀取回測資料中…", Modifier.padding(padding).padding(16.dp))
            else Text("回測資料讀取失敗，請重新安裝最新版。", Modifier.padding(padding).padding(16.dp), color = MaterialTheme.colorScheme.error)
            return@Scaffold
        }
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ModeRow(mode) { mode = it; Prefs.setInt(ctx, "play_mode", it); if (it < 2) { byStock = it == 0; Prefs.setBool(ctx, "play_by_stock", byStock) } }
            if (byStock) {
                StockMode(book, code, notCovered, onPick = { code = it; notCovered = null; Prefs.setStr(ctx, "play_code", it) },
                    onMethod = { method = it; Prefs.setStr(ctx, "play_method", it); byStock = false; mode = 1 }, onOpen = onOpen)
            } else {
                MethodMode(book, method, onPick = { method = it; Prefs.setStr(ctx, "play_method", it) },
                    onStock = { code = it; notCovered = null; Prefs.setStr(ctx, "play_code", it); byStock = true; mode = 0 })
            }
            HorizontalDivider()
            Text(
                "回測期間 ${book.start}～${book.end}（較晚上市的從上市日起），${book.universe} ${book.stocks.size} 檔，還原權息日K，每筆已扣手續費 0.1425%×2 與證交稅 0.3%。" +
                    "訊號收盤確認、隔天開盤進場；推薦需至少 ${book.minN} 筆交易，樣本少時期望值會往同產業、再往全體的平均拉回；未計滑價，成交量小的股票實際成交可能更差。已下市股票沒有資料，結果偏樂觀。前後兩段（${book.periodA()}、${book.periodB()}）都要賺才推薦。" +
                    "過去績效不代表未來，僅供研究，不構成投資建議。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ModeRow(mode: Int, onMode: (Int) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        listOf("🔍 個股", "📐 型態", "📊 明日勝率").forEachIndexed { i, t ->
            SegmentedButton(selected = mode == i, onClick = { onMode(i) }, shape = SegmentedButtonDefaults.itemShape(i, 3)) { Text(t) }
        }
    }
}

@Composable
private fun StockMode(book: PlayBook, code: String, notCovered: String?, onPick: (String) -> Unit, onMethod: (String) -> Unit, onOpen: (StockInfo) -> Unit) {
    var q by remember { mutableStateOf("") }
    OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text("輸入代號或名稱") }, placeholder = { Text("例如 2330 或 台積電") })
    val hits = remember(q) {
        if (q.isBlank()) emptyList() else book.stocks.filter { it.code.startsWith(q.trim()) || it.name.contains(q.trim()) }.take(8)
    }
    if (q.isNotBlank()) {
        if (hits.isEmpty()) Text("「$q」不在回測範圍內（${book.universe}；不含 ETF、興櫃、已下市，股本未滿 5 萬張與上市未滿約一年的也沒有）。", color = MaterialTheme.colorScheme.error)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            hits.forEach { s -> FilterChip(selected = s.code == code, onClick = { onPick(s.code); q = "" }, label = { Text("${s.name} ${s.code}") }) }
        }
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("2330", "2317", "2454", "2308", "2382", "2881", "2603", "3008").mapNotNull { book.stockByCode[it] }.forEach { s ->
                FilterChip(selected = s.code == code, onClick = { onPick(s.code) }, label = { Text(s.name) })
            }
        }
    }
    if (notCovered != null) {
        Text("$notCovered 不在回測範圍內（${book.universe}；不含 ETF、興櫃、已下市，股本未滿 5 萬張與上市未滿約一年的也沒有），先顯示其他股票。", color = MaterialTheme.colorScheme.error)
    }
    val s = book.stockByCode[code] ?: book.stockByCode["2330"] ?: book.stocks.firstOrNull() ?: return
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text("${s.name}（${s.code}）", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = { onOpen(StockInfo(s.code, s.name, if (s.market == "tpex") Market.OTC else Market.TSE)) }) { Text("看K線") }
    }
    Text(listOfNotNull(if (s.market == "tpex") "上櫃" else "上市", s.industry.ifBlank { null }, if (s.lots > 0) String.format(Locale.US, "股本 %,d 張", s.lots) else null, "近60日均成交值 ${fmtTurnover(s.turnover)}",
        if (s.start > book.start) "資料從 ${s.start} 起" else null).joinToString("・"), style = MaterialTheme.typography.bodySmall)
    if (s.turnover < 0.1) Notice("這檔每天成交值不到 1000 萬，回測假設用開盤價買賣，實際可能買不到或滑價很大，數字請打折看。")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Kpi("買進持有年化", p1(s.bhCagr), signColor(s.bhCagr), Modifier.weight(1f))
        Kpi("持有最大回撤", p1(s.bhMdd), signColor(s.bhMdd), Modifier.weight(1f))
        Kpi("隨便買抱20日勝率", p0(s.randWin), null, Modifier.weight(1f))
    }
    if (s.best.isEmpty()) {
        Notice("這檔沒有任何方法同時符合「至少 ${book.minN} 筆交易、前後兩段都賺」。技術訊號在這檔不穩定，買進持有或看基本面比較實際。")
    }
    s.best.forEachIndexed { i, k -> MethodPlan(book, s, k, i, onMethod) }
    s.best.firstOrNull()?.let { k ->
        val st = s.stats.getValue(k)
        if (st.cagr < s.bhCagr) Notice("提醒：推薦方法年化 ${p1(st.cagr)}，低於同期買進持有的 ${p1(s.bhCagr)}。技術方法空手時間長、回撤通常較小，但純看報酬，這段期間抱著不動比較多。")
    }
    Text("全部方法（依推薦分數）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    s.stats.entries.sortedByDescending { it.value.score }.forEach { (k, st) ->
        val m = book.methodByKey[k] ?: return@forEach
        StatRow(book, m.name, st, highlight = k in s.best) { onMethod(k) }
    }
}

@Composable
private fun MethodPlan(book: PlayBook, s: PlayStock, key: String, rank: Int, onMethod: (String) -> Unit) {
    val m = book.methodByKey[key] ?: return
    val st = s.stats[key] ?: return
    Card(
        Modifier.fillMaxWidth(),
        colors = if (rank == 0) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else CardDefaults.cardColors(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (rank == 0) "推薦方法" else "第 ${rank + 1} 名", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(m.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (st.n < 20) Text("樣本偏少", color = Color(0xFFB26A00), style = MaterialTheme.typography.labelMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Kpi("勝率", p0(st.win), null, Modifier.weight(1f))
                Kpi("每筆平均", p1(st.avg), signColor(st.avg), Modifier.weight(1f))
                Kpi("交易數", "${st.n} 筆", null, Modifier.weight(1f))
            }
            Text("平均持有 ${st.days?.let { String.format(Locale.US, "%.0f", it) } ?: "—"} 日、策略最大回撤 ${p1(st.mdd)}；" +
                "${book.periodA()} 平均 ${p1(st.isAvg)}（${st.isN} 筆）、${book.periodB()} 平均 ${p1(st.oosAvg)}（${st.oosN} 筆）",
                style = MaterialTheme.typography.bodySmall)
            if (st.indN > st.n) Text("同產業「${s.industry}」${s.industryStocks} 檔合計 ${st.indN} 筆：勝率 ${p0(st.indWin)}、每筆平均 ${p1(st.indAvg)}" +
                if (st.n < 20) "。這檔自己的筆數不多，同產業的數字比較可靠" else "",
                style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            RuleLine("進場時間點", m.entry)
            if (m.stop.isNotBlank()) RuleLine("停損設在哪", m.stop)
            if (m.target.isNotBlank()) RuleLine("停利設在哪", m.target)
            if (m.exit.isNotBlank()) RuleLine("出場時間點", m.exit)
            if (m.maxHold.isNotBlank()) RuleLine("持有上限", m.maxHold.replace("最長", "最長持有 ") + "，到期隔天開盤賣")
            Text("過去出場：碰停損 ${p0(st.stopPct)}、碰停利 ${p0(st.targetPct)}，其餘為訊號出場或持有到期。", style = MaterialTheme.typography.bodySmall)
            s.signals[key]?.let { sg ->
                Notice("回測資料最後 10 個交易日內出現訊號：${sg.date} 收盤約 ${fmtPrice(sg.close)}" +
                    (sg.stop?.let { "，停損約 ${fmtPrice(it)}" } ?: "") + (sg.target?.let { "，停利約 ${fmtPrice(it)}" } ?: "") +
                    "（資料到 ${book.end}，之後的訊號請看K線自行判斷）")
            }
            OutlinedButton(onClick = { onMethod(key) }) { Text("這個方法還適合哪些股票 →") }
        }
    }
}

@Composable
private fun MethodMode(book: PlayBook, key: String, onPick: (String) -> Unit, onStock: (String) -> Unit) {
    val groups = book.methods.groupBy { it.group }
    groups.forEach { (g, ms) ->
        Text(g, style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ms.forEach { m -> FilterChip(selected = m.key == key, onClick = { onPick(m.key) }, label = { Text(m.name) }) }
        }
    }
    val m = book.methodByKey[key] ?: book.methods.first()
    SectionCard(m.name) {
        RuleLine("進場時間點", m.entry)
        if (m.stop.isNotBlank()) RuleLine("停損設在哪", m.stop)
        if (m.target.isNotBlank()) RuleLine("停利設在哪", m.target)
        if (m.exit.isNotBlank()) RuleLine("出場時間點", m.exit)
        if (m.maxHold.isNotBlank()) RuleLine("持有上限", m.maxHold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Kpi("全體勝率", p0(m.win), null, Modifier.weight(1f))
            Kpi("每筆平均", p1(m.avg), signColor(m.avg), Modifier.weight(1f))
            Kpi("獲利因子", String.format(Locale.US, "%.2f", m.pf), null, Modifier.weight(1f))
        }
        Text("${book.stocks.size} 檔合併 ${m.n} 筆，平均持有 ${String.format(Locale.US, "%.0f", m.days)} 日；" +
            "${book.periodA()} 平均 ${p1(m.isAvg)}、${book.periodB()} 平均 ${p1(m.oosAvg)}。對照：任一天買進抱 20 日勝率 ${p0(book.randWin)}、平均 ${p1(book.randAvg)}。",
            style = MaterialTheme.typography.bodySmall)
    }
    var liquidOnly by remember { mutableStateOf(true) }
    FilterChip(selected = liquidOnly, onClick = { liquidOnly = !liquidOnly }, label = { Text("只看日均成交值 ≥ 5000 萬") })
    val ranked = remember(key, liquidOnly) { book.rankFor(m.key, if (liquidOnly) 0.5 else 0.0) }
    val good = ranked.filter { it.second.eligible }
    Text(if (good.isEmpty()) "沒有股票在這個方法上同時符合「至少 ${book.minN} 筆、前後兩段都賺」" else "最適合這個方法的股票（${good.size} 檔符合條件）",
        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Text("點一下看那檔的完整建議。", style = MaterialTheme.typography.bodySmall)
    ranked.take(30).forEach { (s, st) ->
        StatRow(book, "${s.name} ${s.code}" + (if (m.key in s.best.take(1)) " ★" else "") + (if (s.turnover < 0.1) "（量小）" else ""), st, highlight = st.eligible) { onStock(s.code) }
    }
    Text("★ 代表這個方法也是該股的第一推薦。", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun StatRow(book: PlayBook, title: String, st: PlayStat, highlight: Boolean, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp)) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(title, fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
            Text(p0(st.win), modifier = Modifier.width(48.dp))
            Text(p1(st.avg), color = signColor(st.avg), modifier = Modifier.width(64.dp))
            Text("${st.n}筆", modifier = Modifier.width(44.dp), style = MaterialTheme.typography.bodySmall)
        }
        val tag = when {
            st.eligible -> "前段 ${p1(st.isAvg)}／後段 ${p1(st.oosAvg)}"
            st.n < book.minN -> "只有 ${st.n} 筆，少於 ${book.minN} 筆不列入推薦" + (if (st.indN > 0) "；同產業合計 ${st.indN} 筆平均 ${p1(st.indAvg)}" else "")
            else -> "前段 ${p1(st.isAvg)}／後段 ${p1(st.oosAvg)}，不穩定"
        }
        Text(tag, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider()
}

@Composable
private fun RuleLine(label: String, text: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Kpi(label: String, value: String, color: Color?, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = color ?: Color.Unspecified)
    }
}

@Composable
private fun Notice(text: String) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Text(text, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
    }
}
