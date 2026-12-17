package cta.app.graphql.queries

import cta.app.BoroughGroup
import cta.app.BoroughGroupRepository
import cta.app.DeviceType
import cta.app.ReferrerLimitException
import cta.app.ReferrerLimitExceptionRepository
import cta.app.StockSnapshot
import cta.app.services.BoroughAvailabilityRules
import cta.app.services.StockAvailabilityService
import org.springframework.graphql.data.method.annotation.QueryMapping
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.stereotype.Controller

@Controller
class BoroughAvailabilityQueries(
    private val boroughGroups: BoroughGroupRepository,
    private val limitExceptions: ReferrerLimitExceptionRepository,
    private val rules: BoroughAvailabilityRules,
    private val stock: StockAvailabilityService,
) {
    /**
     * No @PreAuthorize: the device request form is unauthenticated and needs this to filter its
     * own device list, exactly as it reads featureFlagsPublic to gate itself.
     *
     * Keyed by borough rather than by group, and already resolved. The public form knows which
     * borough a postcode fell in; it has no business knowing that Lambeth and Southwark share a
     * configuration record, and it must not be handed raw modes to interpret - resolving AUTO
     * would mean reading a stock signal only the server could have.
     *
     * Empty while [BoroughAvailabilityRules] is off. Empty rather than an error because the
     * dashboard already treats a borough it has no row for as "no restriction recorded" and
     * offers every device type — the same fail-open path a failed request takes. So switching the
     * flag off restores the pre-config public form without needing a matching dashboard release,
     * and the admin queries below keep serving the full configuration regardless.
     */
    @QueryMapping
    fun boroughAvailabilityPublic(): List<BoroughAvailabilityGql> =
        if (!rules.enabled()) {
            emptyList()
        } else {
            // One snapshot for the whole read, so every borough sees the same stock.
            val snapshot = stock.snapshot()
            boroughGroups
                .findAll()
                .flatMap { group ->
                    group.boroughs.map { borough ->
                        BoroughAvailabilityGql(
                            borough = borough,
                            offered = group.offeredDeviceTypes(snapshot),
                            maxPerReferee = group.maxPerReferee,
                            unresolvedAuto = group.unresolvedAutoDeviceTypes(snapshot),
                        )
                    }
                }.sortedBy { it.borough }
        }

    @PreAuthorize("hasAnyAuthority('app:admin')")
    @QueryMapping
    fun boroughGroups(): List<BoroughGroupGql> {
        val snapshot = stock.snapshot()
        return boroughGroups.findAll().map { it.toGql(snapshot) }
    }

    /** Admin, like boroughGroups. Not gated by the stock flag: staff see counts before enabling it. */
    @PreAuthorize("hasAnyAuthority('app:admin')")
    @QueryMapping
    fun stockLevels(): StockLevelsGql =
        stock.levels().let { levels ->
            StockLevelsGql(
                countedAt = levels.countedAt,
                levels = levels.levels.map { StockLevelGql(it.deviceType, it.inStock, it.minimum, it.state) },
            )
        }

    @PreAuthorize("hasAnyAuthority('app:admin')")
    @QueryMapping
    fun referrerLimitExceptions(): List<ReferrerLimitExceptionGql> = limitExceptions.findAll().map { it.toGql() }
}

data class BoroughAvailabilityGql(
    val borough: String,
    val offered: List<String>,
    val maxPerReferee: Int,
    val unresolvedAuto: List<String>,
)

data class DeviceAvailabilityGql(
    val deviceType: String,
    val mode: String,
    /** This cell's resolved state (see [StockSnapshot]); ignores the global Application Configuration row. */
    val offered: Boolean,
)

data class StockLevelGql(
    val deviceType: String,
    val inStock: Int,
    val minimum: Int?,
    val state: String,
)

data class StockLevelsGql(
    val countedAt: String,
    val levels: List<StockLevelGql>,
)

data class BoroughGroupGql(
    val id: Long,
    val name: String,
    val boroughs: List<String>,
    val status: String,
    val maxPerReferee: Int,
    val availability: List<DeviceAvailabilityGql>,
    val updatedAt: String?,
)

data class ReferrerLimitExceptionGql(
    val id: Long,
    val organisationId: Long,
    val organisationName: String,
    val boroughGroupId: Long,
    val maxPerReferee: Int,
)

fun BoroughGroup.toGql(stock: StockSnapshot = StockSnapshot.OFF): BoroughGroupGql =
    BoroughGroupGql(
        id = id,
        name = name,
        boroughs = boroughs.sorted(),
        status = status.name,
        maxPerReferee = maxPerReferee,
        // Ordered by the canonical device-type order rather than by id or insertion, so the admin
        // grid's columns line up between groups without the client having to sort them.
        availability =
            availability
                .sortedBy { DeviceType.keys.indexOf(it.deviceType) }
                .map {
                    DeviceAvailabilityGql(
                        deviceType = it.deviceType,
                        mode = it.mode.name,
                        offered = stock.offered(it.mode, it.deviceType),
                    )
                },
        updatedAt = updatedAt.toString(),
    )

fun ReferrerLimitException.toGql(): ReferrerLimitExceptionGql =
    ReferrerLimitExceptionGql(
        id = id,
        organisationId = referringOrganisation?.id ?: 0,
        organisationName = referringOrganisation?.name ?: "",
        boroughGroupId = group?.id ?: 0,
        maxPerReferee = maxPerReferee,
    )
