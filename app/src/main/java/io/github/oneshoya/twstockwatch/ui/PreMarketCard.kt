package io.github.oneshoya.twstockwatch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.oneshoya.twstockwatch.data.PreMarket
import io.github.oneshoya.twstockwatch.data.StockRepository
import kotlinx.coroutines.launch
import org.json.JSONObject

private fun leanColor(score: Int) = when { score > 0 -> UpColor; score < 0 -> DownColor; else -> FlatColor }

/** 情報頁上方的「盤前四步」：美股、VIX、試撮、台指期夜盤 */
@Composable
fun PreMarketCard(repo: StockRepository) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<JSONObject?>(PreMarket.last(ctx)) }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf(false) }

    fun refresh() {
        if (busy != null) return
        busy = "整理中…"; error = null
        scope.launch {
            try {
                report = PreMarket.build(ctx, repo) { busy = it }
                open = true
            } catch (e: Exception) {
                error = "更新失敗：" + (e.message ?: e.javaClass.simpleName)
            }
            busy = null
        }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("☀️ 盤前四步", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(enabled = busy == null, onClick = { refresh() }) { Text(if (report == null) "產生" else "更新") }
            }
            val r = report
            if (r == null) {
                Text("開盤前看美股、VIX、試撮漲跌家數、台指期夜盤，判斷今天偏多還是偏空。平日 08:46 會自動推播，也可以按「產生」。",
                    style = MaterialTheme.typography.bodySmall)
            } else {
                val overall = r.optString("overall")
                val color = leanColor(when (overall) { "偏多" -> 1; "偏空" -> -1; else -> 0 })
                Text(
                    r.optString("headline"), color = color, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { open = !open },
                )
                Text("${r.optString("time")} 更新 · 點一下${if (open) "收起" else "看四步明細"}", style = MaterialTheme.typography.labelSmall)
                if (open) {
                    val steps = r.optJSONArray("steps")
                    if (steps != null) for (i in 0 until steps.length()) {
                        val s = steps.getJSONObject(i)
                        Column(Modifier.padding(top = 4.dp)) {
                            Row {
                                Text(s.optString("title"), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                Text(s.optString("verdict"), color = leanColor(s.optInt("score")), fontWeight = FontWeight.Bold)
                            }
                            val lines = s.optJSONArray("lines")
                            if (lines != null) for (k in 0 until lines.length()) Text(lines.optString(k), style = MaterialTheme.typography.bodySmall)
                            Text(s.optString("rule"), style = MaterialTheme.typography.labelSmall, color = FlatColor)
                        }
                    }
                    Text("這四步只看當天大方向與波動，不會告訴你買哪一檔；只整理公開資訊，不構成投資建議。",
                        style = MaterialTheme.typography.labelSmall, color = FlatColor)
                }
            }
            busy?.let { Text(it, style = MaterialTheme.typography.bodySmall); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
