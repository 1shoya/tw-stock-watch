package io.github.oneshoya.twstockwatch.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** 伺服器回了明確的錯誤（例如 401、404），重試也沒用 */
class HttpError(val code: Int, message: String) : Exception(message)

object Http {
    private const val USER_AGENT = "TwStockWatch/0.1 (Android)"
    private val lastCall = HashMap<String, Long>()
    private val mutex = Mutex()

    /**
     * 簡單的 GET。每個主機之間至少間隔 [minIntervalMs]，避免打爆公開 API。
     * 429 和 5xx 會退避重試，最多 3 次。
     */
    suspend fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        minIntervalMs: Long = 300,
    ): String = withContext(Dispatchers.IO) {
        val host = URL(url).host
        mutex.withLock {
            val wait = (lastCall[host] ?: 0L) + minIntervalMs - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            lastCall[host] = System.currentTimeMillis()
        }
        var lastError: Exception = IOException("網路錯誤")
        for (attempt in 0 until 3) {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                try {
                    conn.connectTimeout = 10_000
                    conn.readTimeout = 20_000
                    conn.setRequestProperty("User-Agent", USER_AGENT)
                    conn.setRequestProperty("Accept", "application/json, text/plain, */*")
                    headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                    if (code in 200..299) return@withContext body
                    if (code == 429 || code >= 500) {
                        lastError = IOException("伺服器忙碌（HTTP $code）")
                    } else {
                        throw HttpError(code, "HTTP $code")
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (e: IOException) {
                lastError = e
            }
            if (attempt < 2) delay(1000L * (attempt + 1))
        }
        throw lastError
    }
}
