package com.example.cfipbench.core

/** 从订阅内容里解析出的一条 ip:端口 记录 */
data class IpEntry(
    val ip: String,
    val port: Int,
    val remark: String,
    val sourceUrl: String
) {
    val address: String get() = "$ip:$port"
}

/** 测速 + 国家编码解析后的结果。delayMs == -1 表示超时/不可达 */
data class SpeedResult(
    val entry: IpEntry,
    val delayMs: Int,
    val countryCode: String
)

/** 一次完整跑批的产出 */
data class RunOutcome(
    val lines: List<String>,
    val totalUrls: Int,
    val okUrls: Int,
    val uniqueEntries: Int,
    val reachable: Int,
    val filtered: Int,
    val groups: Map<String, Int>
)
