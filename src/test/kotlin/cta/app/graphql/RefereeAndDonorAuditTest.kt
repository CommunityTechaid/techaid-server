package cta.app.graphql

import cta.app.Donor
import cta.app.DonorParent
import cta.app.DonorParentRepository
import cta.app.DonorRepository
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
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper

/**
 * Referee and donor audit history (#266), in the shape the dashboard's History tabs ask for
 * (techaid-dashboard#234): the revisions oldest first, the related organisation / parent donor by
 * id AND current name (so a move reads "Lupita (#990) -> Juanita (#997)"), and the admin
 * permission checked on the SERVER.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
class RefereeAndDonorAuditTest {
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

    @Autowired
    lateinit var donorParents: DonorParentRepository

    @Autowired
    lateinit var donors: DonorRepository

    @Autowired
    lateinit var jdbc: JdbcTemplate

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

    /** A revision row written straight into [table], negative so it sorts first and never meets the sequence. */
    private fun legacyRevision(): Long {
        val rev = -System.nanoTime()
        jdbc.update(
            "insert into custom_rev_info (id, timestamp, custom_user) values (?, ?, ?)",
            rev,
            1700000000000L,
            "old@example.com|Old User",
        )
        return rev
    }

    // --- referees -------------------------------------------------------------------------------

    @Test
    fun `referee history shows each change oldest first, with the organisation by id and name`() {
        val stamp = System.nanoTime()
        val first = organisations.save(ReferringOrganisation(name = "Lupita $stamp"))
        val second = organisations.save(ReferringOrganisation(name = "Juanita $stamp"))
        val referee =
            referees.save(
                ReferringOrganisationContact(
                    fullName = "Ana Referee",
                    email = "ana-$stamp@example.com",
                    phoneNumber = "07000000001",
                    address = "1 Test Street",
                    referringOrganisation = first,
                ),
            )
        referee.referringOrganisation = second
        referee.phoneNumber = "07000000002"
        referees.save(referee)

        val body = gql(REFEREE_AUDITS, referee.id, admin)

        assertThat(body.has("errors")).`as`(body.toString()).isFalse()
        val revisions = body["data"]["referringOrganisationContactAudits"].items()
        assertThat(revisions.map { it["type"].asString() }).containsExactly("ADD", "MOD")
        assertThat(revisions.map { it["entity"]["referringOrganisationId"].asLong() }).containsExactly(first.id, second.id)
        assertThat(revisions.map { it["entity"]["referringOrganisationName"].asString() })
            .containsExactly("Lupita $stamp", "Juanita $stamp")
        assertThat(revisions.map { it["entity"]["phoneNumber"].asString() }).containsExactly("07000000001", "07000000002")
        assertThat(revisions[1]["entity"]["fullName"].asString()).isEqualTo("Ana Referee")
        assertThat(revisions[1]["entity"]["archived"].asBoolean()).isFalse()
        assertThat(revisions.map { it["revision"]["timestamp"].asLong() }).isSorted().allMatch { it > 0 }
    }

    @Test
    fun `a referee revision whose organisation no longer exists reads back with the id and no name`() {
        val org = organisations.save(ReferringOrganisation(name = "Current org ${System.nanoTime()}"))
        val referee =
            referees.save(
                ReferringOrganisationContact(
                    fullName = "Old Referee",
                    phoneNumber = "07000000003",
                    address = "2 Test Street",
                    referringOrganisation = org,
                ),
            )
        val rev = legacyRevision()
        // An organisation id that was never issued, and no email: as an old or deleted-target row.
        jdbc.update(
            "insert into referring_organisation_contacts_audit_trail (id, rev, revtype, full_name, referring_organisation_id) " +
                "values (?, ?, 0, ?, ?)",
            referee.id,
            rev,
            "Old Referee",
            -42L,
        )

        val body = gql(REFEREE_AUDITS, referee.id, admin)

        assertThat(body.has("errors")).`as`(body.toString()).isFalse()
        val legacy = body["data"]["referringOrganisationContactAudits"][0]
        assertThat(legacy["entity"]["referringOrganisationId"].asLong()).isEqualTo(-42L)
        assertThat(legacy["entity"]["referringOrganisationName"].isNull).isTrue()
        assertThat(legacy["entity"]["email"].isNull).isTrue()
        // A primitive column Envers found null keeps its default.
        assertThat(legacy["entity"]["archived"].asBoolean()).isFalse()
        assertThat(legacy["revision"]["customUser"].asString()).isEqualTo("old@example.com|Old User")
    }

    @Test
    fun `referee history is checked on the server - admin permissions only`() {
        val org = organisations.save(ReferringOrganisation(name = "Gated referee org ${System.nanoTime()}"))
        val referee =
            referees.save(
                ReferringOrganisationContact(
                    fullName = "Gated Referee",
                    phoneNumber = "07000000004",
                    address = "3 Test Street",
                    referringOrganisation = org,
                ),
            )

        listOf(null, listOf("read:referees", "write:referees", "delete:referees"), listOf("admin:organisations", "admin:donors"))
            .forEach { authorities ->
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

    // --- donors ---------------------------------------------------------------------------------

    @Test
    fun `donor history shows each change oldest first, with the parent donor by id and name`() {
        val stamp = System.nanoTime()
        val parent = donorParents.save(DonorParent(name = "Parent $stamp", address = "a", website = "w"))
        val donor =
            donors.save(
                Donor(
                    postCode = "E1 1AA",
                    phoneNumber = "07000000005",
                    email = "donor-$stamp@example.com",
                    name = "Dana Donor",
                    referral = "",
                ),
            )
        donor.donorParent = parent
        donor.isLeadContact = true
        donors.save(donor)

        val body = gql(DONOR_AUDITS, donor.id, admin)

        assertThat(body.has("errors")).`as`(body.toString()).isFalse()
        val revisions = body["data"]["donorAudits"].items()
        assertThat(revisions.map { it["type"].asString() }).containsExactly("ADD", "MOD")
        assertThat(revisions[0]["entity"]["donorParentId"].isNull).isTrue()
        assertThat(revisions[0]["entity"]["donorParentName"].isNull).isTrue()
        assertThat(revisions[1]["entity"]["donorParentId"].asLong()).isEqualTo(parent.id)
        assertThat(revisions[1]["entity"]["donorParentName"].asString()).isEqualTo("Parent $stamp")
        assertThat(revisions.map { it["entity"]["isLeadContact"].asBoolean() }).containsExactly(false, true)
        assertThat(revisions[1]["entity"]["name"].asString()).isEqualTo("Dana Donor")
        assertThat(revisions[1]["entity"]["postCode"].asString()).isEqualTo("E1 1AA")
        assertThat(revisions.map { it["revision"]["timestamp"].asLong() }).isSorted().allMatch { it > 0 }
    }

    @Test
    fun `a donor revision whose parent no longer exists reads back with the id and no name`() {
        val donor =
            donors.save(Donor(postCode = "E1 1AB", phoneNumber = "07000000006", email = "", name = "Old Donor", referral = ""))
        val rev = legacyRevision()
        jdbc.update(
            "insert into donors_audit_trail (id, rev, revtype, name, donor_parent_id) values (?, ?, 0, ?, ?)",
            donor.id,
            rev,
            "Old Donor",
            -43L,
        )

        val body = gql(DONOR_AUDITS, donor.id, admin)

        assertThat(body.has("errors")).`as`(body.toString()).isFalse()
        val legacy = body["data"]["donorAudits"][0]
        assertThat(legacy["entity"]["donorParentId"].asLong()).isEqualTo(-43L)
        assertThat(legacy["entity"]["donorParentName"].isNull).isTrue()
        assertThat(legacy["entity"]["phoneNumber"].isNull).isTrue()
        assertThat(legacy["entity"]["isLeadContact"].asBoolean()).isFalse()
    }

    @Test
    fun `donor history is checked on the server - admin permissions only`() {
        val donor =
            donors.save(Donor(postCode = "E1 1AC", phoneNumber = "07000000007", email = "", name = "Gated Donor", referral = ""))

        listOf(null, listOf("read:donors", "write:donors", "delete:donors"), listOf("admin:donorParents", "admin:referees"))
            .forEach { authorities ->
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

    // --- donor parents ---------------------------------------------------------------------------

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

        /** The dashboard's referee History query (techaid-dashboard#234, referee-audit.strategy.ts). */
        private const val REFEREE_AUDITS = """
            query getRefereeAuditTrail(${'$'}id: Long!) {
              referringOrganisationContactAudits(where: ${'$'}id) {
                type
                revision { id timestamp customUser }
                entity { id fullName email phoneNumber address archived referringOrganisationId referringOrganisationName }
              }
            }
        """

        /** The dashboard's donor History query (techaid-dashboard#234, donor-audit.strategy.ts). */
        private const val DONOR_AUDITS = """
            query getDonorAuditTrail(${'$'}id: Long!) {
              donorAudits(where: ${'$'}id) {
                type
                revision { id timestamp customUser }
                entity { id name email phoneNumber postCode isLeadContact archived donorParentId donorParentName }
              }
            }
        """
    }
}
