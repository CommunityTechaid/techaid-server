-- Seed the flag that retires the dashboard's own public pages. Off = unchanged. On = the dashboard
-- sends /organisation-device-request and /delivery-booking (path and query kept) to the standalone
-- public app, request.communitytechaid.org.uk (request-testing on UAT). Turn it off to go back.
insert into feature_flags (flag_key, enabled, updated_at)
values ('public-pages-moved', false, now())
on conflict (flag_key) do nothing;

-- Record the flag's creation in the admin-settings history (#328), as V26.12.03.1000 does.
insert into admin_setting_history (source, setting_type, setting_key, subject_label, field, change_type, old_value, new_value)
select 'MIGRATION', 'FEATURE_FLAG', f.flag_key, f.flag_key, 'enabled', 'CREATED', null,
       case when f.enabled then 'true' else 'false' end
from feature_flags f
where f.flag_key = 'public-pages-moved'
  and not exists (
    select 1 from admin_setting_history h
    where h.setting_type = 'FEATURE_FLAG' and h.setting_key = f.flag_key
);
