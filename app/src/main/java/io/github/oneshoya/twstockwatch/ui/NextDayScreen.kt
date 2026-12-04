@file:OptIn(ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package io.github.oneshoya.twstockwatch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import io.github.oneshoya.twstockwatch.data.Market
import io.github.oneshoya.twstockwatch.data.NdStock
import io.github.oneshoya.twstockwatch.data.NextDay
import io.github.oneshoya.twstockwatch.data.NextDayRepo
import io.github.oneshoya.twstockwatch.data.Prefs
import io.github.oneshoya.twstockwatch.data.StockInfo
import java.util.Locale

private fun pc(v: Double?) = if (v == null || v.isNaN()) "—" else String.format(Locale.US, "%.1f%%", v * 100)
private fun pts(v: Double) = String.format(Locale.US, "%+.1f 個百分點", v * 100)
private fun sp(v: Double) = String.format(Locale.US, "%+.2f%%", v * 100)
private fun cnt(n: Int) = if (n >= 10000) String.format(Locale.US, "%.1f 萬", n / 1e4) else String.format(Locale.US, "%,d", n)

/**
 * 明日勝率：依今天收盤的線形，查過去出現同樣訊號時隔天收盤漲／跌的比例。
 *  - 看漲／看空排行前 15 名
 *  - 搜尋任一檔看機率與關鍵訊號
 */
@Composable
fun NextDayPanel(initialCode: String?, onOpen: (StockInfo) -> Unit) {
    val ctx = LocalContext.current
    var nd by remember { mutableStateOf(NextDayRepo.cached(ctx)) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload) {
        loading = true; error = null
        try {
            nd = NextDayRepo.load(ctx, force = reload > 0)
        } catch (e: Exception) {
            error = "下載失敗：" + (e.message ?: e.javaClass.simpleName)
        }
        loading = false
    }
    var short by remember { mutableStateOf(Prefs.bool(ctx, "nd_short", false)) }
    var withLimit by remember { mutableStateOf(Prefs.bool(ctx, "nd_with_limit", false)) }
    var selected by remember { mutableStateOf(initialCode) }
    LaunchedEffect(initialCode) { if (initialCode != null) selected = initialCode }

    Disclaimer()
    val d = nd
    if (d == null) {
        Text(if (loading) "下載今天的資料中…" else (error ?: "尚無資料"), color = if (error != null) MaterialTheme.colorScheme.error else Color.Unspecified)
        if (!loading) OutlinedButton(onClick = { reload++ }) { Text("重試") }
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("依 ${d.date} 收盤線形，推估下一個交易日", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("更新於 ${d.generated}" + if (loading) "・更新中…" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = { reload++ }, enabled = !loading) { Text("重新整理") }
    }
    error?.let { Text("$it（先顯示上次的資料）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }

    SearchBox(d, selected) { selected = it }
    selected?.let { code ->
        val s = d.byCode[code]
        if (s == null) Text("$code 不在今天的資料裡（只含已發行 ≥ 5 萬張的上市櫃普通股，今天停牌或資料未更新的也不會有）。", color = MaterialTheme.colorScheme.error)
        else StockCard(d, s, short, onOpen, onClose = { selected = null })
    }

    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        SegmentedButton(selected = !short, onClick = { short = false; Prefs.setBool(ctx, "nd_short", false) }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("📈 看漲前 15") }
        SegmentedButton(selected = short, onClick = { short = true; Prefs.setBool(ctx, "nd_short", true) }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("📉 看空前 15") }
    }
    val base = if (short) d.baseDown else d.baseUp
    Text(
        (if (short) "隔天收盤「跌」的機率排行。" else "隔天收盤「漲」的機率排行。") +
            "對照：不看線形，隨便一檔隔天收${if (short) "跌" else "漲"}的歷史機率是 ${pc(base)}（其餘是平盤或反向）。只列近 20 日平均成交值 ≥ ${String.format(Locale.US, "%.1f", d.minTurnover)} 億的股票。",
        style = MaterialTheme.typography.bodySmall,
    )
    FilterChip(selected = withLimit, onClick = { withLimit = !withLimit; Prefs.setBool(ctx, "nd_with_limit", withLimit) },
        label = { Text(if (short) "含今天跌停的股票" else "含今天漲停的股票") })
    if (!withLimit) Text(if (short) "預設排除今天跌停：平盤以下不能放空、常借不到券，列出來也做不到。"
        else "預設排除今天漲停：漲停隔天收漲的機率確實很高，但盤後多半買不到、隔天又常開高，列出來沒辦法操作。",
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val list = (if (short) (if (withLimit) d.topShortAll else d.topShort) else (if (withLimit) d.topLongAll else d.topLong)).mapNotNull { d.byCode[it] }
    list.forEachIndexed { i, s -> RankRow(d, i + 1, s, short, base) { selected = s.code } }
    ValidationCard(d, short, withLimit)
    HourlyCard(d)
    Text(
        "方法：把 ${d.stocksN} 檔上市櫃（已發行 ≥ 5 萬張、仍上市櫃；已下市的沒有資料，結果偏樂觀）${d.start}～${d.end} 每天的線形，轉成 15 種訊號（均線位置與交叉、55 日新高新低、量能、漲跌幅、K 棒收盤位置、跳空、連漲連跌、RSI、KD、月線乖離、大盤、股價區間），" +
            "統計過去出現同樣訊號時隔天收盤漲／跌的比例，再用多項式邏輯斯迴歸把多個訊號合起來（等於把各訊號的條件機率加權合併，樣本少的組合不會被單獨放大）。" +
            "共 ${String.format(Locale.US, "%,d", d.n)} 筆、${String.format(Locale.US, "%,d", d.days)} 個交易日；模型 ${d.modelBuilt} 重估。「漲／跌」用還原權息收盤比較，除權息日不會被當成下跌。",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Disclaimer() {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Text(
            "⚠️ 這些是「過去出現同樣線形時，隔天漲跌的比例」，是歷史統計，不是預測，也不構成投資建議。技術線形對隔天漲跌的解釋力很弱，重大消息、除權息、處置股、大盤急變都會讓它失準。",
            Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun SearchBox(d: NextDay, selected: String?, onPick: (String) -> Unit) {
    var q by remember { mutableStateOf("") }
    OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("查任一檔：代號或名稱") })
    if (q.isNotBlank()) {
        val hits = remember(q, d) { d.stocks.filter { it.code.startsWith(q.trim()) || it.name.contains(q.trim()) }.take(8) }
        if (hits.isEmpty()) Text("找不到「$q」", color = MaterialTheme.colorScheme.error)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            hits.forEach { s -> FilterChip(selected = s.code == selected, onClick = { onPick(s.code); q = "" }, label = { Text("${s.name} ${s.code}") }) }
        }
    }
}

@Composable
private fun RankRow(d: NextDay, rank: Int, s: NdStock, short: Boolean, base: Double, onClick: () -> Unit) {
    val p = if (short) s.pDown else s.pUp
    val key = d.keySignals(s, short, 2).filter { if (short) it.third < 0 else it.third > 0 }
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$rank", Modifier.width(28.dp), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text("${s.name} ${s.code}", fontWeight = FontWeight.SemiBold)
                Text("收 ${fmtPrice(s.close)}  ${sp(s.change)}", style = MaterialTheme.typography.bodySmall, color = changeColor(s.change))
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(pc(p), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = if (short) DownColor else UpColor)
                Text("比平均 ${pts(p - base)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (key.isNotEmpty()) Text("關鍵：" + key.joinToString("、") { d.label(it.first, it.second) },
            Modifier.padding(start = 28.dp), style = MaterialTheme.typography.bodySmall)
        if (!short && s.signals.toMap()["ret"] == 1) Text("今天漲停，盤後可能買不到；隔天常開高，開盤才買的優勢會小很多",
            Modifier.padding(start = 28.dp), style = MaterialTheme.typography.labelSmall, color = Color(0xFFB26A00))
        if (short && s.signals.toMap()["ret"] == 4) Text("今天跌停，平盤以下不能放空且可能借不到券",
            Modifier.padding(start = 28.dp), style = MaterialTheme.typography.labelSmall, color = Color(0xFFB26A00))
    }
    HorizontalDivider()
}

@Composable
private fun StockCard(d: NextDay, s: NdStock, short: Boolean, onOpen: (StockInfo) -> Unit, onClose: () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${s.name}（${s.code}）", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("收起") }
            }
            Text("${d.date} 收 ${fmtPrice(s.close)}（${sp(s.change)}）・近 20 日均成交 ${String.format(Locale.US, "%.2f", s.turnover)} 億",
                style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Big("明天收漲", s.pUp, d.baseUp, UpColor, Modifier.weight(1f))
                Big("平盤", s.pFlat, d.baseFlat, FlatColor, Modifier.weight(1f))
                Big("明天收跌", s.pDown, d.baseDown, DownColor, Modifier.weight(1f))
            }
            val edge = s.pUp - s.pDown
            Text(
                when {
                    kotlin.math.abs(edge - (d.baseUp - d.baseDown)) < 0.03 -> "和平常差不多，線形沒有明顯偏多或偏空。"
                    edge > d.baseUp - d.baseDown -> "線形偏多：收漲機率比平常高 ${pts(s.pUp - d.baseUp)}。"
                    else -> "線形偏空：收跌機率比平常高 ${pts(s.pDown - d.baseDown)}。"
                },
                fontWeight = FontWeight.SemiBold,
            )
            Text("關鍵訊號（依影響大小，▲偏多 ▼偏空）", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            val all = s.weights.entries.filter { it.key != "px" }.sortedByDescending { kotlin.math.abs(it.value) }.take(5)
            val lv = s.signals.toMap()
            all.forEach { (k, w) ->
                val level = lv[k] ?: return@forEach
                val st = d.stat(k, level)
                Column {
                    Text((if (w > 0) "▲ " else "▼ ") + (d.features[k]?.name ?: k) + "：" + d.label(k, level),
                        fontWeight = FontWeight.SemiBold, color = if (w > 0) UpColor else DownColor)
                    st?.let {
                        Text("過去出現 ${cnt(it.n)} 次（${cnt(it.days)} 個交易日），隔天收漲 ${pc(it.up)}、收跌 ${pc(it.down)}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (all.isEmpty()) Text("今天沒有特別的訊號，機率接近平常。", style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()
            Text("過去「完全相同線形」對照", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(d.coreKeys.joinToString("、") { d.label(it, lv[it] ?: 0) }, style = MaterialTheme.typography.bodySmall)
            if (s.coreN >= d.minN) {
                Text("這 5 項同時出現過 ${cnt(s.coreN)} 次（${cnt(s.coreDays)} 個交易日）：隔天收漲 ${pc(s.coreUp)}、收跌 ${pc(s.coreDown)}", style = MaterialTheme.typography.bodyMedium)
            } else {
                Text("這個組合過去只出現 ${s.coreN} 次，少於 ${d.minN} 次，樣本不足不列出比例；上面的機率是用各訊號個別的大樣本合起來估的。",
                    style = MaterialTheme.typography.bodySmall, color = Color(0xFFB26A00))
            }
            if (s.hourly.isNotEmpty() && d.hourly != null) {
                HorizontalDivider()
                Text("60 分 K（最近 2 天）" + if (d.hourly.use) "：已計入上方機率" else "：僅供參考，未計入機率", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                s.hourly.forEach { (k, level) ->
                    val st = d.stat(k, level)
                    Text("・" + d.label(k, level) + (st?.let { "（近 3 年 ${cnt(it.n)} 次，隔天收漲 ${pc(it.up)}、收跌 ${pc(it.down)}）" } ?: ""),
                        style = MaterialTheme.typography.bodySmall)
                }
                s.pDaily?.takeIf { d.hourly.use }?.let { Text("只看日 K 時：收漲 ${pc(it[0])}、收跌 ${pc(it[2])}", style = MaterialTheme.typography.bodySmall) }
            }
            OutlinedButton(onClick = { onOpen(StockInfo(s.code, s.name, if (s.market == "tpex") Market.OTC else Market.TSE)) }) { Text("看 K 線") }
        }
    }
}

@Composable
private fun Big(label: String, p: Double, base: Double, color: Color, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(pc(p), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = color)
        Text("平常 ${pc(base)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ValidationCard(d: NextDay, short: Boolean, withLimit: Boolean) {
    val t = (if (short) (if (withLimit) d.valShortAll else d.valShort) else (if (withLimit) d.valLongAll else d.valLong)) ?: if (short) d.valShort else d.valLong
    val w = if (short) "跌" else "漲"
    SectionCard("這套方法準不準？（樣本外檢驗）") {
        Text("用 ${d.start.take(4)}～${d.split.take(4).toInt() - 1} 年的資料建模，拿模型沒看過的 ${d.split.take(4)} 年起 ${String.format(Locale.US, "%,d", d.valDays)} 個交易日來驗證：",
            style = MaterialTheme.typography.bodySmall)
        Text("・每天的看${if (short) "空" else "漲"}前 15 名，隔天真的收$w ${pc(t.hit)}；同一天全部股票平均 ${pc(t.base)}；最不看好的 15 名只有 ${pc(t.bottomHit)}",
            style = MaterialTheme.typography.bodyMedium)
        Text("・模型說的平均機率 ${pc(t.pred)}，實際 ${pc(t.hit)}" + if (kotlin.math.abs(t.pred - t.hit) > 0.03) "（有落差，機率數字請打折看）" else "（大致吻合）",
            style = MaterialTheme.typography.bodySmall)
        Text("・收盤對收盤平均${if (short) "（做空方向）" else ""} ${sp(t.r1)}；隔天平均開盤跳空 ${sp(t.gap1)}，若隔天開盤才${if (short) "空" else "買"}、收盤出場（扣手續費與當沖稅），平均 ${sp(t.ocNet)}、賺錢比例 ${pc(t.ocWin)}",
            style = MaterialTheme.typography.bodySmall)
        Text(
            "白話：前 15 名隔天收${w}的比例比平均高 ${pts(t.hit - t.base)}，方向上的統計優勢是真的，但不大，也不是每天都有效。" +
                if (t.ocNet <= 0) "而且要等隔天開盤才${if (short) "空" else "買"}的話，扣掉成本平均是${if (t.ocNet < -0.001) "虧" else "打平"}的，這份名單適合拿來「挑方向、排順序」，不是照著當沖就會賺。" else "",
            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun HourlyCard(d: NextDay) {
    val h = d.hourly ?: return
    SectionCard("60 分 K（最近 2 天）有沒有用？") {
        Text("60 分 K 免費資料只有 ${h.start}～${h.end}（約 3 年、${h.days} 個交易日），比日 K 短很多，所以另外驗證：", style = MaterialTheme.typography.bodySmall)
        Text("・看漲前 15 名隔天收漲：只看日 K ${pc(h.top15LongDaily)}，加 60 分 K ${pc(h.top15LongHourly)}", style = MaterialTheme.typography.bodySmall)
        Text("・看空前 15 名隔天收跌：只看日 K ${pc(h.top15ShortDaily)}，加 60 分 K ${pc(h.top15ShortHourly)}", style = MaterialTheme.typography.bodySmall)
        Text(if (h.use) "結論：樣本外有改善，排行榜已計入 60 分 K。" else "結論：樣本外沒有穩定改善，排行榜只用日 K，60 分 K 只在個股卡片當參考。",
            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}
