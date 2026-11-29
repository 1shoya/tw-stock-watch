package io.github.oneshoya.twstockwatch.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 備份一律加密（AES-256-GCM，PBKDF2-SHA256 60 萬次），而且永遠不含 AI 金鑰與 FinMind token。
 * 檔案存在使用者自己選的位置，不會自動寫到公開資料夾。
 */
object Backup {
    private const val MAGIC = "TSWB1"
    private const val ITER = 600_000
    private val STORES = listOf("portfolio", "evals", "chats", "news", "brief", "dca", "picks")

    private fun key(password: String, salt: ByteArray): SecretKeySpec {
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val k = f.generateSecret(PBEKeySpec(password.toCharArray(), salt, ITER, 256)).encoded
        return SecretKeySpec(k, "AES")
    }

    private fun collect(ctx: Context): JSONObject {
        val o = JSONObject().put("app", "TwStockWatch").put("format", 1).put("time", System.currentTimeMillis())
        val prefs = JSONObject()
        ctx.getSharedPreferences("app", Context.MODE_PRIVATE).all.forEach { (k, v) ->
            when (v) {
                is String -> prefs.put(k, JSONObject().put("t", "s").put("v", v))
                is Boolean -> prefs.put(k, JSONObject().put("t", "b").put("v", v))
                is Int -> prefs.put(k, JSONObject().put("t", "i").put("v", v))
                is Long -> prefs.put(k, JSONObject().put("t", "l").put("v", v))
            }
        }
        o.put("prefs", prefs)
        val stores = JSONObject()
        STORES.forEach { stores.put(it, JsonStore(ctx, it).all()) }
        o.put("stores", stores)
        return o
    }

    suspend fun export(ctx: Context, uri: Uri, password: String) = withContext(Dispatchers.Default) {
        require(password.length >= 6) { "密碼至少 6 個字" }
        val plain = collect(ctx).toString().toByteArray(Charsets.UTF_8)
        val rnd = SecureRandom()
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
        val ct = c.doFinal(plain)
        withContext(Dispatchers.IO) {
            ctx.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                out.write(MAGIC.toByteArray()); out.write(salt); out.write(iv); out.write(ct)
            } ?: throw IllegalStateException("無法寫入檔案")
        }
    }

    suspend fun restore(ctx: Context, uri: Uri, password: String) = withContext(Dispatchers.Default) {
        val bytes = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }
            ?: throw IllegalStateException("無法讀取檔案")
        val m = MAGIC.toByteArray()
        if (bytes.size < m.size + 28 || !bytes.copyOfRange(0, m.size).contentEquals(m)) throw IllegalStateException("這不是台股觀測站的備份檔")
        val salt = bytes.copyOfRange(m.size, m.size + 16)
        val iv = bytes.copyOfRange(m.size + 16, m.size + 28)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
        val plain = try { c.doFinal(bytes, m.size + 28, bytes.size - m.size - 28) } catch (e: Exception) { throw IllegalStateException("密碼錯誤或檔案損毀") }
        val o = JSONObject(String(plain, Charsets.UTF_8))
        val ed = ctx.getSharedPreferences("app", Context.MODE_PRIVATE).edit().clear()
        val prefs = o.optJSONObject("prefs") ?: JSONObject()
        prefs.keys().forEach { k ->
            val e = prefs.getJSONObject(k)
            when (e.optString("t")) {
                "s" -> ed.putString(k, e.optString("v"))
                "b" -> ed.putBoolean(k, e.optBoolean("v"))
                "i" -> ed.putInt(k, e.optInt("v"))
                "l" -> ed.putLong(k, e.optLong("v"))
            }
        }
        ed.apply()
        val stores = o.optJSONObject("stores") ?: JSONObject()
        STORES.forEach { name -> stores.optJSONObject(name)?.let { JsonStore(ctx, name).replaceAll(it) } }
    }
}
