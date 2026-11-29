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
class HttpError(val code: Int, val body: String) : Exception("HTTP $code " + body.take(200))

object Http {
    private const val USER_AGENT = "TwStockWatch/0.2 (Android)"
    private val lastCall = HashMap<String, Long>()
    private val mutex = Mutex()

    suspend fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        minIntervalMs: Long = 300,
    ): String = request("GET", url, null, headers, minIntervalMs, 20_000)

    suspend fun postJson(
        url: String,
        body: String,
        headers: Map<String, String> = emptyMap(),
        readTimeoutMs: Int = 120_000,
    ): String = request("POST", url, body, headers + ("Content-Type" to "application/json"), 0, readTimeoutMs)

    /**
     * 每個主機之間至少間隔 [minIntervalMs]，避免打爆公開 API。
     * 429 和 5xx 會退避重試，最多 3 次。
     */
    private suspend fun request(
        method: String,
        url: String,
        body: String?,
        headers: Map<String, String>,
        minIntervalMs: Long,
        readTimeoutMs: Int,
    ): String = withContext(Dispatchers.IO) {
        val host = URL(url).host
        if (minIntervalMs > 0) {
            mutex.withLock {
                val wait = (lastCall[host] ?: 0L) + minIntervalMs - System.currentTimeMillis()
                if (wait > 0) delay(wait)
                lastCall[host] = System.currentTimeMillis()
            }
        }
        var lastError: Exception = IOException("網路錯誤")
        for (attempt in 0 until 3) {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                try {
                    conn.requestMethod = method
                    conn.connectTimeout = 15_000
                    conn.readTimeout = readTimeoutMs
                    conn.setRequestProperty("User-Agent", USER_AGENT)
                    conn.setRequestProperty("Accept", "application/json, text/plain, */*")
                    headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
                    if (body != null) {
                        conn.doOutput = true
                        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                    if (code in 200..299) return@withContext text
                    if (code == 429 || code >= 500) {
                        lastError = HttpError(code, text)
                    } else {
                        throw HttpError(code, text)
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (e: IOException) {
                lastError = e
            }
            if (attempt < 2) delay(1500L * (attempt + 1))
        }
        throw lastError
    }
}
