package com.darkflix.tv.providers.movix

import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

class MovixDnsTest {
    private fun ip(value: String): InetAddress = InetAddress.getByName(value)
    private fun fakeDns(lookup: (String) -> List<InetAddress>) = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = lookup(hostname)
    }

    @Test
    fun `uses encrypted DNS first and prefers IPv4`() {
        var encryptedLookups = 0
        val dns = MovixDns(
            system = fakeDns { error("System DNS should not be used") },
            encrypted = fakeDns {
                encryptedLookups++
                listOf(ip("2606:4700:4700::1111"), ip("1.1.1.1"))
            },
        )

        assertEquals(listOf(ip("1.1.1.1")), dns.lookup("api.movix.ninja"))
        assertEquals(listOf(ip("1.1.1.1")), dns.lookup("api.movix.ninja"))
        assertEquals(1, encryptedLookups)
    }

    @Test
    fun `falls back to system DNS when encrypted DNS is unavailable`() {
        val dns = MovixDns(
            system = fakeDns { listOf(ip("203.0.113.12")) },
            encrypted = fakeDns {
                throw UnknownHostException("DoH unavailable").apply { initCause(IllegalStateException("offline")) }
            },
        )

        assertEquals(listOf(ip("203.0.113.12")), dns.lookup("api.movix.ninja"))
    }

    @Test
    fun `uses system DNS for local names without querying encrypted DNS`() {
        var encryptedLookups = 0
        val dns = MovixDns(
            system = fakeDns { listOf(ip("192.168.1.10")) },
            encrypted = fakeDns {
                encryptedLookups++
                error("Local names must not use encrypted DNS")
            },
        )

        assertEquals(listOf(ip("192.168.1.10")), dns.lookup("jellyfin.local"))
        assertEquals(0, encryptedLookups)
    }

    @Test
    fun `propagates the system resolver failure after DoH cannot resolve a name`() {
        val dns = MovixDns(
            system = fakeDns { throw UnknownHostException("missing") },
            encrypted = fakeDns { throw UnknownHostException("NXDOMAIN") },
        )

        assertThrows(UnknownHostException::class.java) { dns.lookup("missing.example") }
    }
}
