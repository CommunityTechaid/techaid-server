package cta.app.graphql.queries

import cta.app.CustomRevisionInfo
import cta.app.DonorParent
import cta.app.DonorParentType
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
 * Audit history of a parent donor (#266), following [ReferringOrganisationAuditTrailQueries]:
 * oldest first, a flat snapshot of the audited columns, and the admin permission checked HERE.
 */
@Controller
class DonorParentAuditTrailQueries(
    @PersistenceContext
    private val em: EntityManager,
) {
    @PreAuthorize("hasAnyAuthority('app:admin', 'admin:donorParents')")
    @Transactional(readOnly = true)
    @QueryMapping
    fun donorParentAudits(
        @Argument where: Long,
    ): List<DonorParentAudit> =
        AuditReaderFactory
            .get(em)
            .createQuery()
            .forRevisionsOfEntity(DonorParent::class.java, false, true)
            .add(AuditEntity.id().eq(where))
            .addOrder(AuditEntity.revisionNumber().asc())
            .resultList
            .map { row ->
                // Each row is [entity, revision entity, revision type].
                val columns = row as Array<*>
                DonorParentAudit(
                    entity = DonorParentSnapshot.of(columns[0] as DonorParent),
                    revision = columns[1] as CustomRevisionInfo,
                    type = columns[2] as RevisionType,
                )
            }
}

data class DonorParentAudit(
    val entity: DonorParentSnapshot,
    val revision: CustomRevisionInfo,
    val type: RevisionType,
)

/**
 * The audited columns of a parent donor at one revision. Envers fills the entity by field access,
 * so on a revision written before a column existed (and on a DEL revision) a property declared
 * non-null really holds null: those are read into nullable locals first.
 */
data class DonorParentSnapshot(
    val id: Long,
    val name: String?,
    val address: String?,
    val website: String?,
    val type: DonorParentType?,
    val archived: Boolean,
) {
    companion object {
        fun of(entity: DonorParent): DonorParentSnapshot {
            val name: String? = entity.name
            val address: String? = entity.address
            val website: String? = entity.website
            return DonorParentSnapshot(
                id = entity.id,
                name = name,
                address = address,
                website = website,
                type = entity.type,
                archived = entity.archived,
            )
        }
    }
}
