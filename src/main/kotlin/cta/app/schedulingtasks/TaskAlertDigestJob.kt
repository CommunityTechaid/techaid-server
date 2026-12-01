package cta.app.schedulingtasks

import cta.app.services.TaskAlertDigestService
import mu.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

private val logger = KotlinLogging.logger {}

/**
 * Weekly task-alerts digest (#334). Thursday 10:00 UK time sits inside production's KEDA warm
 * window (Mon-Fri 08:00-20:00 London); Spring never backfills a firing missed while scaled to zero.
 * The admin toggle (`taskAlertDigestEnabled`) is checked inside the service.
 */
@Component
class TaskAlertDigestJob(
    private val digest: TaskAlertDigestService,
) {
    @Scheduled(cron = "0 0 10 * * THU", zone = "Europe/London")
    fun sendWeeklyDigest() {
        try {
            val sent = digest.sendScheduled()
            logger.info { "Weekly task alert digest sent: $sent" }
        } catch (e: Exception) {
            // Never let a mail or template failure escape into the scheduler.
            logger.error(e) { "Weekly task alert digest failed" }
        }
    }
}
