@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package io.github.oneshoya.twstockwatch.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.oneshoya.twstockwatch.data.BacktestResult
import io.github.oneshoya.twstockwatch.data.Concentration
import io.github.oneshoya.twstockwatch.data.DISCIPLINES
import io.github.oneshoya.twstockwatch.data.Dca
import io.github.oneshoya.twstockwatch.data.DcaPlan
import io.github.oneshoya.twstockwatch.data.Market
import io.github.oneshoya.twstockwatch.data.Portfolio
import io.github.oneshoya.twstockwatch.data.Prefs
import io.github.oneshoya.twstockwatch.data.Quote
import io.github.oneshoya.twstockwatch.data.StockInfo
import io.github.oneshoya.twstockwatch.data.StockRepository
import io.github.oneshoya.twstockwatch.data.TAIPEI
import io.github.oneshoya.twstockwatch.data.backtest
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.Locale

@Composable
fun HoldingsScreen(repo: StockRepository, stocks: List<StockInfo>, simple: Boolean, onOpen: (StockInfo) -> Unit, onResearch: () -> Unit = {}) {
    val ctx = LocalContext.current
    val byCode = remember(stocks) { stocks.associateBy { it.code } }
    fun info(code: String) = byCode[code] ?: StockInfo(code, code, Market.TSE)
    var version by remember { mutableIntStateOf(0) }
    val holdings = remember(version) { Portfolio.holdings(ctx) }
    val plans = remember(version) { Dca.plans(ctx) }
    var quotes by remember { mutableStateOf<Map<String, Quote>>(emptyMap()) }
    var rows by remember { mutableStateOf<List<Concentration.Row>>(emptyList()) }
    var addPlan by remember { mutableStateOf(false) }
    var recordFor by remember { mutableStateOf<DcaPlan?>(null) }

    LaunchedEffect(version, stocks) {
        val codes = (holdings.map { it.code } + plans.map { it.code }).distinct()
        if (codes.isNotEmpty()) quotes = runCatching { repo.quotes(codes.map { info(it) }) }.getOrDefault(quotes)
        rows = Concentration.rows(ctx, quotes.mapValues { it.value.last })
    }

    Scaffold(topBar = { TopAppBar(title = { Text("持股") }, actions = { androidx.compose.material3.TextButton(onClick = onResearch) { Text("🔬 組合風險／日曆") } }) }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard("💼 我的持股") {
                if (holdings.isEmpty()) Text("還沒有持股。到個股頁選「已持有」，填股數和平均成本。")
                val total = holdings.sumOf { (quotes[it.code]?.last ?: it.cost) * it.shares }
                val totalCost = holdings.sumOf { it.cost * it.shares }
                if (holdings.isNotEmpty()) {
                    Text("總市值 ${fmtMoney(total)}，未實現損益 ${fmtMoney(total - totalCost)}（${fmtPct(if (totalCost > 0) (total - totalCost) / totalCost * 100 else null)}）",
                        color = changeColor(total - totalCost), fontWeight = FontWeight.SemiBold)
                }
                holdings.sortedByDescending { (quotes[it.code]?.last ?: it.cost) * it.shares }.forEach { h ->
                    val p = quotes[h.code]?.last
                    val value = (p ?: h.cost) * h.shares
                    val pnl = p?.let { (it - h.cost) * h.shares }
                    HorizontalDivider()
                    Column(Modifier.fillMaxWidth().combinedClickable(onClick = { onOpen(info(h.code)) }).padding(vertical = 4.dp)) {
                        Row {
                            Text("${info(h.code).name} ${h.code}", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            Text(fmtMoney(pnl), color = changeColor(pnl))
                        }
                        Text("${h.shares} 股 · 成本 ${fmtPrice(h.cost)} · 現價 ${fmtPrice(p)} · 市值 ${fmtMoney(value)} · 比重 ${if (total > 0) (value / total * 100).toInt() else 0}%",
                            style = MaterialTheme.typography.bodySmall)
                        if (h.rules.isNotEmpty()) Text("賣出規則：" + h.rules.joinToString("、"), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            ConcentrationCard(rows, simple)
            SectionCard("📅 定期定額") {
                if (plans.isEmpty()) Text("還沒有計畫。")
                plans.forEach { p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${info(p.code).name} ${p.code}：每月 ${p.amount} 元，${p.day} 號扣款")
                            Text("本月扣款日 ${Dca.chargeDate(p, LocalDate.now(TAIPEI))}（遇週末順延）", style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { recordFor = p }) { Text("記錄扣款") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { addPlan = true }) { Text("新增計畫") }
                    if (plans.isNotEmpty()) TextButton(onClick = { Dca.savePlans(ctx, emptyList()); version++ }) { Text("清除全部計畫") }
                }
                val records = remember(version) { Dca.records(ctx) }
                if (records.isNotEmpty()) {
                    Text("扣款紀錄（長按刪除）", style = MaterialTheme.typography.labelLarge)
                    records.take(12).forEach { r ->
                        Text("${r.date} ${r.code} ${fmtMoney(r.amount)} @ ${fmtPrice(r.price)} = ${r.shares} 股",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.combinedClickable(onClick = {}, onLongClick = { Dca.deleteRecord(ctx, r.id); version++ }))
                    }
                }
            }
            if (!simple) BacktestCard(repo, info("0050"), stocks)
            SectionCard("📖 投資紀律") {
                DISCIPLINES.forEachIndexed { i, d -> Text("${i + 1}. " + if (simple) d.substringBefore("：") else d) }
            }
        }
    }

    if (addPlan) {
        var code by remember { mutableStateOf("0050") }
        var amount by remember { mutableStateOf("5000") }
        var day by remember { mutableStateOf("6") }
        AlertDialog(
            onDismissRequest = { addPlan = false },
            title = { Text("新增定期定額") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(code, { code = it }, label = { Text("代號") }, singleLine = true)
                    OutlinedTextField(amount, { amount = it }, label = { Text("每月金額") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(day, { day = it }, label = { Text("扣款日（1～28）") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val a = amount.trim().toIntOrNull(); val d = day.trim().toIntOrNull()
                    if (code.isNotBlank() && a != null && a > 0 && d != null && d in 1..28) {
                        Dca.savePlans(ctx, Dca.plans(ctx) + DcaPlan(System.currentTimeMillis().toString(), code.trim(), a, d))
                        version++; addPlan = false
                    }
                }) { Text("新增") }
            },
            dismissButton = { TextButton(onClick = { addPlan = false }) { Text("取消") } },
        )
    }
    recordFor?.let { p ->
        var price by remember(p) { mutableStateOf(quotes[p.code]?.last?.let { fmtPrice(it) } ?: "") }
        var amount by remember(p) { mutableStateOf(p.amount.toString()) }
        AlertDialog(
            onDismissRequest = { recordFor = null },
            title = { Text("記錄這次扣款") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("預設是現價，可改成對帳單上的成交價。")
                    OutlinedTextField(price, { price = it }, label = { Text("成交價") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(amount, { amount = it }, label = { Text("金額") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val pr = price.trim().toDoubleOrNull(); val am = amount.trim().toDoubleOrNull()
                    if (pr != null && pr > 0 && am != null && am > 0) { Dca.record(ctx, p.code, am, pr); version++; recordFor = null }
                }) { Text("記錄") }
            },
            dismissButton = { TextButton(onClick = { recordFor = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun ConcentrationCard(rows: List<Concentration.Row>, simple: Boolean) {
    val ctx = LocalContext.current
    var stockLimit by remember { mutableStateOf(Prefs.int(ctx, "conc_stock", 30).toString()) }
    var indLimit by remember { mutableStateOf(Prefs.int(ctx, "conc_ind", 50).toString()) }
    SectionCard("⚖️ 集中度檢查") {
        if (rows.isEmpty()) { Text("沒有持股。"); return@SectionCard }
        val sl = stockLimit.toIntOrNull() ?: 30
        val il = indLimit.toIntOrNull() ?: 50
        val over = rows.filter { !it.etf && it.weight > sl }
        val inds = rows.filter { !it.etf }.groupBy { it.industry }.mapValues { e -> e.value.sumOf { it.weight } }
        val etfW = rows.filter { it.etf }.sumOf { it.weight }
        if (over.isEmpty() && inds.none { it.value > il }) Text("沒有超過上限，分散程度 OK。", color = DownColor)
        over.forEach { Text("${it.code} 佔 ${it.weight.toInt()}%，超過單一個股上限 $sl%", color = UpColor) }
        inds.filter { it.value > il }.forEach { Text("${it.key} 合計 ${it.value.toInt()}%，超過產業上限 $il%", color = UpColor) }
        Text("ETF 佔 ${etfW.toInt()}%（ETF 本身已分散，不算個股集中）", style = MaterialTheme.typography.bodySmall)
        Text("產業分布：" + inds.entries.sortedByDescending { it.value }.joinToString("、") { "${it.key} ${it.value.toInt()}%" }, style = MaterialTheme.typography.bodySmall)
        if (!simple) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(stockLimit, { stockLimit = it; it.toIntOrNull()?.let { v -> Prefs.setInt(ctx, "conc_stock", v) } },
                    label = { Text("個股上限 %") }, singleLine = true, modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(indLimit, { indLimit = it; it.toIntOrNull()?.let { v -> Prefs.setInt(ctx, "conc_ind", v) } },
                    label = { Text("產業上限 %") }, singleLine = true, modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            Text("盤中超過上限時，一天最多通知一次。", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun BacktestCard(repo: StockRepository, default: StockInfo, stocks: List<StockInfo>) {
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf(default.code) }
    var monthly by remember { mutableStateOf("5000") }
    var result by remember { mutableStateOf<BacktestResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    SectionCard("🧮 持續買 vs 等低點（10 年試算）") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(code, { code = it }, label = { Text("代號") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(monthly, { monthly = it }, label = { Text("每月金額") }, singleLine = true, modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
        Button(enabled = !busy, onClick = {
            busy = true; error = null
            scope.launch {
                try {
                    val closes = repo.monthlyCloses(code.trim(), 10)
                    result = backtest(closes, monthly.toDoubleOrNull() ?: 5000.0) ?: throw IllegalStateException("資料不足 12 個月")
                } catch (e: Exception) { error = e.message }
                busy = false
            }
        }) { Text("開始試算") }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        result?.let { r ->
            Text("共 ${r.months} 個月，投入 ${fmtMoney(r.invested)}")
            Text("每月固定買：現值 ${fmtMoney(r.dcaValue)}（${fmtPct((r.dcaValue - r.invested) / r.invested * 100)}）", color = changeColor(r.dcaValue - r.invested))
            Text("等跌 10% 才買：現值 ${fmtMoney(r.waitValue)}（${fmtPct((r.waitValue - r.invested) / r.invested * 100)}），只買了 ${r.waitBuys} 次，手上還有現金 ${fmtMoney(r.waitCash)}",
                color = changeColor(r.waitValue - r.invested))
            val diff = r.dcaValue - r.waitValue
            Text(if (diff >= 0) "持續買多了 ${fmtMoney(diff)}" else "等低點多了 ${fmtMoney(-diff)}", fontWeight = FontWeight.SemiBold)
            Text("每個月只用當時已知的價格（不偷看未來）；未計手續費與股利。", style = MaterialTheme.typography.bodySmall)
        }
    }
}
