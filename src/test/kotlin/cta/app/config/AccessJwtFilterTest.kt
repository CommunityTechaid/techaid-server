package cta.app.config

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jose.jwk.source.ImmutableJWKSet
import com.nimbusds.jose.jwk.source.JWKSource
import com.nimbusds.jose.proc.SecurityContext
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import java.util.Date

/**
 * Pins the optional Cloudflare Access token check. Keys are generated locally and served from an
 * in-memory key set, so nothing here touches the network. No Spring context.
 */
class AccessJwtFilterTest {
    private val issuer = "https://team.example.cloudflareaccess.com"
    private val aud = "app-aud-tag"
    private val key: RSAKey = RSAKeyGenerator(2048).keyID("k1").generate()
    private val otherKey: RSAKey = RSAKeyGenerator(2048).keyID("k1").generate()

    private val appender = ListAppender<ILoggingEvent>()
    private val logger = LoggerFactory.getLogger(AccessJwtFilter::class.java) as Logger

    @BeforeEach
    fun attach() {
        appender.start()
        logger.addAppender(appender)
    }

    @AfterEach
    fun detach() {
        logger.detachAppender(appender)
    }

    private val warnings get() = appender.list.filter { it.level == Level.WARN }

    private fun keys(vararg k: RSAKey): JWKSource<SecurityContext> = ImmutableJWKSet(JWKSet(k.toList().map { it.toPublicJWK() }))

    private fun filter(
        mode: AccessJwtMode,
        officeIps: List<String> = emptyList(),
        source: JWKSource<SecurityContext> = keys(key),
        gatewaySecret: String = "gw-secret",
    ) = AccessJwtFilter(
        mode,
        NimbusAccessJwtVerifier(source, issuer, listOf(aud, "second-aud")),
        officeIps,
        ClientIpResolver(gatewaySecret),
    )

    private fun token(
        signWith: RSAKey = key,
        iss: String = issuer,
        audience: List<String> = listOf(aud),
        exp: Date = Date(System.currentTimeMillis() + 3_600_000),
        nbf: Date? = null,
    ): String {
        val claims =
            JWTClaimsSet
                .Builder()
                .issuer(iss)
                .audience(audience)
                .subject("someone")
                .issueTime(Date())
                .expirationTime(exp)
                .apply { if (nbf != null) notBeforeTime(nbf) }
                .build()
        val jwt = SignedJWT(JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signWith.keyID).build(), claims)
        jwt.sign(RSASSASigner(signWith))
        return jwt.serialize()
    }

    private class Outcome(
        val status: Int,
        val reachedChain: Boolean,
        val body: String,
    )

    private fun run(
        f: AccessJwtFilter,
        header: String? = null,
        path: String = "/graphql",
        peer: String = "203.0.113.9",
        headers: Map<String, String> = emptyMap(),
    ): Outcome {
        val request = MockHttpServletRequest("POST", path)
        request.remoteAddr = peer
        if (header != null) request.addHeader(AccessJwtFilter.HEADER, header)
        headers.forEach { (k, v) -> request.addHeader(k, v) }
        val response = MockHttpServletResponse()
        val chain = MockFilterChain()
        f.doFilter(request, response, chain)
        return Outcome(response.status, chain.request != null, response.contentAsString)
    }

    @Test
    fun `a valid token passes in log and enforce with nothing logged`() {
        for (mode in listOf(AccessJwtMode.LOG, AccessJwtMode.ENFORCE)) {
            assertThat(run(filter(mode), token()).reachedChain).isTrue()
        }
        assertThat(warnings).isEmpty()
    }

    @Test
    fun `a token for any one of several configured audiences passes`() {
        assertThat(run(filter(AccessJwtMode.ENFORCE), token(audience = listOf("x", "second-aud"))).reachedChain).isTrue()
    }

    @Test
    fun `small clock skew is tolerated`() {
        val justExpired = token(exp = Date(System.currentTimeMillis() - 10_000))
        assertThat(run(filter(AccessJwtMode.ENFORCE), justExpired).reachedChain).isTrue()
    }

    private fun failing(): Map<String, String?> =
        mapOf(
            "missing" to null,
            "bad-audience" to token(audience = listOf("another-app")),
            "bad-issuer" to token(iss = "https://evil.example.com"),
            "expired" to token(exp = Date(System.currentTimeMillis() - 600_000)),
            "not-yet-valid" to token(nbf = Date(System.currentTimeMillis() + 600_000)),
            "bad-signature" to token(signWith = otherKey),
            "malformed" to "not-a-jwt",
        )

    @Test
    fun `log mode lets every failure through and logs one line with the reason`() {
        for ((reason, header) in failing()) {
            appender.list.clear()
            val out = run(filter(AccessJwtMode.LOG), header)
            assertThat(out.reachedChain).describedAs(reason).isTrue()
            assertThat(warnings).describedAs(reason).hasSize(1)
            val msg = warnings.single().formattedMessage
            assertThat(msg).describedAs(reason).startsWith("access-jwt: $reason ")
            assertThat(msg).contains("POST", "/graphql", "203.0.113.9")
            if (header != null) assertThat(msg).doesNotContain(header)
        }
    }

    @Test
    fun `enforce mode answers a bare 403 for every failure`() {
        for ((reason, header) in failing()) {
            val out = run(filter(AccessJwtMode.ENFORCE), header)
            assertThat(out.status).describedAs(reason).isEqualTo(403)
            assertThat(out.reachedChain).describedAs(reason).isFalse()
            assertThat(out.body).describedAs(reason).isEmpty()
        }
    }

    @Test
    fun `an unusable key source fails closed in enforce and is reported in log`() {
        val broken = JWKSource<SecurityContext> { _, _ -> throw com.nimbusds.jose.KeySourceException("down") }
        val out = run(filter(AccessJwtMode.ENFORCE, source = broken), token())
        assertThat(out.status).isEqualTo(403)
        appender.list.clear()
        assertThat(run(filter(AccessJwtMode.LOG, source = broken), token()).reachedChain).isTrue()
        assertThat(warnings.single().formattedMessage).startsWith("access-jwt: keys-unavailable")
    }

    @Test
    fun `an unknown key id is refused`() {
        val unknownKid = RSAKeyGenerator(2048).keyID("other-kid").generate()
        assertThat(run(filter(AccessJwtMode.ENFORCE), token(signWith = unknownKid)).status).isEqualTo(403)
    }

    @Test
    fun `an unsigned token is refused`() {
        val claims =
            JWTClaimsSet
                .Builder()
                .issuer(issuer)
                .audience(aud)
                .expirationTime(Date(System.currentTimeMillis() + 60_000))
                .build()
        val plain =
            com.nimbusds.jwt
                .PlainJWT(claims)
                .serialize()
        assertThat(run(filter(AccessJwtMode.ENFORCE), plain).status).isEqualTo(403)
    }

    @Test
    fun `off mode does nothing and never consults the verifier`() {
        var calls = 0
        val f =
            AccessJwtFilter(AccessJwtMode.OFF, {
                calls++
                "x"
            }, emptyList(), ClientIpResolver(""))
        assertThat(run(f).reachedChain).isTrue()
        assertThat(run(f, "garbage").reachedChain).isTrue()
        assertThat(calls).isZero()
        assertThat(warnings).isEmpty()
    }

    @Test
    fun `gateway requests are exempt`() {
        val gw =
            mapOf(ClientIpResolver.GATEWAY_AUTH_HEADER to "gw-secret")
        // 173.245.48.1 is inside a published Cloudflare range.
        assertThat(run(filter(AccessJwtMode.ENFORCE), peer = "173.245.48.1", headers = gw).reachedChain).isTrue()
        // The same headers from a non-Cloudflare peer, or with the wrong secret, are not.
        assertThat(run(filter(AccessJwtMode.ENFORCE), peer = "203.0.113.9", headers = gw).status).isEqualTo(403)
        val wrong = mapOf(ClientIpResolver.GATEWAY_AUTH_HEADER to "nope")
        assertThat(run(filter(AccessJwtMode.ENFORCE), peer = "173.245.48.1", headers = wrong).status).isEqualTo(403)
        assertThat(warnings).hasSize(2)
    }

    @Test
    fun `office addresses are exempt, including via CF-Connecting-IP from a Cloudflare peer only`() {
        val f = filter(AccessJwtMode.ENFORCE, officeIps = listOf("198.51.100.7", "192.0.2.0/24"))
        assertThat(run(f, peer = "198.51.100.7").reachedChain).isTrue()
        assertThat(run(f, peer = "192.0.2.55").reachedChain).isTrue()
        assertThat(run(f, peer = "173.245.48.1", headers = mapOf("CF-Connecting-IP" to "198.51.100.7")).reachedChain).isTrue()
        // A spoofed CF-Connecting-IP from a non-Cloudflare peer is ignored.
        assertThat(run(f, peer = "203.0.113.9", headers = mapOf("CF-Connecting-IP" to "198.51.100.7")).status).isEqualTo(403)
        assertThat(run(f, peer = "203.0.113.9").status).isEqualTo(403)
    }

    @Test
    fun `health, info and the typeform hook are exempt but nothing else under them`() {
        val f = filter(AccessJwtMode.ENFORCE)
        for (path in listOf(
            "/actuator/health",
            "/actuator/health/liveness",
            "/actuator/health/readiness",
            "/actuator/info",
            "/typeform/hook",
        )) {
            assertThat(run(f, path = path).reachedChain).describedAs(path).isTrue()
        }
        assertThat(run(f, path = "/actuator/env").status).isEqualTo(403)
        assertThat(run(f, path = "/actuator/health/x").status).isEqualTo(403)
        assertThat(run(f, path = "/typeform/hook/other").status).isEqualTo(403)
    }

    @Test
    fun `team domain helpers normalise scheme and slash`() {
        assertThat(NimbusAccessJwtVerifier.issuerFor("https://t.cloudflareaccess.com/")).isEqualTo("https://t.cloudflareaccess.com")
        assertThat(NimbusAccessJwtVerifier.certsUrl("t.cloudflareaccess.com"))
            .isEqualTo("https://t.cloudflareaccess.com/cdn-cgi/access/certs")
    }
}
