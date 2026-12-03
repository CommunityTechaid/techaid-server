package cta.app.graphql.mutations

import cta.app.AvailabilityMode
import cta.app.BoroughAvailability
import cta.app.BoroughGroup
import cta.app.BoroughGroupRepository
import cta.app.BoroughGroupStatus
import cta.app.DeviceType
import cta.app.ReferrerLimitException
import cta.app.ReferrerLimitExceptionRepository
import cta.app.ReferringOrganisationRepository
import cta.app.StockThreshold
import cta.app.StockThresholdRepository
import cta.app.graphql.queries.BoroughGroupGql
import cta.app.graphql.queries.toGql
import cta.app.services.AdminSettingAuditService
import cta.app.services.StockAvailabilityService
import cta.toNullable
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import org.springframework.graphql.data.method.annotation.Argument
import org.springframework.graphql.data.method.annotation.MutationMapping
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.stereotype.Controller
import org.springframework.transaction.annotation.Transactional
import org.springframework.validation.annotation.Validated

@Controller
@Validated
@Transactional
class BoroughAvailabilityMutations(
    private val boroughGroups: BoroughGroupRepository,
    private val limitExceptions: ReferrerLimitExceptionRepository,
    private val referringOrganisations: ReferringOrganisationRepository,
    private val audit: AdminSettingAuditService,
    private val stockThresholds: StockThresholdRepository,
    private val stock: StockAvailabilityService,
) {
    /**
     * Replace the whole configuration in one transaction.
     *
     * The admin screen stages edits behind an unsaved-changes counter and commits them with a
     * single Save, so this takes the complete intended state rather than a stream of per-cell
     * updates. Two things fall out of that and both are deliberate:
     *
     * - Groups and exceptions absent from the input are DELETED. "The config is what I sent" is
     *   the only rule that makes a staged editor safe; a merge would leave rows the admin thought
     *   they had removed.
     * - Everything is validated before anything is written, so a rejected save changes nothing.
     *   A half-applied availability grid is worse than a failed one - the admin would have no way
     *   to tell which half landed.
     */
    @PreAuthorize("hasAnyAuthority('app:admin')")
    @MutationMapping
    fun saveBoroughAvailability(
        @Argument @Valid data: SaveBoroughAvailabilityInput,
    ): List<BoroughGroupGql> {
        validate(data)

        val existing = boroughGroups.findAll().associateBy { it.id }
        val keptIds = data.groups.mapNotNull { it.id }.toSet()
        // History is a diff of the whole config before and after, so the delete-and-reinsert below
        // records nothing for unchanged rows. Taken now, while deleted groups still have their names.
        val before = AdminSettingAuditService.boroughs(existing.values, limitExceptions.findAll())

        // Exceptions first: they hold a foreign key onto the groups, so deleting a group with an
        // exception still attached would fail on the constraint rather than on our own validation.
        limitExceptions.deleteAll()
        limitExceptions.flush()

        existing.values.filter { it.id !in keptIds }.forEach { boroughGroups.delete(it) }
        boroughGroups.flush()

        val saved =
            data.groups.map { input ->
                val group = input.id?.let { existing[it] } ?: BoroughGroup()
                group.name = input.name.trim()
                group.status = BoroughGroupStatus.valueOf(input.status)
                group.maxPerReferee = input.maxPerReferee
                group.boroughs = input.boroughs.map { it.trim() }.toMutableSet()
                applyAvailability(group, input.availability)
                boroughGroups.save(group)
            }
        boroughGroups.flush()

        val groupsById = saved.associateBy { it.id }
        val exceptions =
            data.exceptions.map { input ->
                val organisation =
                    referringOrganisations.findById(input.organisationId).toNullable()
                        ?: throw IllegalArgumentException("Unknown referring organisation ${input.organisationId}")
                val group =
                    groupsById[input.boroughGroupId]
                        ?: throw IllegalArgumentException("Unknown borough group ${input.boroughGroupId}")
                limitExceptions.save(
                    ReferrerLimitException(
                        referringOrganisation = organisation,
                        group = group,
                        maxPerReferee = input.maxPerReferee,
                    ),
                )
            }
        audit.record(before, AdminSettingAuditService.boroughs(saved, exceptions))

        data.stockThresholds?.let { saveStockThresholds(it) }

        // Resolved after the thresholds are written, so the returned `offered` reflects what was saved.
        val snapshot = stock.snapshot()
        return saved.map { it.toGql(snapshot) }
    }

    /**
     * Make [input] the complete set of stock minimums: listed types with a minimum are upserted,
     * everything else (unlisted, or listed with a null minimum) is cleared. Recorded in history in
     * the same transaction. Not gated by the stock flag - minimums are kept while it is off.
     */
    private fun saveStockThresholds(input: List<StockThresholdInput>) {
        val intended = input.mapNotNull { row -> row.minimum?.let { row.deviceType to it } }.toMap()
        val existing = stockThresholds.findAll().associateBy { it.deviceType }
        val before = existing.mapValues { it.value.minimum }

        existing.values.filter { it.deviceType !in intended }.forEach { stockThresholds.delete(it) }
        intended.forEach { (deviceType, minimum) ->
            val row = existing[deviceType] ?: StockThreshold(deviceType = deviceType)
            row.minimum = minimum
            stockThresholds.save(row)
        }
        stockThresholds.flush()

        audit.record(AdminSettingAuditService.stockThresholds(before), AdminSettingAuditService.stockThresholds(intended))
    }

    /**
     * Write every device type's mode, filling in anything the client omitted as OFF.
     *
     * Closed is the safe default for a missing value: a client that forgets a device type ends up
     * offering less than intended, which someone notices and fixes, rather than offering something
     * the charity cannot supply.
     */
    private fun applyAvailability(
        group: BoroughGroup,
        input: List<DeviceAvailabilityInput>,
    ) {
        val requested = input.associate { it.deviceType to AvailabilityMode.valueOf(it.mode) }
        val byType = group.availability.associateBy { it.deviceType }

        DeviceType.keys.forEach { key ->
            val mode = requested[key] ?: AvailabilityMode.OFF
            val row = byType[key]
            if (row == null) {
                group.availability.add(BoroughAvailability(group = group, deviceType = key, mode = mode))
            } else {
                row.mode = mode
            }
        }

        // Drop rows for device types that are no longer known at all, so a renamed or retired type
        // cannot linger and quietly keep offering itself.
        group.availability.removeIf { it.deviceType !in DeviceType.keys }
    }

    /** Everything that must hold before a single row is written. */
    private fun validate(data: SaveBoroughAvailabilityInput) {
        if (data.groups.isEmpty()) {
            throw IllegalArgumentException("At least one borough group is required")
        }

        data.groups.forEach { group ->
            runCatching { BoroughGroupStatus.valueOf(group.status) }.getOrElse {
                throw IllegalArgumentException(
                    "Unknown status '${group.status}' - expected one of ${BoroughGroupStatus.entries.joinToString()}",
                )
            }
            if (group.boroughs.isEmpty()) {
                throw IllegalArgumentException("Borough group '${group.name}' must contain at least one borough")
            }
            group.availability.forEach { availability ->
                if (DeviceType.byKey(availability.deviceType) == null) {
                    throw IllegalArgumentException(
                        "Unknown device type '${availability.deviceType}' - expected one of ${DeviceType.keys.joinToString()}",
                    )
                }
                runCatching { AvailabilityMode.valueOf(availability.mode) }.getOrElse {
                    throw IllegalArgumentException(
                        "Unknown availability mode '${availability.mode}' - expected one of ${AvailabilityMode.entries.joinToString()}",
                    )
                }
            }
        }

        val seen = mutableSetOf<String>()
        data.stockThresholds?.forEach { threshold ->
            if (DeviceType.byKey(threshold.deviceType) == null) {
                throw IllegalArgumentException(
                    "Unknown device type '${threshold.deviceType}' for stock minimum - expected one of ${DeviceType.keys.joinToString()}",
                )
            }
            if (!seen.add(threshold.deviceType)) {
                throw IllegalArgumentException("Stock minimum for '${threshold.deviceType}' is given more than once")
            }
            if ((threshold.minimum ?: 0) < 0) {
                throw IllegalArgumentException(
                    "Stock minimum for '${threshold.deviceType}' must be 0 or more, but was ${threshold.minimum}",
                )
            }
        }

        // A borough in two groups makes "which rules govern this postcode?" ambiguous, and the
        // public query would emit that borough twice with different answers. The database enforces
        // this too, but failing here gives the admin the borough's name instead of a constraint
        // violation.
        val boroughs = data.groups.flatMap { it.boroughs.map { borough -> borough.trim() } }
        val duplicates =
            boroughs
                .groupingBy { it }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        if (duplicates.isNotEmpty()) {
            throw IllegalArgumentException(
                "A borough may belong to only one group, but ${duplicates.joinToString()} appears in more than one",
            )
        }
    }
}

data class DeviceAvailabilityInput(
    @get:NotBlank var deviceType: String = "",
    @get:NotBlank var mode: String = "",
)

data class BoroughGroupInput(
    var id: Long? = null,
    @get:NotBlank var name: String = "",
    var boroughs: List<String> = emptyList(),
    @get:NotBlank var status: String = "",
    @get:Min(0) var maxPerReferee: Int = 0,
    var availability: List<DeviceAvailabilityInput> = emptyList(),
)

data class ReferrerLimitExceptionInput(
    var organisationId: Long = 0,
    var boroughGroupId: Long = 0,
    @get:Min(0) var maxPerReferee: Int = 0,
)

data class SaveBoroughAvailabilityInput(
    var groups: List<BoroughGroupInput> = emptyList(),
    var exceptions: List<ReferrerLimitExceptionInput> = emptyList(),
    /** Null = leave stock minimums unchanged; a list is the complete intended set. */
    var stockThresholds: List<StockThresholdInput>? = null,
)

data class StockThresholdInput(
    var deviceType: String = "",
    /** Null clears the minimum. */
    var minimum: Int? = null,
)
