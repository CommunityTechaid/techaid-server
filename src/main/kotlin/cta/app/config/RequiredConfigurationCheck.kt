package cta.app.config

import org.springframework.beans.factory.InitializingBean
import org.springframework.context.annotation.Lazy
import org.springframework.core.env.Environment
import org.springframework.stereotype.Component

/**
 * Fails startup, loudly and by name, when required configuration is absent.
 *
 * `application.yml` has placeholders with no default, among them `TOKEN_ATTRIBUTE` and
 * `HOSTNAME`. The platform always supplies `HOSTNAME`; `TOKEN_ATTRIBUTE` comes from the container
 * app. `AUTH0_ALLOWED_CLIENTS` defaults to empty, which would reject every token, so it is checked
 * here too.
 *
 * The missing defaults are deliberate and must stay: a value that silently defaults would hide a
 * misconfigured deploy. Refusing to serve is correct.
 *
 * What is not correct is *when* the absence is noticed. `spring.main.lazy-initialization: true`
 * defers the beans that read these values until the first request that needs them, so a missing value
 * looks like this:
 *
 *     Started ApplicationKt in 11.498 seconds      <- container reports healthy
 *     ...then every request 500s on PlaceholderResolutionException
 *
 * A container that starts and then fails every request is the worst shape a deploy can take: the
 * startup log says success, only the liveness probe disagrees, and the stack trace names
 * a bean rather than the variable that is actually absent.
 *
 * `@Lazy(false)` opts this bean out of the global lazy initialisation, so the check runs during
 * context refresh and the application refuses to start at all.
 *
 * NOTE it asserts on the resolved SPRING PROPERTY, not on the environment variable name. The two
 * are not interchangeable: `application-test.yml` sets `auth0.token-attribute` and
 * `auth0.allowed-clients` directly, so the variables are absent there while the application is
 * correctly configured. Checking variable names broke all 48 context-loading tests.
 */
@Component
@Lazy(false)
class RequiredConfigurationCheck(
    private val environment: Environment,
) : InitializingBean {
    override fun afterPropertiesSet() {
        val missing =
            REQUIRED.filter { (property, _) ->
                // An unresolvable ${VAR} throws rather than returning null, and that is exactly
                // the case being caught - so treat a throw as "absent" and report it properly.
                runCatching { environment.getProperty(property) }.getOrNull().isNullOrBlank()
            }

        check(missing.isEmpty()) {
            "Missing required configuration: " +
                missing.entries.joinToString(", ") { (property, variable) -> "$property (set $variable)" } +
                ". These have no usable default in application.yml, deliberately. " +
                "Set them on the container app rather than adding defaults here."
        }

        checkDevTechWildcard()
        checkOriginAuth()
        checkAccessJwt()
    }

    /** An unknown mode, or `enforce` with no secret to compare against, must not start (it would lock everyone out). */
    private fun checkOriginAuth() {
        val mode = OriginAuthMode.parse(environment.getProperty("cta.origin-auth.mode"))
        if (mode != OriginAuthMode.ENFORCE) return
        check(OriginAuthFilter.parseSecrets(environment.getProperty("cta.origin-auth.secrets")).isNotEmpty()) {
            "ORIGIN_AUTH_MODE is enforce but ORIGIN_AUTH_SECRETS is empty. Set at least one secret, or use log/off."
        }
    }

    /** Log or enforce with no team domain or no audience could never validate a token (and enforce would lock everyone out). */
    private fun checkAccessJwt() {
        val mode = AccessJwtMode.parse(environment.getProperty("cta.access.mode"))
        if (mode == AccessJwtMode.OFF) return
        check(!environment.getProperty("cta.access.team-domain").isNullOrBlank()) {
            "ACCESS_JWT_MODE is $mode but ACCESS_TEAM_DOMAIN is empty. Set the team domain, or use off."
        }
        check(AccessJwtFilter.parseList(environment.getProperty("cta.access.audiences")).isNotEmpty()) {
            "ACCESS_JWT_MODE is $mode but ACCESS_AUDIENCES is empty. Set at least one application AUD tag, or use off."
        }
    }

    /**
     * `AUTH_DEV_TECH_WILDCARD` turns the `dev:tech` permission into near-full access, so it may
     * only be on in the `local` and `testing` (UAT) profiles. The check allow-lists those
     * profiles rather than deny-listing `production`: a misspelt or missing profile must not
     * leave the wildcard live.
     */
    private fun checkDevTechWildcard() {
        val enabled = environment.getProperty("auth.dev-tech-wildcard", Boolean::class.java, false)
        if (!enabled) return
        val profiles = environment.activeProfiles.toSet()
        check(profiles.any { it in DevTechWildcard.ALLOWED_PROFILES } && "production" !in profiles) {
            "AUTH_DEV_TECH_WILDCARD is on, but the active profiles are $profiles. The dev:tech " +
                "wildcard may only be enabled with the ${DevTechWildcard.ALLOWED_PROFILES} profiles, " +
                "never in production. Unset AUTH_DEV_TECH_WILDCARD on this container app."
        }
    }

    companion object {
        /**
         * Spring property to the environment variable that supplies it in a deployed environment.
         *
         * `HOSTNAME` is deliberately absent: Docker and Azure Container Apps both supply it, and
         * requiring it would break `bootRun` on a bare shell for no benefit.
         */
        val REQUIRED =
            mapOf(
                "auth0.token-attribute" to "TOKEN_ATTRIBUTE",
                // The azp allow-list (SecurityConfig.AuthorisedPartyValidator). Empty would
                // reject every token, so name it at startup instead of serving 401s.
                "auth0.allowed-clients" to "AUTH0_ALLOWED_CLIENTS",
            )
    }
}
