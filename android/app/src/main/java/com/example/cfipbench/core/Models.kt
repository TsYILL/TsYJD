package com.example.cfipbench.core

/** 从订阅内容里解析出的一条 ip:端口 记录 */
data class IpEntry(
    val ip: String,
    val port: Int,
    /** 订阅原文里的端口字符串，输出时原样使用，绝不改写 */
    val portRaw: String,
    val remark: String,
    val sourceUrl: String
) {
    val address: String get() = "$ip:$portRaw"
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
    val groups: Map<String, Int>,
    /** 失败原因分布，例如 tls_fail=300 / status_403=20，用于定位「全部失败」 */
    val failureStats: Map<String, Int> = emptyMap()
)
