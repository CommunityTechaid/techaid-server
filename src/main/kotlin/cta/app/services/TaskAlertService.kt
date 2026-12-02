package cta.app.services

import cta.app.DeviceRequest
import cta.app.DeviceRequestItems
import cta.app.DeviceRequestRepository
import cta.app.DeviceRequestStatus
import cta.app.QDeviceRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * The task-alert rules signed off by the ops manager (#331). Every threshold lives here and
 * nowhere else; #335 will make them admin-configurable, at which point this is the one place to
 * replace with a settings read.
 */
object TaskAlertRules {
    /** Weeks run Monday to Sunday and are judged in UK time. */
    val ZONE: ZoneId = ZoneId.of("Europe/London")

    /** INCOMPLETE_COLLECTION_DELIVERY: arranged requests whose collection date passed more than this many days ago. */
    const val INCOMPLETE_COLLECTION_DELIVERY_DAYS = 7L

    /** READY_NOT_BOOKED: requests sat at equalities-data-complete for more than this many days. */
    const val READY_NOT_BOOKED_DAYS = 21L

    /** PREP_DUE window end: the Friday of NEXT calendar week, at this time in [ZONE]. */
    val PREP_WINDOW_END_DAY: DayOfWeek = DayOfWeek.FRIDAY
    val PREP_WINDOW_END_TIME: LocalTime = LocalTime.of(17, 0)

    /**
     * 17:00 UK time on the Friday of the calendar week after the one [now] falls in. Any moment
     * Mon 30 Nov - Sun 6 Dec 2026 gives Fri 11 Dec 2026 17:00 (GMT in winter, BST in summer).
     */
    fun prepWindowEnd(now: Instant): Instant {
        val today = now.atZone(ZONE).toLocalDate()
        val thisMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val friday = thisMonday.plusWeeks(1).with(TemporalAdjusters.nextOrSame(PREP_WINDOW_END_DAY))
        return ZonedDateTime.of(friday, PREP_WINDOW_END_TIME, ZONE).toInstant()
    }
}

enum class TaskAlertKey(
    val title: String,
    val explanation: String,
    val staffOnly: Boolean,
) {
    PREP_DUE(
        "To prep",
        "Requests with a collection or delivery booked from now until Friday next week that are not yet marked as prepped.",
        false,
    ),

    /** Same window as PREP_DUE, but requests already marked prepped with fewer kits than devices requested. */
    PREPPED_FEWER_DEVICES(
        "Requests with fewer devices than expected",
        "Requests marked as prepped but with fewer devices assigned than expected",
        true,
    ),
    INCOMPLETE_COLLECTION_DELIVERY(
        "Incomplete collection/deliveries",
        "Collection/Delivery date was more than ${TaskAlertRules.INCOMPLETE_COLLECTION_DELIVERY_DAYS} days ago, please review.",
        true,
    ),
    READY_NOT_BOOKED(
        "Ready, not booked",
        "Requests more than ${TaskAlertRules.READY_NOT_BOOKED_DAYS} days old that have not booked collection/delivery",
        true,
    ),
}

/** One GraphQL `TaskAlert`. Fields not relevant to a rule stay null. */
data class TaskAlert(
    val key: String,
    val count: Int,
    val windowStart: Instant? = null,
    val windowEnd: Instant? = null,
    val cutoff: Instant? = null,
    val thresholdDays: Int? = null,
    val unassignedCount: Int? = null,
)

/** A PREP_DUE request with its device counts, for the count and the digest's table. */
data class PrepDueRequest(
    val request: DeviceRequest,
    val requested: Int,
    val assigned: Int,
) {
    val unassigned: Boolean get() = assigned < requested
}

/**
 * Devices a request asks for. Every field of [DeviceRequestItems] is something a kit can fulfil:
 * phones, tablets, laptops, all-in-ones, desktops, comms devices and broadband hubs all have a
 * matching `KitType`, and `other` maps to `KitType.OTHER`. SIM cards are NOT in the request items
 * at all (they exist only as a public-form availability flag, `canPublicRequestSIMCard`), so there
 * is nothing to exclude. Assigned = `DeviceRequest.kitCount`, the number of kits linked to it.
 */
fun DeviceRequestItems.requestedDeviceCount(): Int =
    listOf(phones, tablets, laptops, allInOnes, desktops, other, commsDevices, broadbandHubs).sumOf { it ?: 0 }

@Service
class TaskAlertService(
    private val deviceRequests: DeviceRequestRepository,
    private val clock: Clock,
) {
    companion object {
        const val ADMIN = "app:admin"
        private val PREP_AUDIENCE = setOf(ADMIN, "read:requests")
        private val STAFF_AUDIENCE = setOf(ADMIN, "write:referees")

        fun canSee(
            key: TaskAlertKey,
            authorities: Collection<String>,
        ): Boolean {
            val audience = if (key.staffOnly) STAFF_AUDIENCE else PREP_AUDIENCE
            return authorities.any { it in audience }
        }
    }

    /** Every rule [authorities] may see, in a fixed order, including zero counts. */
    @Transactional(readOnly = true)
    fun alertsFor(authorities: Collection<String>): List<TaskAlert> {
        val now = clock.instant()
        return TaskAlertKey.entries.filter { canSee(it, authorities) }.map { alert(it, now) }
    }

    /** Every rule regardless of audience, in order (the digest goes to staff). */
    @Transactional(readOnly = true)
    fun allAlerts(): List<TaskAlert> {
        val now = clock.instant()
        return TaskAlertKey.entries.map { alert(it, now) }
    }

    @Transactional(readOnly = true)
    fun prepDueRequests(now: Instant = clock.instant()): List<PrepDueRequest> = arrangedInPrepWindow(now, prepped = false)

    /** Arranged, prepped, in the prep window, and fewer kits assigned than devices requested. */
    @Transactional(readOnly = true)
    fun preppedFewerDevicesRequests(now: Instant = clock.instant()): List<PrepDueRequest> =
        arrangedInPrepWindow(now, prepped = true).filter { it.unassigned }

    private fun arrangedInPrepWindow(
        now: Instant,
        prepped: Boolean,
    ): List<PrepDueRequest> {
        val d = QDeviceRequest.deviceRequest
        val windowEnd = TaskAlertRules.prepWindowEnd(now)
        return deviceRequests
            .findAll(
                d.status
                    .eq(DeviceRequestStatus.PROCESSING_COLLECTION_DELIVERY_ARRANGED)
                    .and(d.isPrepped.eq(prepped))
                    .and(d.collectionDate.goe(now))
                    .and(d.collectionDate.lt(windowEnd)),
                d.collectionDate.asc(),
            ).map { PrepDueRequest(it, it.deviceRequestItems.requestedDeviceCount(), it.kitCount) }
    }

    private fun alert(
        key: TaskAlertKey,
        now: Instant,
    ): TaskAlert {
        val d = QDeviceRequest.deviceRequest
        return when (key) {
            TaskAlertKey.PREP_DUE -> {
                val due = prepDueRequests(now)
                TaskAlert(
                    key = key.name,
                    count = due.size,
                    windowStart = now,
                    windowEnd = TaskAlertRules.prepWindowEnd(now),
                    unassignedCount = due.count { it.unassigned },
                )
            }

            TaskAlertKey.PREPPED_FEWER_DEVICES -> {
                TaskAlert(
                    key = key.name,
                    count = preppedFewerDevicesRequests(now).size,
                    windowStart = now,
                    windowEnd = TaskAlertRules.prepWindowEnd(now),
                )
            }

            TaskAlertKey.INCOMPLETE_COLLECTION_DELIVERY -> {
                val cutoff = now.minus(TaskAlertRules.INCOMPLETE_COLLECTION_DELIVERY_DAYS, ChronoUnit.DAYS)
                TaskAlert(
                    key = key.name,
                    count =
                        deviceRequests
                            .count(
                                d.status
                                    .eq(DeviceRequestStatus.PROCESSING_COLLECTION_DELIVERY_ARRANGED)
                                    .and(d.collectionDate.lt(cutoff)),
                            ).toInt(),
                    cutoff = cutoff,
                    thresholdDays = TaskAlertRules.INCOMPLETE_COLLECTION_DELIVERY_DAYS.toInt(),
                )
            }

            TaskAlertKey.READY_NOT_BOOKED -> {
                // collectionDate is deliberately ignored: only time at this status matters.
                val cutoff = now.minus(TaskAlertRules.READY_NOT_BOOKED_DAYS, ChronoUnit.DAYS)
                TaskAlert(
                    key = key.name,
                    count =
                        deviceRequests
                            .count(
                                d.status
                                    .eq(DeviceRequestStatus.PROCESSING_EQUALITIES_DATA_COMPLETE)
                                    .and(d.statusUpdatedAt.lt(cutoff)),
                            ).toInt(),
                    cutoff = cutoff,
                    thresholdDays = TaskAlertRules.READY_NOT_BOOKED_DAYS.toInt(),
                )
            }
        }
    }
}
