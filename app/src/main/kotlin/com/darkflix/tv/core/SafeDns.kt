package com.darkflix.tv.core

import okhttp3.Dns
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * DNS resolver that refuses names pointing into the local network (DNS rebinding defence).
 *
 * A URL check on the host name alone is not enough: an attacker-controlled public name can resolve to
 * `127.0.0.1` or `192.168.x.x`. The lookup goes through [delegate] and fails with [UnknownHostException]
 * when ANY returned address is loopback, wildcard, link-local, site-local, unique-local, carrier-grade NAT,
 * multicast or otherwise private (see [isPrivateOrLocalAddress]). Rejecting the whole answer, not only the
 * bad entries, stops an attacker from mixing one public address with a private one.
 *
 * Install it only on clients that talk to remote third-party sites (Anime-Sama), never globally and never
 * on the Jellyfin client, whose purpose is to reach a server on the LAN. OkHttp does not call a [Dns] for
 * IP literals, so literal hosts must still be screened with [isPrivateOrLocalHost].
 */
class SafeDns(private val delegate: Dns = Dns.SYSTEM) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = delegate.lookup(hostname)
        if (addresses.any(::isUnsafeAddress)) {
            throw UnknownHostException("Refused: the host resolves to a private or local address.")
        }
        return addresses
    }
}

/** True for any address a remote site must never be able to steer the app to. */
internal fun isUnsafeAddress(address: InetAddress): Boolean =
    address.isAnyLocalAddress ||
        address.isLoopbackAddress ||
        address.isLinkLocalAddress ||
        address.isSiteLocalAddress ||
        address.isMulticastAddress ||
        isPrivateOrLocalAddress(address.address)
