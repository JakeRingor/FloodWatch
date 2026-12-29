begin;

alter table public.flood_alerts
  add column expires_at timestamptz not null default (now() + interval '24 hours');

-- Give already-published alerts a full day of notice before expiry starts.
update public.flood_alerts set expires_at = now() + interval '24 hours' where is_active = true;

-- Applies to existing mobile clients too; no client update is required to hide expired alerts.
create policy "Expired alerts are not visible to residents"
  on public.flood_alerts as restrictive for select to authenticated
  using (expires_at > now() or public.is_barangay_admin());

create function public.post_flood_alert_with_expiry(
  p_title text, p_message text, p_severity text, p_hours integer
) returns uuid language plpgsql security definer set search_path = '' as $$
declare v_id uuid;
begin
  if not public.is_barangay_admin() then
    raise exception 'Admin access required' using errcode='42501';
  end if;
  if p_hours not in (1,6,12,24,48,72) then
    raise exception 'Choose a supported expiry duration.';
  end if;
  if nullif(trim(p_title),'') is null or nullif(trim(p_message),'') is null
     or length(p_title) > 200 or length(p_message) > 2000 then
    raise exception 'Enter a title and message within the allowed lengths.';
  end if;
  insert into public.flood_alerts(title,message,severity,is_active,expires_at)
    values(trim(p_title),trim(p_message),p_severity,true,now()+make_interval(hours=>p_hours))
    returning id into v_id;
  return v_id;
end; $$;
revoke all on function public.post_flood_alert_with_expiry(text,text,text,integer) from public,anon;
grant execute on function public.post_flood_alert_with_expiry(text,text,text,integer) to authenticated;

commit;
