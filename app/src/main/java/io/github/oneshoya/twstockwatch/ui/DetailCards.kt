package io.github.oneshoya.twstockwatch.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.oneshoya.twstockwatch.data.Advisor
import io.github.oneshoya.twstockwatch.data.Chips
import io.github.oneshoya.twstockwatch.data.ChatMsg
import io.github.oneshoya.twstockwatch.data.Fundamentals
import io.github.oneshoya.twstockwatch.data.Holding
import io.github.oneshoya.twstockwatch.data.NewsItem
import io.github.oneshoya.twstockwatch.data.Portfolio
import io.github.oneshoya.twstockwatch.data.PriceAlert
import io.github.oneshoya.twstockwatch.data.SELL_RULES
import io.github.oneshoya.twstockwatch.data.Score
import io.github.oneshoya.twstockwatch.data.StockInfo
import io.github.oneshoya.twstockwatch.data.StockSnapshot
import io.github.oneshoya.twstockwatch.data.Temperature
import io.github.oneshoya.twstockwatch.data.levelOf
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Locale

@Composable
fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

fun tempColor(v: Double): Color = when {
    v >= 80 -> Color(0xFFD32F2F)
    v >= 60 -> Color(0xFFF57C00)
    v >= 40 -> Color(0xFF616161)
    v >= 20 -> Color(0xFF1976D2)
    else -> Color(0xFF0D47A1)
}

@Composable
fun TemperatureCard(t: Temperature, simple: Boolean) {
    SectionCard("🌡️ 市場信心溫度 ${t.value}（${t.level}）") {
        LinearProgressIndicator(
            progress = { t.value / 100f },
            color = tempColor(t.value.toDouble()),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(t.summary, style = MaterialTheme.typography.bodyMedium)
        if (!simple) {
            t.parts.forEach { p ->
                Text("${p.name}：${levelOf(p.value)}（${p.detail}）", style = MaterialTheme.typography.bodySmall, color = tempColor(p.value))
            }
            Text("溫度只描述人氣冷熱，不預測漲跌。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun ScoreCard(s: Score, simple: Boolean) {
    val color = when (s.verdict) { "偏多" -> UpColor; "偏空" -> DownColor; else -> FlatColor }
    SectionCard("綜合評估") {
        Text("${s.verdict}（${String.format(Locale.US, "%+.1f", s.total)} 分）", color = color, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("支撐 ${fmtPrice(s.support)}　壓力 ${fmtPrice(s.resistance)}")
        val list = if (simple) s.topReasons else s.items
        if (list.isEmpty()) Text("目前沒有明顯的加分或扣分訊號")
        list.forEach {
            Text(
                "${if (it.points > 0) "＋" else "－"} [${it.group}] ${it.text}（${String.format(Locale.US, "%+.1f", it.points)}）",
                color = if (it.points > 0) UpColor else DownColor,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (!simple) Text("技術面分數已打 6 折；籌碼與消息面原分計入。", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun HoldingCard(stock: StockInfo, price: Double?, holding: Holding?, onChange: (Holding?) -> Unit) {
    val ctx = LocalContext.current
    var editing by remember { mutableStateOf(false) }
    SectionCard("我目前") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = holding == null, onClick = {
                if (holding != null) { Portfolio.removeHolding(ctx, stock.code); onChange(null) }
            }, label = { Text("沒有持有") })
            FilterChip(selected = holding != null, onClick = { editing = true }, label = { Text("已持有") })
        }
        if (holding != null) {
            val value = price?.let { it * holding.shares }
            val pnl = price?.let { (it - holding.cost) * holding.shares }
            Text("${holding.shares} 股，成本 ${fmtPrice(holding.cost)}，市值 ${fmtMoney(value)}")
            Text("未實現損益 ${fmtMoney(pnl)}（${fmtPct(price?.let { (it - holding.cost) / holding.cost * 100 })}）", color = changeColor(pnl))
            if (holding.rules.isNotEmpty()) Text("賣出規則：" + holding.rules.joinToString("、"), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { editing = true }) { Text("編輯持股") }
        }
    }
    if (editing) {
        HoldingDialog(stock, holding, price, onDismiss = { editing = false }) {
            Portfolio.saveHolding(ctx, it)
            onChange(it)
            editing = false
        }
    }
}

@Composable
fun HoldingDialog(stock: StockInfo, holding: Holding?, price: Double?, onDismiss: () -> Unit, onSave: (Holding) -> Unit) {
    var shares by remember { mutableStateOf(holding?.shares?.toString() ?: "1000") }
    var cost by remember { mutableStateOf(holding?.cost?.let { fmtPrice(it) } ?: price?.let { fmtPrice(it) } ?: "") }
    var stop by remember { mutableStateOf(holding?.stopLoss?.let { fmtPrice(it) } ?: "") }
    var reason by remember { mutableStateOf(holding?.reason ?: "") }
    var rules by remember { mutableStateOf(holding?.rules?.toSet() ?: emptySet()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${stock.name} 持股") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(shares, { shares = it }, label = { Text("股數（1 張 = 1000 股）") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(cost, { cost = it }, label = { Text("平均成本") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Text("什麼情況會賣？（先想好，避免被情緒左右）", style = MaterialTheme.typography.labelLarge)
                SELL_RULES.forEach { r ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = r in rules, onCheckedChange = { rules = if (it) rules + r else rules - r })
                        Text(r)
                    }
                }
                if ("跌破停損價" in rules) {
                    OutlinedTextField(stop, { stop = it }, label = { Text("停損價（會自動設好停損提醒）") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                }
                OutlinedTextField(reason, { reason = it }, label = { Text("買進理由") })
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val s = shares.trim().toLongOrNull() ?: 0L
                val c = cost.trim().toDoubleOrNull() ?: 0.0
                if (s > 0 && c > 0) {
                    onSave(Holding(stock.code, s, c, SELL_RULES.filter { it in rules }, reason.trim(),
                        if ("跌破停損價" in rules) stop.trim().toDoubleOrNull() else null))
                }
            }) { Text("儲存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
fun EvaluationCard(s: StockSnapshot) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var result by remember(s.stock.code) { mutableStateOf<JSONObject?>(Advisor.lastEval(ctx, s.stock.code)) }
    var running by remember { mutableStateOf(false) }
    var seconds by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(running) {
        seconds = 0
        while (running) { delay(1000); seconds++ }
    }

    SectionCard(if (s.holding != null) "現在該怎麼做？（AI 評估）" else "現在適不適合買？（AI 評估）") {
        if (running) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("AI 分析中，已等 $seconds 秒", Modifier.weight(1f))
                TextButton(onClick = { job?.cancel(); running = false }) { Text("取消") }
            }
        } else {
            // 同一檔股票今天已分析過：直接顯示上次結果，要重跑得明確按「重新分析」
            val doneToday = result != null && Advisor.todayEval(ctx, s) != null
            val run = { force: Boolean ->
                error = null
                running = true
                job = scope.launch {
                    try { result = Advisor.evaluate(ctx, s, force) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error = e.message }
                    running = false
                }
            }
            if (doneToday) {
                Text("今天已經分析過，下面是今天的結果（不另用額度）。", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { run(true) }, enabled = s.candles.isNotEmpty()) { Text("重新分析（會再用一次額度）") }
            } else {
                Button(onClick = { run(false) }, enabled = s.candles.isNotEmpty()) { Text("AI 分析並評估") }
            }
            OutlinedButton(onClick = { copyPromptToClipboard(ctx, Advisor.copyPrompt(s)) }, enabled = s.candles.isNotEmpty()) {
                Text("複製提示詞（貼到 Muse，不用 App 額度）")
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        result?.let { EvaluationView(it) }
    }
}

@Composable
fun EvaluationView(o: JSONObject) {
    val verdict = o.optString("verdict")
    val good = listOf("適合買進", "可分批布局", "可加碼", "續抱").any { verdict.startsWith(it) }
    val bad = listOf("不建議", "建議減碼", "建議出場").any { verdict.startsWith(it) }
    Text(verdict, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
        color = if (good) UpColor else if (bad) DownColor else FlatColor)
    Text("信心 ${o.optString("confidence")} · ${o.optString("horizon")} · ${o.optString("time")}", style = MaterialTheme.typography.bodySmall)
    val buyLow = o.optDouble("buy_low", Double.NaN); val buyHigh = o.optDouble("buy_high", Double.NaN)
    if (!buyLow.isNaN() && !buyHigh.isNaN()) Text("買進區間 ${fmtPrice(buyLow)}～${fmtPrice(buyHigh)}")
    Text("停損 ${fmtPrice(o.optDouble("stop").takeIf { !it.isNaN() })}　目標 ${fmtPrice(o.optDouble("target").takeIf { !it.isNaN() })}")
    val rr = o.optDouble("rr", Double.NaN)
    if (!rr.isNaN()) {
        Text("報酬／風險比 ${String.format(Locale.US, "%.1f", rr)} 倍" + if (rr < 1.5) "（不划算）" else "",
            color = if (rr < 1.5) DownColor else MaterialTheme.colorScheme.onSurface)
    }
    o.optString("tech").takeIf { it.isNotBlank() }?.let { Text("技術面：$it") }
    o.optString("news").takeIf { it.isNotBlank() }?.let { Text("消息與籌碼：$it") }
    listOf("reasons" to "支持理由", "risks" to "風險").forEach { (k, label) ->
        val a = o.optJSONArray(k)
        if (a != null && a.length() > 0) {
            Text(label, fontWeight = FontWeight.SemiBold)
            for (i in 0 until a.length()) Text("• " + a.optString(i), style = MaterialTheme.typography.bodyMedium)
        }
    }
    o.optString("change_if").takeIf { it.isNotBlank() }?.let { Text("結論會改變的情況：$it", style = MaterialTheme.typography.bodySmall) }
    o.optString("note").takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

@Composable
fun StockNewsCard(items: List<NewsItem>) {
    SectionCard("最新情報") {
        items.forEach { n -> NewsLine(n) }
    }
}

@Composable
fun PriceAlertCard(code: String, s: StockSnapshot) {
    val ctx = LocalContext.current
    val existing = remember(code) { Portfolio.alert(ctx, code) }
    var tp by remember { mutableStateOf(existing?.takeProfit?.let { fmtPrice(it) } ?: "") }
    var sl by remember { mutableStateOf(existing?.stopLoss?.let { fmtPrice(it) } ?: "") }
    var useAi by remember { mutableStateOf(existing?.useAi ?: false) }
    var msg by remember { mutableStateOf<String?>(null) }
    SectionCard("🔔 價格提醒") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(tp, { tp = it }, label = { Text("停利價") }, singleLine = true, modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            OutlinedTextField(sl, { sl = it }, label = { Text("停損價") }, singleLine = true, modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("接近 AI 目標價時由 AI 判斷要不要賣", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(checked = useAi, onCheckedChange = { useAi = it })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val e = Advisor.lastEval(ctx, code)
                if (e == null) msg = "還沒有 AI 評估，請先按「AI 分析並評估」"
                else {
                    e.optDouble("target").takeIf { !it.isNaN() }?.let { tp = fmtPrice(it) }
                    e.optDouble("stop").takeIf { !it.isNaN() }?.let { sl = fmtPrice(it) }
                    msg = null
                }
            }) { Text("填入 AI 價位") }
            Button(onClick = {
                Portfolio.saveAlert(ctx, PriceAlert(code, tp.trim().toDoubleOrNull(), sl.trim().toDoubleOrNull(), useAi))
                msg = "已儲存。盤中會定時檢查（股票要在自選股或持股裡）。"
            }) { Text("儲存") }
        }
        msg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
fun ChipsCard(chips: Chips?, error: String?, extra: io.github.oneshoya.twstockwatch.data.ChipsExtra? = null) {
    SectionCard("🧮 籌碼分析") {
        when {
            chips == null && error != null -> Text(error, color = MaterialTheme.colorScheme.error)
            chips == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            else -> {
                if (chips.inst.isNotEmpty()) {
                    listOf<Pair<String, (io.github.oneshoya.twstockwatch.data.InstDay) -> Long>>(
                        "外資" to { it.foreign }, "投信" to { it.trust }, "自營商" to { it.dealer },
                    ).forEach { (name, f) ->
                        val s5 = chips.sum(5, f); val s20 = chips.sum(20, f); val st = chips.streak(f)
                        Text("$name：5 日 ${fmtSigned(s5)} 張，20 日 ${fmtSigned(s20)} 張，" +
                            (if (st > 0) "連買 $st 天" else if (st < 0) "連賣 ${-st} 天" else "無連續"),
                            color = changeColor(s5.toDouble()))
                    }
                    Text("近 10 日外資＋投信買賣超", style = MaterialTheme.typography.labelMedium)
                    Bars(chips.inst.takeLast(10).map { (it.foreign + it.trust).toDouble() }, Modifier.fillMaxWidth().height(60.dp))
                }
                chips.margin.lastOrNull()?.let { m ->
                    val ratio = if (m.margin > 0) m.short.toDouble() / m.margin * 100 else 0.0
                    Text("融資餘額 ${m.margin} 張（5 日 ${fmtSigned(chips.marginChange(5))}、20 日 ${fmtSigned(chips.marginChange(20))}），融券 ${m.short} 張，券資比 ${String.format(Locale.US, "%.1f", ratio)}%")
                }
                if (chips.foreignRatio.isNotEmpty()) {
                    val last = chips.foreignRatio.last().second
                    val prev = chips.foreignRatio[maxOf(0, chips.foreignRatio.size - 21)].second
                    Text("外資持股比例 ${String.format(Locale.US, "%.2f", last)}%（20 日 ${String.format(Locale.US, "%+.2f", last - prev)}）")
                }
                extra?.let { x ->
                    x.sbl.lastOrNull()?.let { s ->
                        Text("借券賣出餘額 ${s.balance} 張（20 日 ${fmtSigned(x.sblChange20)}），今日借券賣出 ${s.sell} 張、還券 ${s.ret} 張",
                            color = changeColor(-(x.sblChange20 ?: 0L).toDouble()))
                    }
                    x.lend.lastOrNull()?.let { l ->
                        Text("借券成交 ${l.volume} 張（${l.date}）" + (l.avgFee?.let { "，平均費率 ${String.format(Locale.US, "%.2f", it)}%" } ?: ""),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (x.holders.isNotEmpty()) {
                        val h = x.holders.last()
                        val prevH = x.holders.getOrNull(x.holders.size - 2)
                        Text("千張大戶 ${String.format(Locale.US, "%.2f", h.p1000)}%" +
                            (prevH?.let { " （週變化 ${String.format(Locale.US, "%+.2f", h.p1000 - it.p1000)}）" } ?: "") +
                            "，400 張以上 ${String.format(Locale.US, "%.2f", h.p400)}%，股東 ${h.holders} 人（${h.date}）")
                        if (x.holders.size < 4) Text("集保官方只提供最新一週，App 每週累積一筆，歷史會越來越多。", style = MaterialTheme.typography.bodySmall)
                    }
                    Text("分點進出需要 FinMind 付費方案，目前沒有。", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun Bars(values: List<Double>, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        if (values.isEmpty()) return@Canvas
        val m = values.maxOf { kotlin.math.abs(it) }.takeIf { it > 0 } ?: 1.0
        val step = size.width / values.size
        val mid = size.height / 2
        values.forEachIndexed { i, v ->
            val h = (kotlin.math.abs(v) / m * mid).toFloat()
            val top = if (v >= 0) mid - h else mid
            drawRect(if (v >= 0) UpColor else DownColor, Offset(step * i + step * 0.15f, top), Size(step * 0.7f, h.coerceAtLeast(1f)))
        }
    }
}

@Composable
fun FundamentalsCard(f: Fundamentals?, error: String?) {
    SectionCard("📊 財報分析與獲利預估") {
        when {
            f == null && error != null -> Text(error, color = MaterialTheme.colorScheme.error)
            f == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            else -> {
                f.valuation?.let { v ->
                    Text("本益比 ${fmtPrice(v.per)}　淨值比 ${fmtPrice(v.pbr)}　殖利率 ${fmtPrice(v.yieldPct)}%")
                    val roe = if (v.per != null && v.pbr != null && v.per > 0) v.pbr / v.per * 100 else null
                    Text("近四季 EPS ${fmtPrice(f.eps4q)}　推算 ROE ${fmtPrice(roe)}%", style = MaterialTheme.typography.bodyMedium)
                }
                if (f.quarters.isNotEmpty()) {
                    Text("近 ${f.quarters.size} 季 EPS", style = MaterialTheme.typography.labelMedium)
                    Bars(f.quarters.map { it.eps ?: 0.0 }, Modifier.fillMaxWidth().height(60.dp))
                    f.quarters.asReversed().take(4).forEach { q ->
                        Text("${q.label}：EPS ${fmtPrice(q.eps)}，毛利率 ${fmtPrice(q.grossMargin)}%，營益率 ${fmtPrice(q.opMargin)}%",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (f.months.isNotEmpty()) {
                    Text("近 6 個月營收", style = MaterialTheme.typography.labelMedium)
                    f.months.takeLast(6).asReversed().forEach { m ->
                        Text("${m.year}/${m.month}：${fmtMoney(m.revenue)}，年增 ${fmtPct(m.yoy)}", style = MaterialTheme.typography.bodySmall,
                            color = changeColor(m.yoy))
                    }
                }
                f.estimate?.let { e ->
                    Text("規則推算（不是實際獲利）", fontWeight = FontWeight.SemiBold)
                    Text("下一季 EPS ${fmtPrice(e.nextQLow)}～${fmtPrice(e.nextQHigh)}；${e.year} 全年 ${fmtPrice(e.yearLow)}～${fmtPrice(e.yearHigh)}；預估本益比 ${fmtPrice(e.forwardPe)}")
                    Text("用最近 3 個月營收 × 近 4 季每元營收 EPS 推算，會受景氣、匯率、一次性損益影響。", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
fun EtfCard() {
    SectionCard("ETF 說明") {
        Text("ETF 是一籃子股票，沒有單一公司財報。可以留意：追蹤的指數與成分股、內扣費用、折溢價、配息頻率。")
        Text("ETF 本身已分散，適合用定期定額長期持續買進，不必刻意等低點。", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun AskAiCard(s: StockSnapshot) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var history by remember(s.stock.code) { mutableStateOf(Advisor.history(ctx, s.stock.code)) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val suggestions = if (s.stock.code.startsWith("00"))
        listOf("適合定期定額嗎？", "主要成分股是哪些？", "內扣費用高嗎？", "配息狀況如何？")
    else listOf("現在可以加碼嗎？", "停損該設多少？", "最近為什麼漲跌？", "本益比這樣算貴嗎？")

    fun send(q: String) {
        if (q.isBlank() || busy) return
        busy = true; error = null
        history = history + ChatMsg(true, q)
        input = ""
        scope.launch {
            try {
                Advisor.askAbout(ctx, s, q)
                history = Advisor.history(ctx, s.stock.code)
            } catch (e: Exception) {
                error = e.message
            }
            busy = false
        }
    }

    SectionCard("💬 問 AI") {
        history.takeLast(10).forEach { m ->
            Text(
                (if (m.fromUser) "你：" else "AI：") + m.text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (m.fromUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            suggestions.take(2).forEach { q -> OutlinedButton(onClick = { send(q) }, enabled = !busy) { Text(q, style = MaterialTheme.typography.labelSmall) } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            suggestions.drop(2).forEach { q -> OutlinedButton(onClick = { send(q) }, enabled = !busy) { Text(q, style = MaterialTheme.typography.labelSmall) } }
        }
        OutlinedTextField(input, { input = it }, label = { Text("輸入問題") }, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { send(input) }, enabled = !busy && input.isNotBlank()) { Text("發問") }
            TextButton(onClick = { Advisor.clearHistory(ctx, s.stock.code); history = emptyList() }) { Text("清除") }
        }
        Text("每問一次算一次 AI 用量。", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun StatementsCard(rows: List<io.github.oneshoya.twstockwatch.data.StatementRow>?) {
    SectionCard("🏦 資產負債與現金流") {
        when {
            rows == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            rows.isEmpty() -> Text("沒有抓到資產負債表與現金流量表。")
            else -> {
                fun yi(v: Double?) = if (v == null) "—" else String.format(Locale.US, "%.1f", v / 1e8)
                fun p(v: Double?) = if (v == null) "—" else String.format(Locale.US, "%.0f%%", v)
                Text("單位：億元；現金流為單季", style = MaterialTheme.typography.bodySmall)
                Row { listOf("季度", "負債比", "流動比", "營業現金流", "自由現金流").forEach { Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium) } }
                rows.takeLast(6).forEach { r ->
                    Row {
                        Text(r.label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Text(p(r.debtRatio), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Text(p(r.currentRatio), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Text(yi(r.ocf), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = changeColor(r.ocf))
                        Text(yi(r.fcf), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = changeColor(r.fcf))
                    }
                }
                rows.lastOrNull()?.let { r ->
                    Text("最新一季存貨 ${yi(r.inventory)} 億、應收帳款 ${yi(r.receivable)} 億、權益 ${yi(r.equity)} 億", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
