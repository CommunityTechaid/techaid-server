package cta.app

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import jakarta.persistence.CascadeType
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.Embedded
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.ManyToOne
import jakarta.persistence.OneToMany
import jakarta.persistence.PostLoad
import jakarta.persistence.PrePersist
import jakarta.persistence.PreUpdate
import jakarta.persistence.SequenceGenerator
import jakarta.persistence.Table
import jakarta.persistence.Transient
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.Formula
import org.hibernate.annotations.SQLOrder
import org.hibernate.annotations.UpdateTimestamp
import org.hibernate.envers.AuditTable
import org.hibernate.envers.Audited
import org.hibernate.envers.NotAudited
import org.hibernate.envers.RelationTargetAuditMode
import java.time.Instant

enum class DeviceRequestStatus {
    NEW,
    PROCESSING_EQUALITIES_DATA_COMPLETE,
    PROCESSING_COLLECTION_DELIVERY_ARRANGED,
    PROCESSING_ON_HOLD,
    REQUEST_COMPLETED,
    REQUEST_COLLECTION_DELIVERY_FAILED,
    REQUEST_DECLINED,
    REQUEST_CANCELLED,
}

/**
 * The single definition of which statuses mean a device request is *closed*. Every other
 * status counts as open. Use this everywhere an open/closed line is drawn — before this
 * existed the project drew it three times with three hardcoded lists that disagreed (#120).
 *
 * `REQUEST_COLLECTION_DELIVERY_FAILED` is deliberately **open**. A failed collection or
 * delivery still needs action: the referrer has two weeks to rebook, the device stays
 * assigned until they do, and only then is the request closed by hand. Counting it as open
 * is what puts the onus on the referrer to fix the address or turn up, and stops a referrer
 * accumulating failures. Settled by the team on 2026-07-30 (Cat Smith, Steve Woolnough,
 * Mahi Nair) — see #120. PR #118 assumed the opposite and was reverted in #121.
 */
val CLOSED_REQUEST_STATUSES: Set<DeviceRequestStatus> =
    setOf(
        DeviceRequestStatus.REQUEST_COMPLETED,
        DeviceRequestStatus.REQUEST_DECLINED,
        DeviceRequestStatus.REQUEST_CANCELLED,
    )

/**
 * [CLOSED_REQUEST_STATUSES] as a SQL literal list, for use inside `NOT IN (...)`.
 *
 * This duplication is forced: Hibernate `@Formula` and Spring Data `@Query` are annotations,
 * so their arguments must be compile-time constants. Enum property access
 * (`DeviceRequestStatus.REQUEST_CANCELLED.name`) is not a constant expression — a `const val`
 * string is, and a string template made only of `const val`s is too. `RequestCountSemanticsTest`
 * asserts this literal and [CLOSED_REQUEST_STATUSES] never drift apart.
 */
const val CLOSED_REQUEST_STATUSES_SQL = "'REQUEST_COMPLETED','REQUEST_DECLINED','REQUEST_CANCELLED'"

/**
 * The statuses that do NOT count towards a membership allowance (#311). Every other status
 * counts, including `REQUEST_COMPLETED`.
 *
 * This is deliberately a different predicate from [CLOSED_REQUEST_STATUSES]. That set asks "is
 * this request still open?", so a completed request drops out of it. Membership asks "did this
 * organisation use a request this year?", so a completed request still counts and only requests
 * that never went ahead (declined, cancelled) are handed back. Do not "reconcile" the two sets.
 */
val MEMBERSHIP_NON_COUNTING_STATUSES: Set<DeviceRequestStatus> =
    setOf(
        DeviceRequestStatus.REQUEST_DECLINED,
        DeviceRequestStatus.REQUEST_CANCELLED,
    )

enum class CollectionMethod {
    COLLECTION,
    DELIVERY,
    UNKNOWN,
}

@JsonIgnoreProperties(ignoreUnknown = true)
@Embeddable
data class DeviceRequestItems(
    val phones: Int? = 0,
    val tablets: Int? = 0,
    val laptops: Int? = 0,
    val allInOnes: Int? = 0,
    val desktops: Int? = 0,
    val other: Int? = 0,
    val commsDevices: Int? = 0,
    val broadbandHubs: Int? = 0,
)

@JsonIgnoreProperties(ignoreUnknown = true)
@Embeddable
data class DeviceRequestNeeds(
    var hasInternet: Boolean?,
    var hasMobilityIssues: Boolean?,
    var needQuickStart: Boolean?,
)

@Entity
@Table(name = "device_requests")
@Audited(targetAuditMode = RelationTargetAuditMode.NOT_AUDITED)
@AuditTable(value = "device_requests_audit_trail")
class DeviceRequest(
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "device_requests-seq-generator")
    @SequenceGenerator(
        name = "device_requests-seq-generator",
        sequenceName = "device_requests_sequence",
        allocationSize = 1,
    )
    var id: Long = 0,
    @NotAudited
    var correlationId: Long? = null,
    @Embedded
    var deviceRequestItems: DeviceRequestItems,
    @Enumerated(EnumType.STRING)
    var status: DeviceRequestStatus = DeviceRequestStatus.NEW,
    @CreationTimestamp
    var createdAt: Instant = Instant.now(),
    @UpdateTimestamp
    var updatedAt: Instant = Instant.now(),
    @ManyToOne
    var referringOrganisationContact: ReferringOrganisationContact,
    @Column(nullable = false)
    var isSales: Boolean = false,
    var clientRef: String,
    var borough: String?,
    @Column(columnDefinition = "TEXT")
    var details: String,
    @NotAudited
    @Formula(
        """
        (SELECT COUNT(*) FROM kits k where k.device_request_id = id)
    """,
    )
    var kitCount: Int = 0,
    @Embedded
    var deviceRequestNeeds: DeviceRequestNeeds?,
    @NotAudited
    @OneToMany(
        fetch = FetchType.LAZY,
        cascade = [CascadeType.ALL],
        orphanRemoval = true,
        mappedBy = "deviceRequest",
    )
    @SQLOrder("updatedAt DESC")
    var deviceRequestNotes: MutableSet<DeviceRequestNote> = mutableSetOf(),
    @NotAudited
    @OneToMany(
        mappedBy = "deviceRequest",
        fetch = FetchType.LAZY,
        cascade = [CascadeType.ALL],
        orphanRemoval = false,
    )
    var kits: MutableSet<Kit> = mutableSetOf(),
    var collectionDate: Instant? = null,
    @Enumerated(EnumType.STRING)
    var collectionMethod: CollectionMethod? = null,
    var collectionContactName: String? = null,
    var isPrepped: Boolean = false,
    // 1-based position among the grace requests accepted past the membership cap; null for every
    // request that was within the allowance (or created while membership-support was off).
    var membershipGraceIndex: Int? = null,
    // When `status` last changed (#333). Stamped by [stampStatusChange] on every status change, so no
    // assignment site has to remember to. Not audited: the audit table is unchanged and the History
    // tab shows no noise. Backfilled from the audit trail by V26.12.01.1000.
    @NotAudited
    var statusUpdatedAt: Instant = Instant.now(),
) {
    // The status as it was when this entity was loaded (or first persisted); null until then.
    @Transient
    private var statusAtLoad: DeviceRequestStatus? = null

    @PostLoad
    @PrePersist
    fun captureStatus() {
        statusAtLoad = status
    }

    // Hibernate re-copies entity state after PreUpdate callbacks, so a field set here is written by
    // the UPDATE that is already being issued (pinned by DeviceRequestStatusUpdatedAtTest).
    @PreUpdate
    fun stampStatusChange() {
        val before = statusAtLoad
        if (before != null && before != status) {
            statusUpdatedAt = Instant.now()
        }
        statusAtLoad = status
    }

    fun addKit(kit: Kit) {
        kits.add(kit)
        kit.deviceRequest = this
    }

    fun removeKit(kit: Kit) {
        kits.removeIf {
            if (kit == it) {
                kit.deviceRequest = null
                true
            } else {
                false
            }
        }
    }
}

@Entity
@Table(name = "device_requests_notes")
class DeviceRequestNote(
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "device_requests_note-seq-generator")
    @SequenceGenerator(name = "device_requests_note-seq-generator", sequenceName = "device_requests_note_sequence", allocationSize = 1)
    var id: Long = 0,
    @Column(name = "content", length = 4096)
    var content: String,
    @CreationTimestamp
    var createdAt: Instant = Instant.now(),
    @UpdateTimestamp
    var updatedAt: Instant = Instant.now(),
    var volunteer: String? = null,
    @ManyToOne(fetch = FetchType.LAZY)
    var deviceRequest: DeviceRequest,
)
