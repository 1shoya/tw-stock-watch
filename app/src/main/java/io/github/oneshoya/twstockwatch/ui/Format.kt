package io.github.oneshoya.twstockwatch.ui

import java.util.Locale

fun fmtPrice(v: Double?): String = if (v == null) "—" else String.format(Locale.US, "%.2f", v)

fun fmtChange(v: Double?): String = when {
    v == null -> "—"
    v > 0 -> String.format(Locale.US, "▲%.2f", v)
    v < 0 -> String.format(Locale.US, "▼%.2f", -v)
    else -> "0.00"
}

fun fmtPct(v: Double?): String = when {
    v == null -> "—"
    else -> String.format(Locale.US, "%+.2f%%", v)
}

fun fmtLots(v: Long?): String = if (v == null) "—" else String.format(Locale.US, "%,d 張", v)

fun fmtMoney(v: Double?): String = when {
    v == null -> "—"
    kotlin.math.abs(v) >= 1e8 -> String.format(Locale.US, "%.2f 億", v / 1e8)
    kotlin.math.abs(v) >= 1e4 -> String.format(Locale.US, "%.1f 萬", v / 1e4)
    else -> String.format(Locale.US, "%.0f", v)
}

fun fmtSigned(v: Long?): String = if (v == null) "—" else String.format(Locale.US, "%+,d", v)
