package io.github.oneshoya.twstockwatch

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.oneshoya.twstockwatch.data.Market
import io.github.oneshoya.twstockwatch.data.StockInfo
import io.github.oneshoya.twstockwatch.data.StockRepository
import io.github.oneshoya.twstockwatch.data.Watchlist
import io.github.oneshoya.twstockwatch.ui.AppTheme
import io.github.oneshoya.twstockwatch.ui.DetailScreen
import io.github.oneshoya.twstockwatch.ui.SearchScreen
import io.github.oneshoya.twstockwatch.ui.SettingsScreen
import io.github.oneshoya.twstockwatch.ui.WatchlistScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repo = StockRepository(applicationContext)
        setContent {
            AppTheme { App(repo) }
        }
    }
}

sealed interface Screen {
    data object Watch : Screen
    data object Search : Screen
    data object Settings : Screen
    data class Detail(val stock: StockInfo) : Screen
}

@Composable
fun App(repo: StockRepository) {
    val ctx = LocalContext.current
    var screen by remember { mutableStateOf<Screen>(Screen.Watch) }
    var stocks by remember { mutableStateOf<List<StockInfo>>(emptyList()) }
    var listError by remember { mutableStateOf<String?>(null) }
    var listReload by remember { mutableIntStateOf(0) }
    var codes by remember { mutableStateOf(Watchlist.load(ctx)) }

    LaunchedEffect(listReload) {
        listError = null
        try {
            stocks = repo.stockList(force = listReload > 0)
        } catch (e: Exception) {
            listError = "無法載入股票清單：" + (e.message ?: e.javaClass.simpleName)
        }
    }

    val byCode = remember(stocks) { stocks.associateBy { it.code } }
    val watch = remember(codes, byCode) {
        codes.map { byCode[it] ?: StockInfo(it, it, Market.TSE) }
    }

    fun setCodes(new: List<String>) {
        codes = new
        Watchlist.save(ctx, new)
    }

    BackHandler(enabled = screen != Screen.Watch) { screen = Screen.Watch }

    when (val s = screen) {
        Screen.Watch -> WatchlistScreen(
            repo = repo,
            watch = watch,
            onOpen = { screen = Screen.Detail(it) },
            onSearch = { screen = Screen.Search },
            onSettings = { screen = Screen.Settings },
        )
        Screen.Search -> SearchScreen(
            stocks = stocks,
            error = listError,
            watchCodes = codes.toSet(),
            onRetry = { listReload++ },
            onAdd = { setCodes(codes + it.code) },
            onOpen = { screen = Screen.Detail(it) },
            onBack = { screen = Screen.Watch },
        )
        Screen.Settings -> SettingsScreen(onBack = { screen = Screen.Watch })
        is Screen.Detail -> DetailScreen(
            repo = repo,
            stock = byCode[s.stock.code] ?: s.stock,
            inWatchlist = s.stock.code in codes,
            onToggleWatch = {
                if (s.stock.code in codes) setCodes(codes - s.stock.code) else setCodes(codes + s.stock.code)
            },
            onBack = { screen = Screen.Watch },
        )
    }
}
