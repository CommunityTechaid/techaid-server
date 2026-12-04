package cta.app.graphql.queries

import cta.app.CustomRevisionInfo
import cta.app.Donor
import cta.app.DonorParent
import cta.app.DonorParentType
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
 * Audit history of referees, donors and donor parents (#266), for the dashboard's History tabs
 * (techaid-dashboard#234). Same pattern as [ReferringOrganisationAuditTrailQueries]: oldest first,
 * a flat snapshot of the audited columns, and the admin permission checked HERE.
 *
 * The snapshots carry past personal details (names, emails, phones, addresses) as stored; the
 * dashboard shows only that they changed. Sending the values to admins was decided 2026-12-04.
 */
@Controller
class RefereeAndDonorAuditTrailQueries(
    @PersistenceContext
    private val em: EntityManager,
) {
    @PreAuthorize("hasAnyAuthority('app:admin', 'admin:referees')")
    @Transactional(readOnly = true)
    @QueryMapping
    fun referringOrganisationContactAudits(
        @Argument where: Long,
    ): List<AuditRevision<RefereeSnapshot>> = revisions(ReferringOrganisationContact::class.java, where, RefereeSnapshot::of)

    @PreAuthorize("hasAnyAuthority('app:admin', 'admin:donors')")
    @Transactional(readOnly = true)
    @QueryMapping
    fun donorAudits(
        @Argument where: Long,
    ): List<AuditRevision<DonorSnapshot>> = revisions(Donor::class.java, where, DonorSnapshot::of)

    @PreAuthorize("hasAnyAuthority('app:admin', 'admin:donorParents')")
    @Transactional(readOnly = true)
    @QueryMapping
    fun donorParentAudits(
        @Argument where: Long,
    ): List<AuditRevision<DonorParentSnapshot>> = revisions(DonorParent::class.java, where, DonorParentSnapshot::of)

    private fun <E, S> revisions(
        type: Class<E>,
        id: Long,
        snapshot: (E) -> S,
    ): List<AuditRevision<S>> =
        AuditReaderFactory
            .get(em)
            .createQuery()
            .forRevisionsOfEntity(type, false, true)
            .add(AuditEntity.id().eq(id))
            .addOrder(AuditEntity.revisionNumber().asc())
            .resultList
            .map { row ->
                // Each row is [entity, revision entity, revision type].
                val columns = row as Array<*>
                @Suppress("UNCHECKED_CAST")
                AuditRevision(
                    entity = snapshot(columns[0] as E),
                    revision = columns[1] as CustomRevisionInfo,
                    type = columns[2] as RevisionType,
                )
            }
}

data class AuditRevision<S>(
    val entity: S,
    val revision: CustomRevisionInfo,
    val type: RevisionType,
)

/**
 * The related record of a historic row. The relations are not audited, so Envers resolves them to
 * the CURRENT record: the name is today's name, and a record deleted since has no name. The id is
 * what the row stored.
 */
private fun <T : Any> related(
    target: T?,
    id: (T) -> Long,
    name: (T) -> String?,
): Pair<Long?, String?> {
    if (target == null) return null to null
    // A proxy knows its id without loading the record, which may no longer exist.
    val targetId = (target as? HibernateProxy)?.hibernateLazyInitializer?.identifier as Long? ?: id(target)
    return try {
        targetId to name(target)
    } catch (e: EntityNotFoundException) {
        targetId to null
    } catch (e: ObjectNotFoundException) {
        targetId to null
    }
}

// Envers fills the entities by field access, so on a revision written before a column existed
// (and on a DEL revision) a property declared non-null really holds null: those are read into
// nullable locals first. The Boolean columns are primitive fields, which Envers leaves at their
// default (false) when the stored value is null.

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
            val (orgId, orgName) = related(organisation, { it.id }, { it.name })
            val fullName: String? = entity.fullName
            val email: String? = entity.email
            val phoneNumber: String? = entity.phoneNumber
            val address: String? = entity.address
            return RefereeSnapshot(
                id = entity.id,
                fullName = fullName,
                email = email,
                phoneNumber = phoneNumber,
                address = address,
                archived = entity.archived,
                referringOrganisationId = orgId,
                referringOrganisationName = orgName,
            )
        }
    }
}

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
            val (parentId, parentName) = related(entity.donorParent, { it.id }, { it.name })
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
