package com.example.cfipbench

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
import com.example.cfipbench.core.TokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var etToken: EditText
    private lateinit var btnSaveToken: Button
    private lateinit var btnRun: Button
    private lateinit var progress: ProgressBar
    private lateinit var tvStage: TextView
    private lateinit var tvLog: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        etToken = findViewById(R.id.etToken)
        btnSaveToken = findViewById(R.id.btnSaveToken)
        btnRun = findViewById(R.id.btnRun)
        progress = findViewById(R.id.progress)
        tvStage = findViewById(R.id.tvStage)
        tvLog = findViewById(R.id.tvLog)

        // 部分手机 ROM 禁止向密码输入框粘贴长文本；改成可见密码输入，确保令牌能粘贴进去
        etToken.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        etToken.setSingleLine(true)

        val saved = TokenStore.get(this)
        if (saved.isNotEmpty()) etToken.hint = "已保存令牌（可直接运行）"
        appendLine("令牌状态：" + if (saved.isNotEmpty()) "已保存，长度 ${saved.length}" else "未保存，需粘贴 GitHub PAT")

        btnSaveToken.setOnClickListener {
            val t = etToken.text.toString().trim()
            if (t.isEmpty()) {
                appendLine("令牌为空，未保存：请长按输入框粘贴完整的 github_pat_ 开头令牌")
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
        appendLine("规则：Tcping → 删 -1 与 >100ms → 国家分组、组内延迟升序 → ip:端口#国家编码")
        appendLine("清单以仓库 001_urls.txt 为准（数量不固定），读不到时用内置兜底。")
        if (saved.isEmpty()) appendLine("先粘贴 GitHub PAT 并点「保存令牌」，或直接点运行（会自动保存输入框里的令牌）。")
    }

    private fun startRun() {
        var token = TokenStore.get(this)
        if (token.isEmpty()) {
            val typed = etToken.text.toString().trim()
            if (typed.isNotEmpty()) {
                TokenStore.put(this, typed)
                token = TokenStore.get(this)
                appendLine("已自动保存输入框中的令牌")
            }
        }
        if (token.isEmpty()) {
            appendLine("未保存令牌：请长按上方输入框粘贴 github_pat_ 开头的完整令牌，再点「保存令牌」或直接点运行")
            return
        }
        btnRun.isEnabled = false
        progress.progress = 0
        appendLine("")
        appendLine("===== 开始 =====")
        lifecycleScope.launch {
            try {
                val report = withContext(Dispatchers.Default) {
                    BenchRunner.run(
                        this@MainActivity, token,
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
                appendLine("提交结果：" + if (report.submit == "unchanged") "无变化，跳过提交" else "updated ${report.submit}")
                appendLine("---- 结果预览（前 40 行）----")
                report.outcome.lines.take(40).forEach { appendLine(it) }
                if (report.outcome.lines.size > 40) {
                    appendLine("… 其余 ${report.outcome.lines.size - 40} 行见 " + GitHubClient.RAW_RESULT)
                }
            } catch (e: Exception) {
                tvStage.text = "失败"
                appendLine("失败：${e.message}")
            } finally {
                btnRun.isEnabled = true
            }
        }
    }

    private fun appendLine(s: String) {
        tvLog.append(s + "\n")
    }
}
