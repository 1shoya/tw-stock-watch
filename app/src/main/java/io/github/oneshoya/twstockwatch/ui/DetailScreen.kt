@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.oneshoya.twstockwatch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.oneshoya.twstockwatch.data.Candle
import io.github.oneshoya.twstockwatch.data.Quote
import io.github.oneshoya.twstockwatch.data.StockInfo
import io.github.oneshoya.twstockwatch.data.StockRepository
import io.github.oneshoya.twstockwatch.data.isMarketOpen
import io.github.oneshoya.twstockwatch.data.sma
import kotlinx.coroutines.delay

private val RANGES = listOf("3 個月" to 92L, "6 個月" to 183L, "1 年" to 366L)

@Composable
fun DetailScreen(
    repo: StockRepository,
    stock: StockInfo,
    inWatchlist: Boolean,
    onToggleWatch: () -> Unit,
    onBack: () -> Unit,
) {
    var quote by remember { mutableStateOf<Quote?>(null) }
    var rangeIdx by remember { mutableIntStateOf(1) }
    var candles by remember { mutableStateOf<List<Candle>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<Int?>(null) }
    var retry by remember { mutableIntStateOf(0) }

    LaunchedEffect(stock) {
        while (true) {
            runCatching { repo.quotes(listOf(stock))[stock.code] }.getOrNull()?.let { quote = it }
            if (!isMarketOpen()) break
            delay(15_000)
        }
    }

    LaunchedEffect(stock, rangeIdx, retry) {
        loading = true
        error = null
        selected = null
        try {
            // 多抓 90 天讓 MA60 從畫面第一根就有值
            val all = repo.candles(stock, RANGES[rangeIdx].second + 90)
            val cutoff = all.lastOrNull()?.date?.minusDays(RANGES[rangeIdx].second)
            candles = if (cutoff == null) all else all.filter { !it.date.isBefore(cutoff) }
        } catch (e: Exception) {
            error = "K 線載入失敗：" + (e.message ?: e.javaClass.simpleName)
        }
        loading = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("${stock.name} ${stock.code}") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") }
                },
                actions = {
                    IconButton(onClick = onToggleWatch) {
                        if (inWatchlist) Icon(Icons.Filled.Delete, contentDescription = "從自選移除")
                        else Icon(Icons.Filled.Add, contentDescription = "加入自選")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            QuoteHeader(stock, quote)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RANGES.forEachIndexed { i, r ->
                    FilterChip(selected = i == rangeIdx, onClick = { rangeIdx = i }, label = { Text(r.first) })
                }
            }

            val labelColor = MaterialTheme.colorScheme.onSurface
            Box(Modifier.fillMaxWidth().height(320.dp), contentAlignment = Alignment.Center) {
                when {
                    loading -> CircularProgressIndicator()
                    error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(error ?: "", color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { retry++ }) { Text("重試") }
                    }
                    else -> CandleChart(
                        candles = candles,
                        selected = selected,
                        onSelect = { selected = it },
                        labelColor = labelColor,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Legend("MA5", Ma5Color); Legend("MA20", Ma20Color); Legend("MA60", Ma60Color)
            }

            if (candles.isNotEmpty()) {
                val c = candles[selected ?: candles.lastIndex]
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(c.date.toString(), fontWeight = FontWeight.SemiBold)
                        Text("開 ${fmtPrice(c.open)}　高 ${fmtPrice(c.high)}　低 ${fmtPrice(c.low)}　收 ${fmtPrice(c.close)}")
                        Text("成交量 ${fmtLots(c.volumeLots)}")
                    }
                }
                Summary(candles)
            }

            Text(
                "資料來源：證交所／櫃買中心公開資訊、FinMind。報價可能有延遲，僅供參考，不構成投資建議。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun QuoteHeader(stock: StockInfo, q: Quote?) {
    val color = changeColor(q?.change)
    Column {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(fmtPrice(q?.last), style = MaterialTheme.typography.displaySmall, color = color, fontWeight = FontWeight.Bold)
            Text("${fmtChange(q?.change)}  ${fmtPct(q?.changePct)}", color = color, style = MaterialTheme.typography.titleMedium)
        }
        Text(
            "${stock.market.label} · 開 ${fmtPrice(q?.open)} 高 ${fmtPrice(q?.high)} 低 ${fmtPrice(q?.low)} · 量 ${fmtLots(q?.volumeLots)}" +
                (q?.time?.let { " · $it" } ?: "") + if (q?.lastIsBid == true) " · *尚未成交，顯示買價" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Legend(name: String, color: Color) {
    Text(name, color = color, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Summary(candles: List<Candle>) {
    val closes = candles.map { it.close }
    val last = closes.last()
    val ma20 = sma(closes, 20).last()
    val ma60 = sma(closes, 60).last()
    val hi = candles.maxOf { it.high }
    val lo = candles.minOf { it.low }
    val avgVol20 = candles.takeLast(20).map { it.volumeLots }.average()
    val lastVol = candles.last().volumeLots
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("區間摘要", fontWeight = FontWeight.SemiBold)
            Text("區間最高 ${fmtPrice(hi)}，最低 ${fmtPrice(lo)}，目前距高點 ${fmtPct((last - hi) / hi * 100)}")
            Text("收盤 ${fmtPrice(last)}，MA20 ${fmtPrice(ma20)}，MA60 ${fmtPrice(ma60)}")
            val trend = when {
                ma20 == null || ma60 == null -> "資料不足以判斷均線排列"
                last > ma20 && ma20 > ma60 -> "收盤在 MA20 之上，且 MA20 高於 MA60（多頭排列）"
                last < ma20 && ma20 < ma60 -> "收盤在 MA20 之下，且 MA20 低於 MA60（空頭排列）"
                else -> "均線糾結，方向不明"
            }
            Text(trend)
            if (avgVol20 > 0) {
                Text("最新成交量是近 20 日均量的 ${String.format(java.util.Locale.US, "%.1f", lastVol / avgVol20)} 倍")
            }
        }
    }
}
