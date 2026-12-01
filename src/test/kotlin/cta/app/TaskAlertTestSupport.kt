package cta.app

import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Pins "now" for the task-alert suites to Wed 2 Dec 2026 12:00 UTC (the window ends Fri 11 Dec 17:00). */
@TestConfiguration
class FixedClockTestConfig {
    @Bean
    @Primary
    fun fixedClock(): Clock = Clock.fixed(NOW, ZoneOffset.UTC)

    companion object {
        val NOW: Instant = Instant.parse("2026-12-02T12:00:00Z")
    }
}
