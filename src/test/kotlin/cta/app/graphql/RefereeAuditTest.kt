package cta.app.graphql

import cta.app.ReferringOrganisation
import cta.app.ReferringOrganisationContact
import cta.app.ReferringOrganisationContactRepository
import cta.app.ReferringOrganisationRepository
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
 * Referee audit history (#266), following [DonorParentAuditTest]: revisions oldest first, and the
 * admin permission checked on the SERVER.
 *
 * A referee can be moved to another organisation, so each revision carries the organisation's id
 * AND name (dashboard#234's query contract). The relation isn't audited, so the name is the
 * organisation's CURRENT one; the id says which organisation it was at the time.
 * Past personal values (name, email, phone, address) are returned as stored: the dashboard shows
 * only that they changed (Tony's decision, 4 Dec).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
class RefereeAuditTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Autowired
    lateinit var organisations: ReferringOrganisationRepository

    @Autowired
    lateinit var referees: ReferringOrganisationContactRepository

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

    private fun newReferee(org: ReferringOrganisation): ReferringOrganisationContact =
        referees.save(
            ReferringOrganisationContact(
                fullName = "Jo Referee",
                email = "old@example.org",
                phoneNumber = "07700900000",
                address = "1 Test Street",
                referringOrganisation = org,
            ),
        )

    @Test
    fun `referee history shows each change oldest first, with the organisation's id and name`() {
        val stamp = System.nanoTime()
        val lupita = organisations.save(ReferringOrganisation(name = "Lupita $stamp"))
        val juanita = organisations.save(ReferringOrganisation(name = "Juanita $stamp"))
        val referee = newReferee(lupita)
        referee.email = "new@example.org"
        referees.save(referee)
        // Moved to another organisation: the change the history must show clearly.
        referee.referringOrganisation = juanita
        referees.save(referee)

        val body = gql(REFEREE_AUDITS, referee.id, admin)

        assertThat(body.has("errors")).`as`(body.toString()).isFalse()
        val revisions = body["data"]["referringOrganisationContactAudits"].items()
        assertThat(revisions.map { it["type"].asString() }).containsExactly("ADD", "MOD", "MOD")
        assertThat(revisions.map { it["entity"]["email"].asString() })
            .containsExactly("old@example.org", "new@example.org", "new@example.org")
        assertThat(revisions.map { it["entity"]["referringOrganisationId"].asLong() })
            .containsExactly(lupita.id, lupita.id, juanita.id)
        assertThat(revisions.map { it["entity"]["referringOrganisationName"].asString() })
            .containsExactly("Lupita $stamp", "Lupita $stamp", "Juanita $stamp")
        assertThat(revisions[0]["entity"]["fullName"].asString()).isEqualTo("Jo Referee")
        assertThat(revisions[0]["entity"]["archived"].asBoolean()).isFalse()
    }

    @Test
    fun `an organisation deleted since keeps its id, with a null name, instead of failing the history`() {
        val stamp = System.nanoTime()
        val lupita = organisations.save(ReferringOrganisation(name = "Lupita gone $stamp"))
        val juanita = organisations.save(ReferringOrganisation(name = "Juanita stays $stamp"))
        val referee = newReferee(lupita)
        referee.referringOrganisation = juanita
        referees.save(referee)
        // The referee has moved on, so its old organisation can be deleted; its history still points there.
        organisations.deleteById(lupita.id)

        val body = gql(REFEREE_AUDITS, referee.id, admin)

        assertThat(body.has("errors")).`as`(body.toString()).isFalse()
        val revisions = body["data"]["referringOrganisationContactAudits"].items()
        assertThat(revisions.map { it["entity"]["referringOrganisationId"].asLong() })
            .containsExactly(lupita.id, juanita.id)
        assertThat(revisions[0]["entity"]["referringOrganisationName"].isNull).isTrue()
        assertThat(revisions[1]["entity"]["referringOrganisationName"].asString()).isEqualTo("Juanita stays $stamp")
    }

    @Test
    fun `referee history is checked on the server - admin permissions only`() {
        val referee = newReferee(organisations.save(ReferringOrganisation(name = "Gated org ${System.nanoTime()}")))

        // Anonymous, the ordinary referee permissions, and another entity's admin permission: refused.
        listOf(
            null,
            listOf("read:referees", "write:referees", "delete:referees"),
            listOf("admin:organisations"),
        ).forEach { authorities ->
            val body = gql(REFEREE_AUDITS, referee.id, authorities)
            assertThat(body["errors"].toString()).`as`("authorities $authorities").contains("Access Denied")
            assertThat(body["data"]["referringOrganisationContactAudits"].isNull).isTrue()
        }

        listOf(admin, listOf("admin:referees")).forEach { authorities ->
            val body = gql(REFEREE_AUDITS, referee.id, authorities)
            assertThat(body.has("errors")).`as`("authorities $authorities: $body").isFalse()
            assertThat(body["data"]["referringOrganisationContactAudits"]).hasSize(1)
        }
    }

    companion object {
        private const val REFEREE_AUDITS = """
            query(${'$'}id: Long!) {
              referringOrganisationContactAudits(where: ${'$'}id) {
                type
                revision { id timestamp customUser }
                entity {
                  id fullName email phoneNumber address archived
                  referringOrganisationId referringOrganisationName
                }
              }
            }
        """
    }
}
