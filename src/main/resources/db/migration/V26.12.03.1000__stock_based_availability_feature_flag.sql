-- Seed the flag for stock-based availability (#71): "Auto from stock" on Admin Panel -> Device
-- Availability. Off = AUTO resolves to closed everywhere, exactly as before the flag existed; on =
-- AUTO is offered while the stock of that device type meets its minimum (stock_thresholds).
insert into feature_flags (flag_key, enabled, updated_at)
values ('stock-based-availability', false, now())
on conflict (flag_key) do nothing;

-- Record the flag's creation in the admin-settings history (#328), as V26.11.16.1000 does.
insert into admin_setting_history (source, setting_type, setting_key, subject_label, field, change_type, old_value, new_value)
select 'MIGRATION', 'FEATURE_FLAG', f.flag_key, f.flag_key, 'enabled', 'CREATED', null,
       case when f.enabled then 'true' else 'false' end
from feature_flags f
where f.flag_key = 'stock-based-availability'
  and not exists (
    select 1 from admin_setting_history h
    where h.setting_type = 'FEATURE_FLAG' and h.setting_key = f.flag_key
);
