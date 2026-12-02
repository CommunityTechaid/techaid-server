package cta.app.services

import cta.app.DeviceRequestItems
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** The pure parts of the task-alert rules (#331): the PREP_DUE window end and who sees what. */
class TaskAlertRulesTest {
    private val london = ZoneId.of("Europe/London")

    private fun at(
        y: Int,
        m: Int,
        d: Int,
        h: Int,
        min: Int = 0,
    ): Instant = ZonedDateTime.of(y, m, d, h, min, 0, 0, london).toInstant()

    @Test
    fun `window end is Friday 17-00 of next week from any moment of this week`() {
        // Mon 30 Nov - Sun 6 Dec 2026 -> Fri 11 Dec 2026 17:00 (GMT)
        val expected = at(2026, 12, 11, 17)
        listOf(
            at(2026, 11, 30, 0, 0), // Monday, first minute
            at(2026, 12, 3, 10), // Thursday 10:00
            at(2026, 12, 4, 16, 59), // Friday just before 17:00
            at(2026, 12, 4, 17, 1), // Friday just after 17:00 - still this week, window unchanged
            at(2026, 12, 6, 23, 59), // Sunday night
        ).forEach { now -> assertThat(TaskAlertRules.prepWindowEnd(now)).`as`("now=$now").isEqualTo(expected) }
    }

    @Test
    fun `the week rolls over at Monday midnight UK time`() {
        assertThat(TaskAlertRules.prepWindowEnd(at(2026, 12, 7, 0, 0))).isEqualTo(at(2026, 12, 18, 17))
    }

    @Test
    fun `window end is 17-00 local in summer too (BST)`() {
        // Wed 3 Jun 2026 -> Fri 12 Jun 2026 17:00 BST = 16:00Z
        val end = TaskAlertRules.prepWindowEnd(at(2026, 6, 3, 9))
        assertThat(end).isEqualTo(Instant.parse("2026-06-12T16:00:00Z"))
        assertThat(end.atZone(london).hour).isEqualTo(17)
    }

    @Test
    fun `Sunday near midnight in UTC but Monday in London belongs to the new week`() {
        // 2026-06-07T23:30Z is Mon 8 Jun 00:30 BST -> next week's Friday is 19 Jun
        assertThat(TaskAlertRules.prepWindowEnd(Instant.parse("2026-06-07T23:30:00Z")))
            .isEqualTo(Instant.parse("2026-06-19T16:00:00Z"))
    }

    @Test
    fun `volunteer-shaped authorities see only PREP_DUE`() {
        val volunteer = listOf("read:requests", "write:requests", "read:kits")
        assertThat(TaskAlertKey.entries.filter { TaskAlertService.canSee(it, volunteer) }).containsExactly(TaskAlertKey.PREP_DUE)
    }

    @Test
    fun `staff see the three staff rules, admin sees everything`() {
        assertThat(TaskAlertKey.entries.filter { TaskAlertService.canSee(it, listOf("write:referees")) })
            .containsExactly(
                TaskAlertKey.PREPPED_FEWER_DEVICES,
                TaskAlertKey.INCOMPLETE_COLLECTION_DELIVERY,
                TaskAlertKey.READY_NOT_BOOKED,
            )
        assertThat(TaskAlertKey.entries.filter { TaskAlertService.canSee(it, listOf("app:admin")) })
            .containsExactly(*TaskAlertKey.entries.toTypedArray())
        assertThat(TaskAlertKey.entries.filter { TaskAlertService.canSee(it, emptyList()) }).isEmpty()
    }

    @Test
    fun `requested device count sums every item type and treats null as zero`() {
        val items =
            DeviceRequestItems(
                phones = 1,
                tablets = 2,
                laptops = 3,
                allInOnes = 4,
                desktops = 5,
                other = 6,
                commsDevices = 7,
                broadbandHubs = null,
            )
        assertThat(items.requestedDeviceCount()).isEqualTo(28)
    }
}
