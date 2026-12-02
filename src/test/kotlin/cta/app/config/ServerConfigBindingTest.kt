package cta.app.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.boot.context.properties.bind.AbstractBindHandler
import org.springframework.boot.context.properties.bind.BindContext
import org.springframework.boot.context.properties.bind.Bindable
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.source.ConfigurationPropertyName
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.boot.tomcat.autoconfigure.TomcatServerProperties
import org.springframework.boot.web.server.autoconfigure.ServerProperties
import org.springframework.core.env.EnumerablePropertySource
import org.springframework.core.env.StandardEnvironment
import org.springframework.core.io.ClassPathResource

/**
 * Every `server.*` key in application.yml must bind to a property Spring Boot still has.
 *
 * Boot silently ignores a key it does not know. `server.max-http-header-size: 50MB` sat in the
 * file from the initial commit (2020) and stopped binding when Boot renamed it to
 * `max-http-request-header-size`; production has run on Tomcat's 8KB default ever since while the
 * file claimed 50MB. Found by the 2026-12-01 attack-surface review.
 */
class ServerConfigBindingTest {
    @Test
    fun `every server key in application yml binds to a real Boot property`() {
        val environment = StandardEnvironment()
        YamlPropertySourceLoader()
            .load("application.yml", ClassPathResource("application.yml"))
            .forEach { environment.propertySources.addLast(it) }

        val declared =
            environment.propertySources
                .filterIsInstance<EnumerablePropertySource<*>>()
                .filter { it.name.contains("application.yml") }
                .flatMap { it.propertyNames.toList() }
                .filter { it.startsWith("server.") }
                .map { ConfigurationPropertyName.adapt(it, '.').toString() }
                .toSet()

        val bound = mutableSetOf<String>()
        val recorder =
            object : AbstractBindHandler() {
                override fun onSuccess(
                    name: ConfigurationPropertyName,
                    target: Bindable<*>,
                    context: BindContext,
                    result: Any,
                ): Any? {
                    bound += name.toString()
                    return super.onSuccess(name, target, context, result)
                }
            }
        val binder = Binder.get(environment)
        binder.bind("server", Bindable.of(ServerProperties::class.java), recorder)
        binder.bind("server.tomcat", Bindable.of(TomcatServerProperties::class.java), recorder)

        assertEquals(emptySet<String>(), declared - bound, "server keys Boot does not bind (silently ignored)")
    }
}
