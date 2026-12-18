package cta.app.graphql.mutations

import cta.app.services.TurnstileService
import io.zonky.test.db.AutoConfigureEmbeddedDatabase
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate

/**
 * Covers the bot-protection layers added to submitDeliveryBookingPublic: Turnstile rejection,
 * the per-IP throttle, and server-side feature-flag enforcement.
 *
 * Distinct test properties (max-requests=3, enforce-feature-flag=true) give this class an
 * isolated Spring context from DeliveryMutationsTest. The rate limiter is a real singleton whose
 * state persists across methods in that context, so each method uses a distinct CF-Connecting-IP
 * bucket, and bookings stay within the four Flyway-seeded offered days (two windows, capacity 4).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
@TestPropertySource(
    properties = [
        "delivery-booking.rate-limit.max-requests=3",
        "delivery-booking.rate-limit.eligibility.max-requests=3",
        "delivery-booking.enforce-feature-flag=true",
        "cta.gateway.secrets=gateway-test-secret",
    ],
)
class DeliveryBookingProtectionTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    @MockitoBean
    lateinit var turnstile: TurnstileService

    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun enableFlag() {
        // Default state per method: flag on, so rate-limit/turnstile tests reach the booking logic.
        setFlag(true)
    }

    private fun setFlag(enabled: Boolean) {
        jdbcTemplate.update("update feature_flags set enabled = ? where flag_key = 'delivery-booking'", enabled)
    }

    /**
     * device_requests has few NOT NULL columns beyond id (is_prepped, is_sales); raw insert
     * mirrors DeliveryMutationsTest/DeliveryAdminQueriesTest rather than building the full entity
     * graph a ReferringOrganisationContact relation would need.
     */
    private fun seedDeviceRequest(
        id: Long,
        status: String = "PROCESSING_EQUALITIES_DATA_COMPLETE",
    ) {
        jdbcTemplate.update(
            """
            insert into device_requests (id, is_prepped, is_sales, status, created_at, updated_at)
            values (?, false, false, ?, now(), now())
            """.trimIndent(),
            id,
            status,
        )
    }

    /**
     * [peer] is the address Tomcat reports as remoteAddr. It defaults to a Cloudflare edge IP so
     * that [clientIp] (sent as CF-Connecting-IP) is honoured; pass a non-Cloudflare peer to model
     * a request sent straight to the origin.
     */
    private fun graphQl(
        query: String,
        clientIp: String? = null,
        peer: String = CLOUDFLARE_EDGE,
        gatewayAuth: String? = null,
        gatewayClientIp: String? = null,
    ): ResultActions {
        val request =
            post("/graphql")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"query":"$query"}""")
                .with {
                    it.remoteAddr = peer
                    it
                }
        if (clientIp != null) request.header("CF-Connecting-IP", clientIp)
        if (gatewayAuth != null) request.header("X-CTA-Gateway-Auth", gatewayAuth)
        if (gatewayClientIp != null) request.header("X-CTA-Client-IP", gatewayClientIp)
        return mockMvc.perform(request)
    }

    companion object {
        private const val CLOUDFLARE_EDGE = "172.69.10.20"
        private const val TURNSTILE_REJECTION = "We couldn't verify your browser. Please refresh the page and try again."
    }

    private fun eligibilityQuery(ctaReference: Long): String =
        """query { deliveryBookingEligibilityPublic(ctaReference: $ctaReference) { eligible message } }"""

    private fun bookingMutation(
        date: String,
        windowId: String = "1",
        email: String = "test@example.org",
        address: String = "1 Test Street, London SW9 8PR",
        ctaReference: Long = 4298,
    ): String =
        """mutation { submitDeliveryBookingPublic(input: { date: \"$date\", windowId: \"$windowId\", """ +
            """firstName: \"Test\", surname: \"Booker\", email: \"$email\", phone: \"07123456789\", """ +
            """address: \"$address\", ctaReference: $ctaReference }) { id date } }"""

    /** The seeded delivery days are Tuesday (2) and Thursday (4); advanceDays=4 caps the bookable set. */
    private fun offeredDates(count: Int): List<LocalDate> {
        val dates = mutableListOf<LocalDate>()
        var d = LocalDate.now().plusDays(1)
        while (dates.size < count) {
            if (d.dayOfWeek.value in setOf(2, 4)) dates.add(d)
            d = d.plusDays(1)
        }
        return dates
    }

    @Test
    fun `turnstile rejection is surfaced as a BAD_REQUEST error`() {
        Mockito
            .doThrow(DeliveryBookingException("We couldn't verify your browser. Please refresh the page and try again."))
            .`when`(turnstile)
            .verifyOrThrow(ArgumentMatchers.any(), ArgumentMatchers.any())

        graphQl(bookingMutation(offeredDates(1)[0].toString(), windowId = "2"), clientIp = "203.0.113.1")
            .andExpect(status().isOk)
            .andExpect(
                jsonPath("$.errors[0].message")
                    .value("We couldn't verify your browser. Please refresh the page and try again."),
            )
            // Pins the contract a later dashboard PR relies on to distinguish expected rejections.
            .andExpect(jsonPath("$.errors[0].extensions.classification").value("BAD_REQUEST"))
    }

    /*
     * Behind the public gateway (techaid-server-public) the Worker verifies the visitor's Turnstile
     * token itself, failing closed, before forwarding. Tokens are single-use, so a second siteverify
     * here would always fail with a real secret (timeout-or-duplicate) and no booking could go
     * through the gateway. A request that proves it came from the gateway skips the API's own check.
     */
    @Test
    fun `a booking forwarded by the gateway is not verified with Turnstile a second time`() {
        Mockito
            .doThrow(DeliveryBookingException(TURNSTILE_REJECTION))
            .`when`(turnstile)
            .verifyOrThrow(ArgumentMatchers.any(), ArgumentMatchers.any())

        graphQl(
            bookingMutation(offeredDates(1)[0].toString(), windowId = "2", ctaReference = 970030L),
            clientIp = "2a06:98c0:3600::103",
            gatewayAuth = "gateway-test-secret",
            gatewayClientIp = "203.0.113.40",
        ).andExpect(status().isOk)
            .andExpect(content().string(not(containsString(TURNSTILE_REJECTION))))
        Mockito.verify(turnstile, Mockito.never()).verifyOrThrow(ArgumentMatchers.any(), ArgumentMatchers.any())
    }

    @Test
    fun `a wrong gateway secret still gets the API's own Turnstile check`() {
        Mockito
            .doThrow(DeliveryBookingException(TURNSTILE_REJECTION))
            .`when`(turnstile)
            .verifyOrThrow(ArgumentMatchers.any(), ArgumentMatchers.any())

        graphQl(
            bookingMutation(offeredDates(1)[0].toString(), windowId = "2", ctaReference = 970031L),
            clientIp = "2a06:98c0:3600::103",
            gatewayAuth = "not-the-secret",
            gatewayClientIp = "203.0.113.41",
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.errors[0].message").value(TURNSTILE_REJECTION))
    }

    @Test
    fun `the gateway secret from a non-Cloudflare peer still gets the API's own Turnstile check`() {
        Mockito
            .doThrow(DeliveryBookingException(TURNSTILE_REJECTION))
            .`when`(turnstile)
            .verifyOrThrow(ArgumentMatchers.any(), ArgumentMatchers.any())

        graphQl(
            bookingMutation(offeredDates(1)[0].toString(), windowId = "2", ctaReference = 970032L),
            peer = "198.51.100.7",
            gatewayAuth = "gateway-test-secret",
            gatewayClientIp = "203.0.113.42",
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.errors[0].message").value(TURNSTILE_REJECTION))
    }

    @Test
    fun `throttles submits from one ip but not a different ip`() {
        val dates = offeredDates(4)
        // Three fresh slots consume the budget (max-requests=3) for this bucket. Distinct refs:
        // these represent three different people, not repeat submits of the same booking. Each
        // must be seeded eligible to clear the PROCESSING_EQUALITIES_DATA_COMPLETE gate.
        listOf(dates[0], dates[1], dates[2]).forEachIndexed { i, date ->
            val ref = 970000L + i
            seedDeviceRequest(ref)
            graphQl(bookingMutation(date.toString(), windowId = "1", ctaReference = ref), clientIp = "203.0.113.2")
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.errors").doesNotExist())
        }

        // Fourth attempt from the same bucket is over budget and rejected before any DB work
        // (including the eligibility gate), so this reference is deliberately left unseeded.
        graphQl(bookingMutation(dates[0].toString(), windowId = "1", ctaReference = 970004L), clientIp = "203.0.113.2")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.errors[0].message").value("Too many booking attempts. Please wait a few minutes and try again."))

        // A different client IP has its own bucket and is not throttled.
        seedDeviceRequest(970005L)
        graphQl(bookingMutation(dates[3].toString(), windowId = "1", ctaReference = 970005L), clientIp = "203.0.113.9")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.errors").doesNotExist())
            .andExpect(jsonPath("$.data.submitDeliveryBookingPublic.id").isNotEmpty)
    }

    @Test
    fun `eligibility and submit rate limits are independent budgets`() {
        // Exhaust the eligibility budget (max-requests=3 for this context) for one IP. The
        // reference need not exist or be eligible — the query never errors either way, so a
        // clean run here proves only that the throttle hasn't fired yet.
        val eligibilityIp = "203.0.113.20"
        repeat(3) {
            graphQl(eligibilityQuery(4298), clientIp = eligibilityIp)
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.errors").doesNotExist())
        }
        graphQl(eligibilityQuery(4298), clientIp = eligibilityIp)
            .andExpect(status().isOk)
            .andExpect(
                jsonPath("$.errors[0].message")
                    .value("Too many booking attempts. Please wait a few minutes and try again."),
            )

        // Submit still works from that same now eligibility-throttled IP: the two budgets
        // must not share state.
        val submitAfterEligibilityExhausted = offeredDates(1)[0].toString()
        seedDeviceRequest(970020L)
        graphQl(
            bookingMutation(submitAfterEligibilityExhausted, windowId = "1", ctaReference = 970020L),
            clientIp = eligibilityIp,
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.errors").doesNotExist())

        // Now the reverse: exhaust submit's own budget (max-requests=3) from a fresh IP...
        val submitIp = "203.0.113.21"
        val dates = offeredDates(4)
        listOf(dates[0], dates[1], dates[2]).forEachIndexed { i, date ->
            val ref = 970021L + i
            seedDeviceRequest(ref)
            graphQl(bookingMutation(date.toString(), windowId = "1", ctaReference = ref), clientIp = submitIp)
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.errors").doesNotExist())
        }
        graphQl(bookingMutation(dates[0].toString(), windowId = "1", ctaReference = 970024L), clientIp = submitIp)
            .andExpect(status().isOk)
            .andExpect(
                jsonPath("$.errors[0].message")
                    .value("Too many booking attempts. Please wait a few minutes and try again."),
            )

        // ...eligibility still works on that same now submit-throttled IP.
        graphQl(eligibilityQuery(4298), clientIp = submitIp)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.errors").doesNotExist())
    }

    @Test
    fun `a caller that bypasses Cloudflare cannot mint fresh buckets by rotating CF-Connecting-IP`() {
        // Direct-to-origin peer: the header is not Cloudflare's, so every call must land in the
        // peer's single bucket whatever the header says (eligibility max-requests=3 here).
        val directPeer = "198.51.100.7"
        repeat(3) { i ->
            graphQl(eligibilityQuery(4298), clientIp = "203.0.113.${100 + i}", peer = directPeer)
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.errors").doesNotExist())
        }
        graphQl(eligibilityQuery(4298), clientIp = "203.0.113.200", peer = directPeer)
            .andExpect(status().isOk)
            .andExpect(
                jsonPath("$.errors[0].message")
                    .value("Too many booking attempts. Please wait a few minutes and try again."),
            )
    }

    @Test
    fun `feature flag gate blocks bookings until the flag is enabled`() {
        val date = offeredDates(1)[0].toString()
        seedDeviceRequest(970010L)

        setFlag(false)
        graphQl(bookingMutation(date, windowId = "2", ctaReference = 970010L), clientIp = "203.0.113.3")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.errors[0].message").value("Delivery booking is not currently available."))

        setFlag(true)
        graphQl(bookingMutation(date, windowId = "2", ctaReference = 970010L), clientIp = "203.0.113.3")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.errors").doesNotExist())
            .andExpect(jsonPath("$.data.submitDeliveryBookingPublic.id").isNotEmpty)
    }
}
