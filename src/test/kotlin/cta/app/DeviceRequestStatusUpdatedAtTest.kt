package cta.app

import io.zonky.test.db.AutoConfigureEmbeddedDatabase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Instant

/**
 * `device_requests.status_updated_at` (#333): stamped by the entity's @PreUpdate on every status
 * change however it is made, left alone by any other edit, and backfilled from the audit trail.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
class DeviceRequestStatusUpdatedAtTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    @Autowired
    lateinit var organisations: ReferringOrganisationRepository

    @Autowired
    lateinit var contacts: ReferringOrganisationContactRepository

    @Autowired
    lateinit var deviceRequests: DeviceRequestRepository

    @Autowired
    lateinit var txManager: PlatformTransactionManager

    @Autowired
    lateinit var jdbc: JdbcTemplate

    private fun tx() = TransactionTemplate(txManager)

    private fun newRequest(label: String): DeviceRequest {
        val org = organisations.save(ReferringOrganisation(name = "Status stamp org $label"))
        val contact =
            contacts.save(
                ReferringOrganisationContact(
                    fullName = "Stamp $label",
                    email = "stamp-$label@example.com",
                    phoneNumber = "07000000000",
                    address = "1 Stamp Street",
                    referringOrganisation = org,
                ),
            )
        return deviceRequests.save(
            DeviceRequest(
                deviceRequestItems = DeviceRequestItems(laptops = 1),
                referringOrganisationContact = contact,
                isSales = false,
                clientRef = "STAMP-$label",
                borough = "Southwark",
                details = "stamp",
                deviceRequestNeeds = DeviceRequestNeeds(false, false, false),
            ),
        )
    }

    private fun stampOf(id: Long): Instant =
        jdbc
            .queryForObject("select status_updated_at from device_requests where id = ?", Timestamp::class.java, id)!!
            .toInstant()

    private fun setStampDirectly(
        id: Long,
        at: Instant,
    ) {
        jdbc.update("update device_requests set status_updated_at = ? where id = ?", Timestamp.from(at), id)
    }

    @Test
    fun `a status change stamps statusUpdatedAt and the stamp is persisted`() {
        val id = newRequest("change").id
        setStampDirectly(id, Instant.parse("2026-01-01T00:00:00Z"))

        tx().execute { deviceRequests.findById(id).orElseThrow().status = DeviceRequestStatus.PROCESSING_EQUALITIES_DATA_COMPLETE }

        // Read with raw SQL: proves the UPDATE carried the stamp, not just the in-memory entity.
        assertThat(stampOf(id)).isAfter(Instant.now().minusSeconds(60))
    }

    @Test
    fun `an edit that does not change the status leaves statusUpdatedAt alone`() {
        val id = newRequest("edit").id
        val old = Instant.parse("2026-01-01T00:00:00Z")
        setStampDirectly(id, old)

        tx().execute {
            val r = deviceRequests.findById(id).orElseThrow()
            r.details = "edited"
            r.isPrepped = true
            r.status = r.status // assigning the same status is not a change
        }

        assertThat(jdbc.queryForObject("select details from device_requests where id = ?", String::class.java, id)).isEqualTo("edited")
        assertThat(stampOf(id)).isEqualTo(old)
    }

    @Test
    fun `setting the status away and back within one session is no net change`() {
        val id = newRequest("flip").id
        val old = Instant.parse("2026-01-01T00:00:00Z")
        setStampDirectly(id, old)

        tx().execute {
            val r = deviceRequests.findById(id).orElseThrow()
            r.status = DeviceRequestStatus.PROCESSING_ON_HOLD
            r.status = DeviceRequestStatus.NEW
            r.details = "touched so the row is still written"
        }
        assertThat(stampOf(id)).isEqualTo(old)
    }

    @Test
    fun `a new request starts with a current statusUpdatedAt`() {
        val id = newRequest("fresh").id
        assertThat(stampOf(id)).isAfter(Instant.now().minusSeconds(60))
    }

    @Test
    fun `the migration backfill uses the newest status change, else the first revision, else created_at`() {
        val changed = newRequest("bf-changed").id
        val neverChanged = newRequest("bf-never").id
        val noAudit = newRequest("bf-none").id
        // Take over the audit trail for these requests so the revisions are exactly the ones below.
        listOf(changed, neverChanged, noAudit).forEach { jdbc.update("delete from device_requests_audit_trail where id = ?", it) }
        val t = { n: Long -> Instant.parse("2026-03-01T00:00:00Z").plusSeconds(n * 3600) }
        var rev = 900_000_000L + System.nanoTime() % 1_000_000

        fun revision(
            requestId: Long,
            status: String,
            at: Instant,
        ) {
            rev++
            jdbc.update("insert into custom_rev_info (id, timestamp, custom_user) values (?, ?, 'test')", rev, at.toEpochMilli())
            jdbc.update(
                "insert into device_requests_audit_trail (id, rev, revtype, status) values (?, ?, 1, ?)",
                requestId,
                rev,
                status,
            )
        }
        revision(changed, "NEW", t(1))
        revision(changed, "NEW", t(2)) // an edit, no status change
        revision(changed, "PROCESSING_EQUALITIES_DATA_COMPLETE", t(3)) // the newest change
        revision(changed, "PROCESSING_EQUALITIES_DATA_COMPLETE", t(4)) // a later edit
        revision(neverChanged, "NEW", t(5)) // earliest revision wins when status never changed
        revision(neverChanged, "NEW", t(6))
        listOf(changed, neverChanged, noAudit).forEach { setStampDirectly(it, Instant.EPOCH) }

        val sql = ClassPathResource("db/migration/V26.12.01.1000__device_request_status_updated_at.sql").getContentAsString(Charsets.UTF_8)
        jdbc.execute(sql.substringAfter("-- backfill:start").substringBefore("-- backfill:end"))

        assertThat(stampOf(changed)).isEqualTo(t(3))
        assertThat(stampOf(neverChanged)).isEqualTo(t(5))
        val createdAt =
            jdbc
                .queryForObject(
                    "select created_at from device_requests where id = ?",
                    Timestamp::class.java,
                    noAudit,
                )!!
                .toInstant()
        assertThat(stampOf(noAudit)).isEqualTo(createdAt)
    }
}
