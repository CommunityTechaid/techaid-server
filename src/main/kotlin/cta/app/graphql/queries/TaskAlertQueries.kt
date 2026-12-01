package cta.app.graphql.queries

import cta.app.services.TaskAlert
import cta.app.services.TaskAlertService
import org.springframework.graphql.data.method.annotation.QueryMapping
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Controller

@Controller
class TaskAlertQueries(
    private val taskAlerts: TaskAlertService,
) {
    /**
     * No @PreAuthorize: the audience is per rule (see [TaskAlertService.canSee]), and a caller with
     * none of the relevant authorities - including an anonymous one - simply gets an empty list.
     */
    @QueryMapping
    fun taskAlerts(): List<TaskAlert> {
        val authorities =
            SecurityContextHolder
                .getContext()
                .authentication
                ?.takeIf { it.isAuthenticated }
                ?.authorities
                ?.mapNotNull { it.authority }
                .orEmpty()
        return taskAlerts.alertsFor(authorities)
    }
}
