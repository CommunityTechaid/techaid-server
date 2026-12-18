package cta.app.config

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import mu.KotlinLogging
import net.logstash.logback.marker.Markers
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.util.ContentCachingResponseWrapper

@Configuration
class RequestFilterConfig {
    @Bean
    fun accessLoggingFilterRegistration(): FilterRegistrationBean<AccessLoggingFilter> {
        val registration = FilterRegistrationBean(AccessLoggingFilter())
        // Must run before UnknownPathFilter so we capture 404s for unknown paths too
        registration.order = Int.MIN_VALUE
        return registration
    }

    @Bean
    fun originAuthFilterRegistration(
        @Value("\${cta.origin-auth.mode:off}") mode: String,
        @Value("\${cta.origin-auth.secrets:}") secrets: String,
        clientIpResolver: ClientIpResolver,
    ): FilterRegistrationBean<OriginAuthFilter> {
        val registration =
            FilterRegistrationBean(
                OriginAuthFilter(OriginAuthMode.parse(mode), OriginAuthFilter.parseSecrets(secrets), clientIpResolver),
            )
        // After access logging (a refusal is still logged), before everything else.
        registration.order = Int.MIN_VALUE + 1
        return registration
    }

    @Bean
    fun unknownPathFilterRegistration(): FilterRegistrationBean<UnknownPathFilter> {
        val registration = FilterRegistrationBean(UnknownPathFilter())
        registration.order = Int.MIN_VALUE + 2
        return registration
    }

    @Bean
    fun anonymousGatewayFilterRegistration(
        @Value("\${cta.gateway.anonymous-mode:off}") mode: String,
        clientIpResolver: ClientIpResolver,
    ): FilterRegistrationBean<AnonymousGatewayFilter> {
        val registration = FilterRegistrationBean(AnonymousGatewayFilter(AnonymousGatewayMode.parse(mode), clientIpResolver))
        // After the unknown-path filter; it logs once the GraphQL call has been answered.
        registration.order = Int.MIN_VALUE + 3
        return registration
    }

    @Bean
    fun accessJwtFilterRegistration(
        @Value("\${cta.access.mode:off}") mode: String,
        @Value("\${cta.access.team-domain:}") teamDomain: String,
        @Value("\${cta.access.audiences:}") audiences: String,
        @Value("\${cta.access.office-ips:}") officeIps: String,
        clientIpResolver: ClientIpResolver,
    ): FilterRegistrationBean<AccessJwtFilter> {
        val parsedMode = AccessJwtMode.parse(mode)
        // Off builds nothing that could reach the network; the verifier is never consulted.
        val verifier =
            if (parsedMode == AccessJwtMode.OFF) {
                AccessJwtVerifier { "off" }
            } else {
                NimbusAccessJwtVerifier(
                    NimbusAccessJwtVerifier.remoteKeys(teamDomain),
                    NimbusAccessJwtVerifier.issuerFor(teamDomain),
                    AccessJwtFilter.parseList(audiences),
                )
            }
        val registration =
            FilterRegistrationBean(AccessJwtFilter(parsedMode, verifier, AccessJwtFilter.parseList(officeIps), clientIpResolver))
        // After the unknown-path filter, so unknown paths are 404 whatever the mode.
        registration.order = Int.MIN_VALUE + 4
        return registration
    }
}

private val accessLogger = KotlinLogging.logger("cta.access")

class AccessLoggingFilter : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val startMs = System.currentTimeMillis()
        val wrappedResponse = ContentCachingResponseWrapper(response)
        try {
            filterChain.doFilter(request, wrappedResponse)
        } finally {
            // Read the size first: copyBodyToResponse() empties the cache, after which it is 0.
            val responseContentLength = wrappedResponse.contentSize
            wrappedResponse.copyBodyToResponse()
            val durationMs = System.currentTimeMillis() - startMs
            val queryString = request.queryString
            val fullPath = if (queryString != null) "${request.requestURI}?$queryString" else request.requestURI
            // With forward-headers-strategy: NATIVE, Tomcat's RemoteIpValve already resolves
            // X-Forwarded-For so remoteAddr is the real client IP.
            val remoteIp = request.remoteAddr
            val entries =
                mutableMapOf<String, Any?>(
                    "type" to "access",
                    "method" to request.method,
                    "path" to request.requestURI,
                    "query" to (request.queryString ?: ""),
                    "full_path" to fullPath,
                    "status" to wrappedResponse.status,
                    "request_content_length" to request.contentLengthLong,
                    "response_content_length" to responseContentLength,
                    "duration_ms" to durationMs,
                    "remote_ip" to remoteIp,
                    "user_agent" to (request.getHeader("User-Agent") ?: ""),
                    "referer" to (request.getHeader("Referer") ?: ""),
                    "protocol" to request.protocol,
                )
            // Populated by GraphQlTelemetryInterceptor for /graphql calls; absent for everything else.
            (request.getAttribute(GRAPHQL_OPERATION_REQUEST_ATTRIBUTE) as? String)?.let {
                entries["graphql_operation"] = it
            }
            val marker = Markers.appendEntries(entries)
            // DEBUG, not INFO: the Application Insights agent captures at INFO and above, so this
            // keeps the access log on stdout (ContainerAppConsoleLogs_CL) without also duplicating
            // it into AppTraces. The cta.access logger is pinned to DEBUG in logback-spring.xml —
            // the two must change together. See AccessLogEmissionTest.
            accessLogger.debug(marker, "{} {} {} {} {}ms", remoteIp, request.method, fullPath, wrappedResponse.status, durationMs)
        }
    }
}

class UnknownPathFilter : OncePerRequestFilter() {
    private val allowedPrefixes =
        listOf(
            "/",
            "/graphql",
            "/actuator",
            "/error",
            "/typeform/hook",
        )

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val path = request.requestURI
        if (allowedPrefixes.any { path == it || path.startsWith("$it/") }) {
            filterChain.doFilter(request, response)
        } else {
            response.sendError(HttpServletResponse.SC_NOT_FOUND)
        }
    }
}
