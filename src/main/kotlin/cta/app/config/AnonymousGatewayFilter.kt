package cta.app.config

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.web.filter.OncePerRequestFilter

/**
 * `cta.gateway.anonymous-mode` (env `GATEWAY_ANONYMOUS_MODE`): `off` (default) or `log`.
 *
 * There is no blocking mode yet on purpose: the log has to show who would be refused first (the
 * dashboard's anonymous buildInfo probe and its public pages both call /graphql directly today).
 */
enum class AnonymousGatewayMode {
    OFF,
    LOG,
    ;

    companion object {
        /** Blank means [OFF]; any other value is a startup error. */
        fun parse(raw: String?): AnonymousGatewayMode {
            val value = raw?.trim().orEmpty()
            if (value.isEmpty()) return OFF
            return entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
                ?: error("Unknown GATEWAY_ANONYMOUS_MODE '$value' (cta.gateway.anonymous-mode). Use off or log.")
        }
    }
}

/**
 * Reports anonymous GraphQL calls that did not come through the public gateway
 * (techaid-server-public). The aim is that only the gateway, which accepts nothing but the public
 * pages' own persisted operations, may call the API without a token. This is the log stage.
 *
 * Anonymous: no Authorization header (a request that presents a token, valid or not, is left to
 * Spring Security). Through the gateway: [ClientIpResolver.isGatewayRequest]. Only `/graphql` is
 * checked, and never a CORS preflight.
 *
 * Log mode writes one WARN per such call, after it is answered (so the GraphQL operation name set
 * by GraphQlTelemetryInterceptor is known), with the message prefix `anonymous-gateway: direct`.
 * The response is never changed.
 */
class AnonymousGatewayFilter(
    private val mode: AnonymousGatewayMode,
    private val clientIp: ClientIpResolver,
) : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        if (mode == AnonymousGatewayMode.OFF || !isAnonymousGraphQl(request) || clientIp.isGatewayRequest(request)) {
            filterChain.doFilter(request, response)
            return
        }
        try {
            filterChain.doFilter(request, response)
        } finally {
            log.warn(
                "anonymous-gateway: direct method={} path={} operation={} client_ip={} origin={} user_agent={} mode={}",
                request.method,
                request.requestURI,
                request.getAttribute(GRAPHQL_OPERATION_REQUEST_ATTRIBUTE) as? String ?: "<unknown>",
                clientIp.resolve(request),
                request.getHeader("Origin") ?: "",
                request.getHeader("User-Agent") ?: "",
                mode.name.lowercase(),
            )
        }
    }

    private fun isAnonymousGraphQl(request: HttpServletRequest): Boolean =
        request.requestURI == GRAPHQL_PATH &&
            !request.method.equals("OPTIONS", ignoreCase = true) &&
            request.getHeader("Authorization").isNullOrBlank()

    companion object {
        const val GRAPHQL_PATH = "/graphql"

        private val log = LoggerFactory.getLogger(AnonymousGatewayFilter::class.java)
    }
}
