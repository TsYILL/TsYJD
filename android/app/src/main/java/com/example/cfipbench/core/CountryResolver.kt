package com.example.cfipbench.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * 国家编码解析：优先从「订阅 URL + 备注」推断，推断不出来再走在线 GeoIP。
 * 输出统一为 ISO 3166-1 两位大写国家码；完全无法判定时返回 "ZZ"。
 */
object CountryResolver {

    private val ISO2 = setOf(
        "AE", "AM", "AT", "AU", "BE", "BG", "BR", "BY", "CA", "CH", "CL", "CY", "CZ", "DE",
        "DK", "DO", "EE", "ES", "FI", "FR", "GB", "GR", "HK", "HU", "ID", "IE", "IL", "IN",
        "IS", "IT", "JP", "KR", "KZ", "LT", "LV", "MD", "MX", "MY", "NL", "NO", "PL", "RO",
        "RS", "RU", "SE", "SG", "SK", "TH", "TR", "TW", "UA", "US", "VN", "ZA", "CN"
    )

    /** Cloudflare 常见机房三字码 → 国家码 */
    private val IATA = mapOf(
        "LAX" to "US", "SJC" to "US", "SFO" to "US", "IAD" to "US", "EWR" to "US",
        "SEA" to "US", "SIN" to "SG", "HKG" to "HK", "FRA" to "DE", "NRT" to "JP",
        "KIX" to "JP", "AMS" to "NL", "LHR" to "GB", "CDG" to "FR", "ARN" to "SE",
        "HEL" to "FI", "ICN" to "KR", "TPE" to "TW", "SYD" to "AU", "YYZ" to "CA",
        "MXP" to "IT", "MAD" to "ES", "WAW" to "PL", "VIE" to "AT", "ZRH" to "CH",
        "DXB" to "AE", "GRU" to "BR", "JNB" to "ZA", "BOM" to "IN", "KUL" to "MY",
        "BKK" to "TH", "IST" to "TR", "TLV" to "IL", "DUB" to "IE", "CPH" to "DK",
        "OSL" to "NO", "RIX" to "LV", "VNO" to "LT", "TLL" to "EE", "OTP" to "RO",
        "BUD" to "HU", "PRG" to "CZ", "ATH" to "GR", "BEG" to "RS", "SVO" to "RU",
        "ALA" to "KZ", "MSQ" to "BY", "CHIS" to "MD", "SCL" to "CL", "MEX" to "MX",
        "CGK" to "ID", "KEF" to "IS", "LCA" to "CY", "BRU" to "BE", "EVN" to "AM",
        "SGN" to "VN", "KBP" to "UA", "MIA" to "US", "ORD" to "US", "DFW" to "US",
        "ATL" to "US", "BOS" to "US", "DEN" to "US", "PHX" to "US", "IAH" to "US",
        "MCI" to "US", "STL" to "US"
    )

    private val CN_NAME = mapOf(
        "美国" to "US", "新加坡" to "SG", "德国" to "DE", "日本" to "JP",
        "中国香港" to "HK", "香港" to "HK", "中国台湾" to "TW", "台湾" to "TW",
        "荷兰" to "NL", "芬兰" to "FI", "法国" to "FR", "英国" to "GB",
        "加拿大" to "CA", "韩国" to "KR", "澳大利亚" to "AU", "意大利" to "IT",
        "西班牙" to "ES", "俄罗斯" to "RU", "印度" to "IN", "巴西" to "BR",
        "瑞士" to "CH", "瑞典" to "SE", "挪威" to "NO", "波兰" to "PL",
        "土耳其" to "TR", "泰国" to "TH", "越南" to "VN", "马来西亚" to "MY"
    )

    private val geoCache = ConcurrentHashMap<String, String>()
    private val geoLimit = Semaphore(8)
    private const val UNKNOWN = "ZZ"

    /** 从 URL（如 /random-region/US/all.txt、/gslege/SG.txt）推断 */
    private fun fromUrl(url: String): String? {
        val m = Regex("random-region/([A-Z]{2})/").find(url)
        if (m != null && m.groupValues[1] in ISO2) return m.groupValues[1]
        val f = Regex("/([A-Z]{2})\\.txt").find(url)
        if (f != null && f.groupValues[1] in ISO2) return f.groupValues[1]
        return null
    }

    /** 从备注推断 */
    private fun fromRemark(remark: String): String? {
        if (remark.isEmpty()) return null
        val upper = remark.uppercase()
        // 「US/Newark」「美国 US」「SG 🇸🇬」「... | 机房IAD | US/Newark」
        val explicit = Regex("""(?:^|[\s|/#(（,，])([A-Z]{2})(?:$|[\s|/#)）,，])""")
            .findAll(upper).map { it.groupValues[1] }.firstOrNull { it in ISO2 }
        if (explicit != null) return explicit
        for ((name, code) in CN_NAME) if (remark.contains(name)) return code
        val iata = Regex("""\b([A-Z]{3})\b""").findAll(upper)
            .map { it.groupValues[1] }.firstOrNull { it in IATA }
        if (iata != null) return IATA[iata]
        // 国旗 emoji（两个区域指示符）→ 国家码
        val cps = ArrayList<Int>()
        var i = 0
        while (i < remark.length) {
            val cp = Character.codePointAt(remark, i)
            cps.add(cp)
            i += Character.charCount(cp)
        }
        for (k in 0 until cps.size - 1) {
            val a = cps[k]
            val b = cps[k + 1]
            if (a in 0x1F1E6..0x1F1FF && b in 0x1F1E6..0x1F1FF) {
                val code = String(
                    charArrayOf(
                        (a - 0x1F1E6 + 'A'.code).toChar(),
                        (b - 0x1F1E6 + 'A'.code).toChar()
                    )
                )
                if (code in ISO2) return code
            }
        }
        return null
    }

    /** 在线 GeoIP 兜底（ip-api 免费版仅支持 http） */
    private fun geoIp(ip: String): String {
        geoCache[ip]?.let { return it }
        val code = try {
            val conn = URL("http://ip-api.com/json/$ip?fields=status,countryCode")
                .openConnection() as HttpURLConnection
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            try {
                if (conn.responseCode == 200) {
                    val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    if (json.optString("status") == "success") {
                        json.optString("countryCode").uppercase().takeIf { it in ISO2 } ?: UNKNOWN
                    } else UNKNOWN
                } else UNKNOWN
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            UNKNOWN
        }
        geoCache[ip] = code
        return code
    }

    suspend fun resolve(entries: List<IpEntry>): List<String> = withContext(Dispatchers.IO) {
        coroutineScope {
            entries.map { e ->
                async {
                    val local = fromUrl(e.sourceUrl) ?: fromRemark(e.remark)
                    if (local != null) local else geoLimit.withPermit { geoIp(e.ip) }
                }
            }.awaitAll()
        }
    }

    /** 供离线/无网时使用：只做本地推断 */
    fun resolveLocal(e: IpEntry): String =
        fromUrl(e.sourceUrl) ?: fromRemark(e.remark) ?: UNKNOWN
}
