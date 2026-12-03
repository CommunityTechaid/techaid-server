package cta.app

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.UpdateTimestamp
import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant

/**
 * The minimum stock of one device type needed for AUTO availability to offer it (#71).
 *
 * Keyed by the [DeviceType.key]. No row means no minimum is set, in which case AUTO stays closed.
 * Not flag-gated: minimums can be set, and are kept, whether or not stock-based availability is on.
 */
@Entity
@Table(name = "stock_thresholds")
class StockThreshold(
    @Id
    @Column(name = "device_type")
    var deviceType: String = "",
    @Column(name = "minimum")
    var minimum: Int = 0,
    @UpdateTimestamp
    var updatedAt: Instant = Instant.now(),
)

interface StockThresholdRepository : JpaRepository<StockThreshold, String>

/**
 * Everything needed to resolve a device type's [AvailabilityMode], taken once so one read of the
 * configuration cannot see two different answers.
 *
 * This is the single resolution rule. `DeviceAvailability.offered`, `boroughAvailabilityPublic` and
 * createDeviceRequest's offer enforcement all ask it, so they cannot disagree:
 *
 *  - ON -> offered; OFF -> closed.
 *  - AUTO -> offered only while the stock-based-availability flag is on AND the type has a minimum
 *    AND `inStock >= minimum`. Flag off, or no minimum, is closed.
 *
 * [OFF] (flag off) never consults stock, which is exactly the behaviour before #71.
 */
class StockSnapshot(
    val enabled: Boolean,
    /** [DeviceType.key] -> devices counted as stock. Absent = zero. */
    val inStock: Map<String, Int>,
    /** [DeviceType.key] -> minimum. Absent = no minimum set. */
    val minimums: Map<String, Int>,
) {
    fun offered(
        mode: AvailabilityMode,
        deviceType: String,
    ): Boolean =
        when (mode) {
            AvailabilityMode.ON -> true
            AvailabilityMode.OFF -> false
            AvailabilityMode.AUTO -> enabled && minimums[deviceType]?.let { (inStock[deviceType] ?: 0) >= it } == true
        }

    /** AUTO that cannot resolve at all: flag off, or no minimum to compare stock against. */
    fun unresolvedAuto(
        mode: AvailabilityMode,
        deviceType: String,
    ): Boolean = mode == AvailabilityMode.AUTO && (!enabled || minimums[deviceType] == null)

    companion object {
        /** The flag-off view: AUTO is closed and unresolved, stock is never read. */
        val OFF = StockSnapshot(enabled = false, inStock = emptyMap(), minimums = emptyMap())
    }
}
