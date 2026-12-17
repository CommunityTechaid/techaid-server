package cta.db

import io.zonky.test.db.AutoConfigureEmbeddedDatabase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.test.context.bean.override.mockito.MockitoBean

/**
 * gdpr.performgdprcleanup() scrubs the client's personal data from delivery bookings 52 weeks
 * after the delivery date (V26.12.16.1100).
 *
 * Before that, nothing in the retention function touched delivery_bookings, so the name, email,
 * phone, address and access notes given on every booking were kept indefinitely. The booking row
 * itself is kept (date, window, request id, admin-exception flag and who booked it) so capacity
 * history stays intact; only the personal-data columns are overwritten.
 *
 * delivery_bookings is not Envers-audited (no @Audited on DeliveryBooking, no audit-trail table),
 * so there is no history to scrub.
 *
 * Fixtures are committed (no rollback) and the database is shared with other test classes, so
 * every id here is unique to this class and run counts are asserted with >=.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
class GdprDeliveryBookingRetentionTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    @Autowired
    lateinit var jdbcTemplate: JdbcTemplate

    private companion object {
        const val WIPED = "WIPED - GDPR"

        // Past the 52-week threshold.
        const val STALE = "60 weeks"

        // Well inside retention.
        const val RECENT = "3 weeks"
    }

    /** A booking as the public form or an admin exception writes it, PII intact. */
    private fun insertBooking(
        id: Long,
        deliveryDate: String?,
        createdAgo: String = RECENT,
        adminException: Boolean = false,
    ) {
        val date = deliveryDate?.let { "CURRENT_DATE - interval '$it'" } ?: "NULL"
        jdbcTemplate.update(
            """
            INSERT INTO delivery_bookings (id, delivery_date, window_id, first_name, surname, email, phone, address,
                                           access_notes, cta_reference, created_at, admin_exception, booked_by,
                                           exception_reason)
            VALUES ($id, $date, 1, 'Client', 'Person $id', 'client$id@example.org', '07700900$id',
                    'Flat $id, 1 Example Road, SE1 1AA', 'Buzzer 4, third floor', $id + 1000,
                    now() - interval '$createdAgo', $adminException,
                    ${if (adminException) "'staff@example.org'" else "NULL"},
                    ${if (adminException) "'Rebooking for client $id after failed delivery'" else "NULL"})
            """.trimIndent(),
        )
    }

    private fun booking(id: Long): Map<String, Any?> = jdbcTemplate.queryForMap("SELECT * FROM delivery_bookings WHERE id = $id")

    private fun assertScrubbed(
        id: Long,
        reason: String,
    ) {
        val row = booking(id)
        assertThat(row["first_name"]).`as`("$reason: first_name").isEqualTo(WIPED)
        assertThat(row["surname"]).`as`("$reason: surname").isEqualTo("")
        assertThat(row["email"]).`as`("$reason: email").isEqualTo("")
        assertThat(row["phone"]).`as`("$reason: phone").isEqualTo("")
        assertThat(row["address"]).`as`("$reason: address").isEqualTo("")
        assertThat(row["access_notes"]).`as`("$reason: access_notes").isNull()
        assertThat(row["exception_reason"]).`as`("$reason: exception_reason").isNull()
    }

    private fun runCleanup(): String = jdbcTemplate.queryForObject("SELECT gdpr.performgdprcleanup()", String::class.java)!!

    private fun lastRecordedBookingCount(): Int =
        jdbcTemplate.queryForObject(
            "SELECT delivery_booking_count FROM gdpr_cleanup_runs ORDER BY id DESC LIMIT 1",
            Int::class.java,
        )!!

    @Test
    fun `a booking 52 weeks past its delivery date has its personal data scrubbed and its operational fields kept`() {
        insertBooking(938701, deliveryDate = STALE, createdAgo = "62 weeks", adminException = true)
        val before = booking(938701)

        val summary = runCleanup()

        assertScrubbed(938701, "booking past retention")
        val after = booking(938701)
        // The row survives and every non-personal field is exactly as it was.
        listOf("delivery_date", "window_id", "cta_reference", "created_at", "admin_exception", "booked_by").forEach {
            assertThat(after[it]).`as`("operational field $it must be kept").isEqualTo(before[it])
        }
        assertThat(after["delivery_date"]).isNotNull()

        val recorded = lastRecordedBookingCount()
        assertThat(recorded).`as`("the run must report the bookings it scrubbed").isGreaterThanOrEqualTo(1)
        assertThat(summary)
            .`as`("the count is appended at the END of the summary so log parsers keyed on the prefix still match")
            .startsWith("GDPR Cleanup: Archived ")
            .endsWith(", $recorded delivery bookings")
    }

    @Test
    fun `a booking with no delivery date falls back to its creation time`() {
        insertBooking(938711, deliveryDate = null, createdAgo = STALE)
        insertBooking(938712, deliveryDate = null, createdAgo = RECENT)

        runCleanup()

        assertScrubbed(938711, "undated booking created past retention")
        assertThat(booking(938712)["email"]).isEqualTo("client938712@example.org")
    }

    @Test
    fun `a booking inside retention is untouched`() {
        // Created long ago, but delivered recently: the clock is the delivery date.
        insertBooking(938721, deliveryDate = RECENT, createdAgo = STALE)
        // A future booking.
        insertBooking(938722, deliveryDate = "-2 weeks")

        runCleanup()

        listOf(938721L, 938722L).forEach { id ->
            val row = booking(id)
            assertThat(row["first_name"]).isEqualTo("Client")
            assertThat(row["surname"]).isEqualTo("Person $id")
            assertThat(row["email"]).isEqualTo("client$id@example.org")
            assertThat(row["phone"]).isEqualTo("07700900$id")
            assertThat(row["address"]).isEqualTo("Flat $id, 1 Example Road, SE1 1AA")
            assertThat(row["access_notes"]).isEqualTo("Buzzer 4, third floor")
        }
    }

    @Test
    fun `a second run scrubs nothing and records zero`() {
        insertBooking(938731, deliveryDate = STALE)
        insertBooking(938732, deliveryDate = STALE, adminException = true)

        runCleanup()
        val second = runCleanup()

        assertScrubbed(938731, "public booking")
        assertScrubbed(938732, "admin exception booking")
        assertThat(lastRecordedBookingCount())
            .`as`("already-scrubbed bookings must not be re-counted")
            .isZero()
        assertThat(second).endsWith(", 0 delivery bookings")
    }
}
