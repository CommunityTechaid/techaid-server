package cta.app.config

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.web.filter.OncePerRequestFilter
import java.security.MessageDigest

/**
 * `cta.origin-auth.mode` (env `ORIGIN_AUTH_MODE`): `off` (default), `log`, or `enforce`.
 */
enum class OriginAuthMode {
    OFF,
    LOG,
    ENFORCE,
    ;

    companion object {
        /** Blank means [OFF]; anything that is not one of the three values is a startup error. */
        fun parse(raw: String?): OriginAuthMode {
            val value = raw?.trim().orEmpty()
            if (value.isEmpty()) return OFF
            return entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
                ?: error("Unknown ORIGIN_AUTH_MODE '$value' (cta.origin-auth.mode). Use off, log or enforce.")
        }
    }
}

/**
 * Optional check that a request arrived through our CDN edge, which adds a shared-secret header
 * ([HEADER]) to every request it forwards. See [OriginAuthMode] for the modes.
 *
 * Runs after [AccessLoggingFilter] (so a refusal is still access-logged) and before
 * [UnknownPathFilter] and Spring Security. A CORS preflight is treated like any other request: the
 * CDN adds the header to those too.
 *
 * Exempt in every mode: the health probe paths in [EXEMPT_PATHS]. The platform's probes reach the
 * container directly, not through the CDN, so they never carry the header. Keep the list minimal.
 *
 * Log mode writes one WARN per unverified request, on this class's logger, with the message
 * prefix `origin-auth: missing` or `origin-auth: mismatch`. The header value is never logged.
 */
class OriginAuthFilter(
    private val mode: OriginAuthMode,
    secrets: List<String>,
    private val clientIp: ClientIpResolver,
) : OncePerRequestFilter() {
    private val accepted: List<ByteArray> = secrets.filter { it.isNotBlank() }.map { it.toByteArray(Charsets.UTF_8) }

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        if (mode == OriginAuthMode.OFF || request.requestURI in EXEMPT_PATHS) {
            filterChain.doFilter(request, response)
            return
        }
        val presented = request.getHeader(HEADER)
        val failure =
            when {
                presented == null -> "missing"
                matches(presented) -> null
                else -> "mismatch"
            }
        if (failure == null) {
            filterChain.doFilter(request, response)
            return
        }
        log.warn(
            "origin-auth: {} method={} path={} client_ip={} user_agent={} mode={}",
            failure,
            request.method,
            request.requestURI,
            clientIp.resolve(request),
            request.getHeader("User-Agent") ?: "",
            mode.name.lowercase(),
        )
        if (mode == OriginAuthMode.ENFORCE) {
            response.status = HttpServletResponse.SC_FORBIDDEN
        } else {
            filterChain.doFilter(request, response)
        }
    }

    private fun matches(presented: String): Boolean {
        val bytes = presented.toByteArray(Charsets.UTF_8)
        // No short-circuit: every accepted secret is compared, so timing does not reveal which matched.
        var ok = false
        for (secret in accepted) {
            if (MessageDigest.isEqual(secret, bytes)) ok = true
        }
        return ok
    }

    companion object {
        const val HEADER = "X-CTA-Origin-Auth"

        /** Azure Container Apps health probes. Exact paths only, so nothing else under /actuator is exempt. */
        val EXEMPT_PATHS =
            setOf("/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness")

        private val log = LoggerFactory.getLogger(OriginAuthFilter::class.java)

        fun parseSecrets(raw: String?): List<String> =
            raw
                .orEmpty()
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
    }
}
