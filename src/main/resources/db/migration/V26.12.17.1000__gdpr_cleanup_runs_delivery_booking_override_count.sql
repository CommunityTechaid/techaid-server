-- gdpr.performgdprcleanup() now nulls delivery booking override notes past retention
-- (V26.12.17.1100), and records how many in each run, alongside the counts it already keeps.
--
-- A plain public-schema table owned by the application role (see V26.08.11.1600), so this is
-- ordinary Flyway and applies in every environment on deploy. `not null default 0`, so rows
-- written by runs before this change read as zero and the function's current INSERT stays valid
-- until the admin script replaces it. Same shape as V26.12.16.1050.
--
-- ORDER IN UAT AND PRODUCTION: this migration must have run (i.e. the app deployed) BEFORE
-- db/admin/2026-12-17__admin_apply_gdpr_delivery_booking_override_note_retention.sql replaces the
-- function, because the new body inserts into this column. The admin script checks and aborts
-- otherwise. techaid_admin's existing table-level INSERT grant covers the new column.

alter table gdpr_cleanup_runs add column if not exists delivery_booking_override_count integer not null default 0;
