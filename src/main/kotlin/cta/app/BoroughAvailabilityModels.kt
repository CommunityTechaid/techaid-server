package cta.app

import jakarta.persistence.CascadeType
import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.OneToMany
import jakarta.persistence.SequenceGenerator
import jakarta.persistence.Table
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant

/**
 * The device types a request can ask for.
 *
 * The `key` is the wire value used everywhere else — it matches the field names on
 * [DeviceRequestItems] and the option values the dashboard's device-type control uses. It is what
 * is persisted and what crosses GraphQL, deliberately: a second spelling of the same eight things
 * is the sort of thing that stays in step for about a year and then quietly does not.
 */
enum class DeviceType(
    val key: String,
) {
    PHONES("phones"),
    TABLETS("tablets"),
    LAPTOPS("laptops"),
    ALL_IN_ONES("allInOnes"),
    DESKTOPS("desktops"),
    COMMS_DEVICES("commsDevices"),
    BROADBAND_HUBS("broadbandHubs"),
    OTHER("other"),
    ;

    companion object {
        val keys: List<String> = entries.map { it.key }

        fun byKey(key: String): DeviceType? = entries.firstOrNull { it.key == key }
    }
}

/**
 * How a device type is offered for a borough group.
 *
 * [AUTO] is stock-derived (#71): offered while TaDa holds at least the device type's minimum stock
 * (see [StockSnapshot], the single resolution rule), closed otherwise. It only resolves that way
 * while the `stock-based-availability` flag is on and the type has a minimum; with the flag off, or
 * no minimum set, AUTO is closed and is reported as unresolved so an admin can see why a type they
 * set to AUTO offers nothing, rather than a borough that looks open and is not.
 */
enum class AvailabilityMode {
    ON,
    OFF,
    AUTO,
    ;

    /**
     * Whether this mode offers the device type WITHOUT consulting stock, i.e. with the stock flag
     * off: AUTO is closed. Anything that must honour the flag goes through [StockSnapshot.offered].
     */
    val offered: Boolean
        get() = this == ON
}

/** Lifecycle of a borough group. Descriptive only — nothing branches on it server-side. */
enum class BoroughGroupStatus {
    LIVE,
    PILOT,
    DRAFT,
}

/**
 * A set of boroughs configured as one unit.
 *
 * Lambeth and Southwark are one group because they have always been administered as one, and
 * Tower Hamlets is its own because it launched as a pilot with a narrower offer. A borough belongs
 * to at most one group, enforced by a unique index rather than by application code — see the
 * migration.
 */
@Entity
@Table(name = "borough_groups")
class BoroughGroup(
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "borough_groups-seq-generator")
    @SequenceGenerator(
        name = "borough_groups-seq-generator",
        sequenceName = "borough_groups_sequence",
        allocationSize = 1,
    )
    var id: Long = 0,
    var name: String = "",
    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    var status: BoroughGroupStatus = BoroughGroupStatus.DRAFT,
    /**
     * Requests one referee may have open against this group.
     *
     * Enforced on createDeviceRequest via RefereeRequestLimitService, which resolves an
     * organisation-level exception first and falls back to this value. The open-request count is
     * scoped to this group's boroughs, so changing this number changes who is rejected for
     * requests in these boroughs only.
     */
    var maxPerReferee: Int = 0,
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(
        name = "borough_group_boroughs",
        joinColumns = [JoinColumn(name = "borough_group_id")],
    )
    @Column(name = "borough")
    var boroughs: MutableSet<String> = mutableSetOf(),
    @OneToMany(
        fetch = FetchType.EAGER,
        cascade = [CascadeType.ALL],
        orphanRemoval = true,
        mappedBy = "group",
    )
    var availability: MutableSet<BoroughAvailability> = mutableSetOf(),
    @CreationTimestamp
    var createdAt: Instant = Instant.now(),
    @UpdateTimestamp
    var updatedAt: Instant = Instant.now(),
) {
    /**
     * The device type keys currently offered, resolved through [stock].
     *
     * The single place that turns stored modes into "what may this borough ask for". The public
     * query and createDeviceRequest's enforcement both return/use the output of this, so the browser
     * never decides availability and the two can never disagree. The default is the flag-off
     * snapshot, where AUTO is closed - the behaviour before stock-based availability existed.
     */
    fun offeredDeviceTypes(stock: StockSnapshot = StockSnapshot.OFF): List<String> =
        availability
            .filter { stock.offered(it.mode, it.deviceType) }
            .map { it.deviceType }
            .sortedBy { DeviceType.keys.indexOf(it) }

    /** Device types set to AUTO that cannot resolve: the flag is off or the type has no minimum. */
    fun unresolvedAutoDeviceTypes(stock: StockSnapshot = StockSnapshot.OFF): List<String> =
        availability
            .filter { stock.unresolvedAuto(it.mode, it.deviceType) }
            .map { it.deviceType }
            .sortedBy { DeviceType.keys.indexOf(it) }
}

/** One device type's mode within a group. Unique per (group, deviceType) — see the migration. */
@Entity
@Table(name = "borough_availability")
class BoroughAvailability(
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "borough_availability-seq-generator")
    @SequenceGenerator(
        name = "borough_availability-seq-generator",
        sequenceName = "borough_availability_sequence",
        allocationSize = 1,
    )
    var id: Long = 0,
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "borough_group_id")
    var group: BoroughGroup? = null,
    /** A [DeviceType.key]. Stored as the key, not the enum name — see [DeviceType]. */
    var deviceType: String = "",
    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    var mode: AvailabilityMode = AvailabilityMode.OFF,
)

/**
 * An organisation-specific override of a group's [BoroughGroup.maxPerReferee].
 *
 * Exceptions only. An organisation with no row here gets the group's value, which keeps this
 * table short enough to read at a glance instead of holding a row per organisation per group.
 */
@Entity
@Table(name = "referrer_limit_exceptions")
class ReferrerLimitException(
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "referrer_limit_exceptions-seq-generator")
    @SequenceGenerator(
        name = "referrer_limit_exceptions-seq-generator",
        sequenceName = "referrer_limit_exceptions_sequence",
        allocationSize = 1,
    )
    var id: Long = 0,
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "referring_organisation_id")
    var referringOrganisation: ReferringOrganisation? = null,
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "borough_group_id")
    var group: BoroughGroup? = null,
    var maxPerReferee: Int = 0,
    @CreationTimestamp
    var createdAt: Instant = Instant.now(),
    @UpdateTimestamp
    var updatedAt: Instant = Instant.now(),
)

interface BoroughGroupRepository : JpaRepository<BoroughGroup, Long>

interface ReferrerLimitExceptionRepository : JpaRepository<ReferrerLimitException, Long> {
    fun findByReferringOrganisationIdAndGroupId(
        referringOrganisationId: Long,
        groupId: Long,
    ): ReferrerLimitException?
}
