package com.darkflix.tv.core

import org.junit.Assert.assertEquals
import org.junit.Test

class HostClassifierTest {
    private fun check(expected: Boolean, hosts: List<String>) {
        hosts.forEach { host ->
            assertEquals("isPrivateOrLocalHost(\"$host\")", expected, isPrivateOrLocalHost(host))
        }
    }

    @Test
    fun localNamesAndSuffixesAreLocal() = check(
        true,
        listOf(
            "localhost", "LOCALHOST", "localhost.", "app.localhost", "printer.local", "nas.lan",
            "db.internal", "host.docker.internal", "media.home.arpa", "home.arpa",
        ),
    )

    @Test
    fun singleLabelNamesAreLocal() = check(true, listOf("nas", "jellyfin", "NAS.", "my-server", ""))

    @Test
    fun privateIpv4RangesAreLocal() = check(
        true,
        listOf(
            "127.0.0.1", "127.255.255.254", "0.0.0.0", "0.1.2.3", "10.0.0.1", "10.255.255.255",
            "172.16.0.1", "172.31.255.255", "192.168.0.1", "192.168.1.10", "169.254.169.254",
            "100.64.0.1", "100.100.100.100", "100.127.255.255",
        ),
    )

    @Test
    fun publicIpv4AndBoundariesAreNotLocal() = check(
        false,
        listOf(
            "8.8.8.8", "1.1.1.1", "11.0.0.1", "126.255.255.255", "128.0.0.1", "172.15.255.255", "172.32.0.0",
            "192.167.1.1", "192.169.0.1", "169.253.1.1", "169.255.0.1", "100.63.255.255", "100.128.0.0",
            "223.255.255.255",
        ),
    )

    @Test
    fun ipv6LoopbackUnspecifiedUlaAndLinkLocalAreLocal() = check(
        true,
        listOf(
            "::1", "[::1]", "::", "0:0:0:0:0:0:0:1", "0000:0000:0000:0000:0000:0000:0000:0001",
            "fc00::1", "FD12:3456:789a::1", "fdff:ffff::", "fe80::1", "[fe80::1%eth0]", "febf::1", "fec0::1",
        ),
    )

    @Test
    fun publicIpv6IsNotLocal() = check(
        false,
        listOf("2001:4860:4860::8888", "[2606:4700:4700::1111]", "2a00:1450::1", "fe00::1"),
    )

    @Test
    fun ipv4MappedAndTranslatedIpv6FollowTheEmbeddedAddress() {
        check(
            true,
            listOf(
                "::ffff:127.0.0.1", "::ffff:10.1.2.3", "::ffff:192.168.1.1", "::ffff:100.64.0.1",
                "0:0:0:0:0:ffff:7f00:1", "::ffff:a00:1", "::127.0.0.1", "64:ff9b::192.168.0.1",
            ),
        )
        check(false, listOf("::ffff:8.8.8.8", "::ffff:808:808", "::8.8.8.8", "64:ff9b::808:808"))
    }

    @Test
    fun malformedIpv6IsTreatedAsLocal() = check(
        true,
        listOf("::g", "1:2:3", "1:2:3:4:5:6:7:8:9", "1::2::3", ":::", "12345::1", "::ffff:1.2.3", "::ffff:1.2.3.999", "+1::1"),
    )

    @Test
    fun nonCanonicalNumericHostsAreSuspicious() = check(
        true,
        listOf(
            "2130706433", "0x7f.1", "0x7f000001", "127.1", "127.0.1", "017700000001", "0177.0.0.1",
            "010.0.0.1", "1.2.3.4.5", "256.1.1.1", "08.8.8.8", "8.8.8", "1.2.3.0x4", "example.123",
        ),
    )

    @Test
    fun publicNamesAreNotLocal() = check(
        false,
        listOf(
            "example.com", "Example.COM.", "jf.example.com", "anime-sama.tv", "www.voe.sx", "a.b.c.d.example.org",
            "xn--bcher-kva.example", "localhost.example.com", "mylocal.com", "notlan.net", "internal.example.com",
        ),
    )
}
