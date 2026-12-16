package com.example.cfipbench

import android.content.ClipboardManager
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.cfipbench.core.BenchRunner
import com.example.cfipbench.core.GitHubClient
import com.example.cfipbench.core.SpeedMode
import com.example.cfipbench.core.SpeedTester
import com.example.cfipbench.core.TokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var etToken: EditText
    private lateinit var btnSaveToken: Button
    private lateinit var btnRun: Button
    private lateinit var btnModeClash: Button
    private lateinit var btnModeV2: Button
    private lateinit var btnDelay100: Button
    private lateinit var btnDelay300: Button
    private lateinit var btnDelay400: Button
    private lateinit var btnDelay1000: Button
    private lateinit var tvHint: TextView
    private lateinit var progress: ProgressBar
    private lateinit var tvStage: TextView
    private lateinit var tvLog: TextView

    private val delayOptions = intArrayOf(100, 300, 400, 1000)
    private var mode = SpeedMode.CLASH_META
    private var maxDelay = 1000

    private val prefs by lazy { getSharedPreferences("cfip_prefs", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        etToken = findViewById(R.id.etToken)
        btnSaveToken = findViewById(R.id.btnSaveToken)
        btnRun = findViewById(R.id.btnRun)
        btnModeClash = findViewById(R.id.btnModeClash)
        btnModeV2 = findViewById(R.id.btnModeV2)
        btnDelay100 = findViewById(R.id.btnDelay100)
        btnDelay300 = findViewById(R.id.btnDelay300)
        btnDelay400 = findViewById(R.id.btnDelay400)
        btnDelay1000 = findViewById(R.id.btnDelay1000)
        tvHint = findViewById(R.id.tvHint)
        progress = findViewById(R.id.progress)
        tvStage = findViewById(R.id.tvStage)
        tvLog = findViewById(R.id.tvLog)

        // 纯文本输入：不做密码变体，部分 ROM 的密码框不弹长按粘贴菜单
        etToken.inputType = InputType.TYPE_CLASS_TEXT
        etToken.setSingleLine(true)
        btnSaveToken.text = "粘贴并保存令牌"

        // 恢复上次选择（测速方式 + 延迟区间），首次安装用 Clash Meta / 1000ms
        mode = if (prefs.getString("mode", "clash") == "v2") SpeedMode.TCPING
        else SpeedMode.CLASH_META
        maxDelay = prefs.getInt("maxDelay", 1000)
        if (maxDelay !in delayOptions) maxDelay = 1000

        btnModeClash.setOnClickListener { mode = SpeedMode.CLASH_META; applySelection() }
        btnModeV2.setOnClickListener { mode = SpeedMode.TCPING; applySelection() }
        val delayButtons = arrayOf(btnDelay100, btnDelay300, btnDelay400, btnDelay1000)
        for (i in delayButtons.indices) {
            delayButtons[i].setOnClickListener { maxDelay = delayOptions[i]; applySelection() }
        }
        applySelection()

        var saved = TokenStore.get(this)
        if (saved.isNotEmpty() && !isTokenValid(saved)) {
            appendLine("已清除无效的旧内容（长度 ${saved.length}，不是 GitHub 令牌），请重新复制令牌")
            TokenStore.clear(this)
            saved = ""
        }
        if (saved.isNotEmpty()) etToken.hint = "已保存令牌（可直接运行）"
        appendLine("令牌状态：" + if (saved.isNotEmpty()) "已保存，长度 ${saved.length}" else "未保存，需粘贴 GitHub PAT")

        btnSaveToken.setOnClickListener {
            var t = normalizeToken(etToken.text.toString())
            if (t.isEmpty()) {
                val clip = readClipboard()
                if (clip.isNotEmpty()) {
                    etToken.setText(clip)
                    appendLine("已读入剪贴板内容（长度 ${clip.length}）")
                    t = normalizeToken(clip)
                }
            }
            if (t.isEmpty()) {
                appendLine("未保存：剪贴板/输入框里的内容不是令牌（看着像一段命令或文字）。请复制 github_pat_ 开头的完整一行再点本按钮。")
            } else {
                TokenStore.put(this, t)
                val check = TokenStore.get(this)
                if (check.isEmpty()) {
                    appendLine("保存失败：回读为空，请重试或重启 App")
                } else {
                    etToken.setText("")
                    etToken.hint = "已保存令牌（可直接运行）"
                    appendLine("令牌已保存（长度 ${check.length}，前缀 ${check.take(11)}…）")
                }
            }
        }
        btnRun.setOnClickListener { startRun() }

        appendLine("结果地址：" + GitHubClient.RAW_RESULT)
        appendLine("只有点「点击运行并更新 001」才会更新 001；无定时任务、无后台自动执行。")
        appendLine("测速方式、延迟区间用上方按钮选择，选择会被记住。")
        appendLine("Clash Meta 测试点：https://<候选IP>/cdn-cgi/trace，SNI/Host=" + SpeedTester.TEST_HOST)
        appendLine("端口：100% 取自订阅原文 ip:端口，未改写、未固定 443；仅 SNI/Host 为探测用常量")
        appendLine("探测并发 " + SpeedTester.CONCURRENCY + " / 超时 " + SpeedTester.TIMEOUT_MS + "ms（并发过高会抬高延迟，已压低）")
        appendLine("规则：删 -1 与 >上限 → 国家分组、组内延迟升序 → ip:端口#国家编码")
        appendLine("清单以仓库 001_urls.txt 为准（数量不固定），读不到时用内置兜底。")
        if (saved.isEmpty()) appendLine("先在别处复制完整令牌，再点「粘贴并保存令牌」（自动从剪贴板取），或直接点运行。")
    }

    /** 刷新按钮选中态、提示文案，并持久化本次选择 */
    private fun applySelection() {
        paint(btnModeClash, mode == SpeedMode.CLASH_META)
        paint(btnModeV2, mode == SpeedMode.TCPING)
        val buttons = arrayOf(btnDelay100, btnDelay300, btnDelay400, btnDelay1000)
        for (i in buttons.indices) paint(buttons[i], delayOptions[i] == maxDelay)

        val modeName = if (mode == SpeedMode.CLASH_META)
            "Clash Meta（真实 HTTP(S) 请求 + 状态码校验）" else "v2rayN Tcping（仅 TCP 握手）"
        tvHint.text = when {
            mode == SpeedMode.CLASH_META && maxDelay <= 400 ->
                "当前：$modeName / 0~${maxDelay}ms。注意：全链路实测约 500~900ms，此上限可能只剩很少结果"
            mode == SpeedMode.TCPING && maxDelay >= 1000 ->
                "当前：$modeName / 0~${maxDelay}ms。Tcping 数值多为几十 ms，此上限几乎保留全部可连通 IP"
            else -> "当前：$modeName / 0~${maxDelay}ms"
        }
        prefs.edit()
            .putString("mode", if (mode == SpeedMode.CLASH_META) "clash" else "v2")
            .putInt("maxDelay", maxDelay)
            .apply()
    }

    private fun paint(b: Button, selected: Boolean) {
        val d = GradientDrawable()
        d.cornerRadius = 6f * resources.displayMetrics.density
        d.setColor(if (selected) 0xFF1565C0.toInt() else 0xFFE3E6EA.toInt())
        b.background = d
        b.setTextColor(if (selected) 0xFFFFFFFF.toInt() else 0xFF37474F.toInt())
    }

    private fun startRun() {
        var token = TokenStore.get(this)
        if (!isTokenValid(token)) token = ""
        if (token.isEmpty()) {
            val typed = normalizeToken(etToken.text.toString()).ifEmpty { normalizeToken(readClipboard()) }
            if (typed.isNotEmpty()) {
                TokenStore.put(this, typed)
                token = TokenStore.get(this)
                appendLine("已自动保存有效令牌")
            }
        }
        if (token.isEmpty()) {
            appendLine("未取到有效令牌：请复制 github_pat_ 开头的完整一行，再点「粘贴并保存令牌」")
            return
        }
        btnRun.isEnabled = false
        progress.progress = 0
        // 运行中若再点按钮，不影响本次跑批
        val runMode = mode
        val runMax = maxDelay
        appendLine("")
        appendLine("===== 开始 =====")
        appendLine("测速方式：" + if (runMode == SpeedMode.CLASH_META)
            "Clash Meta 同源（真实 HTTP(S) 请求 + 状态码校验）" else "v2rayN Tcping（仅 TCP 握手）")
        appendLine("延迟区间：删 -1，保留 0~${runMax}ms")
        lifecycleScope.launch {
            try {
                appendLine("自检：连接 GitHub API…")
                val probe = withContext(Dispatchers.IO) { GitHubClient.readFile("001_urls.txt", token) }
                appendLine("自检：API 正常，清单 ${probe.first?.lines()?.size ?: 0} 行")
                val report = withContext(Dispatchers.Default) {
                    BenchRunner.run(
                        this@MainActivity, token, runMode, runMax,
                        onStage = { s -> runOnUiThread { tvStage.text = s; appendLine("[阶段] $s") } },
                        onProgress = { d, t -> runOnUiThread { progress.max = t; progress.progress = d } }
                    )
                }
                progress.progress = progress.max
                tvStage.text = "完成，共 ${report.outcome.lines.size} 条"
                appendLine("清单来源：${report.urlsFrom}")
                appendLine("链接 ${report.outcome.totalUrls} 条 / 成功拉取 ${report.outcome.okUrls} 条")
                appendLine("唯一 ip:端口 ${report.outcome.uniqueEntries} 个 / 可连通 ${report.outcome.reachable} 个")
                appendLine("国家分组：" + report.outcome.groups.entries.joinToString { "${it.key}=${it.value}" })
                val fs = report.outcome.failureStats
                if (fs.isNotEmpty()) {
                    appendLine("失败原因：" + fs.entries.sortedByDescending { it.value }
                        .joinToString { "${it.key}=${it.value}" })
                }
                appendLine("提交结果：" + when {
                    report.submit == "unchanged" -> "无变化，跳过提交"
                    report.submit.startsWith("empty") -> report.submit
                    else -> "updated ${report.submit}"
                })
                if (report.outcome.lines.isEmpty()) {
                    appendLine("【注意】本次 0 条符合区间，001 未改动。看上面「失败原因」判断是网络、TLS 还是状态码问题。")
                } else if (report.outcome.lines.size < 100) {
                    appendLine("【提示】本次仅 ${report.outcome.lines.size} 条：手机网络视角比电脑宽带慢，可试 300/400ms 档；")
                    appendLine("        跑之前把本 App 加入 Clash Meta 分应用排除/绕过，或临时关掉 VPN 再测一次对照。")
                }
                appendLine("---- 结果预览（前 40 行）----")
                report.outcome.lines.take(40).forEach { appendLine(it) }
                if (report.outcome.lines.size > 40) {
                    appendLine("… 其余 ${report.outcome.lines.size - 40} 行见 " + GitHubClient.RAW_RESULT)
                }
            } catch (e: Exception) {
                tvStage.text = "失败"
                val msg = e.message ?: ""
                appendLine("失败：${e.javaClass.simpleName}: $msg")
                appendLine("位置：" + (e.stackTrace.firstOrNull()?.toString() ?: "未知"))
                when {
                    msg.contains("Unexpected char") || msg.contains("in header value") ->
                        appendLine("诊断：保存的内容里含换行或空格（多半复制错了文本），请重新复制 github_pat_ 开头的完整一行")
                    msg.contains("401") || msg.contains("403") ->
                        appendLine("诊断：令牌无效或权限不足，确认复制的是完整一行且权限含 Contents: Read and write")
                    msg.contains("GET 001_urls.txt") || msg.contains("PUT 001") ->
                        appendLine("诊断：GitHub API 请求失败，多为手机网络连不上 api.github.com，换网络或开代理后重试")
                    msg.contains("结果为空") ->
                        appendLine("诊断：当前组合下没有符合区间的 IP，把上限调大（如 400/1000ms）后重试")
                    msg.contains("timeout", true) || msg.contains("failed to connect", true) ||
                            msg.contains("Unable to resolve", true) || msg.contains("ECONN", true) ->
                        appendLine("诊断：网络超时或域名不可解析，换网络或开代理后重试")
                    else -> appendLine("诊断：请把上面「失败：」这一行拍给我，可据此定位")
                }
            } finally {
                btnRun.isEnabled = true
            }
        }
    }

    /** 只接受单行、无空白、github_pat_/ghp_ 开头的令牌；从一段文本里也能挑出令牌。 */
    private fun isTokenValid(s: String): Boolean =
        (s.startsWith("github_pat_") || s.startsWith("ghp_")) &&
            s.length >= 20 && !s.any { it.isWhitespace() }

    private fun normalizeToken(raw: String): String {
        val s = raw.trim()
        if (isTokenValid(s)) return s
        return Regex("(?:github_pat_|ghp_)[A-Za-z0-9_]+").find(s)?.value ?: ""
    }

    /** 读取剪贴板文本；Android 10+ 只允许前台 App 读，此处由按钮点击/前台触发。 */
    private fun readClipboard(): String = try {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).text?.toString()?.trim() ?: ""
        } else ""
    } catch (_: Exception) {
        ""
    }

    private fun appendLine(s: String) {
        tvLog.append(s + "\n")
    }
}
