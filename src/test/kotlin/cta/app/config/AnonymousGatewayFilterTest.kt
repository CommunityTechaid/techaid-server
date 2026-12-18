package cta.app.config

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import jakarta.servlet.FilterChain
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatIllegalStateException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse

/**
 * Pins the "anonymous GraphQL only through the public gateway" rule, log stage.
 *
 * Once the public pages are served by the gateway (techaid-server-public), an anonymous call to
 * /graphql that did not come through it is either a staff page before login (the dashboard's
 * buildInfo probe), a public page still served by the dashboard, or someone calling the API
 * directly. `log` mode names each such call so we can see which callers a future block would
 * stop, without changing any response. `off` (the default) does nothing.
 *
 * Anonymous means no Authorization header: a request that presents a token, valid or not, is
 * Spring Security's business. Through the gateway means a Cloudflare peer with an accepted
 * X-CTA-Gateway-Auth secret, the same test [ClientIpResolver] applies for the client IP.
 */
class AnonymousGatewayFilterTest {
    private val appender = ListAppender<ILoggingEvent>()
    private val logger = LoggerFactory.getLogger(AnonymousGatewayFilter::class.java) as Logger

    private val cloudflarePeer = "162.158.1.1"
    private val directPeer = "203.0.113.9"
    private val secret = "gateway-test-secret"

    @BeforeEach
    fun attach() {
        appender.start()
        logger.addAppender(appender)
    }

    @AfterEach
    fun detach() {
        logger.detachAppender(appender)
    }

    private fun filter(mode: AnonymousGatewayMode) = AnonymousGatewayFilter(mode, ClientIpResolver(secret))

    private fun run(
        f: AnonymousGatewayFilter,
        path: String = "/graphql",
        method: String = "POST",
        peer: String = directPeer,
        authorization: String? = null,
        gatewayAuth: String? = null,
        operation: String? = "requestFormData",
    ): Pair<MockHttpServletResponse, Boolean> {
        val request = MockHttpServletRequest(method, path)
        request.remoteAddr = peer
        request.addHeader("User-Agent", "probe-agent/1.0")
        request.addHeader("Origin", "https://app-testing.communitytechaid.org.uk")
        if (authorization != null) request.addHeader("Authorization", authorization)
        if (gatewayAuth != null) request.addHeader(ClientIpResolver.GATEWAY_AUTH_HEADER, gatewayAuth)
        val response = MockHttpServletResponse()
        var reached = false
        // Stands in for GraphQlTelemetryInterceptor, which names the operation during the chain.
        val chain =
            FilterChain { req, res ->
                reached = true
                if (operation != null) req.setAttribute(GRAPHQL_OPERATION_REQUEST_ATTRIBUTE, operation)
                (res as MockHttpServletResponse).status = 200
            }
        f.doFilter(request, response, chain)
        return response to reached
    }

    private val warnings get() = appender.list.filter { it.level == Level.WARN }

    @Test
    fun `off mode logs nothing for a direct anonymous call`() {
        val (_, reached) = run(filter(AnonymousGatewayMode.OFF))
        assertThat(reached).isTrue()
        assertThat(warnings).isEmpty()
    }

    @Test
    fun `log mode names a direct anonymous call and still answers it`() {
        val (response, reached) = run(filter(AnonymousGatewayMode.LOG))
        assertThat(reached).isTrue()
        assertThat(response.status).isEqualTo(200)
        assertThat(warnings).hasSize(1)
        val message = warnings.single().formattedMessage
        assertThat(message).startsWith("anonymous-gateway: direct")
        assertThat(message).contains("operation=requestFormData")
        assertThat(message).contains("client_ip=$directPeer")
        assertThat(message).contains("origin=https://app-testing.communitytechaid.org.uk")
        assertThat(message).contains("user_agent=probe-agent/1.0")
        assertThat(message).contains("mode=log")
    }

    @Test
    fun `log mode is quiet for an anonymous call that came through the gateway`() {
        run(filter(AnonymousGatewayMode.LOG), peer = cloudflarePeer, gatewayAuth = secret)
        assertThat(warnings).isEmpty()
    }

    @Test
    fun `a wrong gateway secret counts as direct`() {
        run(filter(AnonymousGatewayMode.LOG), peer = cloudflarePeer, gatewayAuth = "not-the-secret")
        assertThat(warnings).hasSize(1)
    }

    @Test
    fun `the right secret from a non-Cloudflare peer counts as direct`() {
        run(filter(AnonymousGatewayMode.LOG), peer = directPeer, gatewayAuth = secret)
        assertThat(warnings).hasSize(1)
    }

    @Test
    fun `a call that presents a token is not anonymous`() {
        run(filter(AnonymousGatewayMode.LOG), authorization = "Bearer abc.def.ghi")
        assertThat(warnings).isEmpty()
    }

    @Test
    fun `only graphql is checked, and never a CORS preflight`() {
        val f = filter(AnonymousGatewayMode.LOG)
        run(f, path = "/actuator/health", method = "GET")
        run(f, path = "/typeform/hook")
        run(f, method = "OPTIONS")
        assertThat(warnings).isEmpty()
    }

    @Test
    fun `an unnamed operation is still logged`() {
        run(filter(AnonymousGatewayMode.LOG), operation = null)
        assertThat(warnings.single().formattedMessage).contains("operation=<unknown>")
    }

    @Test
    fun `mode parses off and log, blank is off, anything else stops startup`() {
        assertThat(AnonymousGatewayMode.parse(null)).isEqualTo(AnonymousGatewayMode.OFF)
        assertThat(AnonymousGatewayMode.parse(" ")).isEqualTo(AnonymousGatewayMode.OFF)
        assertThat(AnonymousGatewayMode.parse("LOG")).isEqualTo(AnonymousGatewayMode.LOG)
        assertThat(AnonymousGatewayMode.parse("off")).isEqualTo(AnonymousGatewayMode.OFF)
        assertThatIllegalStateException().isThrownBy { AnonymousGatewayMode.parse("enforce") }
        assertThatIllegalStateException().isThrownBy { AnonymousGatewayMode.parse("loud") }
    }
}
