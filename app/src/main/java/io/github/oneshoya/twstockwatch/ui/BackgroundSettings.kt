package io.github.oneshoya.twstockwatch.ui

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.oneshoya.twstockwatch.data.Background
import io.github.oneshoya.twstockwatch.data.Backup
import io.github.oneshoya.twstockwatch.data.BuyScan
import io.github.oneshoya.twstockwatch.data.HORIZONS
import io.github.oneshoya.twstockwatch.data.Notifier
import io.github.oneshoya.twstockwatch.data.Prefs
import io.github.oneshoya.twstockwatch.data.PreMarket
import io.github.oneshoya.twstockwatch.data.StockRepository
import io.github.oneshoya.twstockwatch.data.TAIPEI
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
fun ToggleRow(title: String, sub: String? = null, key: String, def: Boolean, onChange: (Boolean) -> Unit = {}) {
    val ctx = LocalContext.current
    var v by remember { mutableStateOf(Prefs.bool(ctx, key, def)) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            sub?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        Switch(checked = v, onCheckedChange = { v = it; Prefs.setBool(ctx, key, it); onChange(it) })
    }
}

@Composable
fun ChoiceRow(label: String, key: String, def: Int, options: List<Pair<Int, String>>) {
    val ctx = LocalContext.current
    var v by remember { mutableStateOf(Prefs.int(ctx, key, def)) }
    Text(label, style = MaterialTheme.typography.labelLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (value, text) -> FilterChip(selected = v == value, onClick = { v = value; Prefs.setInt(ctx, key, value) }, label = { Text(text) }) }
    }
}

@Composable
fun BackgroundSettings(simple: Boolean) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf<String?>(null) }
    SectionCard("③ 背景與通知") {
        ToggleRow("背景自動更新", "定時抓情報、盤中查價與提醒", "bg_on", true) { Background.schedule(ctx) }
        ChoiceRow("情報更新頻率（深夜與週末自動放慢到約 90 分鐘）", "news_freq", 30, listOf(15 to "15 分", 30 to "30 分", 60 to "60 分"))
        ToggleRow("情報推播", "自選股相關與全市場「高」重要度", "notify_news", true)
        ToggleRow("每天早上自動產生 AI 簡報並推播", null, "auto_brief", true)
        ToggleRow("盤前四步推播", "平日 08:46 整理美股、VIX、試撮漲跌家數、台指期夜盤", "premarket_on", true) { PreMarket.arm(ctx) }
        ToggleRow("型態雷達通知", "每天收盤後檢查自選與持股：型態突破／跌破、帶量突破、量縮拉回", "radar_notify", true)
        OutlinedButton(onClick = {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }) { Text("開啟電池最佳化設定") }
        Text("提醒延遲或收不到時，把「漲起乃」設成不最佳化。vivo／小米等手機另需開啟自啟動、背景執行。", style = MaterialTheme.typography.bodySmall)
    }
    SectionCard("④ 買賣提醒") {
        ChoiceRow("持股異動門檻", "move_pct", 3, listOf(2 to "±2%", 3 to "±3%", 5 to "±5%", 7 to "±7%"))
        ToggleRow("用鬧鐘鈴聲", "關掉改用一般通知音", "alarm_sound", true)
        ToggleRow("語音播報", null, "voice", true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { scope.launch { Notifier.notify(ctx, 9100, "測試提醒：台積電 到達停利價", "這是測試通知", loud = true) } }) { Text("測試提醒聲音") }
            OutlinedButton(onClick = { Background.runPriceCheckNow(ctx); msg = "已排入檢查（盤中才會查價）" }) { Text("立刻檢查一次") }
        }
        Text("盤中約每 5 分鐘查一次價，不是逐筆即時；股票要在自選股或持股裡才會監控。", style = MaterialTheme.typography.bodySmall)
        if (!simple) {
            ToggleRow("每日 AI 買點掃描", "時間到自動選股，再逐檔評估適不適合買", "scan_on", false)
            var time by remember { mutableStateOf(Prefs.str(ctx, "scan_time", "12:45")) }
            Text("掃描時間", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                BuyScan.TIMES.forEach { t -> FilterChip(selected = t == time, onClick = { time = t; Prefs.setStr(ctx, "scan_time", t) }, label = { Text(t) }) }
            }
            var group by remember { mutableStateOf(Prefs.str(ctx, "scan_group", "全部產業")) }
            Text("類股：$group（點選切換）", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("全部產業", "電子全部", "半導體", "金融保險", "傳產").forEach { g ->
                    FilterChip(selected = g == group, onClick = { group = g; Prefs.setStr(ctx, "scan_group", g) }, label = { Text(g) })
                }
            }
            var hs by remember { mutableStateOf(Prefs.str(ctx, "scan_horizons", "mid").split(",").filter { it.isNotBlank() }.toSet()) }
            Text("期間（可多選）", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HORIZONS.forEach { (k, label) ->
                    FilterChip(selected = k in hs, onClick = {
                        hs = if (k in hs) hs - k else hs + k
                        Prefs.setStr(ctx, "scan_horizons", hs.joinToString(","))
                    }, label = { Text(label) })
                }
            }
            OutlinedButton(onClick = {
                msg = "掃描中，需要幾分鐘…"
                scope.launch {
                    msg = try { "完成，找到 ${BuyScan.runNow(ctx, StockRepository(ctx))} 檔達標" } catch (e: Exception) { "掃描失敗：" + e.message }
                }
            }) { Text("立刻掃描一次") }
        }
        msg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
    BackupCard()
}

@Composable
private fun BackupCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var pw by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            msg = try { Backup.export(ctx, uri, pw); "已匯出加密備份" } catch (e: Exception) { "匯出失敗：" + e.message }
            busy = false
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            msg = try { Backup.restore(ctx, uri, pw); Background.schedule(ctx); "已還原，請重新開啟 App。AI 金鑰與 FinMind token 需要重新輸入。" } catch (e: Exception) { "還原失敗：" + e.message }
            busy = false
        }
    }
    SectionCard("⑤ 備份與還原") {
        Text("備份一律加密，且永遠不含 AI 金鑰與 FinMind token。檔案存在你自己選的位置（例如 Google 雲端硬碟）。", style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(pw, { pw = it }, label = { Text("備份密碼（至少 6 個字）") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = pw.length >= 6 && !busy, onClick = { exportLauncher.launch("TwStockWatch-${LocalDate.now(TAIPEI)}.tswb") }) { Text("匯出備份") }
            OutlinedButton(enabled = pw.length >= 6 && !busy, onClick = { importLauncher.launch(arrayOf("*/*")) }) { Text("從備份還原") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        msg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Text("更新版本直接安裝新 APK 即可，資料會保留；只有換手機或重裝時才需要還原。", style = MaterialTheme.typography.bodySmall)
    }
}
