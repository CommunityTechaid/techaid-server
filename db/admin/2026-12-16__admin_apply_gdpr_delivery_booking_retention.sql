-- ADMIN-APPLIED counterpart to V26.12.16.1100. Run as techaid_admin against techaid_uat, then
-- techaid_prod (after the promote that carries V26.12.16.1050 + V26.12.16.1100).
--
-- APPLIED TO
--   techaid_uat   2026-12-17 (Claude for Tony; manual cleanup as api_uat, checks 16-18 = 0)
--   techaid_prod  2026-12-17 (Claude for Tony, after the 6.5.0 promote; manual cleanup as api_prod, checks 16-18 = 0)
--
-- WHY THIS EXISTS. gdpr.performgdprcleanup() is owned by techaid_admin and lives in the gdpr
-- schema, on which api_uat/api_prod have no CREATE. V26.12.16.1100 therefore self-gates and no-ops
-- in those environments; the function only changes here.
--
-- ORDER WITH THE DONOR AUDIT-TRAIL SCRIPT. This body is a SUPERSET of
-- 2026-12-16__admin_apply_gdpr_scrub_donor_audit_trail.sql: it starts from that script's body
-- (V26.12.16.1000) and adds only the delivery-booking scrub. Running this one alone therefore
-- also applies the donor audit-trail fix. If both are run, run the donor script FIRST - running it
-- after this one would replace the function with a body that has no booking scrub. The BEFORE
-- section below reports which branches the live function has.
--
-- WHAT IT CHANGES. One added UPDATE, its count, and that count in the summary and the
-- gdpr_cleanup_runs INSERT:
--     UPDATE public.delivery_bookings b
--        SET first_name = 'WIPED - GDPR', surname = '', email = '', phone = '', address = '',
--            access_notes = NULL, exception_reason = NULL
--      WHERE COALESCE(b.delivery_date, b.created_at::date) <= CURRENT_DATE - '52 weeks'
--        AND (<row still holds any of those values>);
-- Rows are scrubbed in place, never deleted; date, window, cta_reference, created_at,
-- admin_exception and booked_by are kept. The summary gains ", N delivery bookings" at the END
-- (the gdpr-retention-* alert rules match the prefix only). The 52-week period is a policy
-- choice; see the V26.12.16.1100 header for the reasoning.
--
-- THIS SCRIPT SCRUBS NOTHING ITSELF. It only replaces the function. The scrub happens on the next
-- run of the cleanup (Friday 18:00 London, the next cold-start catch-up if a run is overdue, or
-- `SELECT gdpr.performgdprcleanup()`). The BEFORE section prints how many bookings that run
-- should scrub; afterwards, gdpr_retention_verification.sql check 17 must show 0.
--
-- PRIVILEGE. The function is SECURITY INVOKER and the in-app job runs it as api_uat/api_prod.
-- delivery_bookings was created by Flyway as the app role, which therefore owns it and can
-- UPDATE it. gdpr_cleanup_runs.delivery_booking_count is added by V26.12.16.1050 (app deploy);
-- the guard aborts if it is missing.
--
-- SAFE TO RUN TWICE. CREATE OR REPLACE, no data change.

\pset pager off
\set ON_ERROR_STOP on

\echo '=== GUARD ==='
DO $$ BEGIN
    IF current_database() NOT IN ('techaid_prod', 'techaid_uat') THEN
        RAISE EXCEPTION 'ABORT: connected to %', current_database();
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                    WHERE table_schema = 'public' AND table_name = 'gdpr_cleanup_runs'
                      AND column_name = 'delivery_booking_count') THEN
        RAISE EXCEPTION 'ABORT: gdpr_cleanup_runs.delivery_booking_count is missing - deploy the app (V26.12.16.1050) first';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                    WHERE table_schema = 'public' AND table_name = 'delivery_bookings'
                      AND column_name = 'exception_reason') THEN
        RAISE EXCEPTION 'ABORT: delivery_bookings.exception_reason is missing - this database predates V26.11.04.1100';
    END IF;
    RAISE NOTICE 'database: %, user: %', current_database(), current_user;
END $$;

\echo '=== BEFORE: branches in the live function (expect donor branch true if the 2026-12-16 donor script ran; booking scrub false) ==='
SELECT position('OR d.name = ''Donor - Erased due to GDPR policy''' IN prosrc) > 0 AS scrubs_erased_donor_audit,
       position('DELETE FROM public.referring_organisation_contacts_notes' IN prosrc) > 0 AS deletes_referee_notes,
       position('UPDATE public.delivery_bookings' IN prosrc) > 0 AS scrubs_delivery_bookings,
       md5(prosrc) AS md5, length(prosrc) AS len
  FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
 WHERE n.nspname = 'gdpr' AND p.proname = 'performgdprcleanup';

\echo '=== BEFORE: delivery bookings past 52 weeks still holding personal data (the next run scrubs these) ==='
SELECT count(*) AS bookings_to_scrub,
       min(COALESCE(delivery_date, created_at::date)) AS oldest,
       (SELECT count(*) FROM public.delivery_bookings) AS bookings_total
  FROM public.delivery_bookings b
 WHERE COALESCE(b.delivery_date, b.created_at::date) <= (CURRENT_DATE - '52 weeks'::interval)
   AND (b.first_name IS DISTINCT FROM 'WIPED - GDPR'
        OR COALESCE(b.surname, '') <> '' OR COALESCE(b.email, '') <> '' OR COALESCE(b.phone, '') <> ''
        OR COALESCE(b.address, '') <> '' OR b.access_notes IS NOT NULL OR b.exception_reason IS NOT NULL);

\echo '=== REPLACE ==='
CREATE OR REPLACE FUNCTION gdpr.performgdprcleanup()
 RETURNS text
 LANGUAGE plpgsql
AS $function$
    DECLARE
      result text;
      donor_archived_count numeric;
      donor_audit_trail_archived_count numeric;
      device_request_details_archived_count numeric;
      device_request_clientref_archived_count numeric;
      device_request_details_audit_archived_count numeric;
      device_request_clientref_audit_archived_count numeric;
      device_request_contact_name_archived_count numeric;
      device_request_contact_name_audit_archived_count numeric;
      device_request_notes_archived_count numeric;
      referring_contact_archived_count numeric;
      referring_contact_audit_archived_count numeric;
      referring_contact_notes_deleted_count numeric;
      delivery_booking_archived_count numeric;
    BEGIN

      UPDATE public.donors d
      SET name = 'Donor - Erased due to GDPR policy',
        email = '',
        phone_number = '',
        post_code = '',
        updated_at = CURRENT_DATE,
        referral = '',
        archived = 'Y'
      FROM gdpr.donors_to_archive dtd
      WHERE d.id = dtd.id;

      GET DIAGNOSTICS donor_archived_count = ROW_COUNT;

      -- V26.12.16.1000: the same "in the retention view OR live row already erased" shape as
      -- the referee audit scrub below. The donors UPDATE above has already written the
      -- sentinel, and gdpr.donors_to_archive excludes sentinel rows, so joining to the view
      -- alone matched nothing. The already-erased branch also reaches every donor erased by an
      -- earlier run. Only audit rows still carrying any PII are touched, so the count is real
      -- and a rerun scrubs nothing.
      UPDATE public.donors_audit_trail dat
      SET name = 'Donor - Erased due to GDPR policy',
        email = '',
        phone_number = '',
        post_code = '',
        referral = ''
      FROM public.donors d
      WHERE dat.id = d.id
            AND (EXISTS (SELECT 1 FROM gdpr.donors_to_archive dtd
                          WHERE dtd.id = d.id)
                 OR d.name = 'Donor - Erased due to GDPR policy')
            AND (dat.name IS DISTINCT FROM 'Donor - Erased due to GDPR policy'
                 OR dat.email <> ''
                 OR dat.phone_number <> ''
                 OR dat.post_code <> ''
                 OR dat.referral <> '');

      GET DIAGNOSTICS donor_audit_trail_archived_count = ROW_COUNT;

      UPDATE public.device_requests
      SET details = 'RECORD DELETED BY SYSTEM - GDPR'
      WHERE updated_at <= (CURRENT_DATE - '26 weeks'::interval)
            AND details <> 'RECORD DELETED BY SYSTEM - GDPR';

      GET DIAGNOSTICS device_request_details_archived_count = ROW_COUNT;

      UPDATE public.device_requests
      SET client_ref = 'WIPED - GDPR'
      WHERE updated_at <= (CURRENT_DATE - '52 weeks'::interval)
            AND client_ref <> 'WIPED - GDPR';

      GET DIAGNOSTICS device_request_clientref_archived_count = ROW_COUNT;

      UPDATE public.device_requests
      SET collection_contact_name = 'WIPED - GDPR'
      WHERE updated_at <= (CURRENT_DATE - '52 weeks'::interval)
            AND collection_contact_name IS NOT NULL
            AND collection_contact_name <> 'WIPED - GDPR';

      GET DIAGNOSTICS device_request_contact_name_archived_count = ROW_COUNT;

      -- Correction 4 applies to the next three statements: the added OR branch keys off the
      -- LIVE row already carrying the sentinel, so these rows can no longer hide behind a
      -- refreshed updated_at. Widening only.
      UPDATE public.device_requests_audit_trail dat
      SET details = 'RECORD DELETED BY SYSTEM - GDPR'
      FROM public.device_requests d
      WHERE dat.id = d.id
            AND (d.updated_at <= (CURRENT_DATE - '26 weeks'::interval)
                 OR d.details = 'RECORD DELETED BY SYSTEM - GDPR')
            AND dat.details <> 'RECORD DELETED BY SYSTEM - GDPR';

      GET DIAGNOSTICS device_request_details_audit_archived_count = ROW_COUNT;

      UPDATE public.device_requests_audit_trail dat
      SET client_ref = 'WIPED - GDPR'
      FROM public.device_requests d
      WHERE dat.id = d.id
            AND (d.updated_at <= (CURRENT_DATE - '52 weeks'::interval)
                 OR d.client_ref = 'WIPED - GDPR')
            AND dat.client_ref <> 'WIPED - GDPR';

      GET DIAGNOSTICS device_request_clientref_audit_archived_count = ROW_COUNT;

      UPDATE public.device_requests_audit_trail dat
      SET collection_contact_name = 'WIPED - GDPR'
      FROM public.device_requests d
      WHERE dat.id = d.id
            AND (d.updated_at <= (CURRENT_DATE - '52 weeks'::interval)
                 OR d.collection_contact_name = 'WIPED - GDPR')
            AND dat.collection_contact_name IS NOT NULL
            AND dat.collection_contact_name <> 'WIPED - GDPR';

      GET DIAGNOSTICS device_request_contact_name_audit_archived_count = ROW_COUNT;

      -- UNCHANGED at 52 weeks, deliberately - see note 0 in this file's header. The
      -- retention spreadsheet says 12 months for this field. Do not "fix" this to 26 weeks
      -- on the strength of #98/#96/#126/PR #130, all of which predate the spreadsheet.
      UPDATE public.device_requests_notes n
      SET content = 'Note content deleted due to GDPR policy'
      WHERE n.updated_at <= (CURRENT_DATE - '52 weeks'::interval)
            AND n.content <> 'Note content deleted due to GDPR policy';

      GET DIAGNOSTICS device_request_notes_archived_count = ROW_COUNT;

      -- Correction 5 (incident 2026-08-12). Retention for a referring contact is now scoped
      -- by ACTIVITY, not by the contact row's own updated_at. A referee's row is only
      -- touched when someone edits the contact itself; it does NOT move when that referee
      -- submits device requests. Keying erasure to it therefore erased referees who had
      -- been referring continuously - including five with deliveries in flight.
      -- gdpr.referring_contacts_to_archive encodes "last activity" the way
      -- gdpr.donors_to_archive already does for donors (max over the child rows).
      UPDATE public.referring_organisation_contacts c
      SET full_name = 'Contact - Erased due to GDPR policy',
        email = '',
        phone_number = '',
        address = ''
      FROM gdpr.referring_contacts_to_archive rca
      WHERE c.id = rca.id
            AND c.full_name <> 'Contact - Erased due to GDPR policy';

      GET DIAGNOSTICS referring_contact_archived_count = ROW_COUNT;

      -- Correction 4, extended: the same already-erased-live-row OR branch applied here.
      -- Correction 4 preserved: "live row already erased OR live row out of retention".
      -- Only the second half changes - it now consults the activity-scoped view. The
      -- already-erased branch is what keeps history erasable once the live row is gone.
      UPDATE public.referring_organisation_contacts_audit_trail cat
      SET full_name = 'Contact - Erased due to GDPR policy',
        email = '',
        phone_number = '',
        address = ''
      FROM public.referring_organisation_contacts c
      WHERE cat.id = c.id
            AND (EXISTS (SELECT 1 FROM gdpr.referring_contacts_to_archive rca
                          WHERE rca.id = c.id)
                 OR c.full_name = 'Contact - Erased due to GDPR policy')
            AND cat.full_name <> 'Contact - Erased due to GDPR policy';

      GET DIAGNOSTICS referring_contact_audit_archived_count = ROW_COUNT;

      -- #374: the notes of an erased referee contact are DELETED (owner decision 2026-11-13),
      -- including contacts erased by earlier runs. Scoped by the contact's own erased marker
      -- and NOTHING else - the same full_name the UPDATE above writes and the audit-trail
      -- scrub's already-erased branch reads. No timestamp, organisation or archived condition:
      -- the 2026-08-12 over-erasure came from a timestamp that did not mean what it seemed to,
      -- and a deleted note cannot be restored without a point-in-time restore. Idempotent:
      -- once an erased contact has no notes there is nothing left to match.
      DELETE FROM public.referring_organisation_contacts_notes n
      USING public.referring_organisation_contacts c
      WHERE n.referring_organisation_contact_id = c.id
            AND c.full_name = 'Contact - Erased due to GDPR policy';

      GET DIAGNOSTICS referring_contact_notes_deleted_count = ROW_COUNT;

      -- V26.12.16.1100: delivery bookings. The client's name, email, phone, address and access
      -- notes, and the admin's free-text exception reason, are overwritten 52 weeks after the
      -- delivery date (the booking's creation time if it has no date). 52 weeks is a POLICY
      -- CHOICE matching the 12 months the retention spreadsheet gives collection_contact_name,
      -- the same person's name on the request; the spreadsheet itself has no delivery row.
      -- To change it, change the one interval below (and check 17 of
      -- gdpr_retention_verification.sql). The row is kept: date, window, cta_reference,
      -- admin_exception and booked_by carry capacity and delivery history. Only rows still
      -- holding any of those values are touched, so the count is real and a rerun scrubs nothing.
      -- delivery_bookings is not Envers-audited, so there is no history table to follow.
      UPDATE public.delivery_bookings b
      SET first_name = 'WIPED - GDPR',
        surname = '',
        email = '',
        phone = '',
        address = '',
        access_notes = NULL,
        exception_reason = NULL
      WHERE COALESCE(b.delivery_date, b.created_at::date) <= (CURRENT_DATE - '52 weeks'::interval)
            AND (b.first_name IS DISTINCT FROM 'WIPED - GDPR'
                 OR COALESCE(b.surname, '') <> ''
                 OR COALESCE(b.email, '') <> ''
                 OR COALESCE(b.phone, '') <> ''
                 OR COALESCE(b.address, '') <> ''
                 OR b.access_notes IS NOT NULL
                 OR b.exception_reason IS NOT NULL);

      GET DIAGNOSTICS delivery_booking_archived_count = ROW_COUNT;

      result = format(
        'GDPR Cleanup: Archived %s inactive donors, %s audit trail donor records, %s device request details, %s device request client refs, %s device request contact names, %s audit device request details, %s audit device request client refs, %s audit device request contact names, %s device request notes, %s referring contacts, %s audit referring contacts, %s referring contact notes, %s delivery bookings',
        donor_archived_count, donor_audit_trail_archived_count,
        device_request_details_archived_count, device_request_clientref_archived_count,
        device_request_contact_name_archived_count,
        device_request_details_audit_archived_count, device_request_clientref_audit_archived_count,
        device_request_contact_name_audit_archived_count,
        device_request_notes_archived_count,
        referring_contact_archived_count, referring_contact_audit_archived_count,
        referring_contact_notes_deleted_count, delivery_booking_archived_count
      );

      RAISE LOG '%', result;

      INSERT INTO public.gdpr_cleanup_runs (
        donor_count, donor_audit_count, device_request_details_count, device_request_clientref_count,
        device_request_contact_name_count, device_request_details_audit_count,
        device_request_clientref_audit_count, device_request_contact_name_audit_count,
        device_request_notes_count, referring_contact_count, referring_contact_audit_count,
        referring_contact_notes_count, delivery_booking_count, summary
      ) VALUES (
        donor_archived_count, donor_audit_trail_archived_count,
        device_request_details_archived_count, device_request_clientref_archived_count,
        device_request_contact_name_archived_count,
        device_request_details_audit_archived_count, device_request_clientref_audit_archived_count,
        device_request_contact_name_audit_archived_count,
        device_request_notes_archived_count,
        referring_contact_archived_count, referring_contact_audit_archived_count,
        referring_contact_notes_deleted_count, delivery_booking_archived_count, result
      );

      RETURN result;
    END;
$function$;

\echo '=== AFTER: it must have all three branches (expect true, true, true) ==='
SELECT position('OR d.name = ''Donor - Erased due to GDPR policy''' IN prosrc) > 0 AS scrubs_erased_donor_audit,
       position('DELETE FROM public.referring_organisation_contacts_notes' IN prosrc) > 0 AS deletes_referee_notes,
       position('UPDATE public.delivery_bookings' IN prosrc) > 0 AS scrubs_delivery_bookings,
       md5(prosrc) AS md5, length(prosrc) AS len
  FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
 WHERE n.nspname = 'gdpr' AND p.proname = 'performgdprcleanup';
