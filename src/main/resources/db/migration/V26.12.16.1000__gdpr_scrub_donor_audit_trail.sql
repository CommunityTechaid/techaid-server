-- gdpr.performgdprcleanup(): the donor audit-trail scrub also catches donors whose live row is
-- already erased.
--
-- THE DEFECT. The function erases the live donor first:
--     UPDATE public.donors ... SET name = 'Donor - Erased due to GDPR policy', ...
--       FROM gdpr.donors_to_archive ...
-- and then scrubbed public.donors_audit_trail joined to the SAME view. gdpr.donors_to_archive
-- (V26.08.12.1100) filters `donors.name <> 'Donor - Erased due to GDPR policy'`, and inside a
-- plpgsql function each statement sees the previous statement's writes. By the time the audit
-- scrub ran, every donor it should have reached had just left the view, so it matched 0 rows on
-- every run (production, 2026-12-11: "Archived 2 inactive donors, 0 audit trail donor records").
--
-- THE FIX. The donor audit scrub takes the shape the referee audit scrub already has (#129):
--     live donor in gdpr.donors_to_archive  OR  live donor already carries the erased sentinel
-- and touches only audit rows that still carry any of the five PII columns, so
-- donor_audit_trail_archived_count is a real count and a rerun scrubs nothing.
--
-- BACKFILL. The already-erased branch reaches every donor erased by an earlier run, so the first
-- run after this is applied scrubs their audit rows too. No separate data migration.
--
-- COLUMNS. donors_audit_trail (V26.07.03.0900) holds name, email, phone_number, post_code,
-- referral as its personal-data columns - the same five the live donor erasure blanks. The rest
-- are flags, timestamps and ids. donor_parents data is not on this table.
--
-- The body below is V26.11.13.1010's with exactly one change: that donor audit-trail UPDATE.
-- Return text, summary format and the gdpr_cleanup_runs INSERT are unchanged.
--
-- In UAT and production this file SELF-GATES and does nothing (the app roles have no CREATE on
-- the gdpr schema). There the function changes only when techaid_admin runs
-- db/admin/2026-12-16__admin_apply_gdpr_scrub_donor_audit_trail.sql. A green Flyway row there
-- proves nothing about the function.
--
-- GdprDonorAuditTrailScrubTest pins the effect; GdprCleanupFunctionBodyTest pins the OR branch.

DO $mig$
BEGIN
    IF to_regnamespace('gdpr') IS NULL THEN
        RAISE NOTICE 'gdpr schema absent - skipping';
        RETURN;
    END IF;

    IF NOT has_schema_privilege(current_user, 'gdpr', 'CREATE') THEN
        RAISE NOTICE 'role % has no CREATE on gdpr - skipping (expected in UAT/production)', current_user;
        RETURN;
    END IF;

    EXECUTE $fn$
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

      result = format(
        'GDPR Cleanup: Archived %s inactive donors, %s audit trail donor records, %s device request details, %s device request client refs, %s device request contact names, %s audit device request details, %s audit device request client refs, %s audit device request contact names, %s device request notes, %s referring contacts, %s audit referring contacts, %s referring contact notes',
        donor_archived_count, donor_audit_trail_archived_count,
        device_request_details_archived_count, device_request_clientref_archived_count,
        device_request_contact_name_archived_count,
        device_request_details_audit_archived_count, device_request_clientref_audit_archived_count,
        device_request_contact_name_audit_archived_count,
        device_request_notes_archived_count,
        referring_contact_archived_count, referring_contact_audit_archived_count,
        referring_contact_notes_deleted_count
      );

      RAISE LOG '%', result;

      INSERT INTO public.gdpr_cleanup_runs (
        donor_count, donor_audit_count, device_request_details_count, device_request_clientref_count,
        device_request_contact_name_count, device_request_details_audit_count,
        device_request_clientref_audit_count, device_request_contact_name_audit_count,
        device_request_notes_count, referring_contact_count, referring_contact_audit_count,
        referring_contact_notes_count, summary
      ) VALUES (
        donor_archived_count, donor_audit_trail_archived_count,
        device_request_details_archived_count, device_request_clientref_archived_count,
        device_request_contact_name_archived_count,
        device_request_details_audit_archived_count, device_request_clientref_audit_archived_count,
        device_request_contact_name_audit_archived_count,
        device_request_notes_archived_count,
        referring_contact_archived_count, referring_contact_audit_archived_count,
        referring_contact_notes_deleted_count, result
      );

      RETURN result;
    END;
$function$
    $fn$;
    RAISE NOTICE 'gdpr.performgdprcleanup() now scrubs donors_audit_trail for already-erased donors.';
END $mig$;
