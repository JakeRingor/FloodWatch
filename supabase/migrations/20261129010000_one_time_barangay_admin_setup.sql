-- Single-barangay (Sta. Ana) deployment. No public admin registration.
-- Apply BEFORE publishing the new web/mobile clients.
begin;

create schema if not exists floodwatch_private;
revoke all on schema floodwatch_private from public, anon, authenticated;

create table floodwatch_private.admin_setup (
  singleton boolean primary key default true check (singleton),
  admin_user_id uuid references auth.users(id) on delete restrict,
  completed_at timestamptz
);
create table floodwatch_private.admin_invitations (
  token_hash text primary key,
  created_at timestamptz not null default now(),
  expires_at timestamptz not null,
  revoked_at timestamptz,
  used_at timestamptz,
  used_by uuid references auth.users(id) on delete set null
);
alter table floodwatch_private.admin_setup enable row level security;
alter table floodwatch_private.admin_invitations enable row level security;
revoke all on floodwatch_private.admin_setup, floodwatch_private.admin_invitations
  from public, anon, authenticated;

-- Preserve ONLY the existing verified account's UUID, not a permanent email
-- allow-list. Handover atomically replaces it; old sessions lose admin access.
insert into floodwatch_private.admin_setup (singleton, admin_user_id)
values (true, (
  select id from auth.users
  where lower(email) = 'floodwatchstaana@gmail.com'
    and email_confirmed_at is not null
  limit 1
));

create or replace function public.is_barangay_admin()
returns boolean language sql stable security definer set search_path = ''
as $$
  select exists (
    select 1 from floodwatch_private.admin_setup s
    join auth.users u on u.id = s.admin_user_id
    where s.singleton and u.id = auth.uid() and u.email_confirmed_at is not null
  );
$$;
revoke all on function public.is_barangay_admin() from public, anon;
grant execute on function public.is_barangay_admin() to authenticated;

create or replace function public.admin_registration_open()
returns boolean language sql stable security definer set search_path = ''
as $$
  select exists (select 1 from floodwatch_private.admin_setup where completed_at is null);
$$;
revoke all on function public.admin_registration_open() from public;
grant execute on function public.admin_registration_open() to anon, authenticated;

-- Deployment-only generator: run in SQL Editor as postgres, never in the web.
-- A newly generated link revokes all earlier, unused links.
create or replace function public.create_admin_setup_link(p_page_url text, p_hours integer default 24)
returns text language plpgsql security definer set search_path = ''
as $$
declare
  v_token text;
  v_completed timestamptz;
begin
  if p_page_url is null or p_page_url !~ '^https://[^/?#[:space:]]+(/[^?#[:space:]]*)?/admin-account[.]html$'
     and p_page_url !~ '^http://(localhost|127[.]0[.]0[.]1)(:[0-9]+)?(/[^?#[:space:]]*)?/admin-account[.]html$' then
    raise exception 'Use the full HTTPS admin-account.html URL (HTTP is allowed only on localhost).';
  end if;
  if p_hours is null or p_hours < 1 or p_hours > 168 then
    raise exception 'Link lifetime must be between 1 and 168 hours.';
  end if;
  select completed_at into v_completed from floodwatch_private.admin_setup
    where singleton for update;
  if v_completed is not null then
    raise exception 'Admin setup is already complete. Use password recovery, not another setup link.';
  end if;
  update floodwatch_private.admin_invitations set revoked_at = now()
    where used_at is null and revoked_at is null;
  -- Two independent cryptographic UUIDs provide > 240 bits of randomness.
  v_token := replace(gen_random_uuid()::text || gen_random_uuid()::text, '-', '');
  insert into floodwatch_private.admin_invitations(token_hash, expires_at)
  values (encode(sha256(convert_to(v_token, 'UTF8')), 'hex'), now() + make_interval(hours => p_hours));
  -- Fragment is not sent to hosting servers or in the HTTP Referer header.
  return p_page_url || '#setup=' || v_token;
end;
$$;
revoke all on function public.create_admin_setup_link(text, integer) from public, anon, authenticated;
grant execute on function public.create_admin_setup_link(text, integer) to service_role;

create or replace function public.validate_admin_setup_token(p_token text)
returns boolean language sql stable security definer set search_path = ''
as $$
  select coalesce(p_token ~ '^[0-9a-f]{64}$', false) and exists (
    select 1 from floodwatch_private.admin_invitations i
    cross join floodwatch_private.admin_setup s
    where s.completed_at is null
      and i.token_hash = encode(sha256(convert_to(p_token, 'UTF8')), 'hex')
      and i.expires_at > now() and i.revoked_at is null and i.used_at is null
  );
$$;
revoke all on function public.validate_admin_setup_token(text) from public;
grant execute on function public.validate_admin_setup_token(text) to anon, authenticated;

-- Only a verified signed-in account holding the invite can claim the slot.
-- Never trust a client-supplied role/email/user ID or editable user_metadata.
create or replace function public.claim_barangay_admin(p_token text)
returns boolean language plpgsql security definer set search_path = ''
as $$
declare
  v_uid uuid := auth.uid();
  v_state floodwatch_private.admin_setup%rowtype;
  v_invite floodwatch_private.admin_invitations%rowtype;
begin
  if v_uid is null or not exists (
    select 1 from auth.users where id = v_uid and email_confirmed_at is not null
  ) then
    raise exception 'Confirm your email and sign in before activating the admin account.' using errcode = '42501';
  end if;
  if p_token is null or p_token !~ '^[0-9a-f]{64}$' then
    raise exception 'Setup link is invalid, expired, or already used.' using errcode = '42501';
  end if;
  -- The singleton lock serializes claims AND link rotation, preventing two
  -- different accounts (even with different invites) from winning a race.
  select * into v_state from floodwatch_private.admin_setup where singleton for update;
  select * into v_invite from floodwatch_private.admin_invitations
    where token_hash = encode(sha256(convert_to(p_token, 'UTF8')), 'hex') for update;
  if not found then
    raise exception 'Setup link is invalid, expired, or already used.' using errcode = '42501';
  end if;
  -- Safe retry when the activation response was lost over the network.
  if v_state.completed_at is not null and v_state.admin_user_id = v_uid
     and v_invite.used_by = v_uid and v_invite.used_at is not null then
    return true;
  end if;
  if v_state.completed_at is not null or v_invite.expires_at <= now()
     or v_invite.revoked_at is not null or v_invite.used_at is not null then
    raise exception 'Setup link is invalid, expired, or already used.' using errcode = '42501';
  end if;
  update floodwatch_private.admin_setup
    set admin_user_id = v_uid, completed_at = now() where singleton;
  update floodwatch_private.admin_invitations
    set used_at = now(), used_by = v_uid where token_hash = v_invite.token_hash;
  update floodwatch_private.admin_invitations set revoked_at = now()
    where used_at is null and revoked_at is null;
  return true;
end;
$$;
revoke all on function public.claim_barangay_admin(text) from public, anon;
grant execute on function public.claim_barangay_admin(text) to authenticated;

drop policy if exists "Users view public and own reports" on public.flood_reports;
create policy "Users view public and own reports" on public.flood_reports for select to authenticated
using (public.is_barangay_admin() or (
  deleted_at is null and archived_at is null
  and (upper(coalesce(status, '')) = 'VERIFIED' or auth.uid() = user_id)
));
drop policy if exists "Admin can update flood reports" on public.flood_reports;
create policy "Admin can update flood reports" on public.flood_reports for update to authenticated
using (public.is_barangay_admin()) with check (public.is_barangay_admin());

-- Additional restrictive policy preserves all existing submission validation.
create policy "Only resident accounts submit reports" on public.flood_reports
as restrictive for insert to authenticated with check (not public.is_barangay_admin());

drop policy if exists "Admin can insert alerts" on public.flood_alerts;
drop policy if exists "Admin can update alerts" on public.flood_alerts;
drop policy if exists "Admin can delete alerts" on public.flood_alerts;
create policy "Admin can insert alerts" on public.flood_alerts for insert to authenticated
with check (public.is_barangay_admin());
create policy "Admin can update alerts" on public.flood_alerts for update to authenticated
using (public.is_barangay_admin()) with check (public.is_barangay_admin());
create policy "Admin can delete alerts" on public.flood_alerts for delete to authenticated
using (public.is_barangay_admin());

create or replace function public.soft_delete_report(p_report_id uuid)
returns boolean language plpgsql security definer set search_path = '' as $$
begin
  if not public.is_barangay_admin() then raise exception 'Admin access required' using errcode = '42501'; end if;
  update public.flood_reports set deleted_at = now(), deleted_by = auth.uid(), archived_at = null, archived_by = null
  where id = p_report_id and deleted_at is null;
  return found;
end; $$;
create or replace function public.restore_trashed_report(p_report_id uuid)
returns boolean language plpgsql security definer set search_path = '' as $$
begin
  if not public.is_barangay_admin() then raise exception 'Admin access required' using errcode = '42501'; end if;
  update public.flood_reports set deleted_at = null, deleted_by = null where id = p_report_id and deleted_at is not null;
  return found;
end; $$;
create or replace function public.archive_report(p_report_id uuid)
returns boolean language plpgsql security definer set search_path = '' as $$
begin
  if not public.is_barangay_admin() then raise exception 'Admin access required' using errcode = '42501'; end if;
  update public.flood_reports set archived_at = now(), archived_by = auth.uid()
  where id = p_report_id and deleted_at is null and archived_at is null;
  return found;
end; $$;
create or replace function public.unarchive_report(p_report_id uuid)
returns boolean language plpgsql security definer set search_path = '' as $$
begin
  if not public.is_barangay_admin() then raise exception 'Admin access required' using errcode = '42501'; end if;
  update public.flood_reports set archived_at = null, archived_by = null
  where id = p_report_id and deleted_at is null and archived_at is not null;
  return found;
end; $$;
create or replace function public.permanently_delete_trashed_report(p_report_id uuid)
returns boolean language plpgsql security definer set search_path = '' as $$
begin
  if not public.is_barangay_admin() then raise exception 'Admin access required' using errcode = '42501'; end if;
  delete from public.flood_reports where id = p_report_id and deleted_at is not null;
  return found;
end; $$;
create or replace function public.withdraw_own_pending_report(p_report_id uuid)
returns boolean language plpgsql security definer set search_path = '' as $$
begin
  if public.is_barangay_admin() then raise exception 'Use the admin website to manage reports' using errcode = '42501'; end if;
  update public.flood_reports set status = 'WITHDRAWN', withdrawn_at = now()
  where id = p_report_id and user_id = auth.uid() and upper(status) = 'PENDING';
  return found;
end; $$;

revoke all on function public.soft_delete_report(uuid), public.restore_trashed_report(uuid),
  public.archive_report(uuid), public.unarchive_report(uuid), public.permanently_delete_trashed_report(uuid),
  public.withdraw_own_pending_report(uuid) from public, anon;
grant execute on function public.soft_delete_report(uuid), public.restore_trashed_report(uuid),
  public.archive_report(uuid), public.unarchive_report(uuid), public.permanently_delete_trashed_report(uuid),
  public.withdraw_own_pending_report(uuid) to authenticated;

commit;
