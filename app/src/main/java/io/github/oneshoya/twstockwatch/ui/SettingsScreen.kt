@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.oneshoya.twstockwatch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import io.github.oneshoya.twstockwatch.BuildConfigInfo
import io.github.oneshoya.twstockwatch.data.AI_BASE_SYSTEM
import io.github.oneshoya.twstockwatch.data.Ai
import io.github.oneshoya.twstockwatch.data.FinMind
import io.github.oneshoya.twstockwatch.data.News
import io.github.oneshoya.twstockwatch.data.Prefs
import io.github.oneshoya.twstockwatch.data.SecureStore
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(simple: Boolean, onSimpleChange: (Boolean) -> Unit, extra: @Composable () -> Unit = {}) {
    val ctx = LocalContext.current
    Scaffold(topBar = { TopAppBar(title = { Text("設定") }) }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard("顯示模式") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = simple, onClick = { onSimpleChange(true) }, label = { Text("簡易（新手建議）") })
                    FilterChip(selected = !simple, onClick = { onSimpleChange(false) }, label = { Text("完整") })
                }
                Text("簡易模式只留最重要的資訊，並隱藏 AI 選股分頁。", style = MaterialTheme.typography.bodySmall)
            }
            AiUsageCard()
            AiSettingsCard()
            if (!simple) DataSourceCard()
            extra()
            SectionCard("關於") {
                Text("台股觀測站 ${BuildConfigInfo.versionName(ctx)}，原創開源程式。不使用廣告或追蹤 SDK，資料只存在手機裡。")
                Text("AI 分析時，相關資料會送到你自己設定的 AI 供應商（Google 或 Anthropic）。", style = MaterialTheme.typography.bodySmall)
                Text("本 App 只整理公開資訊，不構成投資建議。", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun AiUsageCard() {
    val ctx = LocalContext.current
    SectionCard("📊 AI 用量") {
        Text("今天已用 ${Prefs.aiCallsToday(ctx)} 次，額度不足（429）${Prefs.ai429Today(ctx)} 次")
        val limit = Prefs.int(ctx, "ai_daily_limit", 0)
        Text("每日上限：" + if (limit == 0) "不限" else "$limit 次", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun AiSettingsCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var provider by remember { mutableStateOf(Prefs.aiProvider(ctx)) }
    var keyInput by remember { mutableStateOf("") }
    var model by remember { mutableStateOf(Prefs.aiModel(ctx)) }
    var hasKey by remember { mutableStateOf(Ai.isConfigured(ctx)) }
    var saveQuota by remember { mutableStateOf(Prefs.bool(ctx, "save_quota", true)) }
    var limit by remember { mutableStateOf(Prefs.int(ctx, "ai_daily_limit", 0)) }
    var msg by remember { mutableStateOf<String?>(null) }
    val keyName = if (provider == "claude") SecureStore.CLAUDE_KEY else SecureStore.GEMINI_KEY

    SectionCard("① AI 設定") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = provider == "gemini", onClick = {
                provider = "gemini"; Prefs.setStr(ctx, "ai_provider", "gemini"); hasKey = Ai.isConfigured(ctx)
            }, label = { Text("Google Gemini") })
            FilterChip(selected = provider == "claude", onClick = {
                provider = "claude"; Prefs.setStr(ctx, "ai_provider", "claude"); hasKey = Ai.isConfigured(ctx)
            }, label = { Text("Anthropic Claude") })
        }
        Text(
            if (provider == "gemini") "到 aistudio.google.com 免費申請 API 金鑰。" else "到 console.anthropic.com 申請 API 金鑰（依用量付費）。",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(if (hasKey) "金鑰狀態：已用 Android Keystore 加密保存" else "金鑰狀態：未設定", color = MaterialTheme.colorScheme.primary)
        OutlinedTextField(
            keyInput, { keyInput = it }, label = { Text(if (hasKey) "貼上新金鑰以取代" else "API 金鑰") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            model, { model = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text("模型（留空用預設 ${if (provider == "claude") Ai.DEFAULT_CLAUDE_MODEL else Ai.DEFAULT_GEMINI_MODEL}）") },
        )
        if (provider == "gemini") {
            Text("額度常用完？免費的 Flash 每天次數很少，Flash-Lite 比較省、次數也較多（分析會稍微簡略）。也可以在各分析按「複製提示詞」貼到 Muse 問，完全不用 App 額度。",
                style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = model.isBlank() || model == Ai.DEFAULT_GEMINI_MODEL, onClick = { model = ""; Prefs.setStr(ctx, "ai_model", ""); msg = "已改用 Flash" }, label = { Text("Flash（預設）") })
                FilterChip(selected = model == Ai.LITE_GEMINI_MODEL, onClick = { model = Ai.LITE_GEMINI_MODEL; Prefs.setStr(ctx, "ai_model", model); msg = "已改用 Flash-Lite" }, label = { Text("Flash-Lite（省額度）") })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                if (keyInput.isNotBlank()) SecureStore.put(ctx, keyName, keyInput)
                keyInput = ""
                Prefs.setStr(ctx, "ai_model", model.trim())
                hasKey = Ai.isConfigured(ctx)
                msg = "已儲存"
            }) { Text("儲存") }
            OutlinedButton(onClick = {
                msg = "測試中…"
                scope.launch {
                    msg = try { "成功：" + Ai.ask(ctx, AI_BASE_SYSTEM, "用一句繁體中文打招呼，15 字內。") } catch (e: Exception) { e.message }
                }
            }, enabled = hasKey) { Text("測試 AI") }
            OutlinedButton(onClick = { SecureStore.put(ctx, keyName, ""); hasKey = false; msg = "已刪除金鑰" }, enabled = hasKey) { Text("刪除") }
        }
        msg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("省額度模式")
                Text("背景只把自選股、官方重訊、營收籌碼送 AI", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = saveQuota, onCheckedChange = { saveQuota = it; Prefs.setBool(ctx, "save_quota", it) })
        }
        Text("每日 AI 上限", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(20, 40, 80, 0).forEach { v ->
                FilterChip(selected = limit == v, onClick = { limit = v; Prefs.setInt(ctx, "ai_daily_limit", v) },
                    label = { Text(if (v == 0) "不限" else "$v") })
            }
        }
    }
}

@Composable
private fun DataSourceCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var hasToken by remember { mutableStateOf(SecureStore.has(ctx, SecureStore.FINMIND_TOKEN)) }
    var input by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var block by remember { mutableStateOf(Prefs.str(ctx, "news_block", News.DEFAULT_BLOCK)) }
    var twQuery by remember { mutableStateOf(Prefs.str(ctx, "tw_query", "台股 OR 上市櫃 OR 法說會")) }

    SectionCard("② 資料來源") {
        Text("FinMind token（選填）", style = MaterialTheme.typography.labelLarge)
        Text("籌碼、財報查詢次數不夠時，到 finmindtrade.com 免費註冊後貼上 token。加密保存，不會進備份。", style = MaterialTheme.typography.bodySmall)
        Text(if (hasToken) "目前狀態：已加密保存" else "目前狀態：未設定", color = MaterialTheme.colorScheme.primary)
        OutlinedTextField(input, { input = it }, label = { Text("FinMind token") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                if (input.isNotBlank()) { SecureStore.put(ctx, SecureStore.FINMIND_TOKEN, input); input = "" }
                hasToken = SecureStore.has(ctx, SecureStore.FINMIND_TOKEN); msg = "已儲存"
            }) { Text("儲存") }
            OutlinedButton(onClick = {
                scope.launch {
                    msg = try {
                        val u = FinMind(ctx).usage()
                        if (u == null) "沒有 token，免費查詢約每小時 300 次" else "已用 ${u.first} 次，上限 ${u.second} 次／小時"
                    } catch (e: Exception) { "查詢失敗：" + e.message }
                }
            }) { Text("查看剩餘額度") }
            OutlinedButton(onClick = { SecureStore.put(ctx, SecureStore.FINMIND_TOKEN, ""); hasToken = false }, enabled = hasToken) { Text("刪除") }
        }
        msg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Text("封鎖的新聞來源（逗號分隔）", style = MaterialTheme.typography.labelLarge)
        OutlinedTextField(block, { block = it }, modifier = Modifier.fillMaxWidth())
        Text("台灣新聞搜尋關鍵字", style = MaterialTheme.typography.labelLarge)
        OutlinedTextField(twQuery, { twQuery = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedButton(onClick = {
            Prefs.setStr(ctx, "news_block", block); Prefs.setStr(ctx, "tw_query", twQuery); msg = "已儲存新聞設定"
        }) { Text("儲存新聞設定") }
        OutlinedButton(onClick = { FinMind(ctx).clearCache(); msg = "已清除資料快取" }) { Text("清除資料快取") }
    }
}
