package cta.app.config

import org.apache.catalina.util.ServerInfo
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Embedded Tomcat comes from the Spring Boot BOM unless build.gradle overrides `tomcat.version`.
 * The Boot 4.2.0 BOM still manages 11.0.27, which the daily image scan flags (ops-private #58-#65,
 * fixed in 11.0.29). Dependabot cannot raise a PR for a BOM-managed Gradle dependency, so if the
 * override is lost nothing else would notice. Drop the override (and this test) once the Boot BOM
 * manages 11.0.29+.
 */
class TomcatVersionTest {
    @Test
    fun `embedded Tomcat on the classpath is at least 11_0_29`() {
        val number = ServerInfo.getServerNumber() // e.g. "11.0.29.0"
        val match =
            Regex("""^(\d+)\.(\d+)\.(\d+)""").find(number)
                ?: error("could not read the Tomcat version from '$number'")
        val (major, minor, patch) = match.destructured.toList().map { it.toInt() }

        assertTrue(
            major * 1_000_000 + minor * 1_000 + patch >= 11_000_029,
            "tomcat-embed-core $major.$minor.$patch is older than 11.0.29",
        )
    }
}
