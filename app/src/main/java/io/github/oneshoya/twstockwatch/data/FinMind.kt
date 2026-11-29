package io.github.oneshoya.twstockwatch.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.time.LocalDate

class FinMindException(message: String) : Exception(message)

/**
 * FinMind 開放資料（v4）。同一天、同一組參數只會真的查一次，其餘從快取讀，節省免費額度。
 */
class FinMind(private val ctx: Context) {
    private val dir = File(ctx.cacheDir, "finmind").apply { mkdirs() }

    suspend fun data(dataset: String, id: String?, start: LocalDate, end: LocalDate? = null): JSONArray {
        val today = LocalDate.now(TAIPEI).toString()
        val key = listOf(dataset, id ?: "all", start.toString(), end?.toString() ?: "").joinToString("_")
            .replace(Regex("[^A-Za-z0-9_\\-]"), "_")
        val f = File(dir, "$key.json")
        if (f.exists()) {
            runCatching {
                val o = JSONObject(f.readText())
                if (o.optString("day") == today) return o.getJSONArray("data")
            }
        }
        val token = SecureStore.get(ctx, SecureStore.FINMIND_TOKEN)
        val headers = if (token != null) mapOf("Authorization" to "Bearer $token") else emptyMap()
        val url = buildString {
            append("https://api.finmindtrade.com/api/v4/data?dataset=").append(dataset)
            if (id != null) append("&data_id=").append(URLEncoder.encode(id, "UTF-8"))
            append("&start_date=").append(start)
            if (end != null) append("&end_date=").append(end)
        }
        val body = try {
            Http.get(url, headers, minIntervalMs = 250)
        } catch (e: HttpError) {
            throw FinMindException(explain(e.code, e.body))
        }
        val o = JSONObject(body)
        val status = o.optInt("status", 200)
        if (status != 200) throw FinMindException(explain(status, o.optString("msg")))
        val arr = o.optJSONArray("data") ?: JSONArray()
        runCatching { f.writeText(JSONObject().put("day", today).put("data", arr).toString()) }
        return arr
    }

    private fun explain(code: Int, msg: String): String = when (code) {
        402 -> "FinMind 免費額度用完了，大約 1 小時後恢復。常用的話可到設定填 FinMind token。"
        401, 403 -> "FinMind token 無效或被暫時封鎖，請到設定檢查 token。"
        else -> "FinMind 錯誤（$code）：" + msg.take(100)
    }

    /** 查 token 的用量：回傳 (已用, 上限)，沒有 token 回 null */
    suspend fun usage(): Pair<Int, Int>? {
        val token = SecureStore.get(ctx, SecureStore.FINMIND_TOKEN) ?: return null
        val body = Http.get("https://api.web.finmindtrade.com/v2/user_info", mapOf("Authorization" to "Bearer $token"))
        val o = JSONObject(body)
        return o.optInt("user_count", -1) to o.optInt("api_request_limit", -1)
    }

    fun clearCache() {
        dir.listFiles()?.forEach { it.delete() }
    }
}
