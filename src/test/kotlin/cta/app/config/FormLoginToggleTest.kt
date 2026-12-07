package cta.app.config

import io.zonky.test.db.AutoConfigureEmbeddedDatabase
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.web.SecurityFilterChain
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post

/**
 * Spring's session form login on `/login` is gone. Nothing called it (one POST in 90
 * days of production telemetry, from our own security testing), the GET page it pointed at had
 * no template, and it was the only session-minting entry point left on an API whose callers all
 * send bearer tokens - which is what made CodeQL's disabled-CSRF finding a real question.
 *
 * It was first switched off behind `AUTH_FORM_LOGIN_ENABLED` (#386), then removed outright (#387).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
class FormLoginDisabledTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var securityFilterChain: SecurityFilterChain

    @Test
    fun `no form login filter is in the security chain`() {
        val filters = securityFilterChain.filters.map { it.javaClass.simpleName }

        assertFalse(
            filters.contains("UsernamePasswordAuthenticationFilter"),
            "form login is back in the chain without the toggle: $filters",
        )
    }

    @Test
    fun `login is not found`() {
        assertEquals(
            404,
            mockMvc
                .perform(get("/login"))
                .andReturn()
                .response.status,
            "GET /login",
        )
        assertEquals(
            404,
            mockMvc
                .perform(post("/login"))
                .andReturn()
                .response.status,
            "POST /login",
        )
    }
}

/**
 * The `AUTH_FORM_LOGIN_ENABLED` fallback was removed (#387) after three weeks in production with
 * the switch never set and no `/login` traffic but 404s. Setting the old property must now do
 * nothing: if this class fails, something has brought form login back.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.MOCK,
    properties = ["auth.form-login-enabled=true"],
)
@AutoConfigureMockMvc
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
class FormLoginRemovedTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var securityFilterChain: SecurityFilterChain

    @Test
    fun `the old switch no longer restores the form login filter`() {
        val filters = securityFilterChain.filters.map { it.javaClass.simpleName }

        assertFalse(
            filters.contains("UsernamePasswordAuthenticationFilter"),
            "auth.form-login-enabled=true brought form login back: $filters",
        )
    }

    @Test
    fun `the old switch no longer restores the login endpoint`() {
        assertEquals(
            404,
            mockMvc
                .perform(get("/login"))
                .andReturn()
                .response.status,
            "GET /login",
        )
        assertEquals(
            404,
            mockMvc
                .perform(post("/login"))
                .andReturn()
                .response.status,
            "POST /login",
        )
    }
}
