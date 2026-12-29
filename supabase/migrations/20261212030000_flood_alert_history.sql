begin;

-- Keep a snapshot, not a cascading reference: later edits to an alert must
-- not change what was published or remove an earlier end event.
create table public.flood_alert_history (
  history_id bigint generated always as identity primary key,
  alert_id uuid not null,
  title text,
  message text,
  severity text,
  created_at timestamptz,
  expires_at timestamptz,
  deactivated_at timestamptz,
  end_reason text not null check (end_reason in ('expired', 'manual', 'unknown'))
);

alter table public.flood_alert_history enable row level security;
revoke all on public.flood_alert_history from public, anon, authenticated;
grant select on public.flood_alert_history to authenticated;
create policy "Active officials can read alert history"
  on public.flood_alert_history for select to authenticated
  using ((select public.is_barangay_admin()));

create function floodwatch_private.capture_alert_end()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
  insert into public.flood_alert_history
    (alert_id, title, message, severity, created_at, expires_at, deactivated_at, end_reason)
  values
    (new.id, new.title, new.message, new.severity, new.created_at, new.expires_at,
     clock_timestamp(),
     case
       -- The dashboard updates as the signed-in official. Cron runs without
       -- an Auth user and only updates rows whose expiry is already due.
       when auth.uid() is not null then 'manual'
       when new.expires_at <= now() then 'expired'
       else 'unknown'
     end);
  return new;
end;
$$;
revoke all on function floodwatch_private.capture_alert_end() from public, anon, authenticated;

-- Serialize the one-time backfill with writes so an overlapping cron run
-- can neither skip nor duplicate a row. Reads remain available.
lock table public.flood_alerts in share row exclusive mode;
create trigger floodwatch_record_alert_end
after update of is_active on public.flood_alerts
for each row when (old.is_active is true and new.is_active is false)
execute function floodwatch_private.capture_alert_end();

-- Older alerts have a scheduled expiry, not a reliable deactivation time.
insert into public.flood_alert_history
  (alert_id, title, message, severity, created_at, expires_at, end_reason)
select id, title, message, severity, created_at, expires_at, 'unknown'
from public.flood_alerts where is_active is false
order by created_at nulls first, id;

commit;
