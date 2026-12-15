package com.darkflix.tv.core

import java.util.Locale

/**
 * True when [host] designates a machine on the local network or the device itself, or when it cannot be
 * trusted to be a public name. Used in two opposite directions:
 *
 * - Jellyfin may use cleartext `http://` only towards such hosts (a LAN server is the point of the provider);
 * - the Anime-Sama connector refuses to fetch from them (a remote page must never steer the app to the LAN).
 *
 * Covered: `localhost` and `*.localhost`, `*.local`, `*.lan`, `*.internal` (Docker), `*.home.arpa`,
 * single-label names (`nas`, `jellyfin`), IPv4 loopback, `0/8`, `10/8`, `172.16/12`, `192.168/16`,
 * link-local `169.254/16` and carrier-grade NAT `100.64/10` (Tailscale); IPv6 loopback, unspecified,
 * ULA `fc00::/7`, link-local `fe80::/10`, site-local `fec0::/10`, and IPv4-mapped, IPv4-compatible or
 * NAT64 forms of the IPv4 ranges above.
 *
 * A host whose last label looks numeric but that is not a canonical dotted quad (`2130706433`, `0x7f.1`,
 * `017700000001`, `127.1`) is treated as local: many resolvers read those as IPv4 addresses.
 *
 * The comparison ignores case, a trailing dot, the `[ ]` around an IPv6 literal and an IPv6 zone id.
 */
fun isPrivateOrLocalHost(host: String): Boolean {
    val name = normalizeHost(host)
    return when {
        name.isEmpty() -> true
        ':' in name -> parseIpv6(name)?.let(::isPrivateOrLocalAddress) ?: true
        hasLocalSuffix(name) -> true
        '.' !in name -> true
        looksNumeric(name.substringAfterLast('.')) ->
            parseCanonicalIpv4(name)?.let(::isPrivateOrLocalAddress) ?: true
        else -> false
    }
}

/**
 * Classifies a raw address: 4 bytes for IPv4, 16 for IPv6. Any other length is considered unsafe. Shared by
 * [isPrivateOrLocalHost] (literals) and [SafeDns] (resolved addresses).
 */
fun isPrivateOrLocalAddress(address: ByteArray): Boolean = when (address.size) {
    IPV4_SIZE -> isPrivateOrLocalIpv4(address)
    IPV6_SIZE -> isPrivateOrLocalIpv6(address)
    else -> true
}

private const val IPV4_SIZE = 4
private const val IPV6_SIZE = 16
private val LOCAL_SUFFIXES = listOf(".localhost", ".local", ".lan", ".internal", ".home.arpa")

private fun normalizeHost(host: String): String {
    val unbracketed = host.trim().lowercase(Locale.ROOT).removePrefix("[").removeSuffix("]")
    val withoutZone = if (':' in unbracketed) unbracketed.substringBefore('%') else unbracketed
    return withoutZone.trimEnd('.')
}

private fun hasLocalSuffix(name: String): Boolean =
    name == "localhost" || name == "home.arpa" || LOCAL_SUFFIXES.any(name::endsWith)

private fun looksNumeric(label: String): Boolean =
    label.isNotEmpty() && (label.startsWith("0x") || label.all { it in '0'..'9' })

/** Four decimal labels in 0..255 without leading zeros (a leading zero means octal to some parsers). */
private fun parseCanonicalIpv4(name: String): ByteArray? {
    val labels = name.split('.')
    if (labels.size != IPV4_SIZE) return null
    val bytes = ByteArray(IPV4_SIZE)
    for ((index, label) in labels.withIndex()) {
        val canonical = label == "0" || (label.length in 1..3 && label[0] in '1'..'9')
        val value = label.takeIf { canonical && it.all { c -> c in '0'..'9' } }?.toIntOrNull() ?: return null
        if (value > 255) return null
        bytes[index] = value.toByte()
    }
    return bytes
}

private fun isPrivateOrLocalIpv4(address: ByteArray): Boolean {
    val first = address[0].toInt() and 0xFF
    val second = address[1].toInt() and 0xFF
    return first == 0 || first == 10 || first == 127 ||
        (first == 100 && second in 64..127) ||
        (first == 169 && second == 254) ||
        (first == 172 && second in 16..31) ||
        (first == 192 && second == 168)
}

private fun isPrivateOrLocalIpv6(address: ByteArray): Boolean {
    val first = address[0].toInt() and 0xFF
    val second = address[1].toInt() and 0xFF
    val leadingZeros = (0 until 10).all { address[it].toInt() == 0 }
    val mapped = leadingZeros && address[10] == FF && address[11] == FF
    val compatible = leadingZeros && address[10].toInt() == 0 && address[11].toInt() == 0
    val nat64 = first == 0x00 && second == 0x64 && address[2] == FF && address[3] == 0x9B.toByte() &&
        (4 until 12).all { address[it].toInt() == 0 }
    return when {
        mapped || compatible || nat64 -> isPrivateOrLocalIpv4(address.copyOfRange(12, 16))
        (first and 0xFE) == 0xFC -> true // fc00::/7 unique local
        first == 0xFE && (second and 0xC0) == 0x80 -> true // fe80::/10 link-local
        first == 0xFE && (second and 0xC0) == 0xC0 -> true // fec0::/10 site-local (deprecated)
        else -> false
    }
}

private const val FF: Byte = -1

/** Parses an IPv6 literal (no brackets, no zone) into 16 bytes, or null when malformed. */
private fun parseIpv6(text: String): ByteArray? {
    val literal = replaceIpv4Tail(text) ?: return null
    if (literal.indexOf("::") != literal.lastIndexOf("::")) return null
    val parts = literal.split("::", limit = 2)
    val head = parts[0].toGroups() ?: return null
    val groups = if (parts.size == 1) {
        head.takeIf { it.size == 8 } ?: return null
    } else {
        val tail = parts[1].toGroups() ?: return null
        if (head.size + tail.size > 7) return null
        head + List(8 - head.size - tail.size) { 0 } + tail
    }
    return ByteArray(IPV6_SIZE) { index ->
        val group = groups[index / 2]
        (if (index % 2 == 0) group shr 8 else group and 0xFF).toByte()
    }
}

/** Rewrites a trailing dotted quad (`::ffff:1.2.3.4`) as two hex groups. */
private fun replaceIpv4Tail(text: String): String? {
    if ('.' !in text) return text
    val colon = text.lastIndexOf(':')
    val quad = parseCanonicalIpv4(text.substring(colon + 1)) ?: return null
    fun group(high: Byte, low: Byte) = "%x".format(((high.toInt() and 0xFF) shl 8) or (low.toInt() and 0xFF))
    return text.substring(0, colon + 1) + group(quad[0], quad[1]) + ":" + group(quad[2], quad[3])
}

private fun String.toGroups(): List<Int>? {
    if (isEmpty()) return emptyList()
    return split(':').map { part ->
        if (part.length !in 1..4 || !part.all { it in '0'..'9' || it in 'a'..'f' }) return null
        part.toInt(16)
    }
}
