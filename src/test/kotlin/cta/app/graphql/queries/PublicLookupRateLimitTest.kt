package cta.app.graphql.queries

import io.zonky.test.db.AutoConfigureEmbeddedDatabase
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath

/**
 * The per-client-IP budgets on the public forms' referee lookup and delivery availability.
 *
 * Budgets are lowered to 2 here so the N+1th call is cheap to reach. The limiters are real
 * singletons shared across methods in this context, so each method uses its own client IP.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
@TestPropertySource(
    properties = [
        "public-lookup.rate-limit.contacts.max-requests=2",
        "public-lookup.rate-limit.delivery-availability.max-requests=2",
    ],
)
class PublicLookupRateLimitTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    @Autowired
    lateinit var mockMvc: MockMvc

    private val contactLookup =
        """{ referringOrganisationContactsPublic(where: {email: {_eq: \"nobody@example.com\"}}) { id } }"""
    private val availability = "{ deliveryAvailabilityPublic { date } }"
    private val rateLimitMessage = "Too many searches from your network. Please wait a few minutes and try again."

    /** Sent via a Cloudflare edge peer so [clientIp] is honoured as the rate-limit key. */
    private fun graphQl(
        query: String,
        clientIp: String,
        authority: String? = null,
    ): ResultActions {
        val request: MockHttpServletRequestBuilder =
            post("/graphql")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"query":"$query"}""")
                .header("CF-Connecting-IP", clientIp)
                .with {
                    it.remoteAddr = "172.69.10.20"
                    it
                }
        authority?.let { request.with(jwt().authorities(SimpleGrantedAuthority(it))) }
        return mockMvc.perform(request)
    }

    private fun ResultActions.isAnswered() = andExpect(jsonPath("$.errors").doesNotExist())

    private fun ResultActions.isThrottled() =
        andExpect(jsonPath("$.errors[0].message").value(rateLimitMessage))
            .andExpect(jsonPath("$.errors[0].extensions.classification").value("BAD_REQUEST"))

    @Test
    fun `the referee lookup is throttled per client ip`() {
        repeat(2) { graphQl(contactLookup, "203.0.113.101").isAnswered() }
        graphQl(contactLookup, "203.0.113.101").isThrottled()
        graphQl(contactLookup, "203.0.113.102").isAnswered()
    }

    @Test
    fun `delivery availability is throttled per client ip`() {
        repeat(2) { graphQl(availability, "203.0.113.111").isAnswered() }
        graphQl(availability, "203.0.113.111").isThrottled()
        graphQl(availability, "203.0.113.112").isAnswered()
    }

    @Test
    fun `each lookup has its own budget`() {
        val ip = "203.0.113.121"
        repeat(2) { graphQl(contactLookup, ip).isAnswered() }
        graphQl(contactLookup, ip).isThrottled()
        graphQl(availability, ip).isAnswered()
    }

    @Test
    fun `staff are exempt from both`() {
        val ip = "203.0.113.131"
        repeat(4) {
            graphQl(contactLookup, ip, "write:requests").isAnswered()
            graphQl(availability, ip, "write:requests").isAnswered()
        }
    }
}
