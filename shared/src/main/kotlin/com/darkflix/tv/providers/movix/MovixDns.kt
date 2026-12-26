package com.darkflix.tv.providers.movix

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

internal class MovixDns(
    private val system: Dns = Dns.SYSTEM,
    private val encrypted: Dns = cloudflare(),
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : Dns {
    private data class Cached(val addresses: List<InetAddress>, val expiresAt: Long)

    private val cache = ConcurrentHashMap<String, Cached>()

    @Volatile
    private var systemOnlyUntil = 0L

    override fun lookup(hostname: String): List<InetAddress> {
        if (isLocalName(hostname)) return ipv4First(system.lookup(hostname))

        val now = nowMillis()
        cache[hostname]?.let { if (now < it.expiresAt) return it.addresses }

        if (now >= systemOnlyUntil) {
            try {
                return ipv4First(encrypted.lookup(hostname)).also { addresses ->
                    if (addresses.isEmpty()) throw UnknownHostException()
                    cache[hostname] = Cached(addresses, now + CACHE_MS)
                }
            } catch (error: Exception) {
                if (error !is UnknownHostException || error.cause != null) {
                    systemOnlyUntil = nowMillis() + SYSTEM_FALLBACK_MS
                }
            }
        }

        return ipv4First(system.lookup(hostname)).also { addresses ->
            if (addresses.isNotEmpty()) cache[hostname] = Cached(addresses, now + CACHE_MS)
        }
    }

    private fun isLocalName(hostname: String): Boolean =
        hostname.contains(':') ||
            hostname.all { it.isDigit() || it == '.' } ||
            hostname.equals("localhost", ignoreCase = true) ||
            hostname.endsWith(".local", ignoreCase = true)

    private fun ipv4First(addresses: List<InetAddress>): List<InetAddress> =
        addresses.filterIsInstance<Inet4Address>().ifEmpty { addresses }

    private companion object {
        const val CACHE_MS = 120_000L
        const val SYSTEM_FALLBACK_MS = 60_000L

        fun cloudflare(): Dns {
            val bootstrap = OkHttpClient.Builder()
                .connectTimeout(3, TimeUnit.SECONDS)
                .callTimeout(5, TimeUnit.SECONDS)
                .build()
            return DnsOverHttps.Builder()
                .client(bootstrap)
                .url("https://cloudflare-dns.com/dns-query".toHttpUrl())
                .bootstrapDnsHosts(
                    listOf("1.1.1.1", "1.0.0.1", "2606:4700:4700::1111", "2606:4700:4700::1001")
                        .map(InetAddress::getByName),
                )
                .includeIPv6(true)
                .resolvePrivateAddresses(true)
                .build()
        }
    }
}
