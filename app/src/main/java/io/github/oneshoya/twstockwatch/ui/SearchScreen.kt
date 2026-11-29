@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.oneshoya.twstockwatch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.oneshoya.twstockwatch.data.StockInfo

@Composable
fun SearchScreen(
    stocks: List<StockInfo>,
    error: String?,
    watchCodes: Set<String>,
    onRetry: () -> Unit,
    onAdd: (StockInfo) -> Unit,
    onOpen: (StockInfo) -> Unit,
    onBack: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val results = remember(query, stocks) {
        val q = query.trim()
        if (q.isEmpty()) emptyList()
        else stocks.filter { it.code.startsWith(q) || it.name.contains(q, ignoreCase = true) }
            .sortedBy { if (it.code == q) 0 else if (it.code.startsWith(q)) 1 else 2 }
            .take(60)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("搜尋股票") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("代號或名稱，例如 2330 或 台積電") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            )
            when {
                stocks.isEmpty() && error != null -> Column(Modifier.padding(16.dp)) {
                    Text(error, color = MaterialTheme.colorScheme.error)
                    Button(onClick = onRetry, modifier = Modifier.padding(top = 8.dp)) { Text("重試") }
                }
                stocks.isEmpty() -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(results, key = { it.code }) { s ->
                        val added = s.code in watchCodes
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpen(s) }.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(s.name, style = MaterialTheme.typography.titleMedium)
                                Text("${s.code} · ${s.market.label}", style = MaterialTheme.typography.bodySmall)
                            }
                            IconButton(onClick = { if (!added) onAdd(s) }, enabled = !added) {
                                if (added) Icon(Icons.Filled.Check, contentDescription = "已在自選")
                                else Icon(Icons.Filled.Add, contentDescription = "加入自選")
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
