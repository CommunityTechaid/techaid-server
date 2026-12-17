package cta.app

import cta.app.graphql.mutations.BoroughAvailabilityMutations
import cta.app.graphql.mutations.BoroughGroupInput
import cta.app.graphql.mutations.DeviceAvailabilityInput
import cta.app.graphql.mutations.SaveBoroughAvailabilityInput
import io.zonky.test.db.AutoConfigureEmbeddedDatabase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.test.context.support.WithMockUser
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean

/**
 * The dashboard's "split" and "add borough group" controls (dashboard #184 follow-up) send
 * saveBoroughAvailability configs that MOVE a borough between group records inside one
 * transaction: split keeps the original id with one borough and creates a new group for the
 * other; linking-by-hand does the reverse. Hibernate flushes inserts before deletes, which broke
 * delivery-day boroughs (#360/#361) against a unique index, and borough_group_boroughs has the
 * same index (ux_borough_group_boroughs_borough). Needs a real database; mocks cannot see flush
 * order.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
@TestPropertySource(properties = ["spring.application.name=techaid-server-borough-group-split-test"])
class BoroughGroupSplitSaveTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    @Autowired
    lateinit var mutations: BoroughAvailabilityMutations

    @Autowired
    lateinit var boroughGroups: BoroughGroupRepository

    private fun input(
        id: Long?,
        name: String,
        vararg boroughs: String,
    ) = BoroughGroupInput(
        id = id,
        name = name,
        boroughs = boroughs.toList(),
        status = "PILOT",
        maxPerReferee = 2,
        availability = listOf(DeviceAvailabilityInput(deviceType = DeviceType.LAPTOPS.key, mode = "ON")),
    )

    private fun save(vararg groups: BoroughGroupInput) =
        mutations.saveBoroughAvailability(SaveBoroughAvailabilityInput(groups = groups.toList(), exceptions = emptyList()))

    private fun membership() = boroughGroups.findAll().associate { it.name to it.boroughs.sorted() }

    @Test
    @WithMockUser(authorities = ["app:admin"])
    fun `splitting a linked group keeps the original id on one borough and creates the other`() {
        val created = save(input(null, "Camden & Hackney", "Camden", "Hackney"))
        val originalId = created.single().id.toLong()
        assertThat(membership()).isEqualTo(mapOf("Camden & Hackney" to listOf("Camden", "Hackney")))

        val result =
            save(
                input(originalId, "Camden", "Camden"),
                input(null, "Hackney", "Hackney"),
            )

        assertThat(result).hasSize(2)
        assertThat(membership()).isEqualTo(mapOf("Camden" to listOf("Camden"), "Hackney" to listOf("Hackney")))
        val camden = boroughGroups.findAll().first { it.name == "Camden" }
        assertThat(camden.id).isEqualTo(originalId)
        val hackney = boroughGroups.findAll().first { it.name == "Hackney" }
        assertThat(hackney.id).isNotEqualTo(originalId)
        assertThat(hackney.offeredDeviceTypes()).containsExactly(DeviceType.LAPTOPS.key)
        assertThat(hackney.maxPerReferee).isEqualTo(2)
    }

    @Test
    @WithMockUser(authorities = ["app:admin"])
    fun `merging two single groups into one deleted-and-extended group succeeds`() {
        val created = save(input(null, "Islington", "Islington"), input(null, "Haringey", "Haringey"))
        val keepId = created.first { it.name == "Islington" }.id.toLong()

        save(input(keepId, "Islington & Haringey", "Islington", "Haringey"))

        assertThat(membership()).isEqualTo(mapOf("Islington & Haringey" to listOf("Haringey", "Islington")))
        assertThat(boroughGroups.findAll().single().id).isEqualTo(keepId)
    }
}
