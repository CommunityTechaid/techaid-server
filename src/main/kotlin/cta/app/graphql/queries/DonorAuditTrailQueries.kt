package cta.app.graphql.queries

import cta.app.CustomRevisionInfo
import cta.app.Donor
import cta.app.DonorParent
import jakarta.persistence.EntityManager
import jakarta.persistence.PersistenceContext
import org.hibernate.envers.AuditReaderFactory
import org.hibernate.envers.RevisionType
import org.hibernate.envers.query.AuditEntity
import org.springframework.graphql.data.method.annotation.Argument
import org.springframework.graphql.data.method.annotation.QueryMapping
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.stereotype.Controller
import org.springframework.transaction.annotation.Transactional

/**
 * Audit history of a donor (#266), following [RefereeAuditTrailQueries]: oldest first, a flat
 * snapshot of the audited columns, and the admin permission checked HERE.
 */
@Controller
class DonorAuditTrailQueries(
    @PersistenceContext
    private val em: EntityManager,
) {
    @PreAuthorize("hasAnyAuthority('app:admin', 'admin:donors')")
    @Transactional(readOnly = true)
    @QueryMapping
    fun donorAudits(
        @Argument where: Long,
    ): List<DonorAudit> =
        AuditReaderFactory
            .get(em)
            .createQuery()
            .forRevisionsOfEntity(Donor::class.java, false, true)
            .add(AuditEntity.id().eq(where))
            .addOrder(AuditEntity.revisionNumber().asc())
            .resultList
            .map { row ->
                // Each row is [entity, revision entity, revision type].
                val columns = row as Array<*>
                DonorAudit(
                    entity = DonorSnapshot.of(columns[0] as Donor),
                    revision = columns[1] as CustomRevisionInfo,
                    type = columns[2] as RevisionType,
                )
            }
}

data class DonorAudit(
    val entity: DonorSnapshot,
    val revision: CustomRevisionInfo,
    val type: RevisionType,
)

/**
 * A donor's audited columns at one revision, plus its parent donor's id and name. A donor can be
 * moved to another parent donor (or have none), so the history must say which one (dashboard#234).
 * The relation isn't audited: Envers resolves it to the CURRENT parent, so the name is today's.
 * `referral` is left out: the dashboard doesn't show it, so it isn't sent.
 * Envers fills the entity by field access, so properties declared non-null can really be null on old
 * or DEL revisions: they are read into nullable locals first.
 */
data class DonorSnapshot(
    val id: Long,
    val name: String?,
    val email: String?,
    val phoneNumber: String?,
    val postCode: String?,
    val isLeadContact: Boolean,
    val archived: Boolean,
    val donorParentId: Long?,
    val donorParentName: String?,
) {
    companion object {
        fun of(entity: Donor): DonorSnapshot {
            val parent: DonorParent? = entity.donorParent
            val (parentId, parentName) = idAndName(parent, { it.id }, { it.name })
            val name: String? = entity.name
            val email: String? = entity.email
            val phoneNumber: String? = entity.phoneNumber
            val postCode: String? = entity.postCode
            return DonorSnapshot(
                id = entity.id,
                name = name,
                email = email,
                phoneNumber = phoneNumber,
                postCode = postCode,
                isLeadContact = entity.isLeadContact,
                archived = entity.archived,
                donorParentId = parentId,
                donorParentName = parentName,
            )
        }
    }
}
