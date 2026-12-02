package cta.app.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * `kotlinVersion` in build.gradle sets the COMPILER; kotlin-stdlib and kotlin-reflect come from
 * the Spring Boot BOM (or an `ext['kotlin.version']` override), and the Kotlin plugin aligns
 * kotlin-stdlib but not kotlin-reflect. They drift apart silently: under Boot 4.2 a leftover
 * 2.4.20 override shipped kotlin-reflect 2.4.20 next to stdlib 2.4.21. kotlin-reflect must match
 * kotlin-stdlib exactly (Spring and Jackson use it for every Kotlin bean and DTO), so both are
 * held to the compiler version here.
 */
class KotlinRuntimeVersionTest {
    private val compiler: String =
        System.getProperty("kotlin.compiler.version")
            ?: error("kotlin.compiler.version is not set; run through Gradle (see build.gradle test {})")

    @Test
    fun `kotlin-stdlib on the classpath matches the compiler version`() {
        assertEquals(compiler, KotlinVersion.CURRENT.toString(), "kotlin-stdlib is not on the compiler version")
    }

    @Test
    fun `kotlin-reflect on the classpath matches the compiler version`() {
        val reflectClass = Class.forName("kotlin.reflect.full.KClasses")
        val jar = reflectClass.protectionDomain.codeSource.location.path
        val version =
            Regex("""kotlin-reflect-(\d+\.\d+\.\d+)""").find(jar)?.groupValues?.get(1)
                ?: error("could not read the kotlin-reflect version from $jar")

        assertEquals(compiler, version, "kotlin-reflect is not on the compiler version ($jar)")
    }
}
