package io.github.oneshoya.twstockwatch.data

import android.content.Context

object Watchlist {
    private const val PREFS = "app"
    private const val KEY = "watchlist"
    private const val DEFAULT = "2330,0050"

    fun load(ctx: Context): List<String> =
        (ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, DEFAULT) ?: DEFAULT)
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun save(ctx: Context, codes: List<String>) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, codes.distinct().joinToString(",")).apply()
    }
}
