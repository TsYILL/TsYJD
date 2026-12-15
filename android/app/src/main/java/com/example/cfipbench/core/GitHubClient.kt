package com.example.cfipbench.core

import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * GitHub Contents API 客户端：读取 001_urls.txt、比对并提交 001。
 * 与桌面技能 / Termux 脚本完全同一口径：无变化不提交，提交后结果即纯 ip:端口#国家编码 列表。
 */
object GitHubClient {

    private const val OWNER = "TsYILL"
    private const val REPO = "TsYJD"
    private const val BRANCH = "main"
    private const val RESULT = "001"
    private const val URLS = "001_urls.txt"

    const val RAW_RESULT =
        "https://raw.githubusercontent.com/$OWNER/$REPO/refs/heads/$BRANCH/$RESULT"

    private fun api(path: String) =
        "https://api.github.com/repos/$OWNER/$REPO/contents/$path"

    private fun request(
        method: String,
        urlStr: String,
        token: String,
        body: String? = null
    ): Pair<Int, String> {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(urlStr).openConnection() as HttpURLConnection
            conn.requestMethod = method
            conn.connectTimeout = 20_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            conn.setRequestProperty("User-Agent", "cfipbench-android")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = try {
                stream?.bufferedReader()?.use { it.readText() } ?: ""
            } catch (_: Exception) {
                ""
            }
            code to text
        } finally {
            conn?.disconnect()
        }
    }

    /** 返回 文件内容 与 sha；文件不存在返回 (null, null) */
    fun readFile(path: String, token: String): Pair<String?, String?> {
        val (code, text) = request("GET", api(path) + "?ref=" + BRANCH, token)
        if (code == 404) return null to null
        if (code !in 200..299) {
            throw IllegalStateException("GET $path 失败：HTTP $code ${text.take(200)}")
        }
        val obj = JSONObject(text)
        val sha = obj.optString("sha", "").takeIf { it.isNotEmpty() }
        val raw = obj.optString("content", "")
        val content = if (raw.isEmpty()) "" else
            String(Base64.decode(raw.replace("\n", ""), Base64.DEFAULT), Charsets.UTF_8)
        return content to sha
    }

    /**
     * 读取链接清单。仓库 001_urls.txt 为准（数量不固定），读不到返回 null，由调用方启用内置兜底。
     * 表格行可能带竖线边框，故做 trim('|') 清洗并去重保序。
     */
    fun loadUrls(token: String): List<String>? {
        val (content, _) = readFile(URLS, token)
        if (content.isNullOrBlank()) return null
        val urls = content.lineSequence()
            .map { it.trim().trim('|').trim() }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .distinct()
            .toList()
        return urls.ifEmpty { null }
    }

    /** 提交结果；无变化返回 unchanged，否则返回 commit sha */
    fun submit(lines: List<String>, token: String): String {
        if (lines.isEmpty()) throw IllegalStateException("结果为空，拒绝提交")
        val content = lines.joinToString("\n") + "\n"
        val (remote, sha) = readFile(RESULT, token)
        if (remote == content) return "unchanged"
        val body = JSONObject().apply {
            put("message", "Update 001 via CfIpBench Android (${lines.size} lines)")
            put("content", Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
            put("branch", BRANCH)
            if (sha != null) put("sha", sha)
        }.toString()
        val (code, text) = request("PUT", api(RESULT), token, body)
        if (code !in 200..299) {
            throw IllegalStateException("PUT $RESULT 失败：HTTP $code ${text.take(200)}")
        }
        return JSONObject(text).optJSONObject("commit")?.optString("sha", "") ?: "updated"
    }
}
