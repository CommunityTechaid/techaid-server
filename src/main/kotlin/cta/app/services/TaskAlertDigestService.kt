package cta.app.services

import cta.app.AdminConfigRepository
import jakarta.mail.internet.AddressException
import jakarta.mail.internet.InternetAddress
import mu.KotlinLogging
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.thymeleaf.TemplateEngine
import org.thymeleaf.context.Context
import java.time.Clock
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

private val logger = KotlinLogging.logger {}

/** A rendered digest, before it is addressed. */
data class TaskAlertDigest(
    val subject: String,
    val html: String,
)

/**
 * The weekly task-alerts email (#334). The counts come from [TaskAlertService], so the email, the
 * dashboard's smart links and the D&D banner can never disagree.
 *
 * NOT replica-safe: the app has no ShedLock-style lock (GdprDonorCleanup does not use one either),
 * so two replicas awake at Thursday 10:00 would each send. Production runs a single replica; if
 * that changes, add a lock before relying on this job.
 */
@Service
class TaskAlertDigestService(
    private val taskAlerts: TaskAlertService,
    private val adminConfig: AdminConfigRepository,
    private val mailService: MailService,
    private val templateEngine: TemplateEngine,
    private val clock: Clock,
    @Value("\${app.dashboard-url}") private val dashboardUrl: String,
) {
    data class Row(
        val id: Long,
        val url: String,
        val when_: String,
        val method: String,
        val requested: Int,
        val assigned: Int,
        val unassigned: Boolean,
    )

    /** The scheduled send: only when the admin toggle is on. */
    fun sendScheduled(): Boolean = send(ignoreEnabledToggle = false)

    /** The UAT/test send: ignores the toggle, still needs recipients and email enabled. */
    fun sendNow(): Boolean = send(ignoreEnabledToggle = true)

    private fun send(ignoreEnabledToggle: Boolean): Boolean {
        val config = adminConfig.getAdminConfig()
        if (!ignoreEnabledToggle && !config.taskAlertDigestEnabled) return false
        val recipients = parseRecipients(config.taskAlertDigestRecipients)
        if (recipients.isEmpty()) {
            logger.warn { "Task alert digest not sent: no valid recipients configured" }
            return false
        }
        if (!mailService.emailEnabled) {
            logger.info { "Task alert digest not sent: gmail.enabled is false" }
            return false
        }
        val digest = render()
        val message =
            createEmail(
                to = recipients.first(),
                from = mailService.address,
                subject = digest.subject,
                bodyText = digest.html,
                mimeType = "html",
                charset = "UTF-8",
            )
        recipients.drop(1).forEach {
            message.addRecipient(jakarta.mail.Message.RecipientType.TO, InternetAddress(it))
        }
        mailService.sendMessage(message)
        logger.info { "Task alert digest sent to ${recipients.size} recipient(s)" }
        return true
    }

    fun render(): TaskAlertDigest {
        val now = clock.instant()
        val alerts = taskAlerts.allAlerts()
        val prep = taskAlerts.prepDueRequests(now)
        val windowEnd = TaskAlertRules.prepWindowEnd(now)
        val deadline = DAY_MONTH.format(windowEnd.atZone(TaskAlertRules.ZONE))
        val base = dashboardUrl.trimEnd('/')
        val rows =
            prep.map {
                Row(
                    id = it.request.id,
                    url = "$base/dashboard/device-requests/${it.request.id}",
                    when_ = it.request.collectionDate?.let { at -> DATE_TIME.format(at.atZone(TaskAlertRules.ZONE)) } ?: "",
                    method =
                        it.request.collectionMethod
                            ?.name
                            ?.lowercase()
                            ?.replaceFirstChar { c -> c.uppercase() } ?: "",
                    requested = it.requested,
                    assigned = it.assigned,
                    unassigned = it.unassigned,
                )
            }
        val context =
            Context(Locale.UK).apply {
                setVariable(
                    "alerts",
                    alerts.map {
                        val key = TaskAlertKey.valueOf(it.key)
                        mapOf("title" to key.title, "explanation" to key.explanation, "count" to it.count)
                    },
                )
                setVariable("rows", rows)
                setVariable("deadline", deadline)
                setVariable("listUrl", "$base/dashboard/device-requests")
            }
        val n = rows.size
        val subject = "TaDa weekly: ${if (n == 0) {
            "no requests"
        } else if (n == 1) {
            "1 request"
        } else {
            "$n requests"
        }} to prep by $deadline"
        return TaskAlertDigest(subject, templateEngine.process("email/task-alert-digest", context))
    }

    companion object {
        private val DAY_MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)
        private val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.UK)

        /** Splits a comma/semicolon/whitespace separated list, dropping blanks and invalid addresses. */
        fun parseRecipients(raw: String): List<String> =
            raw
                .split(',', ';', '\n')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .filter {
                    try {
                        InternetAddress(it, true)
                        true
                    } catch (e: AddressException) {
                        logger.warn { "Ignoring invalid task alert digest recipient '$it'" }
                        false
                    }
                }.distinct()
    }
}
