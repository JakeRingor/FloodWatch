begin;

create extension if not exists pg_cron with schema pg_catalog;

-- Keep every alert for history. The existing expires_at policy handles the
-- interval between the exact expiry time and the next server-side sweep.
select cron.schedule(
  'floodwatch-deactivate-expired-alerts',
  '* * * * *',
  $job$
    update public.flood_alerts
       set is_active = false
     where is_active is true
       and expires_at <= now();
  $job$
);

commit;
