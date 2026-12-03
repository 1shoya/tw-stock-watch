package io.github.oneshoya.twstockwatch

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import io.github.oneshoya.twstockwatch.data.Background
import io.github.oneshoya.twstockwatch.data.Market
import io.github.oneshoya.twstockwatch.data.Notifier
import io.github.oneshoya.twstockwatch.data.Prefs
import io.github.oneshoya.twstockwatch.data.StockInfo
import io.github.oneshoya.twstockwatch.data.StockRepository
import io.github.oneshoya.twstockwatch.data.Watchlist
import io.github.oneshoya.twstockwatch.ui.AppTheme
import io.github.oneshoya.twstockwatch.ui.BriefScreen
import io.github.oneshoya.twstockwatch.ui.DetailScreen
import io.github.oneshoya.twstockwatch.ui.HoldingsScreen
import io.github.oneshoya.twstockwatch.ui.NewsScreen
import io.github.oneshoya.twstockwatch.ui.SearchScreen
import io.github.oneshoya.twstockwatch.ui.SettingsScreen
import io.github.oneshoya.twstockwatch.ui.WatchlistScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repo = StockRepository(applicationContext)
        Notifier.ensureChannels(this)
        Background.schedule(applicationContext)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContent {
            AppTheme { App(repo) }
        }
    }
}

enum class Tab(val label: String, val emoji: String) {
    NEWS("情報", "📰"), WATCH("自選股", "⭐"), HOLD("持股", "💼"), PICK("選股", "🎯"), PLAY("怎麼玩", "🧭"), SETTINGS("設定", "⚙️"),
}

sealed interface Overlay {
    data object Search : Overlay
    data object Brief : Overlay
    data class Detail(val stock: StockInfo) : Overlay
    data class Research(val stock: StockInfo?, val back: Overlay?) : Overlay
}

@Composable
fun App(repo: StockRepository) {
    val ctx = LocalContext.current
    var tab by remember { mutableStateOf(Tab.WATCH) }
    var overlay by remember { mutableStateOf<Overlay?>(null) }
    var stocks by remember { mutableStateOf<List<StockInfo>>(emptyList()) }
    var listError by remember { mutableStateOf<String?>(null) }
    var listReload by remember { mutableIntStateOf(0) }
    var codes by remember { mutableStateOf(Watchlist.load(ctx)) }
    var simple by remember { mutableStateOf(Prefs.simpleMode(ctx)) }
    var playCode by remember { mutableStateOf<String?>(null) }
    var playNextDay by remember { mutableStateOf(false) }

    LaunchedEffect(listReload) {
        listError = null
        try {
            stocks = repo.stockList(force = listReload > 0)
        } catch (e: Exception) {
            listError = "無法載入股票清單：" + (e.message ?: e.javaClass.simpleName)
        }
    }

    val byCode = remember(stocks) { stocks.associateBy { it.code } }
    val watch = remember(codes, byCode) { codes.map { byCode[it] ?: StockInfo(it, it, Market.TSE) } }
    fun resolve(code: String) = byCode[code] ?: StockInfo(code, code, Market.TSE)
    fun setCodes(new: List<String>) { codes = new.distinct(); Watchlist.save(ctx, codes) }
    fun setSimple(v: Boolean) { simple = v; Prefs.setBool(ctx, "simple_mode", v); if (v && tab == Tab.PICK) tab = Tab.WATCH }
    val openStock: (StockInfo) -> Unit = { overlay = Overlay.Detail(it) }

    BackHandler(enabled = overlay != null || tab != Tab.WATCH) {
        if (overlay != null) overlay = null else tab = Tab.WATCH
    }

    when (val o = overlay) {
        Overlay.Search -> SearchScreen(
            stocks = stocks, error = listError, watchCodes = codes.toSet(),
            onRetry = { listReload++ }, onAdd = { setCodes(codes + it.code) }, onOpen = openStock,
            onBack = { overlay = null },
        )
        Overlay.Brief -> BriefScreen(repo, watch) { overlay = null }
        is Overlay.Detail -> DetailScreen(
            repo = repo, stock = byCode[o.stock.code] ?: o.stock, inWatchlist = o.stock.code in codes,
            simple = simple, onSimpleChange = { setSimple(it) },
            onToggleWatch = { if (o.stock.code in codes) setCodes(codes - o.stock.code) else setCodes(codes + o.stock.code) },
            onBack = { overlay = null },
            onResearch = { overlay = Overlay.Research(byCode[o.stock.code] ?: o.stock, o) },
            onPlaybook = { playCode = o.stock.code; playNextDay = false; tab = Tab.PLAY; overlay = null },
            onNextDay = { playCode = o.stock.code; playNextDay = true; tab = Tab.PLAY; overlay = null },
        )
        is Overlay.Research -> io.github.oneshoya.twstockwatch.ui.ResearchScreen(repo, o.stock, stocks) { overlay = o.back }
        null -> Scaffold(
            bottomBar = {
                NavigationBar {
                    Tab.entries.filter { !(simple && it == Tab.PICK) }.forEach { t ->
                        NavigationBarItem(
                            selected = tab == t, onClick = { tab = t; if (t == Tab.PLAY) { playCode = null; playNextDay = false } },
                            icon = { Text(t.emoji) }, label = { Text(t.label) },
                        )
                    }
                }
            },
        ) { padding ->
            Box(Modifier.padding(bottom = padding.calculateBottomPadding()).fillMaxSize()) {
                when (tab) {
                    Tab.NEWS -> NewsScreen(repo, watch, onOpenStock = { openStock(resolve(it)) }, onOpenBrief = { overlay = Overlay.Brief })
                    Tab.WATCH -> WatchlistScreen(repo, watch, onOpen = openStock, onSearch = { overlay = Overlay.Search }, onSettings = { tab = Tab.SETTINGS })
                    Tab.HOLD -> HoldingsScreen(repo, stocks, simple, onOpen = openStock, onResearch = { overlay = Overlay.Research(null, null) })
                    Tab.PICK -> io.github.oneshoya.twstockwatch.ui.PickHub(repo, stocks, onOpen = openStock, onAddWatch = { setCodes(codes + it.code) })
                    Tab.PLAY -> io.github.oneshoya.twstockwatch.ui.PlaybookScreen(playCode, onOpen = openStock, initialNextDay = playNextDay)
                    Tab.SETTINGS -> SettingsScreen(simple, { setSimple(it) }) { io.github.oneshoya.twstockwatch.ui.BackgroundSettings(simple) }
                }
            }
        }
    }
}
