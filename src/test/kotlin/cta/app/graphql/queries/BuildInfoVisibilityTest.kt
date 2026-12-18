package cta.app.graphql.queries

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.boot.info.BuildProperties
import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.authority.AuthorityUtils
import org.springframework.security.core.context.SecurityContextHolder
import java.util.Properties

/**
 * `buildInfo` names the exact build (version and git commit) of a public repo, so only a signed-in
 * caller gets it. Anyone else still gets a BuildInfo object, all fields null: the dashboard's
 * pre-login readiness probe only needs an answer, and staff read the version after login.
 */
class BuildInfoVisibilityTest {
    private val queries =
        GlobalQueries(
            BuildProperties(
                Properties().apply {
                    setProperty("version", "6.3.0")
                    setProperty("name", "techaid-api")
                    setProperty("time", "1797600000000")
                    setProperty("git.commit", "abc1234")
                },
            ),
        )

    @AfterEach
    fun clear() = SecurityContextHolder.clearContext()

    private fun assertEmpty(info: BuildInfo) {
        assertThat(info).isNotNull()
        assertThat(info.version).isNull()
        assertThat(info.name).isNull()
        assertThat(info.time).isNull()
        assertThat(info.commit).isNull()
    }

    @Test
    fun `no authentication gets an empty BuildInfo`() {
        assertEmpty(queries.buildInfo())
    }

    @Test
    fun `the anonymous token gets an empty BuildInfo`() {
        SecurityContextHolder.getContext().authentication =
            AnonymousAuthenticationToken("key", "anonymousUser", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"))
        assertEmpty(queries.buildInfo())
    }

    @Test
    fun `a signed-in caller gets the build`() {
        SecurityContextHolder.getContext().authentication =
            TestingAuthenticationToken("staff", null, "read:kits").apply { isAuthenticated = true }
        val info = queries.buildInfo()
        assertThat(info.version).isEqualTo("6.3.0")
        assertThat(info.name).isEqualTo("techaid-api")
        assertThat(info.commit).isEqualTo("abc1234")
        assertThat(info.time).isNotNull()
    }
}
