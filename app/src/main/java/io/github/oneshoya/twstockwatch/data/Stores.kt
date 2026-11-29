package io.github.oneshoya.twstockwatch.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/** 存在 App 私有目錄的小型 JSON 檔，用來放評估結果、對話、持股等 */
class JsonStore(ctx: Context, name: String) {
    private val file = File(ctx.filesDir, "$name.json")

    @Synchronized
    fun all(): JSONObject = try {
        if (file.exists()) JSONObject(file.readText()) else JSONObject()
    } catch (e: Exception) {
        JSONObject()
    }

    @Synchronized
    fun obj(key: String): JSONObject? = all().optJSONObject(key)

    @Synchronized
    fun arr(key: String): JSONArray = all().optJSONArray(key) ?: JSONArray()

    @Synchronized
    fun put(key: String, value: Any) {
        val o = all()
        o.put(key, value)
        file.writeText(o.toString())
    }

    @Synchronized
    fun remove(key: String) {
        val o = all()
        o.remove(key)
        file.writeText(o.toString())
    }

    @Synchronized
    fun replaceAll(o: JSONObject) {
        file.writeText(o.toString())
    }
}

/** 一般設定（不含任何金鑰；金鑰在 SecureStore） */
object Prefs {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("app", Context.MODE_PRIVATE)

    fun str(ctx: Context, key: String, def: String): String = sp(ctx).getString(key, def) ?: def
    fun setStr(ctx: Context, key: String, v: String) = sp(ctx).edit().putString(key, v).apply()
    fun bool(ctx: Context, key: String, def: Boolean): Boolean = sp(ctx).getBoolean(key, def)
    fun setBool(ctx: Context, key: String, v: Boolean) = sp(ctx).edit().putBoolean(key, v).apply()
    fun int(ctx: Context, key: String, def: Int): Int = sp(ctx).getInt(key, def)
    fun setInt(ctx: Context, key: String, v: Int) = sp(ctx).edit().putInt(key, v).apply()

    fun aiProvider(ctx: Context) = str(ctx, "ai_provider", "gemini")
    fun aiModel(ctx: Context) = str(ctx, "ai_model", "")
    fun simpleMode(ctx: Context) = bool(ctx, "simple_mode", false)

    /** 今天（台灣時間）已用的 AI 次數 */
    fun aiCallsToday(ctx: Context): Int {
        val today = LocalDate.now(TAIPEI).toString()
        return if (str(ctx, "ai_day", "") == today) int(ctx, "ai_calls", 0) else 0
    }

    fun countAiCall(ctx: Context, rateLimited: Boolean = false) {
        val today = LocalDate.now(TAIPEI).toString()
        if (str(ctx, "ai_day", "") != today) {
            sp(ctx).edit().putString("ai_day", today).putInt("ai_calls", 0).putInt("ai_429", 0).apply()
        }
        if (rateLimited) setInt(ctx, "ai_429", int(ctx, "ai_429", 0) + 1)
        else setInt(ctx, "ai_calls", int(ctx, "ai_calls", 0) + 1)
    }

    fun ai429Today(ctx: Context): Int {
        val today = LocalDate.now(TAIPEI).toString()
        return if (str(ctx, "ai_day", "") == today) int(ctx, "ai_429", 0) else 0
    }
}
