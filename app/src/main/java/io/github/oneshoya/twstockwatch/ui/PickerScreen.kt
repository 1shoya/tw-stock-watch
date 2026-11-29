@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package io.github.oneshoya.twstockwatch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import io.github.oneshoya.twstockwatch.data.HORIZONS
import io.github.oneshoya.twstockwatch.data.Market
import io.github.oneshoya.twstockwatch.data.SECTOR_GROUPS
import io.github.oneshoya.twstockwatch.data.Screener
import io.github.oneshoya.twstockwatch.data.StockInfo
import io.github.oneshoya.twstockwatch.data.StockRepository
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
fun PickerScreen(repo: StockRepository, stocks: List<StockInfo>, onOpen: (StockInfo) -> Unit, onAddWatch: (StockInfo) -> Unit, onSwitch: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var group by remember { mutableStateOf("全部產業") }
    var horizon by remember { mutableStateOf("mid") }
    var count by remember { mutableIntStateOf(5) }
    var result by remember(group, horizon) { mutableStateOf<JSONObject?>(Screener.last(ctx, group, horizon)) }
    var progress by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val byCode = remember(stocks) { stocks.associateBy { it.code } }

    Scaffold(topBar = { TopAppBar(title = { Text("AI 選股") }, actions = { androidx.compose.material3.TextButton(onClick = onSwitch) { Text("型態雷達 →") } }) }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("類股", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SECTOR_GROUPS.keys.forEach { g -> FilterChip(selected = g == group, onClick = { group = g }, label = { Text(g) }) }
            }
            Text("期間", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HORIZONS.forEach { (k, label) -> FilterChip(selected = k == horizon, onClick = { horizon = k }, label = { Text(label) }) }
            }
            Text(
                when (horizon) {
                    "long" -> "長期：ROE、合理本益比、殖利率、累計營收成長；前段班再讀近幾季 EPS 與毛利率，虧損大幅扣分。"
                    "mid" -> "中期：月營收與累計營收年增、獲利能力、本益比；前段班再看 K 線，季線之下扣分。"
                    else -> "短期：成交值、當日強弱、營收；前段班再看均線、KD、MACD、量能與近期消息。"
                },
                style = MaterialTheme.typography.bodySmall,
            )
            Text("檔數", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(3, 5, 8).forEach { n -> FilterChip(selected = n == count, onClick = { count = n }, label = { Text("$n 檔") }) }
            }
            Button(enabled = progress == null, onClick = {
                error = null
                scope.launch {
                    try {
                        result = Screener.run(ctx, repo, group, horizon, count) { progress = it }
                    } catch (e: Exception) { error = e.message ?: e.javaClass.simpleName }
                    progress = null
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("開始 AI 選股") }
            progress?.let { Text(it); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Text("第一次要下載全市場資料，長期選股還會逐檔讀財報，約需 1～3 分鐘。選股是研究參考，不保證獲利。",
                style = MaterialTheme.typography.bodySmall)

            result?.let { r ->
                Text(r.optString("summary"), fontWeight = FontWeight.SemiBold)
                Text("產生時間 ${r.optString("time")}", style = MaterialTheme.typography.bodySmall)
                val picks = r.optJSONArray("picks")
                if (picks != null) for (i in 0 until picks.length()) {
                    val p = picks.getJSONObject(i)
                    val code = p.optString("code")
                    val s = byCode[code] ?: StockInfo(code, p.optString("name", code), Market.TSE)
                    SectionCard("${s.name} $code · ${p.optString("role")}") {
                        Text("理由：" + p.optString("reason"))
                        Text("風險：" + p.optString("risk"), color = DownColor)
                        Text("進場條件：" + p.optString("entry"))
                        Text(p.optString("data"), style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onOpen(s) }) { Text("K線分析") }
                            OutlinedButton(onClick = { onAddWatch(s) }) { Text("＋自選") }
                        }
                    }
                }
            }
        }
    }
}
