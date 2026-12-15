package com.example.cfipbench.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

/** 001 表格里的 100 条订阅链接，已内置在 assets/subscriptions.txt */
object SubscriptionRepository {
    fun load(context: Context): List<String> =
        context.assets.open("subscriptions.txt").bufferedReader().useLines { seq ->
            seq.map { it.trim() }
                .filter { it.startsWith("http://") || it.startsWith("https://") }
                .toList()
        }
}

/** 并发拉取订阅内容 */
object Fetcher {
    suspend fun fetchAll(
        urls: List<String>,
        concurrency: Int = 20,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        val semaphore = Semaphore(concurrency)
        val total = urls.size
        val done = AtomicInteger(0)
        urls.map { url ->
            async {
                semaphore.withPermit {
                    val body = try {
                        val conn = URL(url).openConnection() as HttpURLConnection
                        conn.connectTimeout = 15_000
                        conn.readTimeout = 15_000
                        conn.setRequestProperty("User-Agent", "Mozilla/5.0")
                        try {
                            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                                conn.inputStream.bufferedReader().use { it.readText() }
                            } else ""
                        } finally {
                            conn.disconnect()
                        }
                    } catch (_: Exception) {
                        ""
                    }
                    onProgress(done.incrementAndGet(), total)
                    url to body
                }
            }
        }.awaitAll().filter { it.second.isNotBlank() }
    }
}
