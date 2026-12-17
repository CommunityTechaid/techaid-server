-- gdpr.performgdprcleanup(): a retention rule for delivery booking override notes.
--
-- THE GAP. delivery_booking_overrides (V26.08.20.1000) is a staff-granted exemption from the
-- one-booking-per-CTA-reference rule. Its `note` is free text the staff member writes when
-- granting it, so it can hold personal data. Nothing in the retention function touched the
-- table, so every note was kept indefinitely.
--
-- THE RULE. 52 weeks after the override was created, note := NULL. The row is NOT deleted: id,
-- cta_reference, created_at, created_by and consumed_at are kept. A NULL created_at (the column
-- is nullable) is treated as past retention - the age cannot be shown, so scrubbing is the safe
-- side. Only rows still holding a note are touched, so the count is real and a rerun scrubs
-- nothing.
--
-- THE PERIOD IS A POLICY CHOICE, to be confirmed. The team's retention spreadsheet has no row for
-- override notes; 52 weeks matches the delivery-booking rule (V26.12.16.1100) it sits beside. To
-- change it, change the one interval in the delivery_booking_overrides UPDATE and check 18 of
-- db/admin/gdpr_retention_verification.sql.
--
-- NOT AUDITED. The table has no Envers audit-trail table (and no JPA entity), so there is no
-- history to scrub.
--
-- SUMMARY TEXT. ", %s delivery booking override notes" is appended at the END of the summary. The
-- app logs it as "GDPR retention cleanup finished: <summary>"; the gdpr-retention-* Azure alert
-- rules match that prefix and extract only "Archived (\d+) inactive donors", so they are
-- unaffected. The run is also recorded in gdpr_cleanup_runs.delivery_booking_override_count
-- (V26.12.17.1000, an app-owned table, so that column arrives with the deploy).
--
-- The body below is V26.12.16.1100's with exactly one addition: the delivery_booking_overrides
-- UPDATE, its count variable, and that count in the summary and the gdpr_cleanup_runs INSERT.
-- Nothing else changes, so it is a superset of the delivery-booking rule.
--
-- In UAT and production this file SELF-GATES and does nothing (the app roles have no CREATE on
-- the gdpr schema). There the function changes only when techaid_admin runs
-- db/admin/2026-12-17__admin_apply_gdpr_delivery_booking_override_note_retention.sql. A green
-- Flyway row there proves nothing about the function.
--
-- GdprDeliveryBookingOverrideNoteRetentionTest pins the effect; GdprCleanupFunctionBodyTest pins
-- the shape.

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
      delivery_booking_archived_count numeric;
      delivery_booking_override_note_count numeric;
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

      -- V26.12.17.1100: the free-text note staff write when granting an extra booking for a CTA
      -- reference can hold personal data. It is set to NULL 52 weeks after the override was
      -- created (a POLICY CHOICE, same period as the booking rule above; to change it, change the
      -- one interval below and check 18 of gdpr_retention_verification.sql). A NULL created_at
      -- (the column is nullable) counts as past retention: the age cannot be shown, so scrubbing
      -- is the safe side. The row is kept: id, cta_reference, created_at, created_by and
      -- consumed_at stay. Only rows still holding a note are touched, so a rerun scrubs nothing.
      -- delivery_booking_overrides is not Envers-audited, so there is no history table to follow.
      UPDATE public.delivery_booking_overrides o
      SET note = NULL
      WHERE o.note IS NOT NULL
            AND (o.created_at IS NULL OR o.created_at <= (CURRENT_DATE - '52 weeks'::interval));

      GET DIAGNOSTICS delivery_booking_override_note_count = ROW_COUNT;

      result = format(
        'GDPR Cleanup: Archived %s inactive donors, %s audit trail donor records, %s device request details, %s device request client refs, %s device request contact names, %s audit device request details, %s audit device request client refs, %s audit device request contact names, %s device request notes, %s referring contacts, %s audit referring contacts, %s referring contact notes, %s delivery bookings, %s delivery booking override notes',
        donor_archived_count, donor_audit_trail_archived_count,
        device_request_details_archived_count, device_request_clientref_archived_count,
        device_request_contact_name_archived_count,
        device_request_details_audit_archived_count, device_request_clientref_audit_archived_count,
        device_request_contact_name_audit_archived_count,
        device_request_notes_archived_count,
        referring_contact_archived_count, referring_contact_audit_archived_count,
        referring_contact_notes_deleted_count, delivery_booking_archived_count,
        delivery_booking_override_note_count
      );

      RAISE LOG '%', result;

      INSERT INTO public.gdpr_cleanup_runs (
        donor_count, donor_audit_count, device_request_details_count, device_request_clientref_count,
        device_request_contact_name_count, device_request_details_audit_count,
        device_request_clientref_audit_count, device_request_contact_name_audit_count,
        device_request_notes_count, referring_contact_count, referring_contact_audit_count,
        referring_contact_notes_count, delivery_booking_count, delivery_booking_override_count, summary
      ) VALUES (
        donor_archived_count, donor_audit_trail_archived_count,
        device_request_details_archived_count, device_request_clientref_archived_count,
        device_request_contact_name_archived_count,
        device_request_details_audit_archived_count, device_request_clientref_audit_archived_count,
        device_request_contact_name_audit_archived_count,
        device_request_notes_archived_count,
        referring_contact_archived_count, referring_contact_audit_archived_count,
        referring_contact_notes_deleted_count, delivery_booking_archived_count,
        delivery_booking_override_note_count, result
      );

      RETURN result;
    END;
$function$
    $fn$;
    RAISE NOTICE 'gdpr.performgdprcleanup() now nulls delivery booking override notes 52 weeks after creation.';
END $mig$;
