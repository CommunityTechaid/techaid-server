-- Per-device-type minimum stock for "Auto from stock" availability (#71). One row per device type
-- (the DeviceType key, e.g. 'phones'); no row = no minimum set, so AUTO stays closed for that type.
-- Deliberately not flag-gated: staff can set minimums before switching the flag on, and the values
-- are kept when it is switched off.
create table stock_thresholds (
    device_type varchar(50) primary key,
    minimum integer not null check (minimum >= 0),
    updated_at timestamp with time zone not null default now()
);

-- Minimum changes are recorded in the admin-settings history (SettingType.STOCK_THRESHOLD), so widen
-- the setting_type check as V26.11.11.1000 did for the delivery types. Existing rows are untouched.
alter table admin_setting_history drop constraint if exists admin_setting_history_setting_type_check;
alter table admin_setting_history add constraint admin_setting_history_setting_type_check
    check (setting_type in (
        'FEATURE_FLAG', 'BOROUGH_GROUP', 'BOROUGH_AVAILABILITY', 'LIMIT_EXCEPTION', 'ADMIN_CONFIG',
        'DELIVERY_CONFIG', 'DELIVERY_WINDOW', 'DELIVERY_BLOCKED_DATE', 'DELIVERY_DAY_BOROUGH',
        'STOCK_THRESHOLD'
    ));
