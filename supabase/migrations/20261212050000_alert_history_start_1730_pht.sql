-- Inclusive posting-time cutoff. Preserve the existing snapshots and trigger.
alter policy "Alert history starts December 12 2026 PHT"
  on public.flood_alert_history
  using (created_at >= timestamptz '2026-12-12 17:30:00+08');
