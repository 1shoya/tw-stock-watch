package io.github.oneshoya.twstockwatch.data

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.DayOfWeek

val TAIPEI: ZoneId = ZoneId.of("Asia/Taipei")

enum class Market(val misPrefix: String, val label: String) {
    TSE("tse", "上市"),
    OTC("otc", "上櫃"),
}

data class StockInfo(val code: String, val name: String, val market: Market)

data class Quote(
    val code: String,
    val name: String,
    val last: Double?,
    val prevClose: Double?,
    val open: Double?,
    val high: Double?,
    val low: Double?,
    val volumeLots: Long?,
    val time: String?,
    /** true 代表還沒有成交價，last 用的是最佳買價 */
    val lastIsBid: Boolean = false,
) {
    val change: Double? get() = if (last != null && prevClose != null) last - prevClose else null
    val changePct: Double?
        get() = if (last != null && prevClose != null && prevClose != 0.0) (last - prevClose) / prevClose * 100 else null
}

data class Candle(
    val date: LocalDate,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    /** 成交量（張） */
    val volumeLots: Long,
)

/** 台股一般盤中時段：週一到週五 09:00–13:30（未處理國定假日） */
fun isMarketOpen(now: ZonedDateTime = ZonedDateTime.now(TAIPEI)): Boolean {
    if (now.dayOfWeek == DayOfWeek.SATURDAY || now.dayOfWeek == DayOfWeek.SUNDAY) return false
    val t = now.toLocalTime()
    return !t.isBefore(LocalTime.of(9, 0)) && !t.isAfter(LocalTime.of(13, 35))
}

fun sma(values: List<Double>, n: Int): List<Double?> {
    val out = ArrayList<Double?>(values.size)
    var sum = 0.0
    for (i in values.indices) {
        sum += values[i]
        if (i >= n) sum -= values[i - n]
        out.add(if (i >= n - 1) sum / n else null)
    }
    return out
}
