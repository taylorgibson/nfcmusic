package dev.taylorgibson.nfcmusic.net

import java.net.URI

/**
 * Guards against sending the Plex X-Plex-Token to a server over cleartext http
 * when that server is not on the local network — which would expose the token
 * (a query-string parameter) to anyone between here and the public internet.
 *
 * Cleartext to a private/LAN address is allowed (Plex commonly runs http on the
 * LAN, and Sonos requires it); anything remote must use https.
 */
object UrlSafety {

    /** True if it is safe to send a credential to [rawUrl] given its scheme/host. */
    fun isCredentialTransportSafe(rawUrl: String): Boolean {
        val text = rawUrl.trim()
        if (text.isEmpty()) return true  // nothing to send yet
        val uri = try {
            URI(if (text.contains("://")) text else "http://$text")
        } catch (_: Exception) {
            return false
        }
        if (uri.scheme?.lowercase() == "https") return true
        val host = uri.host?.trim()?.trim('[', ']')?.lowercase() ?: return false
        return isPrivateHost(host)
    }

    /** LAN / loopback / link-local / CGNAT (Tailscale) / mDNS names. */
    fun isPrivateHost(rawHost: String): Boolean {
        val host = rawHost.trimEnd('.')
        if (host == "localhost") return true
        if (LOCAL_TLDS.any { host.endsWith(it) }) return true
        // Single-label hostname (no dot, not an IPv6 literal) → local device name.
        if (!host.contains('.') && !host.contains(':')) return true

        ipv4Octets(host)?.let { octets ->
            val a = octets[0]
            val b = octets[1]
            return when {
                a == 10 -> true                       // 10.0.0.0/8
                a == 127 -> true                       // loopback
                a == 192 && b == 168 -> true           // 192.168.0.0/16
                a == 172 && b in 16..31 -> true        // 172.16.0.0/12
                a == 169 && b == 254 -> true           // link-local
                a == 100 && b in 64..127 -> true       // CGNAT (Tailscale et al.)
                else -> false
            }
        }

        // IPv6 loopback / unique-local / link-local.
        if (host == "::1") return true
        if (host.startsWith("fc") || host.startsWith("fd")) return true
        if (host.startsWith("fe80")) return true

        return false
    }

    private val LOCAL_TLDS = listOf(".local", ".lan", ".home", ".internal", ".home.arpa")

    private fun ipv4Octets(host: String): List<Int>? {
        val parts = host.split(".")
        if (parts.size != 4) return null
        val octets = parts.map { it.toIntOrNull() ?: return null }
        return if (octets.all { it in 0..255 }) octets else null
    }
}
