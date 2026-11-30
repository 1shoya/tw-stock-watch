@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.oneshoya.twstockwatch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import io.github.oneshoya.twstockwatch.data.MarketIndex
import io.github.oneshoya.twstockwatch.data.MarketQuote
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.oneshoya.twstockwatch.data.Quote
import io.github.oneshoya.twstockwatch.data.Score
import io.github.oneshoya.twstockwatch.data.score
import io.github.oneshoya.twstockwatch.data.StockInfo
import io.github.oneshoya.twstockwatch.data.StockRepository
import io.github.oneshoya.twstockwatch.data.TAIPEI
import io.github.oneshoya.twstockwatch.data.isMarketOpen
import kotlinx.coroutines.delay
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

@Composable
fun WatchlistScreen(
    repo: StockRepository,
    watch: List<StockInfo>,
    onOpen: (StockInfo) -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
) {
    var quotes by remember { mutableStateOf<Map<String, Quote>>(emptyMap()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var updated by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var scores by remember { mutableStateOf<Map<String, Score>>(emptyMap()) }

    LaunchedEffect(watch) {
        for (s in watch) {
            if (scores.containsKey(s.code)) continue
            val c = runCatching { repo.candles(s, 200) }.getOrNull() ?: continue
            scores = scores + (s.code to score(c, null))
        }
    }

    LaunchedEffect(watch, refreshKey) {
        if (watch.isEmpty()) return@LaunchedEffect
        while (true) {
            loading = true
            try {
                quotes = quotes + repo.quotes(watch)
                error = null
                updated = ZonedDateTime.now(TAIPEI).format(DateTimeFormatter.ofPattern("HH:mm:ss"))
            } catch (e: Exception) {
                error = "報價更新失敗：" + (e.message ?: e.javaClass.simpleName)
            }
            loading = false
            if (!isMarketOpen()) break
            delay(15_000)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("台股觀測站") },
                actions = {
                    IconButton(onClick = { refreshKey++ }) { Icon(Icons.Filled.Refresh, contentDescription = "重新整理") }
                    IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, contentDescription = "設定") }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onSearch) { Icon(Icons.Filled.Add, contentDescription = "加入自選股") }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            MarketBar(refreshKey)
            val status = buildString {
                append(if (isMarketOpen()) "盤中，每 15 秒自動更新" else "非交易時段")
                updated?.let { append(" · 更新於 ").append(it) }
            }
            Text(
                status,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
            }
            if (watch.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("還沒有自選股\n按右下角 + 加入", textAlign = TextAlign.Center)
                }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(watch, key = { it.code }) { s ->
                        QuoteRow(s, quotes[s.code], scores[s.code], onClick = { onOpen(s) })
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun QuoteRow(stock: StockInfo, q: Quote?, sc: Score?, onClick: () -> Unit) {
    val color = changeColor(q?.change)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Text(q?.name?.ifEmpty { null } ?: stock.name, style = MaterialTheme.typography.titleMedium)
            Text(
                "${stock.code} · ${stock.market.label}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (sc != null && sc.verdict != "資料不足") {
                Text(
                    "${sc.verdict} · 支撐 ${fmtPrice(sc.support)} / 壓力 ${fmtPrice(sc.resistance)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = when (sc.verdict) { "偏多" -> UpColor; "偏空" -> DownColor; else -> FlatColor },
                )
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                fmtPrice(q?.last) + if (q?.lastIsBid == true) "*" else "",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = color,
            )
            Text("${fmtChange(q?.change)}  ${fmtPct(q?.changePct)}", style = MaterialTheme.typography.bodySmall, color = color)
        }
    }
}

@Composable
private fun MarketBar(refreshKey: Int) {
    var items by remember { mutableStateOf<List<MarketQuote>>(emptyList()) }
    LaunchedEffect(refreshKey) {
        while (true) {
            runCatching { MarketIndex.all() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { items = it }
            if (!isMarketOpen() && !MarketIndex.isFuturesActive()) break
            delay(15_000)
        }
    }
    if (items.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEach { q ->
            val color = changeColor(q.change)
            Card {
                Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Text(q.name + (q.note?.let { "（$it）" } ?: ""), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(fmtPrice(q.last), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = color)
                    Text("${fmtChange(q.change)} ${fmtPct(q.changePct)}", style = MaterialTheme.typography.labelSmall, color = color)
                    q.time?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
}
