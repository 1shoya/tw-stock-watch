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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.oneshoya.twstockwatch.data.Market
import io.github.oneshoya.twstockwatch.data.PATTERN_TYPES
import io.github.oneshoya.twstockwatch.data.Pattern
import io.github.oneshoya.twstockwatch.data.Patterns
import io.github.oneshoya.twstockwatch.data.Radar
import io.github.oneshoya.twstockwatch.data.RadarResult
import io.github.oneshoya.twstockwatch.data.ScanResult
import io.github.oneshoya.twstockwatch.data.SectorRow
import io.github.oneshoya.twstockwatch.data.StockInfo
import io.github.oneshoya.twstockwatch.data.StockRepository
import kotlinx.coroutines.launch
import java.util.Locale

private fun f1(v: Double?) = if (v == null) "—" else String.format(Locale.US, "%.1f", v)

fun patternColor(p: Pattern): Color = when {
    p.status == Patterns.REACHED -> Color(0xFF8A8A8A)
    p.status == "向上突破" -> UpColor
    p.dir < 0 -> DownColor
    else -> Color(0xFFB8730A)
}

@Composable
fun PatternPill(p: Pattern) {
    Text("${p.name}·${p.status}", color = patternColor(p), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
}

/** 個股頁的型態雷達卡片 */
@Composable
fun RadarCard(
    r: RadarResult?,
    rsDay: String?,
    rsBusy: String?,
    rsError: String?,
    onComputeRs: () -> Unit,
    showLines: Boolean,
    onShowLines: (Boolean) -> Unit,
    simple: Boolean,
) {
    SectionCard("📐 型態雷達") {
        if (r == null) { Text("K 線資料不足，無法判斷型態。"); return@SectionCard }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("RS ${r.rs ?: "—"}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                color = when { (r.rs ?: 0) >= 80 -> UpColor; (r.rs ?: 100) < 40 -> DownColor; else -> MaterialTheme.colorScheme.onSurface })
            Text("趨勢樣板 ${r.ttScore}/8", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                color = if (r.ttFull) UpColor else MaterialTheme.colorScheme.onSurface)
        }
        when {
            rsBusy != null -> { Text(rsBusy, style = MaterialTheme.typography.bodySmall); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            r.rs == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("RS 要先下載全市場歷史收盤（約 10 次請求，30 秒左右）。", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = onComputeRs) { Text("計算 RS") }
            }
            else -> Text("RS：近 3／6／9／12 個月漲幅加權後的全市場百分位，99 最強（$rsDay 計算，未還原權息）。",
                style = MaterialTheme.typography.bodySmall)
        }
        rsError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

        val flags = listOfNotNull(
            if (r.breakout) "🚀 帶量突破" else null,
            if (r.pullback) "↩️ 突破後量縮拉回" else null,
            if (r.contraction) "🔻 波動收斂" else null,
        )
        if (flags.isNotEmpty()) Text(flags.joinToString("　"), fontWeight = FontWeight.SemiBold)
        Text("距一年高點 ${f1(r.fromHi)}%　月漲幅 ${f1(r.r21)}%　20 日均成交值 ${f1(r.val20)} 億", style = MaterialTheme.typography.bodySmall)

        if (r.patterns.isEmpty()) Text("目前沒有辨識到杯柄、三角收斂、W 底或 M 頭。", style = MaterialTheme.typography.bodyMedium)
        r.patterns.forEach { p ->
            Column {
                PatternPill(p)
                Text("關鍵價 ${fmtPrice(p.pivot)}　目標價 ${fmtPrice(p.target)}${if (p.status == Patterns.REACHED) "（已達成）" else ""}", fontWeight = FontWeight.SemiBold)
                if (!p.stop.isNaN()) Text("停損 ${fmtPrice(p.stop)}　停利 ${fmtPrice(p.target)}", style = MaterialTheme.typography.bodyMedium)
                Text(p.note, style = MaterialTheme.typography.bodySmall)
                if (p.next.isNotBlank()) Text(p.next, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            }
        }
        if (r.patterns.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("在 K 線圖上畫輔助線（橘：關鍵價、灰：趨勢線、綠虛線：目標）", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Switch(checked = showLines, onCheckedChange = onShowLines)
        }
        if (!simple) {
            HorizontalDivider()
            Text("趨勢樣板（Minervini 8 項）", style = MaterialTheme.typography.labelLarge)
            r.template.forEach { t ->
                Text((when (t.ok) { true -> "✅ "; false -> "❌ "; null -> "⬜ " }) + t.label + if (t.ok == null) "（資料不足）" else "",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        Text("規則參考 O'Neil 杯柄、Bulkowski 型態統計、Minervini 趨勢樣板與 VCP；保守目標用 Bulkowski 統計的達成比例；「接下來」的機率來自 2007 年起全上市櫃回測，型態達標率約 4～7 成，不是保證。型態由程式辨識，屬簡化判斷，請對照圖上的輔助線自行確認。", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private enum class RadarTab(val label: String) { PAT("型態"), TREND("強勢股"), SECTOR("族群") }

@Composable
fun RadarScreen(repo: StockRepository, stocks: List<StockInfo>, onOpen: (StockInfo) -> Unit, onSwitch: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var scan by remember { mutableStateOf<ScanResult?>(Radar.lastScan(ctx)) }
    var sectors by remember { mutableStateOf<List<SectorRow>>(emptyList()) }
    var progress by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableStateOf(RadarTab.PAT) }
    var cap by remember { mutableIntStateOf(80) }
    var reload by remember { mutableIntStateOf(0) }
    val byCode = remember(stocks) { stocks.associateBy { it.code } }
    fun open(code: String, name: String) = onOpen(byCode[code] ?: StockInfo(code, name, Market.TSE))

    LaunchedEffect(scan, reload) {
        val rs = Radar.cachedRs(ctx)?.second ?: return@LaunchedEffect
        sectors = runCatching { Radar.sectors(ctx, repo, rs, scan) }.getOrDefault(emptyList())
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("型態雷達") }, actions = { TextButton(onClick = onSwitch) { Text("AI 選股 →") } })
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RadarTab.entries.forEach { t -> FilterChip(selected = t == tab, onClick = { tab = t }, label = { Text(t.label) }) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("掃描", style = MaterialTheme.typography.labelLarge)
                listOf(40, 80, 150).forEach { n -> FilterChip(selected = n == cap, onClick = { cap = n }, label = { Text("RS 前 $n") }) }
            }
            Button(enabled = progress == null, modifier = Modifier.fillMaxWidth(), onClick = {
                error = null
                scope.launch {
                    try { scan = Radar.scan(ctx, repo, cap) { progress = it }; reload++ } catch (e: Exception) { error = e.message ?: e.javaClass.simpleName }
                    progress = null
                }
            }) { Text(if (scan == null) "開始掃描" else "重新掃描") }
            progress?.let { Text(it, style = MaterialTheme.typography.bodySmall); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            scan?.let { s ->
                Text("掃描時間 ${s.time}，看了 ${s.scanned} 檔" + (if (s.failed > 0) "，${s.failed} 檔失敗" else "") + (s.note?.let { "。$it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall)
            }
            if (scan == null && progress == null) Text(
                "掃描會先算全市場 RS（第一次約 30 秒），再對 RS 前段、成交值前段與你的自選、持股逐檔看 K 線。" +
                    "K 線用 FinMind，免費額度每小時約 300～600 次，建議先選 RS 前 80。",
                style = MaterialTheme.typography.bodySmall,
            )
            Column(Modifier.weight(1f)) {
                when (tab) {
                    RadarTab.PAT -> PatternList(scan?.rows ?: emptyList()) { open(it.code, it.name) }
                    RadarTab.TREND -> TrendList(scan?.rows ?: emptyList()) { open(it.code, it.name) }
                    RadarTab.SECTOR -> SectorTable(sectors)
                }
            }
        }
    }
}

private val EXTRA_FILTERS = listOf("bo" to "帶量突破", "pb" to "量縮拉回", "ct" to "波動收斂")

@Composable
private fun PatternList(rows: List<RadarResult>, onOpen: (RadarResult) -> Unit) {
    var type by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("") }
    var liq by remember { mutableStateOf(1.0) }
    var q by remember { mutableStateOf("") }
    fun hasType(r: RadarResult, t: String) = when (t) {
        "bo" -> r.breakout; "pb" -> r.pullback; "ct" -> r.contraction
        else -> r.patterns.any { it.type == t }
    }
    val base = rows.filter { it.val20 >= liq && (q.isBlank() || it.code.contains(q) || it.name.contains(q)) }
    val list = base.filter { r ->
        (type == null && (r.patterns.isNotEmpty() || r.breakout || r.pullback || r.contraction) || type != null && hasType(r, type!!)) &&
            (status.isEmpty() || r.patterns.any { (type == null || it.type == type) && statusGroup(it) == status })
    }.sortedByDescending { it.rs ?: 0 }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = type == null, onClick = { type = null }, label = { Text("全部") })
                (PATTERN_TYPES + EXTRA_FILTERS).forEach { (k, label) ->
                    val n = base.count { hasType(it, k) }
                    FilterChip(selected = type == k, onClick = { type = if (type == k) null else k }, label = { Text("$label $n") })
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("" to "全部狀態", "up" to "向上突破", "forming" to "整理中", "down" to "偏空／跌破", "done" to "已達目標").forEach { (k, label) ->
                    FilterChip(selected = status == k, onClick = { status = k }, label = { Text(label) })
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1.0 to "均量值 ≥ 1 億", 0.3 to "≥ 0.3 億", 0.0 to "全部").forEach { (v, label) ->
                    FilterChip(selected = liq == v, onClick = { liq = v }, label = { Text(label) })
                }
            }
            OutlinedTextField(q, { q = it.trim() }, label = { Text("代號或名稱") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Text("共 ${list.size} 檔，依 RS 排序", style = MaterialTheme.typography.bodySmall)
        }
        items(list, key = { it.code }) { r -> RadarRow(r, type, onOpen) }
    }
}

private fun statusGroup(p: Pattern) = when {
    p.status == Patterns.REACHED -> "done"
    p.status == "向上突破" -> "up"
    p.status == "向下跌破" || p.dir < 0 -> "down"
    else -> "forming"
}

@Composable
private fun RadarRow(r: RadarResult, type: String?, onOpen: (RadarResult) -> Unit) {
    Card(Modifier.fillMaxWidth().clickable { onOpen(r) }) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${r.code} ${r.name}", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("${fmtPrice(r.close)} ${fmtPct(r.chgPct)}", color = changeColor(r.chgPct))
            }
            Text("${r.industry ?: ""}　RS ${r.rs ?: "—"}　樣板 ${r.ttScore}/8　距高點 ${f1(r.fromHi)}%　月 ${f1(r.r21)}%　值 ${f1(r.val20)} 億",
                style = MaterialTheme.typography.bodySmall)
            val flags = listOfNotNull(if (r.breakout) "🚀 帶量突破" else null, if (r.pullback) "↩️ 量縮拉回" else null, if (r.contraction) "🔻 收斂" else null)
            if (flags.isNotEmpty()) Text(flags.joinToString("　"), style = MaterialTheme.typography.labelMedium)
            r.patterns.filter { type == null || it.type == type || type in listOf("bo", "pb", "ct") }.forEach { p ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PatternPill(p)
                    Text("關鍵 ${fmtPrice(p.pivot)} → 目標 ${fmtPrice(p.target)}${if (p.status == Patterns.REACHED) "（已達成）" else ""}", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun TrendList(rows: List<RadarResult>, onOpen: (RadarResult) -> Unit) {
    var liq by remember { mutableStateOf(1.0) }
    var sort by remember { mutableStateOf("rs") }
    var onlyFull by remember { mutableStateOf(true) }
    val list = rows.filter { it.val20 >= liq && (if (onlyFull) it.ttFull else it.ttScore >= 6) }.sortedByDescending {
        when (sort) { "val20" -> it.val20; "r21" -> it.r21 ?: -999.0; else -> (it.rs ?: 0).toDouble() }
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = onlyFull, onClick = { onlyFull = true }, label = { Text("樣板 8/8") })
                FilterChip(selected = !onlyFull, onClick = { onlyFull = false }, label = { Text("≥ 6/8") })
                listOf(1.0 to "≥ 1 億", 0.3 to "≥ 0.3 億").forEach { (v, label) -> FilterChip(selected = liq == v, onClick = { liq = v }, label = { Text(label) }) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("rs" to "RS 強度", "val20" to "成交值", "r21" to "月漲幅").forEach { (k, label) -> FilterChip(selected = sort == k, onClick = { sort = k }, label = { Text("依$label") }) }
            }
            Text("趨勢樣板：股價與 50／150／200 日均線多頭排列、200 日線上揚、離一年低點夠遠、靠近一年高點、RS ≥ 70。共 ${list.size} 檔。",
                style = MaterialTheme.typography.bodySmall)
        }
        items(list, key = { it.code }) { r -> RadarRow(r, null, onOpen) }
    }
}

@Composable
private fun SectorTable(rows: List<SectorRow>) {
    LazyColumn {
        item {
            Text("依族群內個股 RS 中位數排名（至少 5 檔、當日成交值 ≥ 0.3 億）。樣板＝已掃描個股中趨勢樣板 8/8 的檔數。",
                style = MaterialTheme.typography.bodySmall)
            if (rows.isEmpty()) Text("先按上方「開始掃描」算出 RS 後才會有族群排名。", modifier = Modifier.padding(vertical = 12.dp))
            else Row(Modifier.padding(vertical = 6.dp)) {
                listOf("族群" to 2.2f, "檔數" to 1f, "RS" to 1f, "月漲%" to 1.2f, "樣板" to 1f).forEach { (t, w) ->
                    Text(t, Modifier.weight(w), style = MaterialTheme.typography.labelMedium, textAlign = if (t == "族群") TextAlign.Start else TextAlign.End)
                }
            }
        }
        items(rows, key = { it.name }) { s ->
            Column(Modifier.padding(vertical = 6.dp)) {
                Row {
                    Text(s.name, Modifier.weight(2.2f), fontWeight = FontWeight.SemiBold)
                    Text("${s.n}", Modifier.weight(1f), textAlign = TextAlign.End)
                    Text("${s.rs}", Modifier.weight(1f), textAlign = TextAlign.End, color = if (s.rs >= 70) UpColor else if (s.rs < 40) DownColor else Color.Unspecified)
                    Text(f1(s.r21), Modifier.weight(1.2f), textAlign = TextAlign.End, color = changeColor(s.r21))
                    Text("${s.tt}", Modifier.weight(1f), textAlign = TextAlign.End)
                }
                Text("領頭：" + s.leaders.joinToString("、"), style = MaterialTheme.typography.bodySmall)
                HorizontalDivider()
            }
        }
    }
}

/** 選股分頁：AI 選股與型態雷達切換 */
@Composable
fun PickHub(repo: StockRepository, stocks: List<StockInfo>, onOpen: (StockInfo) -> Unit, onAddWatch: (StockInfo) -> Unit) {
    val ctx = LocalContext.current
    var radar by remember { mutableStateOf(io.github.oneshoya.twstockwatch.data.Prefs.bool(ctx, "pick_radar", true)) }
    fun set(v: Boolean) { radar = v; io.github.oneshoya.twstockwatch.data.Prefs.setBool(ctx, "pick_radar", v) }
    if (radar) RadarScreen(repo, stocks, onOpen) { set(false) }
    else PickerScreen(repo, stocks, onOpen, onAddWatch) { set(true) }
}
