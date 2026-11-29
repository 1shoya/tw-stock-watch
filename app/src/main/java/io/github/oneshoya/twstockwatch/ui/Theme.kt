package io.github.oneshoya.twstockwatch.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** 台股慣例：紅漲綠跌 */
val UpColor = Color(0xFFE53935)
val DownColor = Color(0xFF2E7D32)
val FlatColor = Color(0xFF757575)

fun changeColor(change: Double?): Color = when {
    change == null -> FlatColor
    change > 0 -> UpColor
    change < 0 -> DownColor
    else -> FlatColor
}

private val Navy = Color(0xFF0F2A47)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val scheme = if (isSystemInDarkTheme()) {
        darkColorScheme(primary = Color(0xFF90CAF9))
    } else {
        lightColorScheme(primary = Navy)
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
