package com.zhuli.assistant.websearch

import com.google.common.truth.Truth.assertThat
import java.net.InetAddress
import java.net.UnknownHostException
import okhttp3.Dns
import org.junit.Assert.assertThrows
import org.junit.Test

/** R-09：公网/私网地址判定、PublicDns 拒绝行为、预检与审计。 */
class PublicNetworkTest {
    private fun addr(ip: String): InetAddress = InetAddress.getByName(ip)

    private fun dnsOf(block: (String) -> List<InetAddress>): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = block(hostname)
    }

    @Test
    fun publicIpv4AddressesAreAllowed() {
        for (ip in listOf(
            "8.8.8.8", "1.1.1.1", "172.32.0.1", "172.15.255.255",
            "100.128.0.1", "198.20.0.1", "223.255.255.255",
        )) {
            assertThat(PublicNetwork.isPublicAddress(addr(ip))).isTrue()
        }
    }

    @Test
    fun privateIpv4AddressesAreBlocked() {
        for (ip in listOf(
            "0.0.0.0", "0.1.2.3", // 0/8
            "10.0.0.1", "10.255.255.255", // 10/8
            "100.64.0.1", "100.127.255.254", // 100.64/10 CGN
            "127.0.0.1", "127.255.255.255", // 127/8
            "169.254.169.254", // 169.254/16
            "172.16.0.1", "172.31.255.255", // 172.16/12
            "192.168.1.1", // 192.168/16
            "198.18.0.1", "198.19.255.255", // 198.18/15
            "224.0.0.1", // 224/4 多播
            "240.0.0.1", "255.255.255.255", // 240/4 保留
        )) {
            assertThat(PublicNetwork.isPublicAddress(addr(ip))).isFalse()
        }
    }

    @Test
    fun privateIpv6AddressesAreBlocked() {
        for (ip in listOf("::", "::1", "fc00::1", "fd12:3456::789", "fe80::1", "ff02::1")) {
            assertThat(PublicNetwork.isPublicAddress(addr(ip))).isFalse()
        }
        assertThat(PublicNetwork.isPublicAddress(addr("2606:4700:4700::1111"))).isTrue()
    }

    @Test
    fun ipv4MappedAddressesFollowInnerIpv4() {
        // IPv4-mapped 私有地址同样阻断。
        assertThat(PublicNetwork.isPublicAddress(addr("::ffff:127.0.0.1"))).isFalse()
        assertThat(PublicNetwork.isPublicAddress(addr("::ffff:10.1.2.3"))).isFalse()
        assertThat(PublicNetwork.isPublicAddress(addr("::ffff:192.168.0.1"))).isFalse()
        // IPv4-mapped 公网地址放行。
        assertThat(PublicNetwork.isPublicAddress(addr("::ffff:8.8.8.8"))).isTrue()
    }

    @Test
    fun publicDnsRejectsPrivateMixedAndEmptyAnswers() {
        // 混合应答（公网 + 私网）整批拒绝。
        val mixed = PublicDns(dnsOf { hostname -> listOf(addr("8.8.8.8"), addr("10.0.0.1")) })
        val mixedError = assertThrows(UnknownHostException::class.java) {
            mixed.lookup("rebinding.example")
        }
        assertThat(mixedError.message).contains("non-public-address")

        // 全私网应答拒绝。
        val privateOnly = PublicDns(dnsOf { hostname -> listOf(addr("192.168.0.1")) })
        assertThrows(UnknownHostException::class.java) {
            privateOnly.lookup("evil.example")
        }

        // 空应答按解析失败处理（fail-closed）。
        val empty = PublicDns(dnsOf { hostname -> emptyList() })
        val emptyError = assertThrows(UnknownHostException::class.java) {
            empty.lookup("empty.example")
        }
        assertThat(emptyError.message).contains("dns-empty")
    }

    @Test
    fun publicDnsReturnsVerifiedPublicAddressesFromInjectedResolver() {
        val publicAddr = addr("8.8.8.8")
        val dns = PublicDns(dnsOf { hostname -> listOf(publicAddr) })
        val resolved = dns.lookup("example.com")
        // 返回的就是注入 resolver 给出的同一批已验证地址（引用相等）。
        assertThat(resolved).containsExactly(publicAddr)
        assertThat(PublicNetwork.requirePublicAddresses(resolved)).containsExactly(publicAddr)
    }

    @Test
    fun verifyPublicHostFailsClosedAndAuditsEveryOutcome() {
        val events = mutableListOf<WebNetworkAuditEvent>()
        val audit = WebNetworkAudit { events += it }

        // 私网应答 → false + 阻断事件。
        val privateDns = dnsOf { hostname -> listOf(addr("127.0.0.1")) }
        assertThat(PublicNetwork.verifyPublicHost(privateDns, "rebind.example", WebAuditPurposes.PAGE_READ, audit))
            .isFalse()
        assertThat(events.single()).isEqualTo(
            WebNetworkAuditEvent(WebAuditPurposes.PAGE_READ, "rebind.example", allowed = false, "non-public-address"),
        )

        // 解析异常 → false + 阻断事件。
        val failingDns = dnsOf { hostname -> throw RuntimeException("dns down") }
        assertThat(PublicNetwork.verifyPublicHost(failingDns, "down.example", WebAuditPurposes.PAGE_READ, audit))
            .isFalse()
        assertThat(events.last().allowed).isFalse()
        assertThat(events.last().reason).isEqualTo("dns-lookup-failed")

        // 空主机 → false + 阻断事件。
        assertThat(PublicNetwork.verifyPublicHost(failingDns, "", WebAuditPurposes.PAGE_READ, audit)).isFalse()

        // 公网应答 → true + 放行事件。
        val publicDns = dnsOf { hostname -> listOf(addr("8.8.8.8")) }
        assertThat(PublicNetwork.verifyPublicHost(publicDns, "ok.example", WebAuditPurposes.PAGE_READ, audit))
            .isTrue()
        assertThat(events.last()).isEqualTo(
            WebNetworkAuditEvent(WebAuditPurposes.PAGE_READ, "ok.example", allowed = true, null),
        )
    }
}
