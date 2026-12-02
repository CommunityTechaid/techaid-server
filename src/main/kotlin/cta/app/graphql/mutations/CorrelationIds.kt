package cta.app.graphql.mutations

import java.security.SecureRandom
import java.util.random.RandomGenerator

/**
 * Generates the correlation ID that links a new device request to its equalities step. It is the
 * only thing that authorises the anonymous submitEqualities, so it comes from SecureRandom.
 */
internal object CorrelationIds {
    internal val source: RandomGenerator = SecureRandom()

    fun next(): Long = source.nextLong(1, Long.MAX_VALUE)
}
