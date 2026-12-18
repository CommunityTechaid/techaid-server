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

/** The shipped and test defaults leave the Access check off, and it runs after the unknown-path filter. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
class AccessJwtWiringTest {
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
        assertThat(environment.getProperty("cta.access.mode")).isEqualTo("off")
        assertThat(
            mockMvc
                .perform(get("/"))
                .andReturn()
                .response.status,
        ).isEqualTo(204)
    }

    @Test
    fun `the filter is registered after the unknown-path filter`() {
        val order = registrations.associate { it.filter!!::class.java to it.order }
        val access = order[AccessJwtFilter::class.java]
        assertThat(access).isNotNull()
        assertThat(access!!).isGreaterThan(order[UnknownPathFilter::class.java]!!)
    }
}
