package cta.app.graphql.queries

import org.springframework.boot.info.BuildProperties
import org.springframework.graphql.data.method.annotation.QueryMapping
import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Controller

data class BuildInfo(
    val version: String?,
    val name: String?,
    val time: String?,
    val commit: String?,
)

@Controller
class GlobalQueries(
    private val buildProperties: BuildProperties?,
) {
    /**
     * The build (version, name, time, git commit) for a signed-in caller; an all-null BuildInfo for
     * anyone else. The repo is public, so the exact commit would tell an outsider which code is
     * running. Anonymous callers still get an object: the dashboard's pre-login readiness probe only
     * needs an answer, and staff read the version after login.
     */
    @QueryMapping
    fun buildInfo(): BuildInfo {
        if (!signedIn()) return BuildInfo(version = null, name = null, time = null, commit = null)
        return BuildInfo(
            version = buildProperties?.version,
            name = buildProperties?.name,
            time = buildProperties?.time?.toString(),
            commit = buildProperties?.get("git.commit"),
        )
    }

    private fun signedIn(): Boolean {
        val authentication = SecurityContextHolder.getContext().authentication ?: return false
        return authentication.isAuthenticated && authentication !is AnonymousAuthenticationToken
    }
}
