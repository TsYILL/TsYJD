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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SNIHostName
import javax.net.ssl.SNIServerName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** 两种测速口径，界面可切换。 */
enum class SpeedMode { CLASH_META, TCPING }

/** 测速结果 + 失败原因分布（用于定位「全部失败」到底是网络、TLS 还是状态码） */
data class SpeedTestOutcome(
    val delays: List<Int>,
    val failures: Map<String, Int>
)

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

    /** 手机网络下并发过高会让本地网络栈排队，把测得的延迟整体抬高，故保守取 32 */
    const val CONCURRENCY = 32
    const val TIMEOUT_MS = 5000

    /** CF 节点常见 TLS 端口；其它端口走明文 HTTP 探测 */
    private val TLS_PORTS = setOf(443, 2053, 2083, 2087, 2096, 8443)

    /** Clash Meta 默认接受 204（generate_204），这里同时接受 200（cdn-cgi/trace） */
    private val OK_STATUS = setOf(200, 204)

    suspend fun test(
        entries: List<IpEntry>,
        mode: SpeedMode = SpeedMode.CLASH_META,
        concurrency: Int = CONCURRENCY,
        timeoutMs: Int = TIMEOUT_MS,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): SpeedTestOutcome = withContext(Dispatchers.IO) {
        val semaphore = Semaphore(concurrency)
        val done = AtomicInteger(0)
        val total = entries.size
        val stats = ConcurrentHashMap<String, AtomicInteger>()
        val delays = entries.map { e ->
            async {
                semaphore.withPermit {
                    val (delay, reason) = when (mode) {
                        SpeedMode.CLASH_META -> httpProbe(e, timeoutMs)
                        SpeedMode.TCPING -> tcping(e, timeoutMs)
                    }
                    if (reason.isNotEmpty()) {
                        stats.getOrPut(reason) { AtomicInteger(0) }.incrementAndGet()
                    }
                    onProgress(done.incrementAndGet(), total)
                    delay
                }
            }
        }.awaitAll()
        SpeedTestOutcome(delays, stats.mapValues { it.value.get() })
    }

    /** v2rayN Tcping：一次 TCP 握手计时 */
    private fun tcping(e: IpEntry, timeoutMs: Int): Pair<Int, String> = try {
        val start = System.nanoTime()
        Socket().use { socket ->
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(e.ip, e.port), timeoutMs)
        }
        ((System.nanoTime() - start) / 1_000_000L).toInt().coerceAtLeast(0) to ""
    } catch (ex: Exception) {
        fail("tcping", ex)
    }

    /**
     * Clash Meta url-test 同源口径：TCP → (TLS + SNI) → HTTP GET → 校验状态码。
     * 返回 (完整往返毫秒数, 失败原因)；任何环节失败、超时、状态码不符记 -1。
     *
     * 关键：绝不能用 use{} 关闭 socket 的 outputStream / inputStream——
     * 关闭 Socket 的任一字节流会连带关闭整个 Socket，导致发完请求后读响应必然失败。
     * 流统一交给 finally 里的 socket.close() 处理。
     */
    private fun httpProbe(e: IpEntry, timeoutMs: Int): Pair<Int, String> {
        val start = System.nanoTime()
        var stage = "connect"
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
                stage = "tls"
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

            stage = "http"
            val request = "GET $TEST_PATH HTTP/1.1\r\n" +
                "Host: $TEST_HOST\r\n" +
                "User-Agent: ClashMeta/url-test\r\n" +
                "Accept: */*\r\n" +
                "Connection: close\r\n\r\n"
            val out = socket.getOutputStream()
            out.write(request.toByteArray(Charsets.US_ASCII))
            out.flush()
            val statusLine = socket.getInputStream()
                .bufferedReader(Charsets.ISO_8859_1).readLine()
            if (statusLine == null) return -1 to "no_response"
            val code = statusLine.trim().split(Regex("\\s+")).getOrNull(1)?.toIntOrNull() ?: -1
            if (code !in OK_STATUS) -1 to "status_$code"
            else ((System.nanoTime() - start) / 1_000_000L).toInt().coerceAtLeast(0) to ""
        } catch (ex: Exception) {
            fail(stage, ex)
        } finally {
            try { ssl?.close() } catch (_: Exception) {}
            try { raw?.close() } catch (_: Exception) {}
        }
    }

    private fun fail(stage: String, ex: Exception): Pair<Int, String> {
        val c = ex.javaClass.simpleName
        val reason = when {
            c.contains("Timeout", true) -> "timeout@$stage"
            stage == "tls" || c.contains("SSL", true) || c.contains("Certif", true) ->
                "tls_fail($c)"
            else -> "fail@$stage($c)"
        }
        return -1 to reason
    }
}
