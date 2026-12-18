package cta.app.config

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatIllegalStateException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.mock.env.MockEnvironment
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse

/**
 * Pins the optional "did this request arrive through our CDN edge" check.
 *
 * The CDN adds a shared-secret header to every request it forwards. `off` (the default) changes
 * nothing, `log` only reports, `enforce` answers 403. Health probes come from the platform
 * directly, not through the CDN, so they never carry the header and are exempt in every mode.
 * Two accepted secrets allow rotation without downtime. No Spring context: the filter is a pure
 * function of the request.
 */
class OriginAuthFilterTest {
    private val appender = ListAppender<ILoggingEvent>()
    private val logger = LoggerFactory.getLogger(OriginAuthFilter::class.java) as Logger

    @BeforeEach
    fun attach() {
        appender.start()
        logger.addAppender(appender)
    }

    @AfterEach
    fun detach() {
        logger.detachAppender(appender)
    }

    private fun filter(
        mode: OriginAuthMode,
        vararg secrets: String,
    ) = OriginAuthFilter(mode, secrets.toList(), ClientIpResolver(""))

    private class Outcome(
        val status: Int,
        val reachedChain: Boolean,
        val body: String,
    )

    private fun run(
        f: OriginAuthFilter,
        path: String = "/graphql",
        method: String = "POST",
        header: String? = null,
        query: String? = null,
    ): Outcome {
        val request = MockHttpServletRequest(method, path)
        request.remoteAddr = "203.0.113.9"
        request.addHeader("User-Agent", "probe-agent/1.0")
        if (query != null) request.queryString = query
        if (header != null) request.addHeader(OriginAuthFilter.HEADER, header)
        val response = MockHttpServletResponse()
        val chain = MockFilterChain()
        f.doFilter(request, response, chain)
        return Outcome(response.status, chain.request != null, response.contentAsString)
    }

    private val warnings get() = appender.list.filter { it.level == Level.WARN }

    @Test
    fun `off mode lets a request without the header through and logs nothing`() {
        val out = run(filter(OriginAuthMode.OFF))
        assertThat(out.reachedChain).isTrue()
        assertThat(warnings).isEmpty()
    }

    @Test
    fun `log mode lets a missing header through and logs one greppable warning without the query string`() {
        val out = run(filter(OriginAuthMode.LOG, "s1"), query = "token=abc")
        assertThat(out.reachedChain).isTrue()
        assertThat(warnings).hasSize(1)
        val msg = warnings.single().formattedMessage
        assertThat(msg).startsWith("origin-auth: missing")
        assertThat(msg).contains("POST", "/graphql", "203.0.113.9", "probe-agent/1.0")
        assertThat(msg).doesNotContain("token=abc")
    }

    @Test
    fun `log mode reports a wrong header as a mismatch and never logs its value`() {
        val out = run(filter(OriginAuthMode.LOG, "right-secret"), header = "wrong-value-xyz")
        assertThat(out.reachedChain).isTrue()
        val msg = warnings.single().formattedMessage
        assertThat(msg).startsWith("origin-auth: mismatch")
        assertThat(msg).doesNotContain("wrong-value-xyz").doesNotContain("right-secret")
    }

    @Test
    fun `log mode is silent for a correct header`() {
        run(filter(OriginAuthMode.LOG, "s1"), header = "s1")
        assertThat(warnings).isEmpty()
    }

    @Test
    fun `enforce mode answers 403 with no body when the header is missing or wrong`() {
        val f = filter(OriginAuthMode.ENFORCE, "s1")
        val missing = run(f)
        assertThat(missing.status).isEqualTo(403)
        assertThat(missing.reachedChain).isFalse()
        assertThat(missing.body).isEmpty()
        val wrong = run(f, header = "nope")
        assertThat(wrong.status).isEqualTo(403)
        assertThat(wrong.reachedChain).isFalse()
    }

    @Test
    fun `enforce mode accepts either of two configured secrets and ignores blank entries`() {
        val f = filter(OriginAuthMode.ENFORCE, "old-secret", "", "new-secret")
        assertThat(run(f, header = "old-secret").reachedChain).isTrue()
        assertThat(run(f, header = "new-secret").reachedChain).isTrue()
        // a blank configured entry must never make an empty header valid
        assertThat(run(f, header = "").status).isEqualTo(403)
    }

    @Test
    fun `a CORS preflight is checked like any other request`() {
        val f = filter(OriginAuthMode.ENFORCE, "s1")
        assertThat(run(f, method = "OPTIONS").status).isEqualTo(403)
        assertThat(run(f, method = "OPTIONS", header = "s1").reachedChain).isTrue()
    }

    @Test
    fun `health probe paths pass in enforce mode and nothing else under actuator does`() {
        val f = filter(OriginAuthMode.ENFORCE, "s1")
        for (p in listOf("/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness")) {
            assertThat(run(f, path = p, method = "GET").reachedChain).`as`(p).isTrue()
        }
        assertThat(warnings).`as`("exempt paths are not reported").isEmpty()
        for (p in listOf("/actuator/info", "/actuator/health/other", "/actuator/healthz", "/graphql", "/")) {
            assertThat(run(f, path = p, method = "GET").status).`as`(p).isEqualTo(403)
        }
    }

    @Test
    fun `exempt paths are also not reported in log mode`() {
        run(filter(OriginAuthMode.LOG, "s1"), path = "/actuator/health", method = "GET")
        assertThat(warnings).isEmpty()
    }

    @Test
    fun `mode parsing accepts the three values case-insensitively, defaults blank to off, rejects the rest`() {
        assertThat(OriginAuthMode.parse(null)).isEqualTo(OriginAuthMode.OFF)
        assertThat(OriginAuthMode.parse("  ")).isEqualTo(OriginAuthMode.OFF)
        assertThat(OriginAuthMode.parse("LOG")).isEqualTo(OriginAuthMode.LOG)
        assertThat(OriginAuthMode.parse("enforce")).isEqualTo(OriginAuthMode.ENFORCE)
        assertThatIllegalStateException().isThrownBy { OriginAuthMode.parse("enforced") }.withMessageContaining("ORIGIN_AUTH_MODE")
    }

    @Test
    fun `secret parsing splits on commas, trims and drops blanks`() {
        assertThat(OriginAuthFilter.parseSecrets(" a, ,b ,,")).containsExactly("a", "b")
        assertThat(OriginAuthFilter.parseSecrets(null)).isEmpty()
    }

    private fun startup(vararg props: Pair<String, String>) =
        RequiredConfigurationCheck(
            MockEnvironment().apply {
                setProperty("auth0.token-attribute", "x")
                setProperty("auth0.allowed-clients", "c")
                props.forEach { (k, v) -> setProperty(k, v) }
            },
        )

    @Test
    fun `enforce with no secrets refuses to start`() {
        assertThatIllegalStateException()
            .isThrownBy { startup("cta.origin-auth.mode" to "enforce").afterPropertiesSet() }
            .withMessageContaining("ORIGIN_AUTH_SECRETS")
        assertThatIllegalStateException()
            .isThrownBy { startup("cta.origin-auth.mode" to "enforce", "cta.origin-auth.secrets" to " , ").afterPropertiesSet() }
    }

    @Test
    fun `an unknown mode refuses to start`() {
        assertThatIllegalStateException()
            .isThrownBy { startup("cta.origin-auth.mode" to "enfroce").afterPropertiesSet() }
            .withMessageContaining("ORIGIN_AUTH_MODE")
    }

    @Test
    fun `off, log and enforce-with-a-secret start`() {
        assertThatCode { startup().afterPropertiesSet() }.doesNotThrowAnyException()
        assertThatCode { startup("cta.origin-auth.mode" to "log").afterPropertiesSet() }.doesNotThrowAnyException()
        assertThatCode {
            startup("cta.origin-auth.mode" to "enforce", "cta.origin-auth.secrets" to "s").afterPropertiesSet()
        }.doesNotThrowAnyException()
    }
}
