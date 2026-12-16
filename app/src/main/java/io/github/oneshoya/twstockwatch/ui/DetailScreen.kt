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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.oneshoya.twstockwatch.data.Candle
import io.github.oneshoya.twstockwatch.data.Chips
import io.github.oneshoya.twstockwatch.data.Fundamentals
import io.github.oneshoya.twstockwatch.data.Holding
import io.github.oneshoya.twstockwatch.data.News
import io.github.oneshoya.twstockwatch.data.Patterns
import io.github.oneshoya.twstockwatch.data.Radar
import io.github.oneshoya.twstockwatch.data.Portfolio
import io.github.oneshoya.twstockwatch.data.Quote
import io.github.oneshoya.twstockwatch.data.StockInfo
import io.github.oneshoya.twstockwatch.data.StockRepository
import io.github.oneshoya.twstockwatch.data.StockSnapshot
import io.github.oneshoya.twstockwatch.data.isEtf
import io.github.oneshoya.twstockwatch.data.isMarketOpen
import io.github.oneshoya.twstockwatch.data.score
import io.github.oneshoya.twstockwatch.data.temperature
import io.github.oneshoya.twstockwatch.data.Mtf
import io.github.oneshoya.twstockwatch.data.MtfData
import io.github.oneshoya.twstockwatch.data.TAIPEI
import io.github.oneshoya.twstockwatch.data.Tf
import io.github.oneshoya.twstockwatch.data.TfSignal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope

private val RANGES = listOf("3 個月" to 92L, "6 個月" to 183L, "1 年" to 366L)

@Composable
fun DetailScreen(
    repo: StockRepository,
    stock: StockInfo,
    inWatchlist: Boolean,
    simple: Boolean,
    onSimpleChange: (Boolean) -> Unit,
    onToggleWatch: () -> Unit,
    onBack: () -> Unit,
    onResearch: () -> Unit = {},
    onPlaybook: () -> Unit = {},
    onNextDay: () -> Unit = {},
) {
    val ctx = LocalContext.current
    var quote by remember { mutableStateOf<Quote?>(null) }
    var rangeIdx by remember { mutableIntStateOf(1) }
    var allCandles by remember { mutableStateOf<List<Candle>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<Int?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var sub by remember { mutableStateOf(SubIndicator.KD) }
    var chips by remember { mutableStateOf<Chips?>(null) }
    var chipsError by remember { mutableStateOf<String?>(null) }
    var fund by remember { mutableStateOf<Fundamentals?>(null) }
    var fundError by remember { mutableStateOf<String?>(null) }
    var holding by remember { mutableStateOf<Holding?>(Portfolio.holding(ctx, stock.code)) }
    val news = remember(stock.code) { News.forStock(ctx, stock.code, 7) }
    val scope = rememberCoroutineScope()
    var rsCache by remember { mutableStateOf(Radar.cachedRs(ctx)) }
    var rsBusy by remember { mutableStateOf<String?>(null) }
    var rsError by remember { mutableStateOf<String?>(null) }
    var showLines by remember { mutableStateOf(true) }
    var chipsExtra by remember { mutableStateOf<io.github.oneshoya.twstockwatch.data.ChipsExtra?>(null) }
    var statements by remember { mutableStateOf<List<io.github.oneshoya.twstockwatch.data.StatementRow>?>(null) }

    LaunchedEffect(stock) {
        while (true) {
            runCatching { repo.quotes(listOf(stock))[stock.code] }.getOrNull()?.let { quote = it }
            if (!isMarketOpen()) break
            delay(15_000)
        }
    }
    LaunchedEffect(stock, retry) {
        loading = true
        error = null
        try {
            allCandles = repo.candles(stock, 366 + 90)
        } catch (e: Exception) {
            error = "K 線載入失敗：" + (e.message ?: e.javaClass.simpleName)
        }
        loading = false
    }
    // 多時區均線燈號：月 K 先抓 Yahoo、失敗改用 FinMind 日 K 換算，5 分／60 分盤中每 2 分鐘更新
    var months by remember { mutableStateOf<List<Pair<LocalDate, Double>>>(emptyList()) }
    var intra by remember { mutableStateOf<Map<Tf, TfSignal>>(emptyMap()) }
    var mtfRefresh by remember { mutableIntStateOf(0) }
    var mtfLoading by remember { mutableStateOf(true) }
    var mtfUpdated by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(stock) {
        months = runCatching { MtfData.monthly(stock) }.getOrNull()?.takeIf { it.size >= 21 }
            ?: runCatching { repo.monthlyCloses(stock.code, 6) }.getOrDefault(emptyList())
    }
    LaunchedEffect(stock, mtfRefresh) {
        while (true) {
            mtfLoading = true
            val m = HashMap<Tf, TfSignal>()
            for (tf in listOf(Tf.M5, Tf.H1)) {
                m[tf] = try { Mtf.evaluate(tf, MtfData.intraday(stock, tf)) } catch (e: Exception) {
                    Mtf.failed(tf, "載入失敗：" + (e.message ?: e.javaClass.simpleName).take(60))
                }
            }
            intra = m
            mtfUpdated = ZonedDateTime.now(TAIPEI).format(DateTimeFormatter.ofPattern("HH:mm"))
            mtfLoading = false
            if (!isMarketOpen()) break
            delay(120_000)
        }
    }
    LaunchedEffect(stock) {
        try { chips = repo.chips(stock.code) } catch (e: Exception) { chipsError = e.message ?: "籌碼載入失敗" }
    }
    LaunchedEffect(stock, simple) {
        if (simple) return@LaunchedEffect
        if (chipsExtra == null) chipsExtra = runCatching { io.github.oneshoya.twstockwatch.data.ExtraData.chips(ctx, repo, stock.code) }.getOrNull()
        if (statements == null && !isEtf(stock.code)) statements = runCatching { io.github.oneshoya.twstockwatch.data.ExtraData.statements(repo, stock.code) }.getOrDefault(emptyList())
    }
    LaunchedEffect(stock, quote != null) {
        if (isEtf(stock.code) || fund != null) return@LaunchedEffect
        try { fund = repo.fundamentals(stock.code, quote?.last) } catch (e: Exception) { fundError = e.message ?: "財報載入失敗" }
    }

    val candles = remember(allCandles, rangeIdx) {
        val cutoff = allCandles.lastOrNull()?.date?.minusDays(RANGES[rangeIdx].second)
        if (cutoff == null) allCandles else allCandles.filter { !it.date.isBefore(cutoff) }
    }
    val newsBias = remember(news) { News.bias(news) }
    val sc = remember(allCandles, chips, newsBias) { if (allCandles.isEmpty()) null else score(allCandles, chips, newsBias) }
    val temp = remember(allCandles, chips, newsBias) { temperature(allCandles, chips, if (news.isEmpty()) null else newsBias) }
    val radar = remember(allCandles, rsCache) {
        if (allCandles.size < 30) null else Patterns.analyze(stock, null, allCandles, rsCache?.second?.get(stock.code)?.rs)
    }
    val overlays = if (showLines) radar?.patterns?.flatMap { it.lines } ?: emptyList() else emptyList()
    val livePrice = quote?.takeIf { !it.lastIsBid }?.last
    val mtfSignals = remember(allCandles, months, intra, livePrice, loading) {
        val now = ZonedDateTime.now(TAIPEI)
        val weekday = now.dayOfWeek != DayOfWeek.SATURDAY && now.dayOfWeek != DayOfWeek.SUNDAY
        // 平日開盤後才把即時價當成今天這根；假日或開盤前用 FinMind 的最後一根
        val daily = if (weekday && !now.toLocalTime().isBefore(LocalTime.of(9, 0))) Mtf.withLive(allCandles, now.toLocalDate(), livePrice) else allCandles
        val dSig = if (daily.isEmpty()) Mtf.failed(Tf.D, if (loading) "載入中…" else "沒有日 K") else Mtf.evaluate(Tf.D, Mtf.daily(daily))
        val wSig = if (daily.isEmpty()) Mtf.failed(Tf.W, if (loading) "載入中…" else "沒有日 K") else Mtf.evaluate(Tf.W, Mtf.weekly(daily))
        val mSig = if (months.isEmpty()) Mtf.failed(Tf.M, "載入中或沒有月 K") else
            Mtf.evaluate(Tf.M, Mtf.monthly(months, daily.lastOrNull()?.let { it.date to it.close }))
        listOf(
            intra[Tf.M5] ?: Mtf.failed(Tf.M5, "載入中…"),
            intra[Tf.H1] ?: Mtf.failed(Tf.H1, "載入中…"),
            dSig, wSig, mSig,
        )
    }
    val mtfSummary = remember(mtfSignals) { Mtf.summarize(mtfSignals) }
    val snapshot = StockSnapshot(stock, quote, allCandles, sc, chips, fund, temp, holding, news.map { News.line(it) })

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
            temp?.let { TemperatureCard(it, simple) }
            MtfCard(mtfSignals, mtfSummary, mtfUpdated, mtfLoading, simple) { mtfRefresh++ }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RANGES.forEachIndexed { i, r ->
                    FilterChip(selected = i == rangeIdx, onClick = { rangeIdx = i; selected = null }, label = { Text(r.first) })
                }
            }
            val labelColor = MaterialTheme.colorScheme.onSurface
            Box(Modifier.fillMaxWidth().height(300.dp), contentAlignment = Alignment.Center) {
                when {
                    loading -> CircularProgressIndicator()
                    error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(error ?: "", color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { retry++ }) { Text("重試") }
                    }
                    else -> CandleChart(candles, selected, { selected = it }, labelColor, Modifier.fillMaxSize(), overlays, allCandles.size - candles.size)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Legend("MA5", Ma5Color); Legend("MA10", Ma10Color); Legend("MA20", Ma20Color); Legend("MA60", Ma60Color)
            }
            if (!simple && candles.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SubIndicator.entries.forEach { t ->
                        FilterChip(selected = t == sub, onClick = { sub = t }, label = { Text(t.label) })
                    }
                }
                SubChart(candles, sub, selected, labelColor.copy(alpha = 0.3f), Modifier.fillMaxWidth().height(110.dp))
            }
            if (candles.isNotEmpty()) {
                val c = candles[(selected ?: candles.lastIndex).coerceIn(0, candles.lastIndex)]
                Text(
                    "${c.date}　開 ${fmtPrice(c.open)} 高 ${fmtPrice(c.high)} 低 ${fmtPrice(c.low)} 收 ${fmtPrice(c.close)}　量 ${fmtLots(c.volumeLots)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("顯示：", style = MaterialTheme.typography.labelLarge)
                FilterChip(selected = simple, onClick = { onSimpleChange(true) }, label = { Text("簡易") })
                FilterChip(selected = !simple, onClick = { onSimpleChange(false) }, label = { Text("完整") })
            }

            sc?.let { ScoreCard(it, simple) }
            if (!loading && error == null) RadarCard(
                radar, rsCache?.first, rsBusy, rsError,
                onComputeRs = {
                    rsError = null
                    scope.launch {
                        try { Radar.ensureRs(ctx, repo) { rsBusy = it }; rsCache = Radar.cachedRs(ctx) } catch (e: Exception) { rsError = "RS 計算失敗：" + (e.message ?: e.javaClass.simpleName) }
                        rsBusy = null
                    }
                },
                showLines = showLines, onShowLines = { showLines = it }, simple = simple,
            )
            HoldingCard(stock, quote?.last ?: allCandles.lastOrNull()?.close, holding) { holding = it }
            EvaluationCard(snapshot)
            SectionCard("🔬 AI 研究工具") {
                Text("交易點子、技術分析、新聞轉研究、策略回測、財報、反方審查、同業估值、情境敏感度、資料查核、籌碼面", style = MaterialTheme.typography.bodySmall)
                androidx.compose.material3.OutlinedButton(onClick = onResearch, modifier = Modifier.fillMaxWidth()) { Text("開啟研究工具") }
                androidx.compose.material3.OutlinedButton(onClick = onPlaybook, modifier = Modifier.fillMaxWidth()) { Text("🧭 這支股票怎麼玩（回測勝率）") }
                androidx.compose.material3.OutlinedButton(onClick = onNextDay, modifier = Modifier.fillMaxWidth()) { Text("📊 明天漲跌機率與關鍵訊號") }
            }
            if (news.isNotEmpty()) StockNewsCard(news.take(if (simple) 3 else 8))
            if (!simple) {
                PriceAlertCard(stock.code, snapshot)
                ChipsCard(chips, chipsError, chipsExtra)
                if (isEtf(stock.code)) EtfCard() else { FundamentalsCard(fund, fundError); StatementsCard(statements) }
                AskAiCard(snapshot)
            }

            Text(
                "資料來源：證交所／櫃買中心公開資訊、FinMind 開放資料。技術指標與 AI 判斷都可能出錯，僅供參考，不構成投資建議。",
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
                (q?.time?.let { " · $it" } ?: "") + if (q?.lastIsBid == true) " · *這一筆沒有成交，顯示參考價" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Legend(name: String, color: Color) {
    Text(name, color = color, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
}
