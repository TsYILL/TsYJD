package com.example.cfipbench.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger

/**
 * 参考 v2rayN 的 Tcping / 批量测速思路：
 *  - 对每个 ip:端口 做一次真实 TCP 三次握手，用 System.nanoTime 计时得到毫秒级延迟；
 *  - 通过信号量控制并发批量跑，和 v2rayN 的批量测速队列一致；
 *  - 连接超时 / 被拒绝 / 不可达统一记为 -1，对应 v2rayN 测速结果里的 -1（不可用）。
 *
 * v2rayN 的「真连接测试」是在本地代理已就绪后请求 generate_204 测端到端延迟；
 * 本场景是裸 IP 优选，没有本地代理，故采用同类实现里的 Tcping 口径。
 */
object SpeedTester {

    suspend fun test(
        entries: List<IpEntry>,
        concurrency: Int = 100,
        timeoutMs: Int = 2000,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): List<Int> = withContext(Dispatchers.IO) {
        val semaphore = Semaphore(concurrency)
        val done = AtomicInteger(0)
        val total = entries.size
        entries.map { e ->
            async {
                semaphore.withPermit {
                    val delay = tcping(e.ip, e.port, timeoutMs)
                    onProgress(done.incrementAndGet(), total)
                    delay
                }
            }
        }.awaitAll()
    }

    private fun tcping(ip: String, port: Int, timeoutMs: Int): Int = try {
        val start = System.nanoTime()
        Socket().use { socket ->
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(ip, port), timeoutMs)
        }
        ((System.nanoTime() - start) / 1_000_000L).toInt().coerceAtLeast(0)
    } catch (_: Exception) {
        -1
    }
}
