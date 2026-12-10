package io.github.oneshoya.twstockwatch.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class AiException(message: String) : Exception(message)

data class ChatMsg(val fromUser: Boolean, val text: String)

/**
 * 呼叫使用者自己的 AI 金鑰。支援 Google Gemini 與 Anthropic Claude。
 * 金鑰一律放在 HTTP 標頭，不放網址。
 */
object Ai {
    const val DEFAULT_GEMINI_MODEL = "gemini-flash-latest"
    /** 較省額度的 Gemini 模型，設定頁可一鍵切換 */
    const val LITE_GEMINI_MODEL = "gemini-flash-lite-latest"
    const val DEFAULT_CLAUDE_MODEL = "claude-haiku-5-5"

    fun isConfigured(ctx: Context): Boolean = keyFor(ctx) != null

    private fun keyFor(ctx: Context): String? =
        SecureStore.get(ctx, if (Prefs.aiProvider(ctx) == "claude") SecureStore.CLAUDE_KEY else SecureStore.GEMINI_KEY)

    fun modelFor(ctx: Context): String {
        val m = Prefs.aiModel(ctx).trim()
        if (m.isNotEmpty()) return m
        return if (Prefs.aiProvider(ctx) == "claude") DEFAULT_CLAUDE_MODEL else DEFAULT_GEMINI_MODEL
    }

    suspend fun chat(ctx: Context, system: String, messages: List<ChatMsg>, webSearch: Boolean = false): String {
        val key = keyFor(ctx) ?: throw AiException("還沒設定 AI 金鑰，請到「設定 → AI」填入。")
        val limit = Prefs.int(ctx, "ai_daily_limit", 0)
        if (limit > 0 && Prefs.aiCallsToday(ctx) >= limit) throw AiException("今天的 AI 用量已達你設定的上限（$limit 次）。可以按「複製提示詞」貼到 Muse 問。")
        try {
            val out = if (Prefs.aiProvider(ctx) == "claude") claude(ctx, key, system, messages, webSearch)
            else gemini(ctx, key, system, messages, webSearch)
            Prefs.countAiCall(ctx)
            return out
        } catch (e: HttpError) {
            if (e.code == 429) {
                Prefs.countAiCall(ctx, rateLimited = true)
                throw AiException("AI 額度暫時用完（429）。免費額度有每分鐘與每日上限，請稍後再試、到設定改用 Flash-Lite，或按「複製提示詞」貼到 Muse 問。")
            }
            if (e.code == 400 || e.code == 401 || e.code == 403) {
                throw AiException("AI 金鑰或模型名稱有誤（HTTP ${e.code}）：" + errorMessage(e.body))
            }
            if (e.code == 404) throw AiException("找不到模型「${modelFor(ctx)}」，請到設定改模型名稱或留空用預設。")
            throw AiException("AI 服務錯誤（HTTP ${e.code}）：" + errorMessage(e.body))
        }
    }

    suspend fun ask(ctx: Context, system: String, prompt: String, webSearch: Boolean = false): String =
        chat(ctx, system, listOf(ChatMsg(true, prompt)), webSearch)

    /** 要求 AI 只回 JSON，並把回覆裡的第一個 JSON 物件取出來 */
    suspend fun askJson(ctx: Context, system: String, prompt: String, webSearch: Boolean = false): JSONObject {
        val text = ask(ctx, system + "\n只輸出一個 JSON 物件，不要 Markdown、不要多餘文字。", prompt, webSearch)
        return extractJson(text) ?: throw AiException("AI 回覆格式不對，請再試一次。")
    }

    fun extractJson(text: String): JSONObject? {
        val s = text.indexOf('{')
        val e = text.lastIndexOf('}')
        if (s < 0 || e <= s) return null
        return runCatching { JSONObject(text.substring(s, e + 1)) }.getOrNull()
    }

    private fun errorMessage(body: String): String =
        runCatching { JSONObject(body).getJSONObject("error").optString("message") }.getOrNull()?.take(160)
            ?: body.take(160)

    private suspend fun gemini(ctx: Context, key: String, system: String, messages: List<ChatMsg>, webSearch: Boolean): String {
        val contents = JSONArray()
        messages.forEach { m ->
            contents.put(
                JSONObject().put("role", if (m.fromUser) "user" else "model")
                    .put("parts", JSONArray().put(JSONObject().put("text", m.text)))
            )
        }
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("temperature", 0.4))
        if (webSearch) body.put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
        val url = "https://generativelanguage.googleapis.com/v1beta/models/${modelFor(ctx)}:generateContent"
        val resp = JSONObject(Http.postJson(url, body.toString(), mapOf("x-goog-api-key" to key)))
        val parts = resp.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            ?: throw AiException("AI 沒有回覆內容（可能被安全機制擋下）。")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text"))
        return sb.toString().trim()
    }

    private suspend fun claude(ctx: Context, key: String, system: String, messages: List<ChatMsg>, webSearch: Boolean): String {
        val msgs = JSONArray()
        messages.forEach { m -> msgs.put(JSONObject().put("role", if (m.fromUser) "user" else "assistant").put("content", m.text)) }
        val body = JSONObject()
            .put("model", modelFor(ctx))
            .put("max_tokens", 2048)
            .put("system", system)
            .put("messages", msgs)
        if (webSearch) {
            body.put("tools", JSONArray().put(JSONObject().put("type", "web_search_20250305").put("name", "web_search").put("max_uses", 3)))
        }
        val resp = JSONObject(
            Http.postJson(
                "https://api.anthropic.com/v1/messages", body.toString(),
                mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"),
            )
        )
        val content = resp.optJSONArray("content") ?: throw AiException("AI 沒有回覆內容。")
        val sb = StringBuilder()
        for (i in 0 until content.length()) {
            val b = content.getJSONObject(i)
            if (b.optString("type") == "text") sb.append(b.optString("text"))
        }
        return sb.toString().trim()
    }
}

/** 給 AI 的共同前提 */
const val AI_BASE_SYSTEM = "你是謹慎的台股研究助理，用繁體中文回答。只根據提供的資料與你查到並註明來源的資訊判斷，" +
    "不確定就說不確定。技術指標在盤整時常失真，傳聞與單一來源的消息要打折。你的意見只供參考，不構成投資建議。"
