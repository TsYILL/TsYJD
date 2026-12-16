package com.example.cfipbench.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class BenchReport(
    val outcome: RunOutcome,
    val submit: String,
    val urlsFrom: String
)

/** 一次完整跑批：读清单 → 测速筛选分组 → 提交 001。仅由界面点击「点击运行并更新 001」触发。 */
object BenchRunner {
    suspend fun run(
        context: Context,
        token: String,
        mode: SpeedMode = SpeedMode.CLASH_META,
        maxDelay: Int = 1000,
        onStage: (String) -> Unit = {},
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): BenchReport {
        val urls = withContext(Dispatchers.IO) { GitHubClient.loadUrls(token) }
        onStage(
            if (urls != null) "链接清单：仓库 001_urls.txt 共 ${urls.size} 条"
            else "链接清单：仓库不可读，启用内置兜底"
        )
        val outcome = Pipeline.run(context, urls, mode, maxDelay, onStage, onProgress)
        onStage("正在提交到 GitHub 001…")
        val submit = withContext(Dispatchers.IO) { GitHubClient.submit(outcome.lines, token) }
        return BenchReport(
            outcome = outcome,
            submit = submit,
            urlsFrom = if (urls != null) "仓库 001_urls.txt" else "内置兜底清单"
        )
    }
}
