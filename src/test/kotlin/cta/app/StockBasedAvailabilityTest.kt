package cta.app

import cta.app.graphql.mutations.BoroughAvailabilityMutations
import cta.app.graphql.mutations.BoroughGroupInput
import cta.app.graphql.mutations.DeviceAvailabilityInput
import cta.app.graphql.mutations.SaveBoroughAvailabilityInput
import cta.app.graphql.mutations.StockThresholdInput
import cta.app.graphql.queries.BoroughAvailabilityQueries
import cta.app.services.BoroughAvailabilityRules
import cta.app.services.DeviceTypeNotOfferedException
import cta.app.services.PublicDeviceOfferService
import cta.app.services.StockAvailabilityService
import io.zonky.test.db.AutoConfigureEmbeddedDatabase
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.test.context.support.WithMockUser
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean

/**
 * Stock-based availability (#71) against a real, migrated database: the stock definition, the one
 * resolution rule shared by the admin read, the public read and createDeviceRequest's enforcement,
 * and the minimums' save semantics and history.
 *
 * Own application name = own context and embedded Postgres, because it rewrites the shared borough
 * configuration. Flyway seeds Tower Hamlets as laptops-only; [reset] makes its tablets cell AUTO.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
@TestPropertySource(properties = ["spring.application.name=techaid-server-stock-availability-test"])
@WithMockUser(authorities = ["app:admin"])
class StockBasedAvailabilityTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    @Autowired lateinit var queries: BoroughAvailabilityQueries

    @Autowired lateinit var mutations: BoroughAvailabilityMutations

    @Autowired lateinit var offerService: PublicDeviceOfferService

    @Autowired lateinit var stockService: StockAvailabilityService

    @Autowired lateinit var boroughGroups: BoroughGroupRepository

    @Autowired lateinit var featureFlags: FeatureFlagRepository

    @Autowired lateinit var kits: KitRepository

    @Autowired lateinit var deviceRequests: DeviceRequestRepository

    @Autowired lateinit var referringOrganisations: ReferringOrganisationRepository

    @Autowired lateinit var referringOrganisationContacts: ReferringOrganisationContactRepository

    @Autowired lateinit var jdbc: JdbcTemplate

    private lateinit var request: DeviceRequest

    @BeforeEach
    fun reset() {
        jdbc.update("delete from kits")
        jdbc.update("delete from stock_thresholds")
        jdbc.update("delete from admin_setting_history where setting_type = 'STOCK_THRESHOLD'")
        setFlag(BoroughAvailabilityRules.FLAG_KEY, true)
        setFlag(StockAvailabilityService.FLAG_KEY, false)
        configureTowerHamlets(tablets = "AUTO")
        if (!::request.isInitialized) request = seedRequest()
    }

    // ---- stock definition -------------------------------------------------------------------

    @Test
    fun `the flag is seeded off and the threshold table exists`() {
        assertThat(jdbc.queryForObject("select count(*) from feature_flags where flag_key = 'stock-based-availability'", Int::class.java))
            .isEqualTo(1)
        assertThat(
            jdbc.queryForObject(
                "select count(*) from admin_setting_history where setting_type = 'FEATURE_FLAG' " +
                    "and setting_key = 'stock-based-availability' and source = 'MIGRATION'",
                Int::class.java,
            ),
        ).isEqualTo(1)
    }

    @Test
    fun `only unarchived unassigned kits at assessment or quality check completed count`() {
        kit(KitType.TABLET, KitStatus.ALLOCATION_READY)
        kit(KitType.TABLET, KitStatus.ALLOCATION_QC_COMPLETED)
        // each exclusion, one kit apiece
        kit(KitType.TABLET, KitStatus.ALLOCATION_READY, archived = true)
        kit(KitType.TABLET, KitStatus.ALLOCATION_READY, assigned = true)
        kit(KitType.TABLET, KitStatus.PROCESSING_STORED)
        kit(KitType.TABLET, KitStatus.ALLOCATION_DELIVERY_ARRANGED)
        kit(KitType.TABLET, KitStatus.DISTRIBUTION_DELIVERED)
        kit(KitType.TABLET, KitStatus.DONATION_NEW)

        assertThat(level("tablets").inStock).isEqualTo(2)
    }

    @Test
    fun `each kit type counts toward its own device type`() {
        val expected =
            mapOf(
                KitType.SMARTPHONE to "phones",
                KitType.TABLET to "tablets",
                KitType.LAPTOP to "laptops",
                KitType.ALLINONE to "allInOnes",
                KitType.DESKTOP to "desktops",
                KitType.COMMSDEVICE to "commsDevices",
                KitType.BROADBANDHUB to "broadbandHubs",
                KitType.OTHER to "other",
            )
        expected.keys.forEach { kit(it, KitStatus.ALLOCATION_READY) }

        val levels = queries.stockLevels()
        assertThat(levels.levels.map { it.deviceType }).containsExactlyElementsOf(DeviceType.keys)
        expected.values.forEach { key -> assertThat(levels.levels.single { it.deviceType == key }.inStock).isEqualTo(1) }
        assertThat(levels.countedAt).isNotBlank()
    }

    @Test
    fun `stock is one pool and levels report state regardless of the flag`() {
        save(thresholds = listOf(StockThresholdInput("tablets", 2), StockThresholdInput("laptops", 1)))
        kit(KitType.TABLET, KitStatus.ALLOCATION_READY)

        // flag is off here, state is still reported
        assertThat(level("tablets")).extracting("inStock", "minimum", "state").containsExactly(1, 2, "CLOSED")
        kit(KitType.TABLET, KitStatus.ALLOCATION_QC_COMPLETED)
        assertThat(level("tablets").state).isEqualTo("OPEN")
        assertThat(level("phones")).extracting("minimum", "state").containsExactly(null, "NO_MINIMUM")
        assertThat(level("laptops")).extracting("inStock", "state").containsExactly(0, "CLOSED")
    }

    // ---- resolution matrix ------------------------------------------------------------------

    @Test
    fun `resolution matrix, flag off and on, ON OFF and AUTO against no minimum, below, at and above`() {
        val phones = "phones"

        data class Case(
            val flag: Boolean,
            val mode: String,
            val minimum: Int?,
            val stock: Int,
            val offered: Boolean,
        )

        val cases =
            listOf(
                // flag off: AUTO is always closed, whatever stock says
                Case(false, "ON", null, 0, true),
                Case(false, "OFF", 1, 9, false),
                Case(false, "AUTO", null, 0, false),
                Case(false, "AUTO", 3, 2, false),
                Case(false, "AUTO", 3, 3, false),
                Case(false, "AUTO", 3, 5, false),
                // flag on
                Case(true, "ON", null, 0, true),
                Case(true, "OFF", 1, 9, false),
                Case(true, "AUTO", null, 9, false),
                Case(true, "AUTO", 3, 2, false),
                Case(true, "AUTO", 3, 3, true),
                Case(true, "AUTO", 3, 5, true),
                Case(true, "AUTO", 0, 0, true),
            )
        cases.forEach { c ->
            jdbc.update("delete from kits")
            repeat(c.stock) { kit(KitType.SMARTPHONE, KitStatus.ALLOCATION_READY) }
            setFlag(StockAvailabilityService.FLAG_KEY, c.flag)
            configureTowerHamlets(
                tablets = "OFF",
                phones = c.mode,
                thresholds = listOfNotNull(c.minimum?.let { StockThresholdInput(phones, it) }),
            )

            val group = boroughGroups.findAll().first { it.name == "Tower Hamlets" }
            val snapshot = stockService.snapshot()
            val offered = phones in group.offeredDeviceTypes(snapshot)
            assertThat(offered).`as`("$c").isEqualTo(c.offered)

            val cell =
                queries
                    .boroughGroups()
                    .first { it.name == "Tower Hamlets" }
                    .availability
                    .single { it.deviceType == phones }
            assertThat(cell.offered).`as`("admin cell $c").isEqualTo(c.offered)

            val public = queries.boroughAvailabilityPublic().single { it.borough == "Tower Hamlets" }
            assertThat(phones in public.offered).`as`("public $c").isEqualTo(c.offered)
            val unresolved = c.mode == "AUTO" && (!c.flag || c.minimum == null)
            assertThat(phones in public.unresolvedAuto).`as`("unresolvedAuto $c").isEqualTo(unresolved)

            // createDeviceRequest's enforcement goes through the same resolution
            val enforcement = runCatching { offerService.requireOffered(DeviceRequestItems(phones = 1), "Tower Hamlets") }
            assertThat(enforcement.isSuccess).`as`("enforcement $c").isEqualTo(c.offered)
        }
    }

    @Test
    fun `with the flag off the public read is exactly the old one and no stock is consulted`() {
        // Plenty of stock and a minimum, but the flag is off: tablets AUTO stays closed and unresolved.
        save(thresholds = listOf(StockThresholdInput("tablets", 1)))
        repeat(5) { kit(KitType.TABLET, KitStatus.ALLOCATION_READY) }

        val th = queries.boroughAvailabilityPublic().single { it.borough == "Tower Hamlets" }
        assertThat(th.offered).containsExactly("laptops")
        assertThat(th.unresolvedAuto).containsExactly("tablets")
        assertThat(stockService.snapshot()).isSameAs(StockSnapshot.OFF)
        assertThatThrownBy { offerService.requireOffered(DeviceRequestItems(tablets = 1), "Tower Hamlets") }
            .isInstanceOf(DeviceTypeNotOfferedException::class.java)
    }

    @Test
    fun `with the flag on an open AUTO type is offered and enforcement agrees both ways`() {
        setFlag(StockAvailabilityService.FLAG_KEY, true)
        save(thresholds = listOf(StockThresholdInput("tablets", 2)))
        kit(KitType.TABLET, KitStatus.ALLOCATION_READY)

        var th = queries.boroughAvailabilityPublic().single { it.borough == "Tower Hamlets" }
        assertThat(th.offered).containsExactly("laptops")
        assertThat(th.unresolvedAuto).isEmpty() // has a minimum, so it is resolved (closed), not unresolved
        assertThatThrownBy { offerService.requireOffered(DeviceRequestItems(tablets = 1), "Tower Hamlets") }
            .isInstanceOf(DeviceTypeNotOfferedException::class.java)

        kit(KitType.TABLET, KitStatus.ALLOCATION_QC_COMPLETED)
        th = queries.boroughAvailabilityPublic().single { it.borough == "Tower Hamlets" }
        assertThat(th.offered).containsExactly("tablets", "laptops")
        offerService.requireOffered(DeviceRequestItems(tablets = 1), "Tower Hamlets")
    }

    // ---- save semantics ---------------------------------------------------------------------

    @Test
    fun `omitted thresholds leave minimums unchanged, a list clears the unlisted`() {
        save(thresholds = listOf(StockThresholdInput("tablets", 4), StockThresholdInput("phones", 2)))
        assertThat(stockService.minimums()).isEqualTo(mapOf("tablets" to 4, "phones" to 2))

        save(thresholds = null)
        assertThat(stockService.minimums()).isEqualTo(mapOf("tablets" to 4, "phones" to 2))

        save(thresholds = listOf(StockThresholdInput("tablets", 5)))
        assertThat(stockService.minimums()).isEqualTo(mapOf("tablets" to 5))

        save(thresholds = listOf(StockThresholdInput("tablets", 5), StockThresholdInput("laptops", null)))
        assertThat(stockService.minimums()).isEqualTo(mapOf("tablets" to 5))

        save(thresholds = emptyList())
        assertThat(stockService.minimums()).isEmpty()
    }

    @Test
    fun `negative, unknown and duplicate thresholds are rejected and nothing is written`() {
        save(thresholds = listOf(StockThresholdInput("tablets", 4)))

        assertThatThrownBy { save(thresholds = listOf(StockThresholdInput("tablets", -1))) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("must be 0 or more")
        assertThatThrownBy { save(thresholds = listOf(StockThresholdInput("fridges", 1))) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Unknown device type 'fridges'")
        assertThatThrownBy { save(thresholds = listOf(StockThresholdInput("tablets", 1), StockThresholdInput("tablets", 2))) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("more than once")

        assertThat(stockService.minimums()).isEqualTo(mapOf("tablets" to 4))
    }

    @Test
    fun `minimums are kept while the flag is off and saving is not flag gated`() {
        save(thresholds = listOf(StockThresholdInput("tablets", 4)))
        assertThat(stockService.minimums()).isEqualTo(mapOf("tablets" to 4))
        assertThat(stockService.enabled()).isFalse()
    }

    @Test
    fun `threshold changes are written to history, and a no-op save writes nothing`() {
        save(thresholds = listOf(StockThresholdInput("tablets", 10)))
        save(thresholds = listOf(StockThresholdInput("tablets", 10))) // no-op
        save(thresholds = listOf(StockThresholdInput("tablets", 12)))
        save(thresholds = emptyList())

        val rows =
            jdbc.queryForList(
                "select setting_key, field, change_type, old_value, new_value, source from admin_setting_history " +
                    "where setting_type = 'STOCK_THRESHOLD' order by id",
            )
        assertThat(rows.map { listOf(it["setting_key"], it["field"], it["change_type"], it["old_value"], it["new_value"], it["source"]) })
            .containsExactly(
                listOf("tablets", "minimum", "CREATED", null, "10", "USER"),
                listOf("tablets", "minimum", "UPDATED", "10", "12", "USER"),
                listOf("tablets", "minimum", "DELETED", "12", null, "USER"),
            )
    }

    @Test
    fun `the save returns offered resolved against the thresholds just saved`() {
        setFlag(StockAvailabilityService.FLAG_KEY, true)
        repeat(2) { kit(KitType.TABLET, KitStatus.ALLOCATION_READY) }

        val closed = save(thresholds = listOf(StockThresholdInput("tablets", 3)))
        assertThat(
            closed
                .first { it.name == "Tower Hamlets" }
                .availability
                .single { it.deviceType == "tablets" }
                .offered,
        ).isFalse()
        val open = save(thresholds = listOf(StockThresholdInput("tablets", 2)))
        assertThat(
            open
                .first { it.name == "Tower Hamlets" }
                .availability
                .single { it.deviceType == "tablets" }
                .offered,
        ).isTrue()
    }

    // ---- helpers ----------------------------------------------------------------------------

    private fun level(key: String) = queries.stockLevels().levels.single { it.deviceType == key }

    private fun setFlag(
        key: String,
        on: Boolean,
    ) {
        featureFlags.save(FeatureFlag(key = key, enabled = on))
    }

    private fun kit(
        type: KitType,
        status: KitStatus,
        archived: Boolean = false,
        assigned: Boolean = false,
    ) {
        kits.save(
            Kit(
                model = "Stock test",
                age = 1,
                type = type,
                status = status,
                archived = archived,
                deviceRequest = if (assigned) request else null,
            ),
        )
    }

    private fun seedRequest(): DeviceRequest {
        val org = referringOrganisations.save(ReferringOrganisation(name = "Stock Org"))
        val contact =
            referringOrganisationContacts.save(
                ReferringOrganisationContact(
                    fullName = "Stock Contact",
                    email = "stock@example.com",
                    phoneNumber = "07000000000",
                    address = "1 Stock Street",
                    referringOrganisation = org,
                ),
            )
        return deviceRequests.save(
            DeviceRequest(
                deviceRequestItems = DeviceRequestItems(tablets = 1),
                referringOrganisationContact = contact,
                isSales = false,
                clientRef = "STOCK-71",
                borough = "Tower Hamlets",
                details = "Needs a tablet",
                deviceRequestNeeds = DeviceRequestNeeds(false, false, false),
            ),
        )
    }

    /** Tower Hamlets: laptops ON, [tablets] and [phones] as given, everything else OFF. */
    private fun configureTowerHamlets(
        tablets: String = "OFF",
        phones: String = "OFF",
        thresholds: List<StockThresholdInput>? = null,
    ) {
        save(
            overrides = mapOf("laptops" to "ON", "tablets" to tablets, "phones" to phones),
            thresholds = thresholds,
            towerHamletsOnly = true,
        )
    }

    private fun save(
        thresholds: List<StockThresholdInput>?,
        overrides: Map<String, String> = emptyMap(),
        towerHamletsOnly: Boolean = false,
    ) = mutations.saveBoroughAvailability(
        SaveBoroughAvailabilityInput(
            groups =
                boroughGroups.findAll().map { g ->
                    val apply = g.name == "Tower Hamlets" && (towerHamletsOnly || overrides.isNotEmpty())
                    BoroughGroupInput(
                        id = g.id,
                        name = g.name,
                        boroughs = g.boroughs.toList(),
                        status = g.status.name,
                        maxPerReferee = g.maxPerReferee,
                        availability =
                            DeviceType.keys.map { key ->
                                val current =
                                    g.availability
                                        .firstOrNull { it.deviceType == key }
                                        ?.mode
                                        ?.name ?: "OFF"
                                DeviceAvailabilityInput(key, if (apply) overrides[key] ?: current else current)
                            },
                    )
                },
            exceptions = emptyList(),
            stockThresholds = thresholds,
        ),
    )
}
