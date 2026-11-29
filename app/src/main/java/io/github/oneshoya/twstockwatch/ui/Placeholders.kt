package io.github.oneshoya.twstockwatch.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.oneshoya.twstockwatch.data.StockInfo
import io.github.oneshoya.twstockwatch.data.StockRepository

@Composable
fun HoldingsScreen(repo: StockRepository, stocks: List<StockInfo>, simple: Boolean, onOpen: (StockInfo) -> Unit) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { Text("持股頁下一版加入") }
}

@Composable
fun PickerScreen(repo: StockRepository, stocks: List<StockInfo>, onOpen: (StockInfo) -> Unit, onAddWatch: (StockInfo) -> Unit) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { Text("AI 選股下一版加入") }
}
