package cta.app.graphql.queries

import cta.app.AdminConfig
import cta.app.AdminConfigRepository
import org.springframework.graphql.data.method.annotation.QueryMapping
import org.springframework.graphql.data.method.annotation.SchemaMapping
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.stereotype.Controller

@Controller
class AdminConfigQueries(
    private val adminConfig: AdminConfigRepository,
) {
    // Public: the request form reads the device-offer and membership fields anonymously, and the
    // dashboard uses it as a cold-start health check. Staff-only fields are gated below.
    @QueryMapping
    fun adminConfig(): AdminConfig = adminConfig.getAdminConfig()

    // The task-alert digest settings are staff-only, with the same authority as updateAdminConfig
    // and the Admin Panel's Task alerts tab.
    @PreAuthorize("hasAnyAuthority('app:admin')")
    @SchemaMapping(typeName = "AdminConfig", field = "taskAlertDigestEnabled")
    fun taskAlertDigestEnabled(config: AdminConfig): Boolean = config.taskAlertDigestEnabled

    @PreAuthorize("hasAnyAuthority('app:admin')")
    @SchemaMapping(typeName = "AdminConfig", field = "taskAlertDigestRecipients")
    fun taskAlertDigestRecipients(config: AdminConfig): String = config.taskAlertDigestRecipients
}
