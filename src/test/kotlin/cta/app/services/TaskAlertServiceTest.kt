package cta.app.services

import cta.app.DeviceRequest
import cta.app.DeviceRequestItems
import cta.app.DeviceRequestNeeds
import cta.app.DeviceRequestRepository
import cta.app.DeviceRequestStatus
import cta.app.FixedClockTestConfig
import cta.app.Kit
import cta.app.KitRepository
import cta.app.ReferringOrganisation
import cta.app.ReferringOrganisationContact
import cta.app.ReferringOrganisationContactRepository
import cta.app.ReferringOrganisationRepository
import io.zonky.test.db.AutoConfigureEmbeddedDatabase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * Each task-alert rule's formula (#332) against real rows, with "now" pinned to Wed 2 Dec 2026
 * 12:00Z so the PREP_DUE window ends Fri 11 Dec 2026 17:00 (GMT). Counts are compared with a
 * baseline taken first, so the suite does not depend on an empty database.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
@Import(FixedClockTestConfig::class)
class TaskAlertServiceTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    @Autowired
    lateinit var service: TaskAlertService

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

    @Autowired
    lateinit var kits: KitRepository

    private val now = FixedClockTestConfig.NOW
    private val all = listOf("app:admin")

    private lateinit var contact: ReferringOrganisationContact

    @BeforeEach
    fun contact() {
        val org = organisations.save(ReferringOrganisation(name = "Task alert org ${System.nanoTime()}"))
        contact =
            contacts.save(
                ReferringOrganisationContact(
                    fullName = "Alert",
                    email = "alert@example.com",
                    phoneNumber = "07000000000",
                    address = "1 Alert Street",
                    referringOrganisation = org,
                ),
            )
    }

    private fun request(
        status: DeviceRequestStatus,
        collectionDate: Instant? = null,
        prepped: Boolean = false,
        laptops: Int = 1,
        statusUpdatedAt: Instant = now,
        kitCount: Int = 0,
    ): DeviceRequest {
        val saved =
            deviceRequests.save(
                DeviceRequest(
                    deviceRequestItems = DeviceRequestItems(laptops = laptops),
                    status = status,
                    referringOrganisationContact = contact,
                    clientRef = "TA",
                    borough = "Southwark",
                    details = "alerts",
                    deviceRequestNeeds = DeviceRequestNeeds(false, false, false),
                    collectionDate = collectionDate,
                    isPrepped = prepped,
                    statusUpdatedAt = statusUpdatedAt,
                ),
            )
        repeat(kitCount) { kits.save(Kit(model = "m", age = 1, deviceRequest = saved)) }
        return saved
    }

    private fun alerts() = service.alertsFor(all).associateBy { it.key }

    private val arranged = DeviceRequestStatus.PROCESSING_COLLECTION_DELIVERY_ARRANGED

    @Test
    fun `returns every rule in order even at zero, with the contract fields`() {
        val result = service.alertsFor(all)
        assertThat(
            result.map { it.key },
        ).containsExactly("PREP_DUE", "PREPPED_FEWER_DEVICES", "INCOMPLETE_COLLECTION_DELIVERY", "READY_NOT_BOOKED")
        val prep = result[0]
        assertThat(prep.windowStart).isEqualTo(now)
        assertThat(prep.windowEnd).isEqualTo(Instant.parse("2026-12-11T17:00:00Z"))
        assertThat(prep.thresholdDays).isNull()
        assertThat(prep.cutoff).isNull()
        val fewer = result[1]
        assertThat(fewer.windowStart).isEqualTo(now)
        assertThat(fewer.windowEnd).isEqualTo(prep.windowEnd)
        assertThat(fewer.unassignedCount).isNull()
        val incomplete = result[2]
        assertThat(incomplete.thresholdDays).isEqualTo(7)
        assertThat(incomplete.cutoff).isEqualTo(now.minus(7, ChronoUnit.DAYS))
        assertThat(incomplete.windowEnd).isNull()
        assertThat(incomplete.unassignedCount).isNull()
        val ready = result[3]
        assertThat(ready.thresholdDays).isEqualTo(21)
        assertThat(ready.cutoff).isEqualTo(now.minus(21, ChronoUnit.DAYS))
    }

    @Test
    fun `PREP_DUE counts arranged, unprepped requests collecting from now until the window end`() {
        val before = alerts().getValue("PREP_DUE")
        request(arranged, collectionDate = Instant.parse("2026-12-03T10:00:00Z"), laptops = 2) // in, unassigned
        request(arranged, collectionDate = Instant.parse("2026-12-11T16:59:00Z"), laptops = 1, kitCount = 1) // in, fully assigned
        request(arranged, collectionDate = now) // in: boundary, collectionDate >= now
        request(arranged, collectionDate = Instant.parse("2026-12-11T17:00:00Z")) // out: window end is exclusive
        request(arranged, collectionDate = Instant.parse("2026-12-14T10:00:00Z")) // out: the week after
        request(arranged, collectionDate = now.minusSeconds(1)) // out: already past
        request(arranged, collectionDate = Instant.parse("2026-12-03T10:00:00Z"), prepped = true) // out: prepped
        request(DeviceRequestStatus.NEW, collectionDate = Instant.parse("2026-12-03T10:00:00Z")) // out: wrong status
        request(arranged, collectionDate = null) // out: no date

        val after = alerts().getValue("PREP_DUE")
        assertThat(after.count - before.count).isEqualTo(3)
        // The 2-laptop request and the boundary one (1 laptop) have no kits; the third is fully assigned.
        assertThat(after.unassignedCount!! - before.unassignedCount!!).isEqualTo(2)
    }

    @Test
    fun `PREPPED_FEWER_DEVICES counts prepped requests in the prep window with fewer kits than devices requested`() {
        val before = alerts().getValue("PREPPED_FEWER_DEVICES").count
        val soon = Instant.parse("2026-12-03T10:00:00Z")
        request(arranged, collectionDate = soon, prepped = true, laptops = 2, kitCount = 1) // in: 1 of 2
        request(arranged, collectionDate = now, prepped = true, laptops = 1) // in: boundary, none assigned
        request(arranged, collectionDate = soon, prepped = true, laptops = 2, kitCount = 2) // out: fully assigned
        request(arranged, collectionDate = soon, prepped = true, laptops = 1, kitCount = 2) // out: more than requested
        request(arranged, collectionDate = soon, prepped = false, laptops = 2) // out: not prepped (PREP_DUE's job)
        request(arranged, collectionDate = Instant.parse("2026-12-11T17:00:00Z"), prepped = true, laptops = 2) // out: window end
        request(arranged, collectionDate = now.minusSeconds(1), prepped = true, laptops = 2) // out: already past
        request(DeviceRequestStatus.NEW, collectionDate = soon, prepped = true, laptops = 2) // out: wrong status
        assertThat(alerts().getValue("PREPPED_FEWER_DEVICES").count - before).isEqualTo(2)
    }

    @Test
    fun `INCOMPLETE_COLLECTION_DELIVERY counts arranged requests collected more than 7 days ago`() {
        val before = alerts().getValue("INCOMPLETE_COLLECTION_DELIVERY").count
        request(arranged, collectionDate = now.minus(8, ChronoUnit.DAYS)) // in
        request(arranged, collectionDate = now.minus(7, ChronoUnit.DAYS)) // out: exactly 7 days is not "more than"
        request(arranged, collectionDate = now.minus(6, ChronoUnit.DAYS)) // out
        request(arranged, collectionDate = null) // out
        request(DeviceRequestStatus.REQUEST_COMPLETED, collectionDate = now.minus(30, ChronoUnit.DAYS)) // out: wrong status
        assertThat(alerts().getValue("INCOMPLETE_COLLECTION_DELIVERY").count - before).isEqualTo(1)
    }

    @Test
    fun `READY_NOT_BOOKED counts equalities-complete requests unchanged for more than 21 days, ignoring collectionDate`() {
        val ready = DeviceRequestStatus.PROCESSING_EQUALITIES_DATA_COMPLETE
        val before = alerts().getValue("READY_NOT_BOOKED").count
        request(ready, statusUpdatedAt = now.minus(22, ChronoUnit.DAYS)) // in
        // in: collectionDate ignored
        request(ready, statusUpdatedAt = now.minus(22, ChronoUnit.DAYS), collectionDate = now.plus(3, ChronoUnit.DAYS))
        request(ready, statusUpdatedAt = now.minus(21, ChronoUnit.DAYS)) // out: exactly 21 days
        request(ready, statusUpdatedAt = now.minus(20, ChronoUnit.DAYS)) // out
        request(arranged, statusUpdatedAt = now.minus(40, ChronoUnit.DAYS)) // out: wrong status
        assertThat(alerts().getValue("READY_NOT_BOOKED").count - before).isEqualTo(2)
    }

    @Test
    fun `audiences are enforced per rule`() {
        assertThat(service.alertsFor(listOf("read:requests")).map { it.key }).containsExactly("PREP_DUE")
        assertThat(service.alertsFor(listOf("write:referees")).map { it.key })
            .containsExactly("PREPPED_FEWER_DEVICES", "INCOMPLETE_COLLECTION_DELIVERY", "READY_NOT_BOOKED")
        assertThat(service.alertsFor(emptyList())).isEmpty()
    }

    private fun gql(authorities: List<String>?): JsonNode {
        var request =
            post("/graphql")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        mapOf(
                            "query" to
                                "{ taskAlerts { key count windowStart windowEnd cutoff thresholdDays unassignedCount } }",
                        ),
                    ),
                )
        if (authorities != null) request = request.with(jwt().authorities(authorities.map { SimpleGrantedAuthority(it) }))
        return objectMapper.readTree(
            mockMvc
                .perform(request)
                .andReturn()
                .response.contentAsString,
        )
    }

    @Test
    fun `taskAlerts over GraphQL honours the callers authorities`() {
        val volunteer = gql(listOf("read:requests"))["data"]["taskAlerts"]
        assertThat(volunteer.size()).isEqualTo(1)
        assertThat(volunteer[0]["key"].asString()).isEqualTo("PREP_DUE")
        assertThat(volunteer[0]["windowEnd"].asString()).isEqualTo("2026-12-11T17:00:00Z")

        val admin = gql(listOf("app:admin"))["data"]["taskAlerts"]
        assertThat((0 until admin.size()).map { admin[it]["key"].asString() })
            .containsExactly("PREP_DUE", "PREPPED_FEWER_DEVICES", "INCOMPLETE_COLLECTION_DELIVERY", "READY_NOT_BOOKED")
        assertThat(admin[2]["thresholdDays"].asInt()).isEqualTo(7)

        val anonymous = gql(null)
        assertThat(anonymous["errors"]).isNull()
        assertThat(anonymous["data"]["taskAlerts"].size()).isEqualTo(0)
    }
}
