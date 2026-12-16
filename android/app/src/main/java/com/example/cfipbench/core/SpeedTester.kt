package com.example.cfipbench.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SNIHostName
import javax.net.ssl.SNIServerName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** 两种测速口径，界面可切换。 */
enum class SpeedMode { CLASH_META, TCPING }

/**
 * 测速口径对照：
 *
 * - TCPING：v2rayN「测试服务器延迟 Tcping」，只对 address:port 做一次 TCP 三次握手，
 *   失败/超时记 -1。只证明端口能连上，不验证 TLS、不发起任何请求。
 *
 * - CLASH_META：对齐 Clash Meta / Mihomo 的 url-test 健康检查层级——
 *   经节点向测试地址发一次**真实 HTTP(S) 请求**并**校验响应状态码**，
 *   测量从建连到读到响应状态行的完整往返；超时、握手失败、状态码不符一律记 -1。
 *   由于 001 的订阅是纯 `ip:端口#备注` 列表（没有节点名 / UUID / SNI / 代理协议），
 *   无法调用 Mihomo 的 /proxies/{name}/delay；这里以 CF 边缘自身的
 *   `https://<ip>/cdn-cgi/trace`（SNI/Host = speed.cloudflare.com）作为等价测试点，
 *   覆盖 TCP 握手 + TLS 握手 + 一次 HTTP 请求，与 url-test 同一层级。
 */
object SpeedTester {

    const val TEST_HOST = "speed.cloudflare.com"
    const val TEST_PATH = "/cdn-cgi/trace"

    /** CF 节点常见 TLS 端口；其它端口走明文 HTTP 探测 */
    private val TLS_PORTS = setOf(443, 2053, 2083, 2087, 2096, 8443)

    /** Clash Meta 默认接受 204（generate_204），这里同时接受 200（cdn-cgi/trace） */
    private val OK_STATUS = setOf(200, 204)

    suspend fun test(
        entries: List<IpEntry>,
        mode: SpeedMode = SpeedMode.CLASH_META,
        concurrency: Int = 120,
        timeoutMs: Int = 3000,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): List<Int> = withContext(Dispatchers.IO) {
        val semaphore = Semaphore(concurrency)
        val done = AtomicInteger(0)
        val total = entries.size
        entries.map { e ->
            async {
                semaphore.withPermit {
                    val delay = when (mode) {
                        SpeedMode.CLASH_META -> httpProbe(e, timeoutMs)
                        SpeedMode.TCPING -> tcping(e, timeoutMs)
                    }
                    onProgress(done.incrementAndGet(), total)
                    delay
                }
            }
        }.awaitAll()
    }

    /** v2rayN Tcping：一次 TCP 握手计时 */
    private fun tcping(e: IpEntry, timeoutMs: Int): Int = try {
        val start = System.nanoTime()
        Socket().use { socket ->
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(e.ip, e.port), timeoutMs)
        }
        ((System.nanoTime() - start) / 1_000_000L).toInt().coerceAtLeast(0)
    } catch (_: Exception) {
        -1
    }

    /**
     * Clash Meta url-test 同源口径：TCP → (TLS + SNI) → HTTP GET → 校验状态码。
     * 返回完整往返毫秒数；任何环节失败、超时、状态码不符记 -1（对应 url-test 的不可用）。
     */
    private fun httpProbe(e: IpEntry, timeoutMs: Int): Int {
        val start = System.nanoTime()
        var raw: Socket? = null
        var ssl: SSLSocket? = null
        return try {
            val base = Socket()
            raw = base
            base.tcpNoDelay = true
            base.connect(InetSocketAddress(e.ip, e.port), timeoutMs)
            base.soTimeout = timeoutMs

            val socket: Socket
            if (e.port in TLS_PORTS) {
                val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                val s = factory.createSocket(base, TEST_HOST, e.port, true) as SSLSocket
                ssl = s
                // Android 的 createSocket(host) 已带 SNI；再显式设一次，兼容更多 ROM
                try {
                    val params = s.sslParameters
                    params.setServerNames(
                        Collections.singletonList<SNIServerName>(SNIHostName(TEST_HOST))
                    )
                    s.sslParameters = params
                } catch (_: Exception) {
                }
                s.soTimeout = timeoutMs
                s.startHandshake()
                socket = s
            } else {
                socket = base
            }

            val request = "GET $TEST_PATH HTTP/1.1\r\n" +
                "Host: $TEST_HOST\r\n" +
                "User-Agent: ClashMeta/url-test\r\n" +
                "Accept: */*\r\n" +
                "Connection: close\r\n\r\n"
            socket.getOutputStream().use { out ->
                out.write(request.toByteArray(Charsets.US_ASCII))
                out.flush()
            }
            val statusLine = socket.getInputStream()
                .bufferedReader(Charsets.ISO_8859_1).use { it.readLine() }
                ?: return -1
            val code = statusLine.trim().split(Regex("\\s+")).getOrNull(1)?.toIntOrNull() ?: -1
            if (code !in OK_STATUS) -1
            else ((System.nanoTime() - start) / 1_000_000L).toInt().coerceAtLeast(0)
        } catch (_: Exception) {
            -1
        } finally {
            try { ssl?.close() } catch (_: Exception) {}
            try { raw?.close() } catch (_: Exception) {}
        }
    }
}
