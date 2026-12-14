package io.github.oneshoya.twstockwatch.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.oneshoya.twstockwatch.data.Light
import io.github.oneshoya.twstockwatch.data.MtfSummary
import io.github.oneshoya.twstockwatch.data.TfSignal

private val NeutralColor = Color(0xFFF9A825)

/** 台股慣例紅多綠空 */
fun lightColor(l: Light): Color = when (l) {
    Light.BULL -> UpColor
    Light.BEAR -> DownColor
    Light.NEUTRAL -> NeutralColor
    Light.NONE -> FlatColor.copy(alpha = 0.4f)
}

@Composable
fun MtfCard(
    signals: List<TfSignal>,
    summary: MtfSummary,
    updated: String?,
    loading: Boolean,
    simple: Boolean,
    onRefresh: () -> Unit,
) {
    var expanded by remember { mutableStateOf<String?>(null) }
    SectionCard("🚦 多時區均線燈號") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Dot(lightColor(summary.light), 14)
            Text(summary.headline, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
        Text(summary.detail, style = MaterialTheme.typography.bodySmall)

        // 五顆燈一排，一眼看完
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            signals.forEach { s ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clickable { expanded = if (expanded == s.tf.name) null else s.tf.name }.padding(4.dp),
                ) {
                    Dot(lightColor(s.light), 22)
                    Text(s.tf.label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    Text(s.tf.horizon, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(s.light.label, style = MaterialTheme.typography.labelSmall, color = lightColor(s.light))
                }
            }
        }

        // 各時區明細：簡易模式只列有交叉事件的，點燈可展開
        signals.forEach { s ->
            val show = !simple || expanded == s.tf.name || (s.events.isNotEmpty() && s.light != Light.NONE)
            if (show) TfRow(s, full = !simple || expanded == s.tf.name)
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                (if (loading) "更新中…" else updated?.let { "分 K 更新 $it" } ?: "") + "　紅＝偏多、黃＝盤整、綠＝偏空",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRefresh, enabled = !loading) { Text("重新整理") }
        }
        if (!simple) Text(
            "每個時區各自計分（-4～+4）：價在 MA20 上下、MA5 在 MA20 上下、MA20 上彎或下彎、均線多空排列；≥2 偏多、≤-2 偏空。" +
                "交叉只列最近 3 根內發生的。5 分／60 分／月 K 來自 Yahoo Finance（月 K 失敗時改用 FinMind），日／週 K 來自 FinMind 日線，盤中用即時價補上最新一根。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TfRow(s: TfSignal, full: Boolean) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Dot(lightColor(s.light), 10)
            Text("${s.tf.label}（${s.tf.horizon}）", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(92.dp))
            Text(
                if (s.light == Light.NONE) s.error ?: "資料不足" else "${s.light.label}　分數 ${if (s.score > 0) "+" else ""}${s.score}",
                style = MaterialTheme.typography.bodySmall,
                color = if (s.light == Light.NONE) MaterialTheme.colorScheme.error else lightColor(s.light),
            )
        }
        s.events.forEach { Text("　⚡ $it", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold) }
        if (full && s.light != Light.NONE) {
            if (s.states.isNotEmpty()) Text("　" + s.states.joinToString("、"), style = MaterialTheme.typography.bodySmall)
            Text(
                "　收 ${fmtPrice(s.close)}｜MA5 ${fmtPrice(s.ma5)}｜MA10 ${fmtPrice(s.ma10)}｜MA20 ${fmtPrice(s.ma20)}｜MA60 ${fmtPrice(s.ma60)}" +
                    (s.asOf?.let { "｜$it" } ?: ""),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Dot(color: Color, sizeDp: Int) {
    Box(Modifier.size(sizeDp.dp).background(color, CircleShape))
}
