package cta.app.config

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.jwk.source.JWKSource
import com.nimbusds.jose.jwk.source.JWKSourceBuilder
import com.nimbusds.jose.proc.JWSVerificationKeySelector
import com.nimbusds.jose.proc.SecurityContext
import com.nimbusds.jose.util.DefaultResourceRetriever
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.proc.DefaultJWTClaimsVerifier
import com.nimbusds.jwt.proc.DefaultJWTProcessor
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.security.web.util.matcher.IpAddressMatcher
import org.springframework.web.filter.OncePerRequestFilter
import java.net.URL

/**
 * `cta.access.mode` (env `ACCESS_JWT_MODE`): `off` (default), `log`, or `enforce`.
 */
enum class AccessJwtMode {
    OFF,
    LOG,
    ENFORCE,
    ;

    companion object {
        /** Blank means [OFF]; anything that is not one of the three values is a startup error. */
        fun parse(raw: String?): AccessJwtMode {
            val value = raw?.trim().orEmpty()
            if (value.isEmpty()) return OFF
            return entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
                ?: error("Unknown ACCESS_JWT_MODE '$value' (cta.access.mode). Use off, log or enforce.")
        }
    }
}

/** Checks one Access token. Returns null when it is valid, otherwise a short reason code (never the token). */
fun interface AccessJwtVerifier {
    fun verify(token: String): String?
}

/**
 * Verifies a Cloudflare Access application token: RS256 signature against the team's published
 * keys, `iss` equal to the team domain, `aud` containing one of the configured application tags,
 * and `exp` / `nbf` with a small clock skew. Any failure to obtain the keys is a failure to verify.
 *
 * [keys] is the key source; production uses [remoteKeys], tests pass a local set. The remote source
 * caches the key set and re-fetches (rate limited) when a token names an unknown `kid`.
 */
class NimbusAccessJwtVerifier(
    keys: JWKSource<SecurityContext>,
    private val issuer: String,
    audiences: Collection<String>,
    skewSeconds: Int = DEFAULT_SKEW_SECONDS,
) : AccessJwtVerifier {
    private val processor =
        DefaultJWTProcessor<SecurityContext>().apply {
            jwsKeySelector = JWSVerificationKeySelector(JWSAlgorithm.RS256, keys)
            jwtClaimsSetVerifier =
                DefaultJWTClaimsVerifier<SecurityContext>(
                    audiences.toSet(),
                    JWTClaimsSet.Builder().issuer(issuer).build(),
                    setOf("exp", "iat"),
                    emptySet(),
                ).apply { maxClockSkew = skewSeconds }
        }

    override fun verify(token: String): String? =
        try {
            processor.process(token, null)
            null
        } catch (e: com.nimbusds.jose.proc.BadJOSEException) {
            classify(e)
        } catch (e: com.nimbusds.jose.JOSEException) {
            // Raised for key retrieval problems as well as signature mechanics.
            "keys-unavailable"
        } catch (e: java.text.ParseException) {
            "malformed"
        }

    private fun classify(e: com.nimbusds.jose.proc.BadJOSEException): String {
        val msg = e.message.orEmpty()
        return when {
            e is com.nimbusds.jwt.proc.BadJWTException -> {
                when {
                    msg.contains("expired", ignoreCase = true) -> "expired"
                    msg.contains("before", ignoreCase = true) -> "not-yet-valid"
                    msg.contains("aud", ignoreCase = true) -> "bad-audience"
                    msg.contains("iss claim", ignoreCase = true) -> "bad-issuer"
                    else -> "bad-claims"
                }
            }

            e is com.nimbusds.jose.proc.BadJWSException -> {
                "bad-signature"
            }

            else -> {
                "bad-key"
            }
        }
    }

    companion object {
        const val DEFAULT_SKEW_SECONDS = 60

        /** Normalises `team.cloudflareaccess.com` or `https://team.cloudflareaccess.com/` to the bare host. */
        fun normaliseDomain(raw: String): String =
            raw
                .trim()
                .removePrefix("https://")
                .removePrefix("http://")
                .trimEnd('/')

        fun issuerFor(teamDomain: String): String = "https://" + normaliseDomain(teamDomain)

        fun certsUrl(teamDomain: String): String = issuerFor(teamDomain) + "/cdn-cgi/access/certs"

        fun remoteKeys(teamDomain: String): JWKSource<SecurityContext> =
            JWKSourceBuilder
                .create<SecurityContext>(URL(certsUrl(teamDomain)), DefaultResourceRetriever(2000, 2000, 256 * 1024))
                .cache(CACHE_TTL_MS, CACHE_REFRESH_TIMEOUT_MS)
                .rateLimited(MIN_REFRESH_INTERVAL_MS)
                .refreshAheadCache(false)
                .retrying(true)
                .build()

        private const val CACHE_TTL_MS = 10 * 60 * 1000L
        private const val CACHE_REFRESH_TIMEOUT_MS = 15 * 1000L
        private const val MIN_REFRESH_INTERVAL_MS = 30 * 1000L
    }
}

/**
 * Optional check that a request carries a valid Cloudflare Access token ([HEADER]), which the edge
 * adds once its identity check has passed. See [AccessJwtMode].
 *
 * Never checked, in any mode: requests from the public gateway ([ClientIpResolver.isGatewayRequest]),
 * requests from a configured office address ([officeIps], resolved with [ClientIpResolver]), and the
 * paths in [EXEMPT_PATHS]. `off` does nothing at all, including no network access. In `log` a failing
 * request is let through after one WARN line (prefix `access-jwt:`, with a reason code, never the
 * token); in `enforce` it gets a bare 403.
 *
 * Runs after [UnknownPathFilter], so unknown paths are answered 404 regardless of mode.
 */
class AccessJwtFilter(
    private val mode: AccessJwtMode,
    private val verifier: AccessJwtVerifier,
    officeIps: List<String>,
    private val clientIp: ClientIpResolver,
) : OncePerRequestFilter() {
    private val officeMatchers = officeIps.filter { it.isNotBlank() }.map { IpAddressMatcher(it.trim()) }

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        if (mode == AccessJwtMode.OFF || isExempt(request)) {
            filterChain.doFilter(request, response)
            return
        }
        val token = request.getHeader(HEADER)
        val failure = if (token.isNullOrBlank()) "missing" else verifier.verify(token.trim())
        if (failure == null) {
            filterChain.doFilter(request, response)
            return
        }
        log.warn(
            "access-jwt: {} method={} path={} client_ip={} mode={}",
            failure,
            request.method,
            request.requestURI,
            clientIp.resolve(request),
            mode.name.lowercase(),
        )
        if (mode == AccessJwtMode.ENFORCE) {
            response.status = HttpServletResponse.SC_FORBIDDEN
        } else {
            filterChain.doFilter(request, response)
        }
    }

    private fun isExempt(request: HttpServletRequest): Boolean =
        request.requestURI in EXEMPT_PATHS ||
            clientIp.isGatewayRequest(request) ||
            isOfficeAddress(clientIp.resolve(request))

    private fun isOfficeAddress(address: String): Boolean =
        officeMatchers.any {
            try {
                it.matches(address)
            } catch (e: IllegalArgumentException) {
                false
            }
        }

    companion object {
        const val HEADER = "Cf-Access-Jwt-Assertion"

        /** Health probes and the Typeform webhook (signed by its own HMAC) never pass through an Access login. */
        val EXEMPT_PATHS =
            OriginAuthFilter.EXEMPT_PATHS + setOf("/actuator/info", "/typeform/hook")

        private val log = LoggerFactory.getLogger(AccessJwtFilter::class.java)

        fun parseList(raw: String?): List<String> =
            raw
                .orEmpty()
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
    }
}
