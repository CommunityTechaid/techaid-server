package cta.app.graphql.queries

import cta.app.CustomRevisionInfo
import cta.app.ReferringOrganisation
import cta.app.ReferringOrganisationContact
import jakarta.persistence.EntityManager
import jakarta.persistence.EntityNotFoundException
import jakarta.persistence.PersistenceContext
import org.hibernate.ObjectNotFoundException
import org.hibernate.envers.AuditReaderFactory
import org.hibernate.envers.RevisionType
import org.hibernate.envers.query.AuditEntity
import org.hibernate.proxy.HibernateProxy
import org.springframework.graphql.data.method.annotation.Argument
import org.springframework.graphql.data.method.annotation.QueryMapping
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.stereotype.Controller
import org.springframework.transaction.annotation.Transactional

/**
 * Audit history of a referee (#266), following [DonorParentAuditTrailQueries]: oldest first, a flat
 * snapshot of the audited columns, and the admin permission checked HERE.
 */
@Controller
class RefereeAuditTrailQueries(
    @PersistenceContext
    private val em: EntityManager,
) {
    @PreAuthorize("hasAnyAuthority('app:admin', 'admin:referees')")
    @Transactional(readOnly = true)
    @QueryMapping
    fun referringOrganisationContactAudits(
        @Argument where: Long,
    ): List<RefereeAudit> =
        AuditReaderFactory
            .get(em)
            .createQuery()
            .forRevisionsOfEntity(ReferringOrganisationContact::class.java, false, true)
            .add(AuditEntity.id().eq(where))
            .addOrder(AuditEntity.revisionNumber().asc())
            .resultList
            .map { row ->
                // Each row is [entity, revision entity, revision type].
                val columns = row as Array<*>
                RefereeAudit(
                    entity = RefereeSnapshot.of(columns[0] as ReferringOrganisationContact),
                    revision = columns[1] as CustomRevisionInfo,
                    type = columns[2] as RevisionType,
                )
            }
}

data class RefereeAudit(
    val entity: RefereeSnapshot,
    val revision: CustomRevisionInfo,
    val type: RevisionType,
)

/**
 * A referee's audited columns at one revision, plus its organisation's id and name. A referee can
 * be moved to another organisation, so the history must say which one (dashboard#234). The
 * relation isn't audited: Envers resolves it to the CURRENT organisation, so the name is today's.
 * Envers fills the entity by field access, so properties declared non-null can really be null on old
 * or DEL revisions: they are read into nullable locals first.
 */
data class RefereeSnapshot(
    val id: Long,
    val fullName: String?,
    val email: String?,
    val phoneNumber: String?,
    val address: String?,
    val archived: Boolean,
    val referringOrganisationId: Long?,
    val referringOrganisationName: String?,
) {
    companion object {
        fun of(entity: ReferringOrganisationContact): RefereeSnapshot {
            val organisation: ReferringOrganisation? = entity.referringOrganisation
            val (orgId, orgName) = idAndName(organisation, { it.id }, { it.name })
            val fullName: String? = entity.fullName
            val phoneNumber: String? = entity.phoneNumber
            val address: String? = entity.address
            return RefereeSnapshot(
                id = entity.id,
                fullName = fullName,
                email = entity.email,
                phoneNumber = phoneNumber,
                address = address,
                archived = entity.archived,
                referringOrganisationId = orgId,
                referringOrganisationName = orgName,
            )
        }
    }
}

/**
 * The id and current name of the record a historic row points to. A record deleted since has an id
 * (what the row stored) and a null name, instead of failing the whole history.
 */
internal fun <T : Any> idAndName(
    target: T?,
    id: (T) -> Long,
    name: (T) -> String?,
): Pair<Long?, String?> {
    if (target == null) return null to null
    // A lazy reference (proxy) knows its id without loading the record, which may no longer exist.
    val targetId = (target as? HibernateProxy)?.hibernateLazyInitializer?.identifier as Long? ?: id(target)
    return try {
        targetId to name(target)
    } catch (e: EntityNotFoundException) {
        targetId to null
    } catch (e: ObjectNotFoundException) {
        targetId to null
    }
}
