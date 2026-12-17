package cta.app.config

import io.zonky.test.db.AutoConfigureEmbeddedDatabase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.core.env.Environment
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get

/**
 * The shipped and test defaults leave the origin check off, so merging it changes nothing and no
 * other test needs the header; and the filter runs after access logging but before the
 * unknown-path filter (and Spring Security), so a rejected request is still access-logged.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
class OriginAuthWiringTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var environment: Environment

    @Autowired
    lateinit var registrations: List<FilterRegistrationBean<*>>

    @Test
    fun `the test profile defaults to off and requests without the header pass`() {
        assertThat(environment.getProperty("cta.origin-auth.mode")).isEqualTo("off")
        mockMvc
            .perform(get("/"))
            .andReturn()
            .response.status
            .let { assertThat(it).isEqualTo(204) }
    }

    @Test
    fun `the filter is registered between access logging and unknown-path filtering`() {
        val order = registrations.associate { it.filter!!::class.java to it.order }
        val auth = order[OriginAuthFilter::class.java]
        assertThat(auth).isNotNull()
        assertThat(auth!!).isGreaterThan(order[AccessLoggingFilter::class.java]!!)
        assertThat(auth).isLessThan(order[UnknownPathFilter::class.java]!!)
    }
}
