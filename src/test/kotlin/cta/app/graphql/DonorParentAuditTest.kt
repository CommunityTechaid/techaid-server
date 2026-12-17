package cta.app.graphql

import cta.app.DonorParent
import cta.app.DonorParentRepository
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

/** Parent donor audit history (#266): revisions oldest first, and the admin permission checked on the SERVER. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
class DonorParentAuditTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var objectMapper: ObjectMapper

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

    @Test
    fun `donor parent history shows each change oldest first`() {
        val stamp = System.nanoTime()
        val parent = donorParents.save(DonorParent(name = "Drop point $stamp", address = "1 High St", website = "a.org"))
        parent.website = "b.org"
        parent.archived = true
        donorParents.save(parent)

        val body = gql(DONOR_PARENT_AUDITS, parent.id, admin)

        assertThat(body.has("errors")).`as`(body.toString()).isFalse()
        val revisions = body["data"]["donorParentAudits"].items()
        assertThat(revisions.map { it["type"].asString() }).containsExactly("ADD", "MOD")
        assertThat(revisions.map { it["entity"]["website"].asString() }).containsExactly("a.org", "b.org")
        assertThat(revisions.map { it["entity"]["archived"].asBoolean() }).containsExactly(false, true)
        assertThat(revisions[1]["entity"]["name"].asString()).isEqualTo("Drop point $stamp")
        assertThat(revisions[1]["entity"]["type"].asString()).isEqualTo("DROPPOINT")
    }

    @Test
    fun `donor parent history is checked on the server - admin permissions only`() {
        val parent = donorParents.save(DonorParent(name = "Gated parent ${System.nanoTime()}", address = "", website = ""))

        listOf(null, listOf("read:donorParents", "write:donorParents", "delete:donorParents"), listOf("admin:donors"))
            .forEach { authorities ->
                val body = gql(DONOR_PARENT_AUDITS, parent.id, authorities)
                assertThat(body["errors"].toString()).`as`("authorities $authorities").contains("Access Denied")
                assertThat(body["data"]["donorParentAudits"].isNull).isTrue()
            }

        listOf(admin, listOf("admin:donorParents")).forEach { authorities ->
            val body = gql(DONOR_PARENT_AUDITS, parent.id, authorities)
            assertThat(body.has("errors")).`as`("authorities $authorities: $body").isFalse()
            assertThat(body["data"]["donorParentAudits"]).hasSize(1)
        }
    }

    companion object {
        private const val DONOR_PARENT_AUDITS = """
            query(${'$'}id: Long!) {
              donorParentAudits(where: ${'$'}id) {
                type
                revision { id timestamp customUser }
                entity { id name address website type archived }
              }
            }
        """
    }
}
