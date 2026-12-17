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
 * Pins the shape of gdpr.performgdprcleanup() as the migrations actually build it.
 *
 * Two things are asserted, and they are related.
 *
 * 1. The three correction-4 OR branches are present. Each audit-trail UPDATE must fire when
 *    the LIVE row already carries its sentinel, not only when the live row is past its
 *    threshold. Without that branch, an audit row behind a request edited after being
 *    scrubbed becomes permanently unreachable: the only thing that would clean it is keyed
 *    to a timestamp that keeps moving away. 1,069 details + 471 client_ref rows were in that
 *    state in production before it was fixed (#127).
 *
 * 2. No TEMP-REVERT marker survives in the body. V26.08.12.1100 shipped two of them sitting
 *    directly above the UPDATEs in (1), reading "drop the OR branch to prove B3
 *    discriminates" — an instruction to delete exactly the logic (1) exists to protect.
 *    V26.08.12.1200 replaces the body with the clean version production runs.
 *
 * A file-based check cannot express this: V26.08.12.1100 is applied and therefore immutable
 * (editing it fails Flyway checksum validation on the next boot), so its text keeps the
 * markers forever. What matters is the function the migrations leave behind, which is what
 * this reads.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
class GdprCleanupFunctionBodyTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    @Autowired
    lateinit var jdbcTemplate: JdbcTemplate

    private fun functionBody(): String =
        jdbcTemplate.queryForObject(
            """
            SELECT p.prosrc
              FROM pg_proc p
              JOIN pg_namespace n ON n.oid = p.pronamespace
             WHERE n.nspname = 'gdpr' AND p.proname = 'performgdprcleanup'
            """.trimIndent(),
            String::class.java,
        ) ?: error("gdpr.performgdprcleanup() does not exist in the test database")

    @Test
    fun `the audit-trail updates keep their already-erased-live-row branch`() {
        val body = functionBody()

        assertThat(body)
            .describedAs("device_requests_audit_trail.details must also fire on an already-wiped live row (#127)")
            .contains("OR d.details = 'RECORD DELETED BY SYSTEM - GDPR'")

        assertThat(body)
            .describedAs("device_requests_audit_trail.client_ref must also fire on an already-wiped live row (#127)")
            .contains("OR d.client_ref = 'WIPED - GDPR'")

        assertThat(body)
            .describedAs("referring_organisation_contacts_audit_trail must also fire on an already-erased live row (#129)")
            .contains("OR c.full_name = 'Contact - Erased due to GDPR policy'")

        assertThat(body)
            .describedAs("donors_audit_trail must also fire on an already-erased live donor (V26.12.16.1000)")
            .contains("OR d.name = 'Donor - Erased due to GDPR policy'")
    }

    @Test
    fun `no temporary diagnostic marker survives in the deployed function`() {
        assertThat(functionBody())
            .describedAs(
                "A TEMP-REVERT marker in the function body tells the next reader to delete the " +
                    "correction-4 OR branch. It cannot be removed by editing the migration that " +
                    "introduced it, only by superseding the function body.",
            ).doesNotContain("TEMP-REVERT")
    }

    /**
     * #161 dropped donors.coordinates and kits.coordinates. A plpgsql body resolves column names
     * at EXECUTION, so a function that still references them would not fail this suite's
     * migrations, nor a deploy - it would fail the next Friday retention run, which since the
     * 2026-08-18 switchover is the only thing performing retention and has no alert on it yet
     * (#174). Cheap to assert, and the failure it prevents is a silent stop to GDPR erasure.
     */
    @Test
    fun `the body no longer references the dropped coordinates columns`() {
        assertThat(functionBody().lowercase())
            .describedAs("gdpr.performgdprcleanup() must not touch a column that no longer exists (#161)")
            .doesNotContain("coordinates")
    }

    /**
     * #374: the notes of an erased referee are deleted. Deletion is irreversible short of a
     * point-in-time restore, so its scope is pinned here as text: the erased marker and nothing
     * else. A timestamp, organisation or archived condition in this statement would repeat the
     * shape of the 2026-08-12 over-erasure (GdprRefereeRetentionScopeTest), now destroying rows.
     */
    @Test
    fun `referee notes are deleted only by the contact's erased marker`() {
        val body = functionBody()
        val start = body.indexOf("DELETE FROM public.referring_organisation_contacts_notes")
        assertThat(start)
            .describedAs("gdpr.performgdprcleanup() must delete the notes of erased referee contacts (#374)")
            .isNotNegative()
        val statement = body.substring(start, body.indexOf(';', start))

        assertThat(statement).contains("c.full_name = 'Contact - Erased due to GDPR policy'")
        assertThat(statement.lowercase())
            .describedAs("the note deletion must be scoped by the erased marker alone")
            .doesNotContain("updated_at")
            .doesNotContain("created_at")
            .doesNotContain("archived")
            .doesNotContain("referring_organisation_id")
            .doesNotContain("referring_contacts_to_archive")
    }

    /**
     * V26.12.16.1100: delivery bookings are scrubbed in place, keyed to the delivery date (the
     * creation time when there is none), at 52 weeks. The row must never be deleted - the date,
     * window and request id carry capacity and delivery history.
     */
    @Test
    fun `delivery bookings are scrubbed in place by delivery date`() {
        val body = functionBody()
        val start = body.indexOf("UPDATE public.delivery_bookings")
        assertThat(start)
            .describedAs("gdpr.performgdprcleanup() must scrub delivery bookings (V26.12.16.1100)")
            .isNotNegative()
        val statement = body.substring(start, body.indexOf(';', start))

        assertThat(statement).contains("COALESCE(b.delivery_date, b.created_at::date) <= (CURRENT_DATE - '52 weeks'::interval)")
        assertThat(statement)
            .describedAs("operational booking fields must not be overwritten")
            .doesNotContain("delivery_date =")
            .doesNotContain("window_id =")
            .doesNotContain("cta_reference =")
            .doesNotContain("admin_exception =")
        assertThat(body.lowercase())
            .describedAs("bookings are scrubbed, never deleted")
            .doesNotContain("delete from public.delivery_bookings")
    }

    /**
     * V26.12.17.1100: the free-text note on a delivery booking override is set to NULL 52 weeks
     * after the override was created. The row is never deleted or otherwise changed.
     */
    @Test
    fun `delivery booking override notes are nulled by creation time`() {
        val body = functionBody()
        val start = body.indexOf("UPDATE public.delivery_booking_overrides")
        assertThat(start)
            .describedAs("gdpr.performgdprcleanup() must scrub delivery booking override notes (V26.12.17.1100)")
            .isNotNegative()
        val statement = body.substring(start, body.indexOf(';', start))

        assertThat(statement).contains("SET note = NULL")
        assertThat(statement).contains("created_at <= (CURRENT_DATE - '52 weeks'::interval)")
        assertThat(statement)
            .describedAs("only the note may be overwritten")
            .doesNotContain("cta_reference =")
            .doesNotContain("created_at =")
            .doesNotContain("created_by =")
            .doesNotContain("consumed_at =")
        assertThat(body.lowercase())
            .describedAs("override rows are scrubbed, never deleted")
            .doesNotContain("delete from public.delivery_booking_overrides")
    }
}
