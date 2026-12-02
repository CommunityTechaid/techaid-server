---
name: techaid-attack-surface-review
description: Load when asked for a security review, an attack-surface review, "what can an anonymous caller reach", or before merging any change that adds or alters a public (unauthenticated) GraphQL field, a public mutation's RETURN TYPE, a servlet filter, a rate limiter, a webhook, an actuator/ingress setting, or a config flag/env var that gates a security control. Runs the three-pass attack-surface method (default reachability, early reachability, configuration interaction) against techaid-server and compares the result with the recorded baseline below. Also load when triaging a CVE to decide whether a vulnerable library is reachable from the public surface.
---

# TechAid Server — Attack Surface Review

Reducing what an anonymous caller can reach lowers the risk from every bug in that code,
including ones nobody has found yet. This skill adapts the three-pass method from Anthropic's
Frontier Red Team post "Using Claude to reduce the attack surface of code" (2026-10-20) to this
codebase, and records the last baseline so a re-run reports a **diff**, not a fresh essay.

Read `techaid-architecture-contract` first: security here is **default-open**. Every request is
`permitAll` at the filter chain, and protection lives in per-method `@PreAuthorize`. So the
public surface is "everything that is NOT annotated", which no allow-list records.

## When NOT to use this skill
- Fixing a specific known vulnerability: use `techaid-debugging-playbook` and `techaid-validation-and-qa`.
- Dependency CVE volume / Dependabot hygiene: that is `.github/workflows/security-scan.yml` and
  `dependency-submission.yml`. Use this skill only for the *reachability* question about one CVE.

## The method: three passes, each from a fresh context

Run each pass as a separate subagent with an empty context. Pass on only a short summary of the
previous pass (its inventory table). This mirrors the source method and stops one pass's framing
from steering the next. All passes are **read-only**. Never probe UAT or prod to "confirm" a
finding: a probe from Tony's machine is allowlisted at Cloudflare and proves nothing (see memory),
and a probe of a public mutation writes real rows.

### Pass 1: Default reachability (what is reachable at all)
Enumerate, in the production config:
1. HTTP: the `UnknownPathFilter` allow-list (`RequestFilterConfig.kt`), every
   `@RestController`/`@Controller` mapping, actuator exposure in `application.yml`.
2. GraphQL roots: every Query/Mutation field in `src/main/resources/graphql/*.graphqls`, matched
   to its resolver. Unannotated means public.
3. **Nested reachability, which is the step most often missed.** For every type a public field
   *returns*, walk its schema fields recursively. Any `@SchemaMapping` without auth, and any
   JPA association exposed in the schema, is reachable from that public root.
   `enable_lazy_load_no_trans: true` means lazy collections load after the transaction, so
   "it's lazy" is not a gate. `PublicSurfaceAuthorizationTest` checks only top-level fields.
4. For each item, decide whether the dashboard's public journey uses it. Grep the dashboard
   **source** at `D:/Code/techaid-dashboard/src` for the operation and the fields it selects.
   Reachable but unused is the finding class this pass exists for.

### Pass 2: Early reachability (what runs before authorisation decides)
Walk an anonymous request in order: ingress (ACA origin FQDN bypasses Cloudflare) → Tomcat
limits → servlet filters by `@Order` → Spring Security filters → Jackson body parse → GraphQL
interceptors → parse/validate (depth, complexity, alias limits) → scalar coercion → argument
binding (happens BEFORE the `@PreAuthorize` proxy) → resolver. For each step, record what it
parses, allocates, logs or writes, and whether an attacker controls its size.

### Pass 3: Configuration interaction (what silently weakens a control)
Inventory every env var / yml key / feature-flag row that gates a security control (see
`techaid-config-and-flags`). For each control, list the combinations under which it does
nothing **without an error or a startup failure**. Also check:
- Does `RequiredConfigurationCheck` refuse to start on the dangerous value?
- Does a flag row gate only the frontend while an env var decides server enforcement?
- Does a renamed/deprecated property name get silently ignored?

### Every finding must carry
`what` · `evidence (file:line)` · `abuse scenario` · `smallest gate` · `does the gate change
intended behaviour (grep the dashboard)` · `verified how (code read / test / trace)`.
A finding is **CONFIRMED** only when a failing test shows it (see `techaid-validation-and-qa`;
schema-shape issues need a GraphQL-level test, not a controller-method test). Otherwise it is
**STATIC**. Gates that change non-default or intended behaviour go to Tony; do not merge them.

## Baseline: 2026-12-01 (static; dev at 6.2.1, c2d9bdf; statuses updated 2026-12-02 for dev after S#400; prod 6.2.0)

Re-runs should report changes against this table, then update it.

**Public roots (intended):** `buildInfo`, `adminConfig`, `featureFlagsPublic` (returns *all*
flags), `boroughAvailabilityPublic`, `requestCount` (null unless authenticated),
`referringOrganisationsPublic` (anonymous: name `_contains` of 3+ chars only, max 50 results,
per-IP throttled 60/10 min; staff exempt, #352), `referringOrganisationContactsPublic` (exact email,
max 10; org filter is id-only since #400; the old 2,387-name enumeration is fixed) with nested
public fields `requestLimitStatus` (#336) and `membershipAllowance`, `deliveryAvailabilityPublic`,
`deliveryBookingEligibilityPublic`, `submitDeliveryBookingPublic`, `createDeviceRequest`
(returns `DeviceRequestPublic`, per-IP throttled), `submitEqualities` (anonymous, authorised only
by the request's correlation ID; per-IP throttle 20/h shared with the `public-create` enable
switch; writes the Sheet and sends the acknowledgement email; not gated on the
`native-equalities-form` flag, by design), `post` (published only for callers without
`read:content`); `createReferringOrganisationContact` is STAFF-ONLY since #303 (the public form
routes unknown referees to Typeform); HTTP `/`, `/actuator/health|info`, `/typeform/hook`
(HMAC, constant-time), `/login` 404 unless `AUTH_FORM_LOGIN_ENABLED=true` (#386). Introspection
is off (`GraphQlIntrospectionDisabledTest`).

| # | Sev | Finding | Status |
|---|---|---|---|
| A | Critical | Public create mutations returned full entities, so nested selection reached other referees' PII and staff notes anonymously. Fixed by narrow return types (`ReferringOrganisationContactPublic`, `DeviceRequestPublic`) and an auth gate on `ReferringOrganisationContact.notes`; pinned by `PublicMutationReturnShapeTest`. **Lesson:** a top-level auth test cannot see nested reach; every public root needs a nested-selection test. | FIXED in prod 5.0.2 (#290), 2026-10-24 |
| B | High | Public write paths had no throttle; device-offer rules (adminConfig ∩ borough matrix) were enforced only in the browser; `borough` is client-chosen. | Throttle FIXED (#300). Server-side offer enforcement FIXED on dev (#367/#369). Residual (Low, under the accepted "caught at fulfilment" reasoning): a blank or unrecognised borough skips the borough matrix, and a DB read failure fails open (`RefereeRequestLimitService.groupFor`, `PublicDeviceOfferService`). |
| C | Medium | Booking rate limiter keyed on `CF-Connecting-IP`, attacker-set at the origin FQDN; limiter map unbounded. | FIXED on dev (#295): header trusted only from Cloudflare peer ranges, map pruned and capped. Residual: unverified whether ACA ingress appends or replaces a client `X-Forwarded-For`; restricting ingress to Cloudflare ranges would close it and the origin bypass. |
| D | Medium | No GraphQL cost limit (depth 15 only): aliasing an expensive public field = targeted DoS. | FIXED on dev (#297): ≤20 root fields, complexity ≤300, parser maxTokens 1000, sized at 4-5x the largest real dashboard document. Note: complexity counts a named fragment once however often it is spread; the root-field cap is what bounds repeated resolvers. Variables are not counted by maxTokens or complexity (see H). `deliveryAvailabilityPublic` still un-throttled. |
| E | Low | `post` served drafts; public `orderBy` accepted any property path (QueryDSL CVE-2024-49203 was NOT reachable: Spring Data validates sort paths); `GraphQlTelemetryInterceptor` logs all variables (PII) on error; Turnstile fails open on network error. | Drafts FIXED (#301), public orderBy allow-listed (#299). Variable logging OPEN except `submitEqualities` (redacted, #383); still unbounded and repeated per error. OPEN: Turnstile fail-open, authenticated orderBy not allow-listed (low value: injection unreachable). |
| F | Low | `server.max-http-header-size: 50MB` was inert under Boot 4.1 (deprecated name). | FIXED on dev (#400): removed; prod has always run the 8KB default. `ServerConfigBindingTest` pins it. |
| G | Medium | Rate limiters refused every new caller once they held 10,000 keys, and IPv6 callers were keyed by full address, so one /64 could fill the map. | FIXED on dev (#400): IPv6 keyed by /64 (`ClientIpResolver.rateLimitKey()`). The cap still fails closed when full. |
| H | Medium | `referringOrganisationContactsPublic` accepted the full admin organisation filter and had no throttle. | FIXED on dev (#400): org filter is id-only (`ReferringOrganisationContactPublicOrganisationInput`). |
| I | Low | `submitEqualities` is `@Transactional` across the Google token refresh, the Sheets POST (15s timeouts) and the Gmail send, so slow Google holds pool connections (default 10). Each submit needs a fresh correlation ID from the throttled `createDeviceRequest`. | OPEN (STATIC). Gate: do the Google/Gmail calls outside the transaction. |
| J | Low | The `createDeviceRequest` refusal message gives a referee's open-request count, borough scope and limit to any caller (`requestLimitStatus` was built to hide that count). | OPEN (STATIC). Gate changes dashboard copy (`org-request.ts` parses the number, with a fallback), so it is Tony's decision. |
| K | Low | Public delivery operations reveal which borough a request is in: `submitDeliveryBookingPublic` names the borough before checking eligibility, and `deliveryAvailabilityPublic` (un-throttled) hints at it. Only while borough scheduling is on. | OPEN (STATIC). Gate: check eligibility first, or a generic message for anonymous callers. |
| L | Info | The correlation ID (the only thing that authorises `submitEqualities`) comes from `kotlin.random.Random`, not a secure generator. 63 bits, so guessing is impractical. | OPEN (STATIC). Gate: `SecureRandom`. |

**Config interactions:** `DELIVERY_BOOKING_ENFORCE_FLAG=false` (default) makes the
delivery-booking flag frontend-only. `TURNSTILE_ENABLED` defaults false. The `local` profile
exposes all actuator endpoints anonymously (safe only while prod never activates `local`).
`X-Auth-Admin-Secret` does NOT fail open (blank rejected in code and at startup; constant-time
compare), but there is no attempt throttling. The startup check only rejects a blank
`AUTH0_ALLOWED_CLIENTS` (#330), not a wrong one, and nothing checks which environment's dashboard
client ID is listed; "Calendar Sync" is in both the UAT and production lists, so if it is one Auth0
application its `write:requests` tokens work in both environments. `AUTH_DEV_TECH_WILDCARD` is
refused at startup outside the `local`/`testing` profiles, but nothing in the repo shows which
profile production runs. `PUBLIC_CREATE_RATE_LIMIT_ENABLED` also switches off the equalities
limiter. No limiter, Turnstile or enforcement flag logs a warning at startup when it is off.

**Not determined statically:** prod values of the env vars above (including
`AUTH0_ALLOWED_CLIENTS`); whether Calendar Sync is one Auth0 application in both environments; ACA
ingress body-size/IP restrictions and any request-body size limit; the database pool size under
load; graphql-java parser token defaults for the resolved version.

## CVE reachability triage (one CVE at a time)
1. Find which artifact pulls the library: `./gradlew dependencyInsight --dependency <name>
   --configuration runtimeClasspath > build/di.log 2>&1` (never pipe gradlew).
2. Find which code calls the vulnerable API, then check whether any caller sits on a path in the
   Pass 1/2 inventory above (public root, pre-auth filter, body parsing).
3. Report one of: **publicly reachable** (name the entry point), **authenticated only**,
   **build/test only**, **not called**. Comment the verdict on the `security-scan` issue.
