package cta.app.graphql.mutations

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.SecureRandom

/**
 * The correlation ID is the only thing that authorises the anonymous submitEqualities, so it must
 * come from a cryptographically secure generator, not kotlin.random.Random.
 */
class CorrelationIdsTest {
    @Test
    fun `correlation ids come from SecureRandom`() {
        assertTrue(CorrelationIds.source is SecureRandom, "source is ${CorrelationIds.source::class.qualifiedName}")
    }

    @Test
    fun `correlation ids are positive`() {
        repeat(1_000) { assertTrue(CorrelationIds.next() > 0) }
    }
}
