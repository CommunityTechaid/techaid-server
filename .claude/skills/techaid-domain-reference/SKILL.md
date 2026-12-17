---
name: techaid-domain-reference
description: Load when touching or interpreting ANY domain concept or business logic in techaid-server — kits, device requests, donors, donor parents, referring organisations, contacts, notes, audit trails, AdminConfig, emails, the Typeform intake webhook, collection/calendar sync, Auth0 permission scopes (write:requests / write:referees / write:organisations etc.), the public (unauthenticated) GraphQL surface, or any domain enum/field (KitStatus, DeviceRequestStatus, lotId, correlationId, archived, requestCount…). This is the definitive "what does this field/scope/status mean" and "where is the business logic for X" reference.
---

# TechAid Domain Reference

The domain knowledge pack for `techaid-server`. Everything here was verified against the source on 2026-07-03; business-meaning claims not provable from code are marked **(inferred)**.

## Mission (why this API exists)

Community TechAid is a London charity that collects donated devices ("**kits**"), refurbishes them, and distributes them to digitally excluded people. Distribution is not direct-to-public: **referring organisations** (charities, councils, social prescribers — *inferred*) have named **contacts** ("referees") who file **device requests** on behalf of their clients. This API (`cta.*` Kotlin/Spring GraphQL, endpoint `/graphql`) backs the staff ops dashboard at `app.communitytechaid.org.uk` plus a small public request-form surface.

## When NOT to use this skill

- Auth *architecture* (why `permitAll()` + `@PreAuthorize`, JWT decoding, filter order) → **techaid-architecture-contract**. This skill only catalogs *which scope guards which resolver*.
- Deploy/runtime/Azure questions → **techaid-deploy-and-operate**; measuring behaviour → **techaid-diagnostics-and-observability**.
- Schema/DB migration mechanics → **techaid-database-operations**.
- History of why a design ended up this way (LenientString saga, auth-gap fixes) → **techaid-failure-archaeology**.
- Writing/changing code → also load **techaid-change-control** and **techaid-validation-and-qa**.

## Actor glossary

| Term | Entity / table | Meaning |
|---|---|---|
| Donor | `Donor` / `donors` | Individual or org giving devices. Fields: name, email, phone, postCode, referral, `isLeadContact`. `kitCount` is a live `@Formula` count. |
| Donor parent | `DonorParent` / `donor_parents` | Umbrella over donors: `type` is `BUSINESS` (corporate donation drive — *inferred*) or `DROPPOINT` (physical drop-off location — *inferred*; default). `donorCount` is `@Formula`. |
| Kit | `Kit` / `kits` | One physical device moving through refurbishment. See Kit domain. |
| Referring organisation | `ReferringOrganisation` / `referring_organisations` | Body allowed to refer clients. |
| Referring organisation contact ("referee") | `ReferringOrganisationContact` / `referring_organisation_contacts` | Named person at an org who files requests. Deduped on (fullName, email, org) at creation. |
| Device request | `DeviceRequest` / `device_requests` | A contact's request for devices for one client (`clientRef` is the org's own client reference; no client PII stored beyond that). |
| Client | — (no entity) | The end beneficiary. Exists only as `clientRef`/`borough`/needs data on a request. |
| CTA staff / volunteers | Auth0 users | No local user table. Identity and permission scopes live in Auth0 (`UsersGraph.kt` proxies the Auth0 Management API). Notes record the author in a `volunteer` string field. |

## Kit domain (`KitModels.kt`)

Key fields on `Kit`: `type`, `status`, `model`/`make`/`deviceVersion`, `serialNo`, `age`, spec fields (`storageCapacity` GB, `typeOfStorage`, `ramCapacity`, `cpuType`, `cpuCores`, `tpmVersion`, `batteryHealth` %), `location` (free text), `lotId` + `locationCode` (bulk-import provenance from the Google-Sheet importer — often numeric in the sheet, hence the `LenientString` scalar, see below), `archived` (stored as `Y`/`N` char via `YesNoConverter`; set true when delivered/recycled — hides the kit from active work, *inferred*), `statusUpdatedAt` (bumped in mutation code whenever `status` changes — NOT automatic at the DB level), `donor` (nullable FK), `deviceRequest` (nullable FK = current allocation), `notes`, `subStatus` (embedded refurb flags: `installationOfOSFailed`, `wipeFailed`, `needsSparePart`, `needsFurtherInvestigation`, `network`, `installedOSName`, `lockedToUser`), `attributes` (legacy JSONB grab-bag: `otherType`, `state`, `credentials`, `status: List<String>`, `network`, `otherNetwork`).

**Enums:**

- `KitType` (declared order): `OTHER` (default), `LAPTOP`, `DESKTOP`, `TABLET`, `SMARTPHONE`, `ALLINONE`, `COMMSDEVICE` (SIM card — see email wording below), `BROADBANDHUB`.
- `KitStorageType`: `HDD, SSD, HYBRID, UNKNOWN`.
- `KitStatus` — the refurbishment pipeline, in declared order (stage meanings *inferred* from names; the three `DISTRIBUTION_*` values are confirmed "terminal" by code — see cascade below):

| Status | Stage | Meaning |
|---|---|---|
| `DONATION_NEW` | intake | just donated (default on create) |
| `PROCESSING_START` | refurb | work started |
| `PROCESSING_WIPED` | refurb | data wiped |
| `PROCESSING_OS_INSTALLED` | refurb | OS installed |
| `PROCESSING_STORED` | refurb | refurbished, in storage |
| `ALLOCATION_READY` | allocation | ready to allocate |
| `ALLOCATION_QC_COMPLETED` | allocation | final quality check passed |
| `ALLOCATION_DELIVERY_ARRANGED` | allocation | delivery booked |
| `DISTRIBUTION_DELIVERED` | terminal | with the client |
| `DISTRIBUTION_RECYCLED` | terminal | scrapped/recycled |
| `DISTRIBUTION_REPAIR_RETURN` | terminal | returned for repair (*inferred*) |

**Kit ↔ request assignment:** `Kit.deviceRequest` FK; `DeviceRequest.addKit/removeKit` maintain both sides. Bulk assignment: mutation `assignKitsToDeviceRequest(deviceRequestId, kitIds)` moves kits (detaching them from any previous request). `DeviceRequest.kitCount` is a `@Formula` subquery count.

**Status guards** (`services/*GuardService.kt`). Three server-side checks run when a kit's status changes. Each has a feature flag that means ENFORCE, seeded **off = shadow mode**: the change is checked and logged, but allowed. When the flag is on, the save is rejected. (One block per guard; if this list grows much, a table may read better again.)

**`WipeCertGuardService`** (#68)
- **Flag:** `wipe-cert-enforcement` (seeded by V26.07.20.1000)
- **Blocks moving into:** `PROCESSING_OS_INSTALLED`, `PROCESSING_STORED`, the 3 `ALLOCATION_*`, `DISTRIBUTION_DELIVERED`; and assigning the kit to a request
- **Applies to:** drive-bearing kits (`LAPTOP`, `DESKTOP`, `ALLINONE`) with no `wipeCertReference` and no `wipeCertExemption` (e.g. `NO_DRIVE`)
- **Called from:** `updateKit`, `updateKits`, `autoUpdateKit`, the REQUEST_COMPLETED cascade, `assignKitsToDeviceRequest`
- **Error to the client:** `WipeCertMissingException` → BAD_REQUEST

**`BlockingFlagGuardService`** (#90)
- **Flag:** `blocking-flag-enforcement` (seeded by V26.07.22.1100)
- **Blocks moving into:** the 3 `ALLOCATION_*`, `DISTRIBUTION_DELIVERED`; and assigning the kit to a request
- **Applies to:** any kit with a blocking sub-status flag ticked (`wipeFailed`, `installationOfOSFailed`, `needsFurtherInvestigation`, `needsSparePart`, `lockedToUser`)
- **Called from:** same as the wipe-cert guard
- **Error to the client:** `BlockingFlagSetException` → BAD_REQUEST

**`BatteryHealthGuardService`** (#264)
- **Flag:** `battery-health-enforcement` (seeded by V26.11.04.1000)
- **Blocks moving into:** the 3 `ALLOCATION_*` only (`DISTRIBUTION_DELIVERED` stays open)
- **Applies to:** `LAPTOP`, `TABLET`, `SMARTPHONE` with battery health ≤ 50 (`THRESHOLD_PERCENT`) or no reading
- **Called from:** kit mutations only: `updateKit`, `updateKits`, `autoUpdateKit`
- **Error to the client:** `BatteryHealthTooLowException`; no dedicated handler yet, so it reaches signed-in staff through `CustomErrorHandlerConfig`

The dashboard mirrors these on the device form, the Update Scanner and Bulk Update (dashboard #232, #449), but the server is the enforcement point.

**Audit:** `@Audited` with audit tables `kit_audit_trail`, `donors_audit_trail`, `device_requests_audit_trail`, `referring_organisations*_audit_trail`, `donorParents_audit_trail`; revision metadata in `custom_rev_info` where `CustomRevisionEntityListener` stamps `customUser = "email|name"` of the acting user. JSONB fields, formula counts, and note collections are `@NotAudited`.

**Kit equality:** `equals`/`hashCode` are id-based; kits are persisted before entering sets, so hashes are stable.

## Device request domain

### Status lifecycle (`DeviceRequestStatus`)

| Status | How it's reached |
|---|---|
| `NEW` | created via public `createDeviceRequest` (default) |
| `PROCESSING_EQUALITIES_DATA_COMPLETE` | Typeform webhook confirms the equalities form (see intake protocol) |
| `PROCESSING_COLLECTION_DELIVERY_ARRANGED` | staff/calendar-sync set (*inferred*: booking made) |
| `PROCESSING_ON_HOLD` | staff set (*inferred*) |
| `REQUEST_COMPLETED` | staff set — **triggers the kit-archival cascade below** |
| `REQUEST_COLLECTION_DELIVERY_FAILED` | staff/calendar-sync set (*inferred*) |
| `REQUEST_DECLINED` | staff set, or **auto-set** by the 20-minute stale-intake sweeper |
| `REQUEST_CANCELLED` | staff set |

### Two-step intake protocol (the `correlationId` dance)

1. Public form calls `createDeviceRequest` (no auth). Checks run in this order:
   - **per-IP throttle** (`PublicCreateThrottle`; staff exempt);
   - **the referee's open-request cap, per borough group** (`RefereeRequestLimitService`, dashboard #179): the group's limit, or an organisation-level exception, counted only against that group's boroughs. Falls back to `DEFAULT_REQUEST_LIMIT = 3` overall when `borough-availability-rules` is off or no group governs the borough. Throws `ExceededDeviceRequestLimitException` → BAD_REQUEST, naming the scope (e.g. "in Tower Hamlets");
   - **the organisation's yearly membership allowance** (#311, `MembershipLimitReachedException`);
   - **the requested device types must be offered in the borough** (#367, `DeviceTypeNotOfferedException`).

   The request is then saved `NEW` with a random `correlationId` (`Random.nextLong(1, MAX)`), which marks it "equalities data pending".
2. The applicant is sent to a Typeform (equalities monitoring form) carrying `corr_id` as a hidden field.
3. Typeform POSTs to `/typeform/hook` (`TypeformWebhookController`). The HMAC-SHA256 signature header `Typeform-Signature` is verified against `TYPEFORM_KEY` (constant-time compare). On match by `corr_id`: status → `PROCESSING_EQUALITIES_DATA_COMPLETE`, `correlationId` cleared, acknowledgement email sent.
4. Sweeper `DeclineIncompleteDeviceRequests` (`@Scheduled(cron = "0 */20 * * * *", zone = "UTC")` — every 20 min) finds requests still holding a `correlationId` older than 20 minutes, sets `REQUEST_DECLINED`, clears the id, and emails the contact a declined notice. So: **a request that never completes the Typeform is auto-declined within ~20–40 minutes.**

`correlationId` is `@NotAudited`; a non-null value always means "Typeform pending".

**Contact minting (closed):** `createReferringOrganisationContact` used to be public and deduped only on exact (fullName, email, org), so a caller could mint a fresh contact to sidestep the cap (accepted risk, 2026-07-03). It has been staff-only since #303 (2026-10-24; now `app:admin` or `write:referees`, #348). History in **techaid-failure-archaeology**.

### Request payload fields

- `deviceRequestItems` (embedded counts): `phones, tablets, laptops, allInOnes, desktops, other, commsDevices, broadbandHubs`. `commsDevices` = SIM cards — the email formatter renders it as "SIM card (6 months, 20GB data, unlimited UK calls)". `broadbandHubs` = broadband hubs.
- `deviceRequestNeeds` (embedded): `hasInternet, hasMobilityIssues, needQuickStart`.
- `clientRef` (org's client reference), `borough`, `details` (TEXT), `isSales` (NOT NULL, default false; sales vs charity distribution — *inferred*), `isPrepped`.
- Collection logistics: `collectionDate: Instant?`, `collectionMethod` (`COLLECTION | DELIVERY | UNKNOWN`), `collectionContactName`.

### The two update mutations differ on null handling — do not confuse them

- `updateDeviceRequest` (dashboard, full-replace): an explicit null `collectionDate` **clears** the stored date (deliberate; PR #45). Other nullable fields fall back to the existing value.
- `synchronizeCollectionDataForDeviceRequest` (partial merge): every field including `collectionDate` keeps the old value when null. Caller is a **Google Apps Script calendar sync** authenticating with an Auth0 client-credentials token that must carry `write:requests` (since #348, 2026-11; `write:organisations` no longer passes).

### REQUEST_COMPLETED cascade

In `updateDeviceRequest`, when status transitions *to* `REQUEST_COMPLETED` (from anything else): every kit on the request whose status is not already one of `DISTRIBUTION_DELIVERED / DISTRIBUTION_RECYCLED / DISTRIBUTION_REPAIR_RETURN` is set to `DISTRIBUTION_DELIVERED` **and** `archived = true`.

### AdminConfig (public request-form switches)

`admin_config` is a singleton row (id = 1) of booleans: `canPublicRequestSIMCard / Laptop / Phone / BroadbandHub / Tablet / Desktop`. Query `adminConfig` is **public** (the form reads it to show/hide device types); mutation `updateAdminConfig` requires `app:admin`. Enforcement is dashboard-side only — the API does not itself reject a `createDeviceRequest` containing a disabled type (verified: no check in `DeviceRequestMutations`).

## Referring organisations

- **"Open request" has exactly one definition: `CLOSED_REQUEST_STATUSES` in `DeviceRequestModels.kt`** — a request is closed iff its status is `REQUEST_COMPLETED`, `REQUEST_DECLINED` or `REQUEST_CANCELLED`; everything else is open. Its twin `CLOSED_REQUEST_STATUSES_SQL` is the same set as a SQL literal, because Hibernate `@Formula` and Spring Data `@Query` are annotations whose arguments must be compile-time constants and enum property access is not one (a `const val` string is). Don't reintroduce a hardcoded status list — use one of those two. `RequestCountSemanticsTest` asserts the SQL literal and the Kotlin set never drift.
- **`REQUEST_COLLECTION_DELIVERY_FAILED` is OPEN.** Settled by the team on 2026-07-30 (Cat Smith, Steve Woolnough, Mahi Nair — issue #120): the referrer gets two weeks to rebook, the device stays assigned until they do, and only then is the request closed by hand — so it should keep consuming one of their three slots and keep the onus on them. PR #118 assumed the opposite (closed) and was reverted in #121; the settled answer went the other way, bringing the demand query and the delivery-slots screen up to match the formulas rather than the reverse.
- `ReferringOrganisation`: name, website, phoneNumber, `archived` (Y/N). `requestCount` `@Formula` counts **open** requests across its contacts. It counted only `status='NEW'` until PR #113; since `NEW` is transient (nothing rests in it), that rendered 0 for every organisation.
- `ReferringOrganisationContact`: fullName, email, phoneNumber, address, `archived`. Its `requestCount` `@Formula` applies the same closed set to that one contact, and **this is the count the per-referee request cap checks** (`RefereeRequestLimitService`). The org-level and contact-level formulas must be kept in step — the same field name has to mean the same thing at both levels (PR #113).
- The three places that draw the open/closed line, all now sharing the constant: `DeviceRequestRepository.requestCount()` (system-wide outstanding device demand, the dashboard landing page), the two `requestCount` `@Formula` fields (org/contact records **and** the per-referee request cap), and `DeliveryAdminQueries` (`matchedRequestOpen`, the "closed" badge on the delivery-slots screen).
- Public typeahead surfaces (both unauthenticated, both return **projections**, not entities):
  - `referringOrganisationsPublic(where: ReferringOrganisationPublicWhereInput)` → `{id, name}` only; filter restricted to `name` + `archived` (tightened 2026-07, PR #48). Since #352 an anonymous caller gets only a name `_contains` of 3+ characters and a per-IP budget (staff scopes are exempt from both), and every caller gets at most 50 results, ordered by name.
  - `referringOrganisationContactsPublic(where: ReferringOrganisationContactPublicWhereInput)` → `{id, fullName}` only; filter allows `email`, nested `referringOrganisation`, `archived`, AND/OR/NOT — the public form uses email lookup to find an existing referee (*inferred*).
- `createReferringOrganisationContact` is staff-only (`write:referees` or `app:admin`; the public form sends unknown referees to a Typeform); returns the existing contact if (fullName, email, org) matches. `createReferringOrganisation` is **not** public (requires `write:organisations`; the form's inline org-creation path was removed from the dashboard 2026-07).

### Membership (#311) (`MembershipAllowanceService`, `MembershipModels.kt`)
- **Tiers:** `FREE` 10, `TIER_1` 20, `TIER_2` 40, `TIER_3` uncapped (requests per membership year).
- **Stored on `ReferringOrganisation`:** `membershipTier` (default `FREE`), `membershipStartDate`, `membershipEndDate` (paid tiers; null = start + 1 year).
- **The year:** a paid tier counts only inside its own [start, end] dates. `FREE`, and a paid tier that has lapsed or not yet started, uses the rolling **1 February** year (Europe/London dates). Worked out on read, with no job; the stored tier is never changed by a lapse.
- **What counts:** every request created in the period except `REQUEST_DECLINED` and `REQUEST_CANCELLED` (`MEMBERSHIP_NON_COUNTING_STATUSES`), archived contacts included.
- **Over the limit:** `admin_config.membershipOverLimitMode`: `GRACE` (default) accepts up to `membershipGraceRequests` more (default 2); `BLOCK` refuses. A refusal is `MembershipLimitReachedException`, with `extensions.code = MEMBERSHIP_LIMIT_REACHED`.
- **Enforcement:** only while the `membership-support` flag is on. The migration set every organisation to `FREE`, so it stays off until staff have reviewed tiers. Reading allowances isn't gated.

## Notes & audit trails

| Note entity | Table | Attached to | Created via | Deleted via (scope) |
|---|---|---|---|---|
| `Note` | `note` | Kit | `createNote`/`updateNote` or inline in kit mutations (`write:kits`) | `deleteNote` (`write:kits`) |
| `DeviceRequestNote` | `device_requests_notes` | DeviceRequest | inline in `updateDeviceRequest` | `deleteDeviceRequestNote` (`write:requests`) |
| `ReferringOrganisationNote` | `referring_organisations_notes` | Organisation | inline in `updateReferringOrganisation` | `deleteReferringOrganisationNote` (`write:organisations`) |
| `ReferringOrganisationContactNote` | `referring_organisation_contacts_notes` | Contact | inline in `updateReferringOrganisationContact` (added 2026-06, PR #47) | `deleteReferringOrganisationContactNote` (`write:referees`) |

All notes carry `content` (≤4096), timestamps, and `volunteer` (author's name-or-email string). Note collections render newest-first (`@SQLOrder("updatedAt DESC")`).

Envers history is exposed to the dashboard via `kitAudits` (`app:admin` or `admin:kits`, `KitAuditTrailQueries.kt`) and `deviceRequestAudits` (`app:admin` or `admin:organisations`, `DeviceRequestAuditTrailQueries.kt`). Each revision row includes the acting user from `custom_rev_info`.

Delivery bookings (`DeliveryBooking`, `delivery_bookings`) are **not** Envers-audited. The client's personal data on a booking (`first_name`, `surname`, `email`, `phone`, `address`, `access_notes`) and the admin's `exception_reason` are overwritten by `gdpr.performgdprcleanup()` 52 weeks after `delivery_date` (V26.12.16.1100). The row is kept, so window capacity and delivery history survive. See **techaid-database-operations** → GDPR machinery.

## Auth0 permission scope inventory — THE "what scope do I need" table

Security model: everything is `permitAll()` at the HTTP layer; authorization = per-method/class `@PreAuthorize`. **No annotation ⇒ anonymous.** (Why, and the incidents this caused → **techaid-architecture-contract** / **techaid-failure-archaeology**.)

| Scope | Grants |
|---|---|
| `read:kits` | `kits`, `kitsConnection`, `kit`, `statusCount`, `typeCount`, `getAttributes` |
| `write:kits` | `createKit`, `quickCreateKit`, `updateKit`, `updateKits` (bulk), `autoCreateKit`, `autoUpdateKit`; kit-note create/update/delete |
| `delete:kits` | `deleteKit` |
| `read:requests` (or `app:admin`) | `deviceRequests`, `deviceRequestConnection`, `deviceRequest` |
| `write:requests` | `updateDeviceRequest`, `synchronizeCollectionDataForDeviceRequest` (calendar sync!), `assignKitsToDeviceRequest`, `deleteDeviceRequestNote`; also `referringOrganisationMembershipHint` |
| `delete:requests` | `deleteDeviceRequest` |
| `read:referees` (or `app:admin`) | `referringOrganisationContacts(+Connection, single)`, nested contact `notes` and organisation `membershipContacts` |
| `write:referees` | `createReferringOrganisationContact` (also `app:admin`), `updateReferringOrganisationContact`, `deleteReferringOrganisationContactNote` |
| `delete:referees` | `deleteReferringOrganisationContact` |
| `read:organisations` (or `app:admin`) | `referringOrganisations(+Connection, single)`; delivery admin reads |
| `write:organisations` | `createReferringOrganisation`, `updateReferringOrganisation`, `deleteReferringOrganisationNote`; the delivery admin mutations (by design, #265) |
| `delete:organisations` | `deleteReferringOrganisation` |
| `read:donors` (or `app:admin`) | `donors`, `donorsConnection`, `donor` |
| `write:donors` / `delete:donors` | `createDonor`, `updateDonor` / `deleteDonor` |
| `read:donorParents` (or `app:admin`) | `donorParents(+Connection, single)` |
| `write:donorParents` / `delete:donorParents` | create/update / delete donor parents |
| `read:users` | `users`, `user`, `roles`, `role` (Auth0 Management API proxy) |
| `write:users` | `assignRoles`, `removeRoles`, `deleteUser`, `removePermissions` |
| `read:content` | `posts`, `postsConnection`; also unlocks `secured` posts on public `post` |
| `write:content` | `createPost`, `updatePost`, `deletePost` |
| `app:admin` | `updateAdminConfig`; also accepted wherever listed above |
| any authenticated user | `requestCount` (returns null anonymously) |
| `admin:organisations`, `admin:donorParents` | Audit history, checked on the server: `referringOrganisationAudits`, `donorParentAudits` (each also admits `app:admin`), plus `admin:organisations` for `deviceRequestAudits` (there is no `admin:requests`). ADMINISTRATOR only |
| `admin:referees`, `admin:donors` | Audit history, checked on the server: `referringOrganisationContactAudits`, `donorAudits` (each also admits `app:admin`), #266. Created in Auth0 2026-12-04, ADMINISTRATOR only; in the dev:tech wildcard |
| `admin:kits` | `kitAudits` (also admits `app:admin`); the dashboard hides the kit audit tab without it |

### Public (unauthenticated) surface — keep this list in your head

`createDeviceRequest` · `submitEqualities` · `submitDeliveryBookingPublic` · `referringOrganisationsPublic` · `referringOrganisationContactsPublic` · `deliveryAvailabilityPublic` · `deliveryBookingEligibilityPublic` · `boroughAvailabilityPublic` · `featureFlagsPublic` · `adminConfig` (query) · `buildInfo` · `post` (published, non-secured only; #301) · `requestCount` (null when anonymous) · `taskAlerts` (empty list when anonymous) · `POST /typeform/hook` (HMAC-gated) · `/actuator/health` (status only). `createReferringOrganisationContact` is no longer on it (staff-only since #303). **The dated, authoritative list, with each item's risks, is the baseline in techaid-attack-surface-review: re-run its Pass 1 rather than trusting this line.** Anything you add without `@PreAuthorize` joins this list silently — write a `PublicSurfaceAuthorizationTest` case for every new resolver (see **techaid-validation-and-qa**).

## Email flows (`MailService.kt`, templates in `src/main/resources/templates/email/`)

| Trigger | Template | Subject |
|---|---|---|
| Typeform completes intake (`acknowledgeSubmission`) | `device-request-acknowledged.html` | "Community TechAid: Device Request Acknowledged" |
| 20-min sweeper declines (`notifyDeclinedRequest`) | `device-request-declined.html` | "Community TechAid: Device Request Declined" |
| A delivery is booked on the public booking page (`submitDeliveryBookingPublic`, `DeliveryService`) | `delivery-confirmation.html`, with a calendar invite (`.ics`) attached | "Community TechAid: Your device delivery is booked — <day>" |
| Weekly task-alerts digest (`TaskAlertDigestJob`, Thursdays 10:00 Europe/London; #334) | `task-alert-digest.html` | "TaDa weekly: …" |

The first two go **to the referring contact's email**; the delivery confirmation goes to **the email given on the booking**; all three are **BCC'd to `gmail.bcc-address`** (default `distributions@communitytechaid.org.uk`). The digest goes to `admin_config.taskAlertDigestRecipients` (no BCC), and only when `taskAlertDigestEnabled` is on (off by default); the UAT/test "send now" ignores that toggle. All are sent from `gmail.address` (default `communitytechaid@gmail.com`). Transport = Gmail API with OAuth refresh token (no SMTP). **Master switch `gmail.enabled` / `GMAIL_ENABLED` (default false)** — when off, senders return silently; send failures are logged, never thrown. `fragments.html` holds shared layout. There is no other outbound email in the codebase (verified 2026-12-10: only `DeviceRequestService`, `DeliveryService` and `TaskAlertDigestService` call `mailService`).

## GraphQL schema map (SDL file → resolver home)

Endpoint `/graphql` (GraphiQL not exposed). Custom scalars in `root.graphqls`: `Long`, `BigDecimal`, `Instant`, and **`LenientString`** — a String that also accepts JSON numbers/booleans and stringifies them; applied ONLY to `lotId`, `locationCode`, `serialNo` on kit *inputs* (bulk-import cells are often numeric). Never redefine the built-in `String` (that failed once — see **techaid-failure-archaeology**). Filter inputs (`TextComparison`, `IntegerComparison`, `TimeComparison`, AND/OR/NOT composition) are declared in `filters.graphqls` and built into QueryDSL predicates by classes in `cta.app.graphql.filters`.

| SDL file | Resolvers |
|---|---|
| `root.graphqls` | `GlobalQueries` (`location`, `buildInfo`) + shared types |
| `kits.graphqls` | `KitQueries`, `KitMutations`, `NoteMutations` |
| `kitAuditTrail.graphqls` | `KitAuditTrailQueries` |
| `deviceRequests.graphqls` | `DeviceRequestQueries`, `DeviceRequestMutations` |
| `deviceRequestAuditTrail.graphqls` | `DeviceRequestAuditTrailQueries` |
| `deviceRequestNotes.graphqls` | `DeviceRequestNoteMutations` |
| `donors.graphqls` / `donorParents.graphqls` | `DonorQueries/Mutations`, `DonorParentQueries/Mutations` |
| `referringOrganisations.graphqls` (+`Notes`) | `ReferringOrganisationQueries/Mutations`, `ReferringOrganisationNoteMutations` |
| `referringOrganisationContact.graphqls` (+`ContactNotes`) | `ReferringOrganisationContactQueries/Mutations`, `ReferringOrganisationContactNoteMutations` |
| `adminConfig.graphqls` | `AdminConfigQueries/Mutations` |
| `users.graphqls` | `UsersGraph.kt` (`UserQueries`, `UserMutations`, `RoleResolver`, `UserResolver` — Auth0 proxy; nested Role.permissions/users via `@SchemaMapping`) |
| `blog.graphqls` | `BlogGraph.kt` |
| `boroughAvailability.graphqls` | `BoroughAvailabilityQueries/Mutations` (`boroughAvailabilityPublic`, `boroughGroups`, `stockLevels`, `referrerLimitExceptions`, `saveBoroughAvailability`) |
| `delivery.graphqls` | `DeliveryQueries/Mutations` — the public booking page (`deliveryAvailabilityPublic`, `deliveryBookingEligibilityPublic`, `submitDeliveryBookingPublic`) |
| `deliveryAdmin.graphqls` | `DeliveryAdminQueries/Mutations` — delivery windows, blocked dates, day↔borough, config, admin bookings |
| `equalities.graphqls` | `EqualitiesMutations` (`submitEqualities`) |
| `featureFlags.graphqls` | `FeatureFlagQueries/Mutations` (`featureFlags`, `featureFlagsPublic`, `updateFeatureFlag`) |
| `membership.graphqls` | `MembershipHintQueries` (`referringOrganisationMembershipHint`) + `MembershipResolvers` (`@SchemaMapping` on `ReferringOrganisation`) |
| `settingChanges.graphqls` | `SettingChangeQueries` (`settingChanges`: admin-panel change history) |
| `taskAlerts.graphqls` | `TaskAlertQueries/Mutations` (`taskAlerts`, `sendTaskAlertDigest`) |
| `filters.graphqls` / `notes.graphqls` | shared inputs/types only |

## Minor models

- **Blog** (`Post` / `posts` table, `BlogGraph.kt`): title/slug/content, `published`, `secured` (secured posts need `read:content` even on the public `post` query). Likely legacy CMS for site content; dashboard usage unconfirmed — treat as vestigial until proven otherwise (*uncertain*).

## Provenance and maintenance

Authored 2026-07-03 against dev @ 76b092f by the outgoing maintainer; all enums, scopes, guards, formulas, and flows read directly from source. Refreshed 2026-12-10 against `dev` (HEAD `698e505`): kit status guards, `createDeviceRequest` checks (per-borough-group cap, membership, device offer), membership, public surface, emails, schema map. Re-verify volatile facts:

- Enums: `grep -n "enum class" src/main/kotlin/cta/app/*.kt` then read the bodies.
- Scope table: `grep -rn "PreAuthorize" src/main/kotlin --include="*.kt"` — diff against the table above; any resolver WITHOUT a hit is public.
- Public surface: run `PublicSurfaceAuthorizationTest` (`./gradlew test --tests '*PublicSurfaceAuthorizationTest'`).
- Request limit: `grep -rn "DEFAULT_REQUEST_LIMIT" src/main/kotlin` (fallback 3; per-group limits are set on the admin screen).
- Sweeper cadence: `grep -n "Scheduled" src/main/kotlin/cta/app/schedulingtasks/*.kt` (20 min as of 2026-07-03).
- LenientString reach: `grep -n "LenientString" src/main/resources/graphql/*.graphqls` (kit inputs only as of 2026-07-03).
- Email flows: `grep -rn "templateEngine.process\|sendMessage" src/main/kotlin --include="*.kt"`.
