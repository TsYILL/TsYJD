package com.example.cfipbench.core

import android.content.Context

/** 全流程编排：抓取 → 提取 → 测速 → 过滤 → 国家编码 → 分组排序 → 生成文档行 */
object Pipeline {

    const val MIN_DELAY = 0

    suspend fun run(
        context: Context,
        urlsOverride: List<String>? = null,
        mode: SpeedMode = SpeedMode.CLASH_META,
        maxDelay: Int = 1000,
        onStage: (String) -> Unit = {},
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): RunOutcome {
        val urls = urlsOverride ?: SubscriptionRepository.load(context)
        onStage("已加载链接 ${urls.size} 条")

        onStage("正在拉取订阅内容…")
        val pages = Fetcher.fetchAll(urls) { d, t -> onProgress(d, t) }

        onStage("正在提取 ip:端口…")
        val entries = IpParser.parse(pages)

        val modeName = if (mode == SpeedMode.CLASH_META)
            "Clash Meta 口径（TCP+TLS+HTTP 请求，校验 200/204）" else "Tcping（仅 TCP 握手）"
        onStage("正在测速（$modeName，共 ${entries.size} 个节点）…")
        val speed = SpeedTester.test(entries, mode) { d, t -> onProgress(d, t) }
        val delays = speed.delays

        // 先按延迟过滤，只对保留下来的节点解析国家编码，减少 GeoIP 请求量
        val keptIdx = delays.indices.filter { delays[it] in MIN_DELAY..maxDelay }
        onStage("测速完成：可用 ${delays.count { it >= 0 }} 个，符合 0~${maxDelay}ms 的 ${keptIdx.size} 个，正在解析国家编码…")
        val kept = keptIdx.map { entries[it] }
        val codes = CountryResolver.resolve(kept)

        val results = kept.indices.map { i ->
            SpeedResult(kept[i], delays[keptIdx[i]], codes[i])
        }

        // 先按国家分组（国家码升序），组内按延迟从低到高
        val lines = results
            .groupBy { it.countryCode }
            .toSortedMap()
            .flatMap { (_, group) ->
                group.sortedBy { it.delayMs }.map { "${it.entry.address}#${it.countryCode}" }
            }

        val groups = results.groupBy { it.countryCode }.mapValues { it.value.size }.toSortedMap()
        onStage("完成：共 ${lines.size} 条，分属 ${groups.size} 个国家/地区")

        return RunOutcome(
            lines = lines,
            totalUrls = urls.size,
            okUrls = pages.size,
            uniqueEntries = entries.size,
            reachable = delays.count { it >= 0 },
            filtered = lines.size,
            groups = groups,
            failureStats = speed.failures
        )
    }
}
