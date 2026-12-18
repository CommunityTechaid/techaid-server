package cta.app.config

import com.google.common.net.InetAddresses
import jakarta.servlet.http.HttpServletRequest
import org.springframework.beans.factory.annotation.Value
import org.springframework.security.web.util.matcher.IpAddressMatcher
import org.springframework.stereotype.Component
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import java.net.Inet6Address
import java.security.MessageDigest

/**
 * Resolves the originating client IP for the current request, for use as a rate-limit key.
 *
 * `request.remoteAddr` is the immediate peer as Tomcat's RemoteIpValve sees it
 * (`server.forward-headers-strategy: NATIVE`): the valve walks X-Forwarded-For from the right,
 * skipping the container-app ingress hop (a private / 100.64.0.0/10 address, inside Spring Boot's
 * default `internal-proxies`), and stops at the first public address. For traffic that came
 * through Cloudflare that is the Cloudflare edge; for a request sent straight to the origin FQDN
 * it is the caller itself. (Measured in production access logs: every request via
 * api.communitytechaid.org.uk logs a Cloudflare edge address.)
 *
 * So `CF-Connecting-IP` is honoured only when that peer is inside Cloudflare's published ranges.
 * From any other peer the header is attacker-chosen and is ignored, and the peer address is the
 * key. Returns "unknown" outside a request context.
 *
 * The public API gateway (techaid-server-public, a Cloudflare Worker) calls the API itself, so for
 * its requests `CF-Connecting-IP` is the Worker's egress address, the same for every visitor
 * (measured on UAT 2026-12-18). The gateway sends the visitor's address as [GATEWAY_CLIENT_IP_HEADER]
 * with a shared secret in [GATEWAY_AUTH_HEADER] (`cta.gateway.secrets`, comma-separated for
 * rotation). That address is used only when the peer is Cloudflare, the secret matches and the
 * value is an IP literal; otherwise the rules above apply.
 *
 * Works during GraphQL execution because the servlet request is available via
 * RequestContextHolder (same mechanism as GraphQlTelemetryInterceptor).
 */
@Component
class ClientIpResolver(
    @Value("\${cta.gateway.secrets:}") gatewaySecrets: String,
) {
    private val acceptedGatewaySecrets: List<ByteArray> =
        gatewaySecrets
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { it.toByteArray(Charsets.UTF_8) }

    fun resolve(): String {
        val attributes =
            RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes
                ?: return "unknown"
        return resolve(attributes.request)
    }

    /** For callers that run before the request is bound to [RequestContextHolder] (servlet filters). */
    fun resolve(request: HttpServletRequest): String {
        val peer = request.remoteAddr ?: return "unknown"
        if (!isCloudflare(peer)) return peer
        gatewayClientIp(request)?.let { return it }
        val cfConnectingIp = request.getHeader("CF-Connecting-IP")
        if (!cfConnectingIp.isNullOrBlank()) return cfConnectingIp.trim()
        return peer
    }

    /**
     * True when the current request came from the public gateway: a Cloudflare peer presenting one
     * of the accepted gateway secrets. The gateway verifies a Turnstile token on every mutation
     * before forwarding it (failing closed), so callers may skip their own check for such requests.
     */
    fun isGatewayRequest(): Boolean {
        val attributes =
            RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes
                ?: return false
        return isGatewayRequest(attributes.request)
    }

    /** For callers that run before the request is bound to [RequestContextHolder] (servlet filters). */
    fun isGatewayRequest(request: HttpServletRequest): Boolean {
        val peer = request.remoteAddr ?: return false
        return isCloudflare(peer) && gatewayAuthenticated(request)
    }

    private fun gatewayAuthenticated(request: HttpServletRequest): Boolean {
        if (acceptedGatewaySecrets.isEmpty()) return false
        val presented = request.getHeader(GATEWAY_AUTH_HEADER) ?: return false
        val bytes = presented.toByteArray(Charsets.UTF_8)
        // No short-circuit: every accepted secret is compared, so timing does not reveal which matched.
        var ok = false
        for (secret in acceptedGatewaySecrets) {
            if (MessageDigest.isEqual(secret, bytes)) ok = true
        }
        return ok
    }

    private fun gatewayClientIp(request: HttpServletRequest): String? {
        if (!gatewayAuthenticated(request)) return null
        val clientIp = request.getHeader(GATEWAY_CLIENT_IP_HEADER)?.trim() ?: return null
        return clientIp.takeIf { InetAddresses.isInetAddress(it) }
    }

    /**
     * The key the public rate limiters count against: [resolve], with IPv6 callers grouped by
     * their /64. One IPv6 subscriber is normally handed a whole /64, so keying on the full address
     * let a single caller take a fresh bucket per request and fill a limiter's key cap. Turnstile
     * still gets the exact address from [resolve].
     */
    fun rateLimitKey(): String = rateLimitKeyFor(resolve())

    private fun isCloudflare(address: String): Boolean =
        CLOUDFLARE_MATCHERS.any {
            try {
                it.matches(address)
            } catch (e: IllegalArgumentException) {
                // Not an IP literal; never treat it as Cloudflare.
                false
            }
        }

    companion object {
        const val GATEWAY_AUTH_HEADER = "X-CTA-Gateway-Auth"
        const val GATEWAY_CLIENT_IP_HEADER = "X-CTA-Client-IP"

        /** IPv6 literals become their /64 prefix; anything else is returned unchanged. */
        fun rateLimitKeyFor(address: String): String {
            // InetAddresses never does a DNS lookup, unlike InetAddress.getByName.
            if (!InetAddresses.isInetAddress(address)) return address
            val parsed = InetAddresses.forString(address)
            if (parsed !is Inet6Address) return address
            val prefix = parsed.address.copyOf().also { it.fill(0, 8, 16) }
            return InetAddresses.toAddrString(Inet6Address.getByAddress(null, prefix, null)) + "/64"
        }

        /**
         * Cloudflare's published edge ranges, fetched 2026-10-24 from
         * https://www.cloudflare.com/ips-v4 and https://www.cloudflare.com/ips-v6.
         *
         * Embedded rather than fetched at runtime so a cold start never depends on an outbound
         * call. To refresh: re-fetch both URLs and replace this list. Cloudflare changes it
         * rarely and announces changes in advance. A stale list fails closed, not open: an unlisted
         * edge is treated as an ordinary peer, so clients behind it share that edge's bucket
         * (stricter throttling) until the list is updated.
         */
        val CLOUDFLARE_RANGES =
            listOf(
                "173.245.48.0/20",
                "103.21.244.0/22",
                "103.22.200.0/22",
                "103.31.4.0/22",
                "141.101.64.0/18",
                "108.162.192.0/18",
                "190.93.240.0/20",
                "188.114.96.0/20",
                "197.234.240.0/22",
                "198.41.128.0/17",
                "162.158.0.0/15",
                "104.16.0.0/13",
                "104.24.0.0/14",
                "172.64.0.0/13",
                "131.0.72.0/22",
                "2400:cb00::/32",
                "2606:4700::/32",
                "2803:f800::/32",
                "2405:b500::/32",
                "2405:8100::/32",
                "2a06:98c0::/29",
                "2c0f:f248::/32",
            )

        private val CLOUDFLARE_MATCHERS = CLOUDFLARE_RANGES.map { IpAddressMatcher(it) }
    }
}
