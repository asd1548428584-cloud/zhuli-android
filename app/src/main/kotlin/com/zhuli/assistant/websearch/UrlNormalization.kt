package com.zhuli.assistant.websearch

import java.net.URI
import java.net.URLDecoder
import java.util.Base64

/**
 * URL 规范化与安全校验。
 *
 * - 去重键：[canonicalKey] 去掉 fragment、小写 host、去掉默认端口；
 * - 跳转解码：DDG `uddg`、Bing `ck/a` 的 base64 `u=a1…`、360 `jump?u=`；
 * - 私网/本地地址拒绝：[isPrivateOrLoopback] 只放行公网 http/https。
 */
object UrlNormalization {
    /** 去重用的规范化键（不含 fragment）。解析失败时退化为小写原串。 */
    fun canonicalKey(raw: String): String {
        val trimmed = raw.trim()
        return runCatching {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase() ?: return@runCatching trimmed.lowercase()
            val host = uri.host?.lowercase() ?: return@runCatching trimmed.lowercase()
            val portSuffix = when {
                uri.port <= 0 -> ""
                scheme == "http" && uri.port == 80 -> ""
                scheme == "https" && uri.port == 443 -> ""
                else -> ":${uri.port}"
            }
            // 去尾斜杠（根路径除外）：example.com/a 与 example.com/a/ 视为同一页面。
            val rawPath = uri.rawPath ?: ""
            val path = when {
                rawPath.isEmpty() || rawPath == "/" -> ""
                rawPath.endsWith("/") -> rawPath.dropLast(1)
                else -> rawPath
            }
            val query = uri.rawQuery?.let { "?$it" } ?: ""
            "$scheme://$host$portSuffix$path$query"
        }.getOrNull() ?: trimmed.lowercase()
    }

    fun isHttpUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
        return trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
    }

    /**
     * 拒绝本地/私网目标：localhost、127.*、10.*、172.16-31.*、192.168.*、169.254.*、
     * *.local、IPv6 回环/链路本地/ULA、IPv4 映射的私网地址。无法解析的主机也视为不可出网。
     */
    fun isPrivateOrLoopback(host: String?): Boolean {
        if (host.isNullOrBlank()) return true
        val h = host.trim().removeSurrounding("[", "]").lowercase().trimEnd('.')
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local")) return true
        // B1：拒绝十进制整数 / 十六进制 / 八进制等混淆 IP（如 2130706433 = 127.0.0.1），防止绕过私网判定。
        if (isObfuscatedIpv4(h)) return true
        if (h == "::1" || h == "0.0.0.0" || h == "::" || h == "::ffff:0:0") return true
        if (h.startsWith("127.") || h.startsWith("10.") || h.startsWith("192.168.") || h.startsWith("169.254.")) {
            return true
        }
        if (h.startsWith("172.")) {
            val second = h.substringAfter('.', "").substringBefore('.').toIntOrNull()
            if (second != null && second in 16..31) return true
        }
        // IPv6：唯一本地 fc00::/7、链路本地 fe80::/10。
        if (h.startsWith("fc") || h.startsWith("fd") || h.startsWith("fe8")) return true
        if (h.startsWith("::ffff:")) {
            val mapped = h.substringAfter("::ffff:")
            if (mapped.startsWith("127.") || mapped.startsWith("10.") || mapped.startsWith("192.168.") ||
                mapped.startsWith("169.254.")
            ) {
                return true
            }
        }
        return false
    }

    /** 页面阅读只允许 http/https；javascript:、file:、content:、data: 等一律拒绝。 */
    fun isReadablePageUrl(raw: String): Boolean = isHttpUrl(raw)

    /**
     * B1：混淆 IPv4 形态判定——十进制整数（2130706433）、0x 十六进制、前导零八进制点分等，
     * 这类写法会被底层网络库解析成 IP 从而绕过前缀黑名单；一律视为不可出网。
     */
    private fun isObfuscatedIpv4(h: String): Boolean {
        if (h.isNotEmpty() && h.all { it.isDigit() }) return true
        if (h.contains("0x", ignoreCase = true)) return true
        val parts = h.split(".")
        if (parts.size == 4 && parts.all { it.isNotEmpty() && it.all { c -> c.isDigit() } }) {
            if (parts.any { it.length > 1 && it.startsWith("0") }) return true
        }
        return false
    }

    /** 从查询串里取指定参数（值做 URL 解码）。 */
    private fun queryParam(url: String, name: String): String? = runCatching {
        val uri = URI(url)
        uri.rawQuery?.split('&')?.firstOrNull { it.startsWith("$name=", ignoreCase = true) }
            ?.removePrefix("$name=")
            ?.takeIf { it.isNotEmpty() }
            ?.let { URLDecoder.decode(it, "UTF-8") }
    }.getOrNull()

    /** DuckDuckGo HTML 的 `uddg` 跳转参数 → 真实 URL；非跳转链接返回 null。 */
    fun decodeDuckDuckGoRedirect(url: String): String? {
        if (!url.contains("duckduckgo.com", ignoreCase = true)) return null
        return queryParam(url, "uddg")
    }

    /** 360 的 `m.so.com/jump?u=<encoded>` 跳转 → 真实 URL（仅用于去重键；结果仍保留可点击跳转）。 */
    fun decodeSo360Redirect(url: String): String? {
        if (!url.contains("so.com", ignoreCase = true)) return null
        return queryParam(url, "u")
    }

    /** Bing `ck/a?u=a1<urlsafe-base64>` 跳转 → 真实 URL；解码失败返回 null（保留原跳转链接）。 */
    fun decodeBingRedirect(url: String): String? {
        if (!url.contains("bing.com", ignoreCase = true)) return null
        return runCatching {
            val uri = URI(url)
            if (uri.rawPath != "/ck/a") return null
            val encoded = queryParam(url, "u")?.removePrefix("a1")?.takeIf { it.isNotEmpty() } ?: return null
            val padded = encoded + "=".repeat((4 - encoded.length % 4) % 4)
            val bytes = Base64.getUrlDecoder().decode(padded)
            String(bytes, Charsets.UTF_8)
        }.getOrNull()
    }
}
