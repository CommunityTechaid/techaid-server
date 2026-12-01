package cta.app.graphql.mutations

import cta.app.services.TaskAlertDigestService
import org.springframework.graphql.data.method.annotation.MutationMapping
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.stereotype.Controller

@Controller
class TaskAlertMutations(
    private val digest: TaskAlertDigestService,
) {
    /** Sends the digest now, for UAT testing. False when there are no recipients or email is off. */
    @PreAuthorize("hasAnyAuthority('app:admin')")
    @MutationMapping
    fun sendTaskAlertDigest(): Boolean = digest.sendNow()
}
