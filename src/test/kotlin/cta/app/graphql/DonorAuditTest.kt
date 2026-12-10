package cta.app.graphql

import cta.app.Donor
import cta.app.DonorParent
import cta.app.DonorParentRepository
import cta.app.DonorRepository
import io.zonky.test.db.AutoConfigureEmbeddedDatabase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper

/**
 * Donor audit history (#266), following [RefereeAuditTest]: revisions oldest first, and the admin
 * permission checked on the SERVER.
 *
 * A donor can be moved to another parent donor (or have none), so each revision carries the
 * parent's id AND name (dashboard#234's query contract). The relation isn't audited, so the name is
 * the parent's CURRENT one; a parent deleted since gives its id and a null name. Past personal
 * values are returned as stored: the dashboard shows only that they changed (Tony's decision, 4 Dec).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
class DonorAuditTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Autowired
    lateinit var donors: DonorRepository

    @Autowired
    lateinit var donorParents: DonorParentRepository

    private val admin = listOf("app:admin")

    private fun JsonNode.items(): List<JsonNode> = (0 until size()).map { get(it) }

    /** POSTs a GraphQL document; [authorities] null means anonymous. Returns the parsed response body. */
    private fun gql(
        query: String,
        id: Long,
        authorities: List<String>?,
    ): JsonNode {
        var request =
            post("/graphql")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("query" to query, "variables" to mapOf("id" to id))))
        if (authorities != null) {
            request = request.with(jwt().authorities(authorities.map { SimpleGrantedAuthority(it) }))
        }
        return objectMapper.readTree(
            mockMvc
                .perform(request)
                .andReturn()
                .response.contentAsString,
        )
    }

    private fun newParent(name: String): DonorParent = donorParents.save(DonorParent(name = name, address = "", website = ""))

    private fun newDonor(parent: DonorParent?): Donor =
        donors.save(
            Donor(
                postCode = "SW9 0AA",
                phoneNumber = "07700900111",
                email = "old@example.org",
                name = "Sam Donor",
                referral = "",
                donorParent = parent,
            ),
        )

    @Test
    fun `donor history shows each change oldest first, with the parent donor's id and name`() {
        val stamp = System.nanoTime()
        val lupita = newParent("Lupita Ltd $stamp")
        val juanita = newParent("Juanita Ltd $stamp")
        val donor = newDonor(lupita)
        donor.email = "new@example.org"
        donor.isLeadContact = true
        donors.save(donor)
        // Moved to another parent donor: the change the history must show clearly.
        donor.donorParent = juanita
        donors.save(donor)

        val body = gql(DONOR_AUDITS, donor.id, admin)

        assertThat(body.has("errors")).`as`(body.toString()).isFalse()
        val revisions = body["data"]["donorAudits"].items()
        assertThat(revisions.map { it["type"].asString() }).containsExactly("ADD", "MOD", "MOD")
        assertThat(revisions.map { it["entity"]["email"].asString() })
            .containsExactly("old@example.org", "new@example.org", "new@example.org")
        assertThat(revisions.map { it["entity"]["isLeadContact"].asBoolean() }).containsExactly(false, true, true)
        assertThat(revisions.map { it["entity"]["donorParentId"].asLong() })
            .containsExactly(lupita.id, lupita.id, juanita.id)
        assertThat(revisions.map { it["entity"]["donorParentName"].asString() })
            .containsExactly("Lupita Ltd $stamp", "Lupita Ltd $stamp", "Juanita Ltd $stamp")
        assertThat(revisions[0]["entity"]["name"].asString()).isEqualTo("Sam Donor")
        assertThat(revisions[0]["entity"]["postCode"].asString()).isEqualTo("SW9 0AA")
        assertThat(revisions[0]["entity"]["archived"].asBoolean()).isFalse()
    }

    @Test
    fun `a donor with no parent donor has a null parent id and name`() {
        val donor = newDonor(null)

        val body = gql(DONOR_AUDITS, donor.id, admin)

        assertThat(body.has("errors")).`as`(body.toString()).isFalse()
        val entity = body["data"]["donorAudits"].items().single()["entity"]
        assertThat(entity["donorParentId"].isNull).isTrue()
        assertThat(entity["donorParentName"].isNull).isTrue()
    }

    @Test
    fun `a parent donor deleted since keeps its id, with a null name, instead of failing the history`() {
        val stamp = System.nanoTime()
        val lupita = newParent("Lupita gone $stamp")
        val juanita = newParent("Juanita stays $stamp")
        val donor = newDonor(lupita)
        donor.donorParent = juanita
        donors.save(donor)
        // The donor has moved on, so its old parent can be deleted; its history still points there.
        donorParents.deleteById(lupita.id)

        val body = gql(DONOR_AUDITS, donor.id, admin)

        assertThat(body.has("errors")).`as`(body.toString()).isFalse()
        val revisions = body["data"]["donorAudits"].items()
        assertThat(revisions.map { it["entity"]["donorParentId"].asLong() }).containsExactly(lupita.id, juanita.id)
        assertThat(revisions[0]["entity"]["donorParentName"].isNull).isTrue()
        assertThat(revisions[1]["entity"]["donorParentName"].asString()).isEqualTo("Juanita stays $stamp")
    }

    @Test
    fun `donor history is checked on the server - admin permissions only`() {
        val donor = newDonor(null)

        // Anonymous, the ordinary donor permissions, and another entity's admin permission: refused.
        listOf(
            null,
            listOf("read:donors", "write:donors", "delete:donors"),
            listOf("admin:donorParents"),
        ).forEach { authorities ->
            val body = gql(DONOR_AUDITS, donor.id, authorities)
            assertThat(body["errors"].toString()).`as`("authorities $authorities").contains("Access Denied")
            assertThat(body["data"]["donorAudits"].isNull).isTrue()
        }

        listOf(admin, listOf("admin:donors")).forEach { authorities ->
            val body = gql(DONOR_AUDITS, donor.id, authorities)
            assertThat(body.has("errors")).`as`("authorities $authorities: $body").isFalse()
            assertThat(body["data"]["donorAudits"]).hasSize(1)
        }
    }

    companion object {
        private const val DONOR_AUDITS = """
            query(${'$'}id: Long!) {
              donorAudits(where: ${'$'}id) {
                type
                revision { id timestamp customUser }
                entity {
                  id name email phoneNumber postCode isLeadContact archived
                  donorParentId donorParentName
                }
              }
            }
        """
    }
}
