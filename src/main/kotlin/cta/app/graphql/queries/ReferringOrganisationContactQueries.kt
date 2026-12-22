package cta.app.graphql.queries

import cta.app.ReferringOrganisationContact
import cta.app.ReferringOrganisationContactNote
import cta.app.ReferringOrganisationContactRepository
import cta.app.graphql.filters.ReferringOrganisationContactPublicWhereInput
import cta.app.graphql.filters.ReferringOrganisationContactWhereInput
import cta.app.services.BookingRateLimiter
import cta.app.services.PublicCreateThrottle
import cta.graphql.KeyValuePair
import cta.graphql.PaginationInput
import cta.graphql.sortOf
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import org.springframework.graphql.data.method.annotation.Argument
import org.springframework.graphql.data.method.annotation.QueryMapping
import org.springframework.graphql.data.method.annotation.SchemaMapping
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.stereotype.Controller
import java.util.Optional

@Controller
class ReferringOrganisationContactQueries(
    private val referringOrganisationContacts: ReferringOrganisationContactRepository,
    private val publicThrottle: PublicCreateThrottle,
    @Qualifier("publicContactLookupRateLimiter") private val lookupRateLimiter: BookingRateLimiter,
) {
    @PreAuthorize("hasAnyAuthority('app:admin', 'read:referees')")
    @QueryMapping
    fun referringOrganisationContacts(
        @Argument where: ReferringOrganisationContactWhereInput,
        @Argument orderBy: MutableList<KeyValuePair>?,
    ): List<ReferringOrganisationContact> =
        if (orderBy != null) {
            val sort: Sort = Sort.by(orderBy.map { Sort.Order(Sort.Direction.fromString(it.value), it.key) })
            referringOrganisationContacts.findAll(where.build(), sort).toList()
        } else {
            referringOrganisationContacts.findAll(where.build()).toList()
        }

    @PreAuthorize("hasAnyAuthority('app:admin', 'read:referees')")
    @QueryMapping
    fun referringOrganisationContactsConnection(
        @Argument page: PaginationInput?,
        @Argument where: ReferringOrganisationContactWhereInput?,
    ): Page<ReferringOrganisationContact> {
        val f: PaginationInput = page ?: PaginationInput()
        if (where == null) {
            return referringOrganisationContacts.findAll(f.create())
        }
        return referringOrganisationContacts.findAll(where.build(), f.create())
    }

    /**
     * Anonymous "is this address already registered" lookup, used by the public referral form.
     *
     * Hard-capped: the filter now requires an exact email
     * ([cta.graphql.ExactTextComparison]), so a bulk read should be impossible, and the page
     * size is the second line of defence. The dashboard branches on 0 / 1 / many rows, so the
     * cap has to stay comfortably above the number of contacts one address can legitimately
     * have rather than being 1 - otherwise a genuine duplicate is silently auto-selected
     * instead of being offered as a choice.
     *
     * Rate-limited per client IP, with staff exempt (see
     * [cta.app.config.PublicCreateRateLimiterConfig]).
     */
    @QueryMapping
    fun referringOrganisationContactsPublic(
        @Argument where: ReferringOrganisationContactPublicWhereInput,
        @Argument orderBy: MutableList<KeyValuePair>?,
    ): List<ReferringOrganisationContactPublic> {
        publicThrottle.acquireLookupOrThrow(lookupRateLimiter)
        val sort: Sort = orderBy?.let { sortOf(it, PUBLIC_SORT_KEYS) } ?: Sort.unsorted()
        return referringOrganisationContacts
            .findAll(where.build(), PageRequest.of(0, MAX_PUBLIC_RESULTS, sort))
            .content
            .map { ReferringOrganisationContactPublic(it.id, it.fullName, it.referringOrganisation.id) }
    }

    @PreAuthorize("hasAnyAuthority('app:admin', 'read:referees')")
    @QueryMapping
    fun referringOrganisationContact(
        @Argument where: ReferringOrganisationContactWhereInput,
    ): Optional<ReferringOrganisationContact> = referringOrganisationContacts.findOne(where.build())

    // Gated on its own (defence in depth) so a public path that ever reaches a contact cannot read
    // the internal notes. write:referees is included because updateReferringOrganisationContact
    // returns notes and the dashboard's contact editor selects them.
    @PreAuthorize("hasAnyAuthority('app:admin', 'write:referees', 'read:referees')")
    @SchemaMapping(typeName = "ReferringOrganisationContact", field = "notes")
    fun notes(contact: ReferringOrganisationContact): Set<ReferringOrganisationContactNote> = contact.referringOrganisationContactNotes

    companion object {
        /**
         * Most rows an anonymous caller can get back from one lookup.
         */
        const val MAX_PUBLIC_RESULTS: Int = 10

        /** Anonymous callers may sort only by what ReferringOrganisationContactPublic shows. */
        val PUBLIC_SORT_KEYS: Set<String> = setOf("id", "fullName")
    }
}

data class ReferringOrganisationContactPublic(
    val id: Long,
    val fullName: String? = null,
    // Not in the SDL: carried only so membershipAllowance can find the organisation.
    val referringOrganisationId: Long,
)
