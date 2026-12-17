package cta.app.services

import cta.app.DeviceType
import cta.app.FeatureFlagRepository
import cta.app.KitRepository
import cta.app.KitType
import cta.app.StockSnapshot
import cta.app.StockThresholdRepository
import mu.KotlinLogging
import org.springframework.stereotype.Service
import java.time.Instant

private val logger = KotlinLogging.logger {}

/**
 * Stock-based availability (#71): what "Auto from stock" resolves against.
 *
 * Stock of a device type is the number of kits of the matching [KitType] that are at
 * "Assessment check completed" (ALLOCATION_READY) or "Quality check completed"
 * (ALLOCATION_QC_COMPLETED), not archived, and not assigned to a device request. One pool across
 * all boroughs. Counted by one grouped query ([KitRepository.stockCount]); no kit is loaded.
 *
 * [snapshot] is what the public read path, the admin read path and createDeviceRequest all resolve
 * through ([StockSnapshot]). While the `stock-based-availability` flag is off it does not touch the
 * kits table at all and returns [StockSnapshot.OFF], so the flag-off behaviour is exactly what it
 * was before. Any failure reading it also degrades to [StockSnapshot.OFF] (AUTO closed), the same
 * conservative fallback [BoroughAvailabilityRules] uses. [levels] is not flag-gated: staff see
 * counts and set minimums before switching the flag on.
 */
@Service
class StockAvailabilityService(
    private val featureFlags: FeatureFlagRepository,
    private val kits: KitRepository,
    private val thresholds: StockThresholdRepository,
) {
    data class Level(
        val deviceType: String,
        val inStock: Int,
        val minimum: Int?,
        val state: String,
    )

    data class Levels(
        val countedAt: String,
        val levels: List<Level>,
    )

    fun enabled(): Boolean =
        try {
            featureFlags.findById(FLAG_KEY).map { it.enabled }.orElse(false)
        } catch (e: Exception) {
            logger.warn(e) { "$FLAG_KEY flag read failed; defaulting to off (AUTO closed)" }
            false
        }

    /** The one resolution input. Flag off => [StockSnapshot.OFF] with no stock query. */
    fun snapshot(): StockSnapshot {
        if (!enabled()) return StockSnapshot.OFF
        return try {
            StockSnapshot(enabled = true, inStock = counts(), minimums = minimums())
        } catch (e: Exception) {
            logger.warn(e) { "Stock read failed; treating AUTO as closed" }
            StockSnapshot.OFF
        }
    }

    /** Current stock against the minimums, one row per device type in declaration order. */
    fun levels(): Levels {
        val counted = Instant.now()
        val inStock = counts()
        val minimums = minimums()
        return Levels(
            countedAt = counted.toString(),
            levels =
                DeviceType.entries.map {
                    val have = inStock[it.key] ?: 0
                    val min = minimums[it.key]
                    Level(
                        deviceType = it.key,
                        inStock = have,
                        minimum = min,
                        state =
                            when {
                                min == null -> "NO_MINIMUM"
                                have >= min -> "OPEN"
                                else -> "CLOSED"
                            },
                    )
                },
        )
    }

    fun minimums(): Map<String, Int> = thresholds.findAll().associate { it.deviceType to it.minimum }

    private fun counts(): Map<String, Int> =
        kits
            .stockCount()
            .mapNotNull { row -> deviceTypeFor(row.type)?.let { it.key to row.count.toInt() } }
            .groupBy({ it.first }, { it.second })
            .mapValues { it.value.sum() }

    companion object {
        const val FLAG_KEY = "stock-based-availability"

        fun deviceTypeFor(type: KitType): DeviceType? =
            when (type) {
                KitType.SMARTPHONE -> DeviceType.PHONES
                KitType.TABLET -> DeviceType.TABLETS
                KitType.LAPTOP -> DeviceType.LAPTOPS
                KitType.ALLINONE -> DeviceType.ALL_IN_ONES
                KitType.DESKTOP -> DeviceType.DESKTOPS
                KitType.COMMSDEVICE -> DeviceType.COMMS_DEVICES
                KitType.BROADBANDHUB -> DeviceType.BROADBAND_HUBS
                KitType.OTHER -> DeviceType.OTHER
            }
    }
}
