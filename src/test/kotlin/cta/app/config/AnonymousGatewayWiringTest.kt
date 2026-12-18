package cta.app.config

import io.zonky.test.db.AutoConfigureEmbeddedDatabase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.core.env.Environment
import org.springframework.core.io.ClassPathResource
import org.springframework.mock.env.MockEnvironment
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get

/**
 * The shipped default (and the test profile) leave the anonymous-gateway log off; only the UAT
 * `testing` profile turns it on (below). The filter runs after the unknown-path filter, so only
 * real paths reach it and the GraphQL operation name is known by the time it logs.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
class AnonymousGatewayWiringTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var environment: Environment

    @Autowired
    lateinit var registrations: List<FilterRegistrationBean<*>>

    @Test
    fun `the test profile defaults to off and requests pass`() {
        assertThat(environment.getProperty("cta.gateway.anonymous-mode")).isEqualTo("off")
        mockMvc
            .perform(get("/"))
            .andReturn()
            .response.status
            .let { assertThat(it).isEqualTo(204) }
    }

    @Test
    fun `the filter is registered after unknown-path filtering`() {
        val order = registrations.associate { it.filter!!::class.java to it.order }
        val filter = order[AnonymousGatewayFilter::class.java]
        assertThat(filter).isNotNull()
        assertThat(filter!!).isGreaterThan(order[UnknownPathFilter::class.java]!!)
    }
}

/** UAT (profile `testing`) ships in log mode; the environment variable can still turn it off. */
class AnonymousGatewayTestingProfileTest {
    private fun modeOnUat(env: Map<String, String>): String {
        val yaml = YamlPropertiesFactoryBean().apply { setResources(ClassPathResource("application-testing.yml")) }
        val raw = yaml.getObject()!!.getProperty("cta.gateway.anonymous-mode")
        val environment = MockEnvironment().apply { env.forEach { (k, v) -> setProperty(k, v) } }
        return environment.resolvePlaceholders(raw)
    }

    @Test
    fun `the testing profile logs by default`() {
        assertThat(AnonymousGatewayMode.parse(modeOnUat(emptyMap()))).isEqualTo(AnonymousGatewayMode.LOG)
    }

    @Test
    fun `the environment variable overrides it`() {
        assertThat(AnonymousGatewayMode.parse(modeOnUat(mapOf("GATEWAY_ANONYMOUS_MODE" to "off"))))
            .isEqualTo(AnonymousGatewayMode.OFF)
    }
}
