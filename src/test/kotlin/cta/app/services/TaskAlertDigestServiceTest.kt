package cta.app.services

import cta.app.AdminConfigRepository
import cta.app.DeviceRequest
import cta.app.DeviceRequestItems
import cta.app.DeviceRequestNeeds
import cta.app.DeviceRequestRepository
import cta.app.DeviceRequestStatus
import cta.app.FixedClockTestConfig
import cta.app.ReferringOrganisation
import cta.app.ReferringOrganisationContact
import cta.app.ReferringOrganisationContactRepository
import cta.app.ReferringOrganisationRepository
import cta.app.schedulingtasks.TaskAlertDigestJob
import io.zonky.test.db.AutoConfigureEmbeddedDatabase
import jakarta.mail.Message
import jakarta.mail.internet.MimeMessage
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.scheduling.support.CronExpression
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** The weekly digest (#334): rendering, the send guards, the admin-only mutation and the cron slot. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
@Import(FixedClockTestConfig::class)
class TaskAlertDigestServiceTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    @MockitoBean
    lateinit var mailService: MailService

    @Autowired
    lateinit var digest: TaskAlertDigestService

    @Autowired
    lateinit var adminConfigs: AdminConfigRepository

    @Autowired
    lateinit var jdbc: JdbcTemplate

    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Autowired
    lateinit var organisations: ReferringOrganisationRepository

    @Autowired
    lateinit var contacts: ReferringOrganisationContactRepository

    @Autowired
    lateinit var deviceRequests: DeviceRequestRepository

    private var createdConfigRow = false

    // Kotlin-safe stand-in for Mockito.any(): the matcher is registered, a null is handed back.
    private fun anyMime(): MimeMessage {
        Mockito.any(MimeMessage::class.java)
        return nullAs()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> nullAs(): T = null as T

    // MimeMessages passed to the mocked MailService since the last reset.
    private fun sent(): List<MimeMessage> =
        Mockito
            .mockingDetails(mailService)
            .invocations
            .filter { it.method.name == "sendMessage" }
            .map { it.arguments[0] as MimeMessage }

    // The singleton admin_config row is not seeded by Flyway; create it for the test if absent.
    @BeforeEach
    fun setUp() {
        createdConfigRow =
            jdbc.update(
                "insert into admin_config (id, can_public_request_broadband_hub, can_public_request_desktop, " +
                    "can_public_request_laptop, can_public_request_phone, can_public_request_tablet, can_public_requestsimcard) " +
                    "values (1, true, true, true, true, true, true) on conflict (id) do nothing",
            ) == 1
        Mockito.reset(mailService)
        Mockito.`when`(mailService.address).thenReturn("tada@example.org")
        Mockito.`when`(mailService.emailEnabled).thenReturn(true)
        configure(enabled = true, recipients = "ops@example.org, steve@example.org")
    }

    @AfterEach
    fun tearDown() {
        configure(enabled = false, recipients = "")
        if (createdConfigRow) jdbc.update("delete from admin_config where id = 1")
    }

    private fun configure(
        enabled: Boolean,
        recipients: String,
    ) {
        val config = adminConfigs.getAdminConfig()
        config.taskAlertDigestEnabled = enabled
        config.taskAlertDigestRecipients = recipients
        adminConfigs.save(config)
    }

    private fun prepRequest(collection: String): DeviceRequest {
        val org = organisations.save(ReferringOrganisation(name = "Digest org ${System.nanoTime()}"))
        val contact =
            contacts.save(
                ReferringOrganisationContact(
                    fullName = "Digest",
                    email = "digest@example.com",
                    phoneNumber = "07000000000",
                    address = "1 Digest Street",
                    referringOrganisation = org,
                ),
            )
        return deviceRequests.save(
            DeviceRequest(
                deviceRequestItems = DeviceRequestItems(laptops = 2),
                status = DeviceRequestStatus.PROCESSING_COLLECTION_DELIVERY_ARRANGED,
                referringOrganisationContact = contact,
                clientRef = "DG",
                borough = "Southwark",
                details = "digest",
                deviceRequestNeeds = DeviceRequestNeeds(false, false, false),
                collectionDate = Instant.parse(collection),
                collectionMethod = cta.app.CollectionMethod.DELIVERY,
            ),
        )
    }

    @Test
    fun `renders the four counts in order with no request list, and the subject`() {
        val listed = prepRequest("2026-12-03T14:30:00Z")

        val rendered = digest.render()

        assertThat(rendered.subject).startsWith("TaDa weekly: ").endsWith(" to prep by Fri 11 Dec")
        val html = rendered.html
        assertThat(html).contains("TaDa weekly request alerts", "https://app.communitytechaid.org.uk/dashboard\"")
        val titles =
            listOf(
                "To prep",
                "Requests with fewer devices than expected",
                "Incomplete collection/deliveries",
                "Ready, not booked",
            )
        assertThat(titles.map { html.indexOf("<b>$it</b>") }).allMatch { it >= 0 }.isSorted()
        assertThat(html)
            .contains("Collection/Delivery date was more than 7 days ago, please review.")
            .contains("Requests more than 21 days old that have not booked collection/delivery")
            .doesNotContain("/dashboard/device-requests/${listed.id}")
    }

    @Test
    fun `sends one email addressed to every recipient when enabled`() {
        assertThat(digest.sendScheduled()).isTrue()

        val message = sent().single()
        val to = message.getRecipients(Message.RecipientType.TO).map { it.toString() }
        assertThat(to).containsExactly("ops@example.org", "steve@example.org")
        assertThat(message.subject).startsWith("TaDa weekly:")
    }

    @Test
    fun `the scheduled send does nothing when the toggle is off, but the manual send ignores it`() {
        configure(enabled = false, recipients = "ops@example.org")
        assertThat(digest.sendScheduled()).isFalse()
        assertThat(sent()).isEmpty()

        assertThat(digest.sendNow()).isTrue()
        assertThat(sent()).hasSize(1)
    }

    @Test
    fun `nothing is sent without recipients, with only invalid ones, or when email is disabled`() {
        configure(enabled = true, recipients = "  ")
        assertThat(digest.sendNow()).isFalse()
        configure(enabled = true, recipients = "not-an-address")
        assertThat(digest.sendNow()).isFalse()

        configure(enabled = true, recipients = "ops@example.org")
        Mockito.`when`(mailService.emailEnabled).thenReturn(false)
        assertThat(digest.sendNow()).isFalse()
        assertThat(digest.sendScheduled()).isFalse()

        assertThat(sent()).isEmpty()
    }

    @Test
    fun `recipient parsing trims, de-duplicates and drops invalid entries`() {
        assertThat(TaskAlertDigestService.parseRecipients(" a@x.org,b@x.org ; a@x.org\nbad, "))
            .containsExactly("a@x.org", "b@x.org")
    }

    @Test
    fun `the scheduled job swallows failures`() {
        Mockito.doThrow(RuntimeException("gmail down")).`when`(mailService).sendMessage(anyMime())
        TaskAlertDigestJob(digest).sendWeeklyDigest() // must not throw
    }

    @Test
    fun `the cron fires Thursday 10-00 London`() {
        val scheduled = TaskAlertDigestJob::class.java.getDeclaredMethod("sendWeeklyDigest").getAnnotation(Scheduled::class.java)
        assertThat(scheduled.zone).isEqualTo("Europe/London")
        val next = CronExpression.parse(scheduled.cron).next(ZonedDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneId.of("Europe/London")))!!
        assertThat(next.dayOfWeek).isEqualTo(DayOfWeek.THURSDAY)
        assertThat(next.hour).isEqualTo(10)
        assertThat(next.minute).isEqualTo(0)
    }

    private fun mutation(authorities: List<String>): JsonNode =
        objectMapper.readTree(
            mockMvc
                .perform(
                    post("/graphql")
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(mapOf("query" to "mutation { sendTaskAlertDigest }")))
                        .with(jwt().authorities(authorities.map { SimpleGrantedAuthority(it) })),
                ).andReturn()
                .response.contentAsString,
        )

    @Test
    fun `sendTaskAlertDigest is admin-only`() {
        val denied = mutation(listOf("write:referees", "read:requests"))
        assertThat(denied["errors"]).isNotNull()
        assertThat(sent()).isEmpty()

        val ok = mutation(listOf("app:admin"))
        assertThat(ok["errors"]).isNull()
        assertThat(ok["data"]["sendTaskAlertDigest"].asBoolean()).isTrue()
        assertThat(sent()).hasSize(1)
    }
}
