-- Fixed reporting start (inclusive), based on posting time, not expiry.
-- This narrows the existing officials-only read policy without deleting data.
create policy "Alert history starts December 12 2026 PHT"
  on public.flood_alert_history as restrictive for select to authenticated
  using (created_at >= timestamptz '2026-12-12 00:00:00+08');
