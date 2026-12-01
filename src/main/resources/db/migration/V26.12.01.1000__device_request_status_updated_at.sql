-- When a device request's status last changed (#333), so time-at-status rules (task alerts, #331)
-- do not have to use updated_at, which every edit resets. Same shape as kits.status_updated_at.
-- Hibernate validates the column as an Instant, matching collection_date / created_at above.
alter table device_requests add column if not exists status_updated_at timestamp(6) with time zone;

-- backfill:start
-- For each request: the timestamp of the NEWEST audit revision whose status differs from the
-- revision before it; if the status never changed, the EARLIEST revision; if there are no audit
-- rows, created_at. Envers revision timestamps (custom_rev_info.timestamp) are epoch milliseconds.
with revs as (
    select a.id,
           r.timestamp as ts,
           a.status,
           lag(a.status) over (partition by a.id order by a.rev) as prev_status
    from device_requests_audit_trail a
             join custom_rev_info r on r.id = a.rev
    where r.timestamp is not null
),
     agg as (
         select id,
                max(ts) filter (where prev_status is not null and status is distinct from prev_status) as changed_ts,
                min(ts) as first_ts
         from revs
         group by id
     )
update device_requests d
set status_updated_at = coalesce(
        (select to_timestamp(coalesce(agg.changed_ts, agg.first_ts) / 1000.0) from agg where agg.id = d.id),
        d.created_at,
        now()
    );
-- backfill:end

alter table device_requests alter column status_updated_at set default now();
alter table device_requests alter column status_updated_at set not null;
