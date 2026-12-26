package com.darkflix.tv.core

import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

class SafeDnsTest {
    /** Literal-only addresses: no resolver is ever involved. */
    private fun ip(text: String): InetAddress = InetAddress.getByName(text)

    private fun fakeDns(answer: (String) -> List<InetAddress>) = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = answer(hostname)
    }

    private fun dnsReturning(vararg addresses: String): SafeDns =
        SafeDns(fakeDns { addresses.map(::ip) })

    @Test
    fun publicAddressesPassThroughUnchanged() {
        val result = dnsReturning("93.184.216.34", "2606:2800:220:1:248:1893:25c8:1946").lookup("example.com")

        assertEquals(listOf(ip("93.184.216.34"), ip("2606:2800:220:1:248:1893:25c8:1946")), result)
    }

    @Test
    fun anyUnsafeAddressRejectsTheWholeAnswer() {
        listOf(
            "127.0.0.1", "127.1.2.3", "0.0.0.0", "::1", "::", "10.1.2.3", "172.16.5.5", "172.31.0.1",
            "192.168.1.20", "169.254.169.254", "100.64.0.1", "100.100.100.100", "fe80::1", "fc00::1", "fd00::5",
            "::ffff:127.0.0.1", "::ffff:192.168.0.1", "224.0.0.1", "ff02::1", "fec0::1",
        ).forEach { unsafe ->
            assertThrows("$unsafe alone", UnknownHostException::class.java) {
                dnsReturning(unsafe).lookup("evil.example")
            }
            assertThrows("$unsafe mixed with a public address", UnknownHostException::class.java) {
                dnsReturning("93.184.216.34", unsafe).lookup("evil.example")
            }
        }
    }

    @Test
    fun classifiesResolvedAddresses() {
        listOf("8.8.8.8", "1.1.1.1", "100.63.255.255", "100.128.0.1", "172.15.0.1", "172.32.0.1", "2001:4860:4860::8888")
            .forEach { assertFalse(it, isUnsafeAddress(ip(it))) }
        listOf("127.0.0.1", "100.64.0.1", "100.127.255.255", "192.168.0.1", "169.254.0.1", "::1", "fd12::1")
            .forEach { assertTrue(it, isUnsafeAddress(ip(it))) }
    }

    @Test
    fun theErrorDoesNotRevealTheHostOrTheAddress() {
        val error = assertThrows(UnknownHostException::class.java) {
            dnsReturning("192.168.1.20").lookup("secret-name.example")
        }

        assertFalse(error.message.orEmpty().contains("secret-name"))
        assertFalse(error.message.orEmpty().contains("192.168"))
    }

    @Test
    fun resolverFailuresPropagateAsTheyAre() {
        val dns = SafeDns(fakeDns { throw UnknownHostException("nxdomain") })

        assertThrows(UnknownHostException::class.java) { dns.lookup("missing.example") }
    }
}
