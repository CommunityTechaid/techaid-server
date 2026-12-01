-- Weekly task-alerts email digest settings (#334). Off by default; recipients is a comma-separated
-- list of addresses (a Google group address works). Changes are recorded in admin_setting_history
-- under the existing ADMIN_CONFIG setting type, so no check-constraint change is needed.
alter table admin_config add column if not exists task_alert_digest_enabled boolean not null default false;
alter table admin_config add column if not exists task_alert_digest_recipients text not null default '';
