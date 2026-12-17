package cta.app.graphql.queries

import io.zonky.test.db.AutoConfigureEmbeddedDatabase
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/**
 * The `adminConfig` root stays public (the request form reads the device-offer and membership
 * fields anonymously), but the task-alert digest settings are staff-only: readable with the same
 * authority that gates `updateAdminConfig` and the Admin Panel. Field resolution is only visible
 * through a real GraphQL request, so these tests go through /graphql.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
class AdminConfigDigestFieldsAuthorizationTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var jdbc: JdbcTemplate

    private var created = false

    @BeforeEach
    fun seedConfig() {
        // Nothing in Flyway seeds the singleton admin_config row.
        created =
            jdbc.update(
                "insert into admin_config (id, can_public_request_broadband_hub, can_public_request_desktop, " +
                    "can_public_request_laptop, can_public_request_phone, can_public_request_tablet, can_public_requestsimcard) " +
                    "values (1, true, true, true, true, true, true) on conflict (id) do nothing",
            ) == 1
        jdbc.update(
            "update admin_config set task_alert_digest_enabled = true, task_alert_digest_recipients = ? where id = 1",
            RECIPIENTS,
        )
    }

    @AfterEach
    fun removeConfig() {
        if (created) {
            jdbc.update("delete from admin_config where id = 1")
        } else {
            jdbc.update("update admin_config set task_alert_digest_enabled = false, task_alert_digest_recipients = '' where id = 1")
        }
    }

    private fun graphQl(
        query: String,
        authority: String? = null,
    ): ResultActions {
        val request =
            post("/graphql")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"query":"$query"}""")
        if (authority != null) request.with(jwt().authorities(SimpleGrantedAuthority(authority)))
        return mockMvc.perform(request)
    }

    @Test
    fun `anonymous callers do not get the digest settings`() {
        graphQl(DIGEST_QUERY)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.errors[0].message").value("Access Denied"))
            .andExpect(jsonPath("$.data.adminConfig.taskAlertDigestRecipients").value(nullValue()))
            .andExpect(jsonPath("$.data.adminConfig.taskAlertDigestEnabled").value(nullValue()))
    }

    @Test
    fun `anonymous callers still read the public form fields with no errors`() {
        graphQl(PUBLIC_QUERY)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.errors").doesNotExist())
            .andExpect(jsonPath("$.data.adminConfig.canPublicRequestLaptop").value(true))
            .andExpect(jsonPath("$.data.adminConfig.canPublicRequestSIMCard").value(true))
            .andExpect(jsonPath("$.data.adminConfig.membershipOverLimitMode").isNotEmpty)
    }

    @Test
    fun `app admin reads the digest settings`() {
        graphQl(DIGEST_QUERY, "app:admin")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.errors").doesNotExist())
            .andExpect(jsonPath("$.data.adminConfig.taskAlertDigestRecipients").value(RECIPIENTS))
            .andExpect(jsonPath("$.data.adminConfig.taskAlertDigestEnabled").value(true))
    }

    @Test
    fun `other staff scopes do not get the digest settings`() {
        listOf("read:kits", "write:requests", "read:organisations").forEach { authority ->
            graphQl(DIGEST_QUERY, authority)
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.errors[0].message").value("Access Denied"))
                .andExpect(jsonPath("$.data.adminConfig.taskAlertDigestRecipients").value(nullValue()))
        }
    }

    companion object {
        private const val RECIPIENTS = "digest-probe@example.org"
        private const val DIGEST_QUERY = "{ adminConfig { taskAlertDigestRecipients taskAlertDigestEnabled } }"
        private const val PUBLIC_QUERY =
            "{ adminConfig { canPublicRequestSIMCard canPublicRequestLaptop canPublicRequestPhone " +
                "canPublicRequestBroadbandHub canPublicRequestTablet canPublicRequestDesktop " +
                "membershipOverLimitMode membershipGraceRequests } }"
    }
}
