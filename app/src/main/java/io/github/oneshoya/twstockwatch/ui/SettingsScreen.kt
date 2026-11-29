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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.oneshoya.twstockwatch.BuildConfigInfo
import io.github.oneshoya.twstockwatch.data.SecureStore

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var hasToken by remember { mutableStateOf(SecureStore.has(ctx, SecureStore.FINMIND_TOKEN)) }
    var input by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("設定") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("FinMind token（選填）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "不填也能用。K 線查詢次數不夠時，可到 finmindtrade.com 免費註冊並貼上 token。" +
                    "token 會用手機的 Android Keystore 加密保存，不會寫進任何備份，也不會顯示出來。",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(if (hasToken) "目前狀態：已加密保存" else "目前狀態：未設定", color = MaterialTheme.colorScheme.primary)
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text(if (hasToken) "輸入新的 token 以取代" else "貼上 token") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    if (input.isNotBlank()) {
                        SecureStore.put(ctx, SecureStore.FINMIND_TOKEN, input)
                        input = ""
                        hasToken = SecureStore.has(ctx, SecureStore.FINMIND_TOKEN)
                        msg = if (hasToken) "已加密保存" else "保存失敗"
                    }
                }) { Text("保存") }
                OutlinedButton(onClick = {
                    SecureStore.put(ctx, SecureStore.FINMIND_TOKEN, "")
                    hasToken = false
                    msg = "已刪除"
                }, enabled = hasToken) { Text("刪除") }
            }
            msg?.let { Text(it) }

            HorizontalDivider()
            Text("資料來源", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "• 股票清單：臺灣證券交易所 OpenAPI、證券櫃檯買賣中心 OpenAPI\n" +
                    "• 盤中報價：證交所基本市況報導（MIS）\n" +
                    "• 日 K 線：FinMind；上市股票備援用證交所個股日成交資訊\n" +
                    "App 不使用任何廣告或追蹤 SDK，除了上面這些網站，不會連到其他伺服器。",
                style = MaterialTheme.typography.bodyMedium,
            )
            HorizontalDivider()
            Text(
                "本 App 只整理公開資訊，不構成投資建議。報價可能延遲或有誤，交易前請以券商資料為準。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("版本 ${BuildConfigInfo.versionName(ctx)}", style = MaterialTheme.typography.bodySmall)
        }
    }
}
