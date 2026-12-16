package com.example.cfipbench.core

/**
 * 从订阅文本里提取 ip:端口。
 * 只认 IPv4 数字地址，域名行（store.ubi.com:443 等）会被丢弃。
 * 同一 ip:端口 只保留第一次出现的备注，避免重复测速。
 */
object IpParser {
    private val LINE = Regex(
        """^\s*\[?(\d{1,3}(?:\.\d{1,3}){3})\]?:(\d{2,5})\s*(?:[#](.*))?\s*$"""
    )

    fun parse(pages: List<Pair<String, String>>): List<IpEntry> {
        val seen = HashSet<String>()
        val out = ArrayList<IpEntry>()
        for ((url, body) in pages) {
            for (raw in body.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("@@@")) continue
                val m = LINE.matchEntire(line) ?: continue
                val ip = m.groupValues[1]
                val portRaw = m.groupValues[2]
                val port = portRaw.toIntOrNull() ?: continue
                if (ip.split(".").any { it.toIntOrNull()?.let { n -> n > 255 } ?: true }) continue
                if (port !in 1..65535) continue
                // 去重用原文 ip:端口，端口字符串全程不改写
                val address = "$ip:$portRaw"
                if (!seen.add(address)) continue
                out.add(IpEntry(ip, port, portRaw, m.groupValues[3].trim(), url))
            }
        }
        return out
    }
}
