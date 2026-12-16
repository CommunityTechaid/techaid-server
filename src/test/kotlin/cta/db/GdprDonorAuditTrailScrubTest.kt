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
 * gdpr.performgdprcleanup() scrubs donors_audit_trail for every erased donor.
 *
 * Before V26.12.16.1000 the donor audit-trail scrub matched no rows, ever. The function first
 * erases the live donor (name := the erased sentinel), then scrubs the audit trail joined to
 * gdpr.donors_to_archive - but that view excludes donors whose name IS the sentinel, and inside
 * plpgsql the second statement sees the first one's writes. So the view was already empty for
 * those donors and every run recorded "0 audit trail donor records" (production run 2026-12-11:
 * "Archived 2 inactive donors, 0 audit trail donor records").
 *
 * The fix mirrors the referee audit scrub (#129): "in the retention view OR live row already
 * erased". The already-erased branch also backfills, on the next run, every donor erased by
 * an earlier run.
 *
 * Fixtures are committed (no rollback) and the database is shared with other test classes, so
 * every id here is unique to this class and run counts are asserted with >=.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
class GdprDonorAuditTrailScrubTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    @Autowired
    lateinit var jdbcTemplate: JdbcTemplate

    private companion object {
        const val ERASED = "Donor - Erased due to GDPR policy"

        // Past the 12-month donor threshold with no kits: selected by gdpr.donors_to_archive.
        const val STALE = "18 months"

        // Well inside retention.
        const val RECENT = "3 days"
    }

    private fun insertDonor(
        id: Long,
        age: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO donors (id, name, email, phone_number, post_code, referral, created_at, updated_at, archived)
            VALUES ($id, 'Donor $id', 'donor$id@example.org', '07700900000', 'SW9 0AA', 'poster',
                    now() - interval '$age', now() - interval '$age', 'N')
            """.trimIndent(),
        )
    }

    /** A donor that an EARLIER run erased: sentinel name, blank PII, archived, recent updated_at. */
    private fun insertAlreadyErasedDonor(id: Long) {
        jdbcTemplate.update(
            """
            INSERT INTO donors (id, name, email, phone_number, post_code, referral, created_at, updated_at, archived)
            VALUES ($id, '$ERASED', '', '', '', '', now() - interval '$STALE', now() - interval '$RECENT', 'Y')
            """.trimIndent(),
        )
    }

    /** An Envers revision of the donor as it was before erasure, PII intact. */
    private fun insertAuditRow(
        donorId: Long,
        rev: Long,
        revtype: Int = 1,
    ) {
        jdbcTemplate.update("INSERT INTO custom_rev_info (id, timestamp, custom_user) VALUES ($rev, 0, 'test')")
        jdbcTemplate.update(
            """
            INSERT INTO donors_audit_trail (id, rev, revtype, name, email, phone_number, post_code, referral, archived, updated_at)
            VALUES ($donorId, $rev, $revtype, 'Donor $donorId rev $rev', 'donor$donorId.$rev@example.org',
                    '07700900$rev', 'E1 6AN', 'word of mouth', 'N', now() - interval '$STALE')
            """.trimIndent(),
        )
    }

    private fun auditRows(donorId: Long): List<Map<String, Any?>> =
        jdbcTemplate.queryForList(
            "SELECT name, email, phone_number, post_code, referral FROM donors_audit_trail WHERE id = $donorId ORDER BY rev",
        )

    private fun assertScrubbed(
        donorId: Long,
        reason: String,
    ) {
        val rows = auditRows(donorId)
        assertThat(rows).isNotEmpty()
        rows.forEach { row ->
            assertThat(row["name"]).`as`("$reason: name").isEqualTo(ERASED)
            assertThat(row["email"]).`as`("$reason: email").isEqualTo("")
            assertThat(row["phone_number"]).`as`("$reason: phone_number").isEqualTo("")
            assertThat(row["post_code"]).`as`("$reason: post_code").isEqualTo("")
            assertThat(row["referral"]).`as`("$reason: referral").isEqualTo("")
        }
    }

    private fun runCleanup(): String = jdbcTemplate.queryForObject("SELECT gdpr.performgdprcleanup()", String::class.java)!!

    private fun lastRecordedDonorAuditCount(): Int =
        jdbcTemplate.queryForObject(
            "SELECT donor_audit_count FROM gdpr_cleanup_runs ORDER BY id DESC LIMIT 1",
            Int::class.java,
        )!!

    @Test
    fun `a donor erased by this run has its audit trail scrubbed in the same run`() {
        insertDonor(938601, age = STALE)
        insertAuditRow(938601, rev = 938611, revtype = 0)
        insertAuditRow(938601, rev = 938612)

        val summary = runCleanup()

        assertThat(jdbcTemplate.queryForObject("SELECT name FROM donors WHERE id = 938601", String::class.java))
            .isEqualTo(ERASED)
        assertScrubbed(938601, "audit rows of a donor erased in this run")

        val recorded = lastRecordedDonorAuditCount()
        assertThat(recorded)
            .`as`("the run must report the audit rows it scrubbed, not 0")
            .isGreaterThanOrEqualTo(2)
        assertThat(summary).contains("$recorded audit trail donor records")
    }

    @Test
    fun `a donor erased by an earlier run has its audit trail scrubbed on the next run`() {
        insertAlreadyErasedDonor(938621)
        insertAuditRow(938621, rev = 938631, revtype = 0)
        insertAuditRow(938621, rev = 938632)
        insertAuditRow(938621, rev = 938633)

        runCleanup()

        assertScrubbed(938621, "backfill: audit rows behind an already-erased live donor")
        assertThat(lastRecordedDonorAuditCount()).isGreaterThanOrEqualTo(3)
    }

    @Test
    fun `audit rows of a donor inside retention are untouched`() {
        insertDonor(938641, age = RECENT)
        insertAuditRow(938641, rev = 938651, revtype = 0)

        runCleanup()

        assertThat(jdbcTemplate.queryForObject("SELECT name FROM donors WHERE id = 938641", String::class.java))
            .isEqualTo("Donor 938641")
        val row = auditRows(938641).single()
        assertThat(row["name"]).isEqualTo("Donor 938641 rev 938651")
        assertThat(row["email"]).isEqualTo("donor938641.938651@example.org")
        assertThat(row["post_code"]).isEqualTo("E1 6AN")
    }

    @Test
    fun `a second run scrubs nothing and records zero`() {
        insertAlreadyErasedDonor(938661)
        insertAuditRow(938661, rev = 938671)
        insertDonor(938662, age = STALE)
        insertAuditRow(938662, rev = 938672)

        runCleanup()
        runCleanup()

        assertScrubbed(938661, "already-erased donor")
        assertScrubbed(938662, "donor erased in the first run")
        assertThat(lastRecordedDonorAuditCount())
            .`as`("already-scrubbed audit rows must not be re-counted")
            .isZero()
    }
}
