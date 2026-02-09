package com.example.iamap.offline

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

class OsTileDownloader(
    private val apiKey: String,
    private val client: OkHttpClient = OkHttpClient()
) {
    private var lastRequestAt = 0L

    fun downloadTile(z: Int, x: Int, y: Int): ByteArray? {
        val url = "https://api.os.uk/maps/raster/v1/zxy/Leisure_27700/$z/$x/$y.png?key=$apiKey"
        val request = Request.Builder().url(url).build()

        var attempt = 0
        var backoffMs = 500L
        while (attempt < 5) {
            attempt++
            throttle(150)
            client.newCall(request).execute().use { response ->
                if (response.code == 429) {
                    val retryAfter = response.header("Retry-After")?.toLongOrNull()
                    val sleepMs = if (retryAfter != null) retryAfter * 1000L else backoffMs
                    Thread.sleep(sleepMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(8000L)
                } else if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code} for $z/$x/$y")
                } else {
                    return response.body?.bytes() ?: throw IOException("Empty body for $z/$x/$y")
                }
            }
        }
        throw IOException("HTTP 429 for $z/$x/$y after retries")
    }

    private fun throttle(minDelayMs: Long) {
        val now = System.currentTimeMillis()
        val elapsed = now - lastRequestAt
        if (elapsed < minDelayMs) {
            Thread.sleep(minDelayMs - elapsed)
        }
        lastRequestAt = System.currentTimeMillis()
    }
}
