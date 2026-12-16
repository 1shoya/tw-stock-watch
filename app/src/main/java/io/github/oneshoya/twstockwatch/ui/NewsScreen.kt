@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package io.github.oneshoya.twstockwatch.ui

import android.content.Intent
import android.net.Uri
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AssistChip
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.oneshoya.twstockwatch.data.Ai
import io.github.oneshoya.twstockwatch.data.News
import io.github.oneshoya.twstockwatch.data.NewsItem
import io.github.oneshoya.twstockwatch.data.Prefs
import io.github.oneshoya.twstockwatch.data.StockInfo
import io.github.oneshoya.twstockwatch.data.StockRepository
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val FILTERS = listOf("全部", "官方", "台灣", "國際", "自選", "高重要度")
private val TIME_FMT = DateTimeFormatter.ofPattern("MM/dd HH:mm").withZone(ZoneId.of("Asia/Taipei"))

fun verifyColor(label: String) = when (label) {
    "官方" -> Color(0xFF1565C0)
    "已確認" -> Color(0xFF2E7D32)
    "多方報導" -> Color(0xFF6A1B9A)
    else -> Color(0xFFEF6C00)
}

@Composable
fun NewsLine(n: NewsItem, confirmed: Boolean = false) {
    val label = n.verify(confirmed)
    Column(Modifier.padding(vertical = 2.dp)) {
        Text(n.summary ?: n.title, style = MaterialTheme.typography.bodyMedium)
        Text(
            buildString {
                append(TIME_FMT.format(Instant.ofEpochMilli(n.time))).append(" · ").append(n.source)
                append(" · ").append(label)
                n.sentiment?.let { append(" · ").append(it) }
                if (n.rumor) append(" · 傳聞")
            },
            style = MaterialTheme.typography.labelSmall,
            color = verifyColor(label),
        )
    }
}

@Composable
fun NewsScreen(
    repo: StockRepository,
    watch: List<StockInfo>,
    onOpenStock: (String) -> Unit,
    onOpenBrief: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf(News.all(ctx)) }
    var busy by remember { mutableStateOf<String?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf("全部") }
    var query by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf<String?>(null) }
    var market by remember { mutableStateOf<List<Pair<String, Double>>>(emptyList()) }
    val watchCodes = remember(watch) { watch.map { it.code }.toSet() }

    fun refresh() {
        if (busy != null) return
        scope.launch {
            busy = "抓取重訊與新聞中…"
            msg = null
            try {
                val n = News.refresh(ctx, repo, watch)
                items = News.all(ctx)
                msg = "取得 $n 則"
                if (Ai.isConfigured(ctx)) {
                    busy = "AI 分析重點中…"
                    val k = News.analyze(ctx, watchCodes, onlyImportant = Prefs.bool(ctx, "save_quota", true))
                    items = News.all(ctx)
                    msg = "取得 $n 則，AI 分析 $k 則"
                }
            } catch (e: Exception) {
                msg = "更新失敗：" + (e.message ?: e.javaClass.simpleName)
            }
            busy = null
        }
    }

    LaunchedEffect(Unit) {
        market = runCatching { News.marketInstitutional() }.getOrDefault(emptyList())
        if (items.isEmpty()) refresh()
    }

    val shown = remember(items, filter, query, watchCodes) {
        items.filter { n ->
            when (filter) {
                "官方" -> n.kind == "official"
                "台灣" -> n.kind == "tw" || n.kind == "stock"
                "國際" -> n.kind == "intl"
                "自選" -> n.codes.any { it in watchCodes }
                "高重要度" -> n.importance == "高"
                else -> true
            }
        }.filter { q -> query.isBlank() || q.title.contains(query.trim(), true) || (q.summary?.contains(query.trim(), true) ?: false) }
            .take(200)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("情報") },
                actions = { IconButton(onClick = { refresh() }) { Icon(Icons.Filled.Refresh, contentDescription = "更新") } },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PreMarketCard(repo)
                    Button(onClick = onOpenBrief, modifier = Modifier.fillMaxWidth()) { Text("📰 看今日 AI 簡報") }
                    if (market.isNotEmpty()) {
                        Text(
                            "上市三大法人（億元）：" + market.joinToString("　") { "${it.first.replace("(", "").replace(")", "")} ${String.format(Locale.US, "%+.1f", it.second)}" },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    busy?.let { Text(it); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    msg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (!Ai.isConfigured(ctx)) {
                        Text("尚未設定 AI 金鑰：新聞仍可瀏覽，但不會有重點摘要與利多利空標籤。", style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedTextField(query, { query = it }, label = { Text("搜尋情報") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FILTERS.forEach { f -> FilterChip(selected = f == filter, onClick = { filter = f }, label = { Text(f) }) }
                    }
                }
            }
            if (shown.isEmpty() && busy == null) {
                item { Text("沒有符合的情報，按右上角更新。", Modifier.padding(16.dp)) }
            }
            items(shown, key = { it.id }) { n ->
                val confirmed = News.isConfirmed(n, items)
                Column(Modifier.fillMaxWidth().clickable { expanded = if (expanded == n.id) null else n.id }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        n.importance?.let {
                            Text(it, color = when (it) { "高" -> UpColor; "中" -> Color(0xFFF57C00); else -> FlatColor }, fontWeight = FontWeight.Bold)
                        }
                        Text(n.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    }
                    NewsLine(n, confirmed)
                    if (expanded == n.id) NewsDetail(n, onOpenStock) { items = News.all(ctx) }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun NewsDetail(n: NewsItem, onOpenStock: (String) -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var deep by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            n.category?.let { Text("分類：$it", style = MaterialTheme.typography.bodySmall) }
            n.impact?.let { Text("台灣供應鏈影響：$it", style = MaterialTheme.typography.bodySmall) }
            n.detail?.let { Text(it.take(600), style = MaterialTheme.typography.bodySmall) }
            Text("來源：" + n.sources.joinToString("、"), style = MaterialTheme.typography.bodySmall)
            if (n.codes.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    n.codes.forEach { c -> AssistChip(onClick = { onOpenStock(c) }, label = { Text("K線 $c") }) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (n.url.isNotEmpty()) {
                    OutlinedButton(onClick = {
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(n.url))) }
                    }) { Text("開原文") }
                }
                OutlinedButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        deep = try { News.deepDive(ctx, n) } catch (e: Exception) { e.message }
                        busy = false
                    }
                }) { Text("AI 深入分析") }
            }
            if (n.kind != "official") {
                TextButton(onClick = { News.block(ctx, n.source); onChanged() }) { Text("封鎖「${n.source}」") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            deep?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

@Composable
fun BriefScreen(repo: StockRepository, watch: List<StockInfo>, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var brief by remember { mutableStateOf(News.lastBrief(ctx)) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("每日 AI 簡報") },
                navigationIcon = { TextButton(onClick = onBack) { Text("返回") } },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Button(enabled = !busy, onClick = {
                    busy = true; error = null
                    scope.launch {
                        try {
                            if (News.all(ctx).isEmpty()) News.refresh(ctx, repo, watch)
                            brief = News.makeBrief(ctx, repo, watch)
                        } catch (e: Exception) { error = e.message }
                        busy = false
                    }
                }) { Text(if (brief == null) "產生今日簡報" else "重新產生") }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            val b = brief
            if (b == null) {
                item { Text("還沒有簡報。需要先設定 AI 金鑰。") }
            } else {
                item {
                    Text(b.optString("headline"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("產生時間 ${b.optString("time")}", style = MaterialTheme.typography.bodySmall)
                }
                val sections = b.optJSONArray("sections")
                if (sections != null) {
                    items((0 until sections.length()).toList()) { i ->
                        val s = sections.getJSONObject(i)
                        SectionCard(s.optString("title")) {
                            val pts = s.optJSONArray("points")
                            if (pts != null) for (k in 0 until pts.length()) Text("• " + pts.optString(k))
                        }
                    }
                }
            }
        }
    }
}
