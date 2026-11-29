package io.github.oneshoya.twstockwatch.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

val SELL_RULES = listOf("跌破停損價", "持股比重太高", "需要用錢", "定期再平衡", "買進理由不成立")

data class Holding(
    val code: String,
    val shares: Long,
    val cost: Double,
    val rules: List<String> = emptyList(),
    val reason: String = "",
    val stopLoss: Double? = null,
) {
    fun toJson(): JSONObject = JSONObject().put("code", code).put("shares", shares).put("cost", cost)
        .put("rules", JSONArray(rules)).put("reason", reason).put("stopLoss", stopLoss ?: JSONObject.NULL)

    companion object {
        fun from(o: JSONObject) = Holding(
            o.getString("code"), o.optLong("shares"), o.optDouble("cost", 0.0),
            o.optJSONArray("rules")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
            o.optString("reason"),
            if (o.isNull("stopLoss")) null else o.optDouble("stopLoss").takeIf { !it.isNaN() },
        )
    }
}

data class PriceAlert(
    val code: String,
    val takeProfit: Double?,
    val stopLoss: Double?,
    val useAi: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().put("code", code)
        .put("tp", takeProfit ?: JSONObject.NULL).put("sl", stopLoss ?: JSONObject.NULL).put("ai", useAi)

    companion object {
        fun from(o: JSONObject) = PriceAlert(
            o.getString("code"),
            if (o.isNull("tp")) null else o.optDouble("tp").takeIf { !it.isNaN() },
            if (o.isNull("sl")) null else o.optDouble("sl").takeIf { !it.isNaN() },
            o.optBoolean("ai"),
        )
    }
}

object Portfolio {
    private fun store(ctx: Context) = JsonStore(ctx, "portfolio")

    fun holdings(ctx: Context): List<Holding> {
        val a = store(ctx).arr("holdings")
        return (0 until a.length()).mapNotNull { runCatching { Holding.from(a.getJSONObject(it)) }.getOrNull() }
    }

    fun holding(ctx: Context, code: String) = holdings(ctx).firstOrNull { it.code == code }

    fun saveHolding(ctx: Context, h: Holding) {
        val list = holdings(ctx).filter { it.code != h.code } + h
        store(ctx).put("holdings", JSONArray(list.map { it.toJson() }))
        if (h.stopLoss != null) {
            val a = alert(ctx, h.code)
            saveAlert(ctx, PriceAlert(h.code, a?.takeProfit, h.stopLoss, a?.useAi ?: false))
        }
    }

    fun removeHolding(ctx: Context, code: String) {
        store(ctx).put("holdings", JSONArray(holdings(ctx).filter { it.code != code }.map { it.toJson() }))
    }

    fun alerts(ctx: Context): List<PriceAlert> {
        val a = store(ctx).arr("alerts")
        return (0 until a.length()).mapNotNull { runCatching { PriceAlert.from(a.getJSONObject(it)) }.getOrNull() }
    }

    fun alert(ctx: Context, code: String) = alerts(ctx).firstOrNull { it.code == code }

    fun saveAlert(ctx: Context, a: PriceAlert) {
        val list = alerts(ctx).filter { it.code != a.code } + a
        store(ctx).put("alerts", JSONArray(list.map { it.toJson() }))
    }
}
