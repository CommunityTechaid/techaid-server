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
 * gdpr.performgdprcleanup() sets delivery_booking_overrides.note to NULL 52 weeks after the
 * override was created (V26.12.17.1100).
 *
 * The note is free text staff write when granting an extra booking for a CTA reference, so it can
 * hold personal data. The row is kept (id, cta_reference, created_at, created_by, consumed_at) so
 * the override history stays. The table is not Envers-audited and has no JPA entity, so there is
 * no history table to scrub.
 *
 * A NULL created_at is treated as past retention: the age cannot be shown, and the scrub is the
 * safe side.
 *
 * Fixtures are committed and the database is shared with other test classes, so every id here is
 * unique to this class and run counts are asserted with >=.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
class GdprDeliveryBookingOverrideNoteRetentionTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    @Autowired
    lateinit var jdbcTemplate: JdbcTemplate

    private fun insertOverride(
        id: Long,
        createdAgo: String?,
        consumed: Boolean = true,
        note: String? = "Client $id phoned from 07700900$id, rebooking after a missed delivery",
    ) {
        val created = createdAgo?.let { "now() - interval '$it'" } ?: "NULL"
        jdbcTemplate.update(
            """
            INSERT INTO delivery_booking_overrides (id, cta_reference, created_at, created_by, note, consumed_at)
            VALUES (?, ?, $created, 'staff@example.org', ?, ${if (consumed) "now() - interval '1 day'" else "NULL"})
            """.trimIndent(),
            id,
            id + 1000,
            note,
        )
    }

    private fun override(id: Long): Map<String, Any?> = jdbcTemplate.queryForMap("SELECT * FROM delivery_booking_overrides WHERE id = $id")

    private fun runCleanup(): String = jdbcTemplate.queryForObject("SELECT gdpr.performgdprcleanup()", String::class.java)!!

    private fun lastRecordedCount(): Int =
        jdbcTemplate.queryForObject(
            "SELECT delivery_booking_override_count FROM gdpr_cleanup_runs ORDER BY id DESC LIMIT 1",
            Int::class.java,
        )!!

    @Test
    fun `an override note 52 weeks old is scrubbed and the other columns are kept`() {
        insertOverride(938801, createdAgo = "60 weeks")
        insertOverride(938802, createdAgo = "60 weeks", consumed = false)
        val before = listOf(938801L, 938802L).associateWith { override(it) }

        val summary = runCleanup()

        before.forEach { (id, was) ->
            val after = override(id)
            assertThat(after["note"]).`as`("note of $id").isNull()
            listOf("id", "cta_reference", "created_at", "created_by", "consumed_at").forEach {
                assertThat(after[it]).`as`("column $it of $id must be kept").isEqualTo(was[it])
            }
        }
        val recorded = lastRecordedCount()
        assertThat(recorded).`as`("the run must report the notes it scrubbed").isGreaterThanOrEqualTo(2)
        assertThat(summary)
            .startsWith("GDPR Cleanup: Archived ")
            .endsWith(", $recorded delivery booking override notes")
    }

    @Test
    fun `a recent override note is kept`() {
        insertOverride(938811, createdAgo = "3 weeks")
        insertOverride(938812, createdAgo = "51 weeks")
        val before = override(938811)

        runCleanup()

        assertThat(override(938811)["note"]).isEqualTo(before["note"])
        assertThat(override(938812)["note"]).isNotNull()
    }

    @Test
    fun `an override note with no creation time is scrubbed`() {
        insertOverride(938821, createdAgo = null)

        runCleanup()

        assertThat(override(938821)["note"]).isNull()
    }

    @Test
    fun `an override that never had a note is not counted and a rerun scrubs nothing`() {
        insertOverride(938831, createdAgo = "60 weeks", note = null)
        insertOverride(938832, createdAgo = "60 weeks")

        runCleanup()
        val second = runCleanup()

        assertThat(override(938832)["note"]).isNull()
        assertThat(override(938831)["note"]).isNull()
        assertThat(lastRecordedCount()).`as`("already-scrubbed notes must not be re-counted").isZero()
        assertThat(second).endsWith(", 0 delivery booking override notes")
    }
}
