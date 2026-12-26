package com.zhuli.assistant.websearch

import java.net.InetAddress
import java.net.UnknownHostException
import okhttp3.Dns

/**
 * 出网地址安全判定与安全 DNS（R-09：杜绝 DNS rebinding）。
 *
 * 核心不变式：**实际连接的地址必须是经过校验的同一批地址**。
 * [PublicDns] 把 OkHttp 的 DNS 解析收口到本对象：lookup 之后任何私有/回环/链路本地/多播/
 * 未指定/ULA/IPv4-mapped 私有地址都会让整次解析失败（fail-closed），连接层拿不到未验证地址；
 * 上层（[WebPageReader]/[WebSearchService]）再对每跳做一次预检，保证重定向逐跳校验。
 */
object PublicNetwork {

    /** 单个地址是否为允许出网的公网地址。 */
    fun isPublicAddress(address: InetAddress): Boolean =
        !UrlNormalization.isPrivateOrLoopbackAddress(address)

    /** 整批地址全部为公网才放行；空批次按解析失败处理（fail-closed）。 */
    fun requirePublicAddresses(addresses: List<InetAddress>): List<InetAddress> {
        if (addresses.isEmpty()) {
            throw UnknownHostException("dns-empty")
        }
        addresses.forEach { requirePublicAddress(it) }
        return addresses
    }

    fun requirePublicAddress(address: InetAddress) {
        if (!isPublicAddress(address)) {
            throw UnknownHostException("non-public-address: ${address.hostAddress}")
        }
    }

    /**
     * 预检主机：经 [dns] 解析并要求**全部**地址满足 [isPublicAddress]。
     * 任何失败（空主机、解析异常、不满足策略的地址）都返回 false（fail-closed），
     * 并触发一次阻断审计事件；通过时触发一次放行事件（purpose 由调用方给出）。
     *
     * @param isPublicAddress 地址策略，默认 [PublicNetwork.isPublicAddress]（严格公网）；
     *                        仅测试可显式注入宽松实现，生产默认不得放宽。
     */
    fun verifyPublicHost(
        dns: Dns,
        host: String?,
        purpose: String,
        audit: WebNetworkAudit?,
        isPublicAddress: (InetAddress) -> Boolean = PublicNetwork::isPublicAddress,
    ): Boolean {
        val normalized = host?.trim()?.removeSurrounding("[", "]")?.lowercase().orEmpty()
        if (normalized.isEmpty()) {
            audit?.onEvent(WebNetworkAuditEvent(purpose, host.orEmpty(), allowed = false, "empty-host"))
            return false
        }
        return try {
            val addresses = dns.lookup(normalized)
            if (addresses.isEmpty() || addresses.any { !isPublicAddress(it) }) {
                audit?.onEvent(
                    WebNetworkAuditEvent(purpose, normalized, allowed = false, "non-public-address"),
                )
                false
            } else {
                audit?.onEvent(WebNetworkAuditEvent(purpose, normalized, allowed = true, null))
                true
            }
        } catch (t: Throwable) {
            audit?.onEvent(WebNetworkAuditEvent(purpose, normalized, allowed = false, "dns-lookup-failed"))
            false
        }
    }
}

/**
 * OkHttp [Dns] 实现：resolver 可注入（默认 [Dns.SYSTEM]）。
 *
 * lookup 之后拒绝任何私有/回环/链路本地/多播/未指定/ULA/IPv4-mapped 私有地址；
 * 只有整批通过才原样返回——OkHttp 连接层随后使用的就是这批已验证公网地址，
 * 因此“先校验、后由 OkHttp 独立解析”的 rebinding 窗口被消除。
 */
class PublicDns(
    private val resolver: Dns = Dns.SYSTEM,
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        PublicNetwork.requirePublicAddresses(resolver.lookup(hostname))
}
