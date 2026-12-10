-- Upgrade the single Sta. Ana admin to email-bound, per-official invitations.
-- Requires 20261129010000. Keeps existing accounts, reports and alerts intact.
begin;

create table floodwatch_private.official_memberships (
  user_id uuid primary key references auth.users(id) on delete restrict,
  role text not null check (role in ('main_admin', 'official')),
  active boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create unique index one_active_main_admin on floodwatch_private.official_memberships ((true))
  where role = 'main_admin' and active;
create table floodwatch_private.official_invitations (
  id uuid primary key default gen_random_uuid(),
  token_hash text not null unique,
  email text not null,
  created_by uuid not null references auth.users(id) on delete restrict,
  created_at timestamptz not null default now(),
  expires_at timestamptz not null,
  revoked_at timestamptz,
  used_at timestamptz,
  used_by uuid references auth.users(id) on delete set null
);
create table floodwatch_private.official_audit (
  id bigint generated always as identity primary key,
  actor_id uuid,
  action text not null,
  subject_id uuid,
  created_at timestamptz not null default now()
);
alter table floodwatch_private.official_memberships enable row level security;
alter table floodwatch_private.official_invitations enable row level security;
alter table floodwatch_private.official_audit enable row level security;
revoke all on all tables in schema floodwatch_private from public, anon, authenticated;
revoke all on all sequences in schema floodwatch_private from public, anon, authenticated;

insert into floodwatch_private.official_memberships (user_id, role)
select admin_user_id, 'main_admin' from floodwatch_private.admin_setup where admin_user_id is not null;
-- Close the original replacement flow as soon as an existing admin is adopted.
update floodwatch_private.admin_setup set completed_at = coalesce(completed_at, now())
where admin_user_id is not null;
update floodwatch_private.admin_invitations set revoked_at = now()
where used_at is null and revoked_at is null
  and exists (select 1 from floodwatch_private.official_memberships);

create or replace function public.is_barangay_admin()
returns boolean language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from floodwatch_private.official_memberships m join auth.users u on u.id = m.user_id
    where m.user_id = auth.uid() and m.active and u.email_confirmed_at is not null
  );
$$;
create or replace function public.is_barangay_main_admin()
returns boolean language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from floodwatch_private.official_memberships m join auth.users u on u.id = m.user_id
    where m.user_id = auth.uid() and m.role = 'main_admin' and m.active and u.email_confirmed_at is not null
  );
$$;
-- Disabled officials must not become residents simply because access is revoked.
create or replace function public.is_barangay_official_account()
returns boolean language sql stable security definer set search_path = '' as $$
  select exists (select 1 from floodwatch_private.official_memberships where user_id = auth.uid());
$$;
revoke all on function public.is_barangay_main_admin(), public.is_barangay_official_account() from public, anon;
grant execute on function public.is_barangay_main_admin(), public.is_barangay_official_account() to authenticated;

-- Registration stays available, but ALWAYS requires a valid invitation.
create or replace function public.admin_registration_open()
returns boolean language sql stable security definer set search_path = '' as $$ select true; $$;

create or replace function public.validate_admin_setup_token(p_token text)
returns boolean language sql stable security definer set search_path = '' as $$
  select coalesce(p_token ~ '^[0-9a-f]{64}$', false) and (
    exists (
      select 1 from floodwatch_private.official_invitations i
      join floodwatch_private.official_memberships creator on creator.user_id = i.created_by
      where i.token_hash = encode(sha256(convert_to(p_token, 'UTF8')), 'hex')
        and i.expires_at > now() and i.used_at is null and i.revoked_at is null
        and creator.active and creator.role = 'main_admin'
    ) or (
      not exists (select 1 from floodwatch_private.official_memberships)
      and exists (
        select 1 from floodwatch_private.admin_invitations i cross join floodwatch_private.admin_setup s
        where s.completed_at is null and i.expires_at > now() and i.used_at is null and i.revoked_at is null
          and i.token_hash = encode(sha256(convert_to(p_token, 'UTF8')), 'hex')
      )
    )
  );
$$;

create or replace function public.create_official_invitation(p_email text, p_hours integer default 24)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_email text := lower(trim(p_email));
  v_token text;
  v_id uuid;
  v_expires timestamptz;
begin
  perform 1 from floodwatch_private.admin_setup where singleton for update;
  if not public.is_barangay_main_admin() then raise exception 'Main Admin access required' using errcode = '42501'; end if;
  if v_email is null or length(v_email) > 254 or v_email !~ '^[^[:space:]@]+@[^[:space:]@]+[.][^[:space:]@]+$' then
    raise exception 'Enter a valid email address.';
  end if;
  if p_hours is null or p_hours < 1 or p_hours > 168 then raise exception 'Expiry must be 1 to 168 hours.'; end if;
  if exists (select 1 from floodwatch_private.official_memberships m join auth.users u on u.id=m.user_id where lower(u.email)=v_email) then
    raise exception 'This account is already an official. Manage its access in the officials list.';
  end if;
  update floodwatch_private.official_invitations set revoked_at=now()
  where email=v_email and revoked_at is null and used_at is null;
  v_token := replace(gen_random_uuid()::text || gen_random_uuid()::text, '-', '');
  v_expires := now() + make_interval(hours => p_hours);
  insert into floodwatch_private.official_invitations(token_hash,email,created_by,expires_at)
  values (encode(sha256(convert_to(v_token,'UTF8')), 'hex'),v_email,auth.uid(),v_expires) returning id into v_id;
  insert into floodwatch_private.official_audit(actor_id,action,subject_id) values(auth.uid(),'INVITE_CREATED',v_id);
  -- Plain token is returned once, never stored. No email is sent by this RPC.
  return jsonb_build_object('id',v_id,'token',v_token,'email',v_email,'expires_at',v_expires);
end;
$$;

create or replace function public.claim_barangay_admin(p_token text)
returns boolean language plpgsql security definer set search_path = '' as $$
declare
  v_uid uuid := auth.uid();
  v_email text;
  v_i floodwatch_private.official_invitations%rowtype;
  v_hash text;
begin
  if v_uid is null then raise exception 'Sign in with your verified email first.' using errcode='42501'; end if;
  select lower(email) into v_email from auth.users where id=v_uid and email_confirmed_at is not null;
  if v_email is null then raise exception 'Confirm your email before activation.' using errcode='42501'; end if;
  if p_token is null or p_token !~ '^[0-9a-f]{64}$' then raise exception 'Invitation is invalid, expired, or used.' using errcode='42501'; end if;
  perform 1 from floodwatch_private.admin_setup where singleton for update;
  v_hash := encode(sha256(convert_to(p_token,'UTF8')), 'hex');
  select * into v_i from floodwatch_private.official_invitations where token_hash=v_hash for update;
  if found then
    -- Retry cannot reactivate a deactivated member or alter its role.
    if v_i.used_by=v_uid and v_i.used_at is not null and public.is_barangay_admin() then return true; end if;
    if v_i.email <> v_email then raise exception 'Sign in with the email address invited by the Main Admin.' using errcode='42501'; end if;
    if v_i.used_at is not null or v_i.revoked_at is not null or v_i.expires_at <= now()
      or not exists (select 1 from floodwatch_private.official_memberships where user_id=v_i.created_by and active and role='main_admin') then
      raise exception 'Invitation is invalid, expired, or used.' using errcode='42501';
    end if;
    if exists (select 1 from floodwatch_private.official_memberships where user_id=v_uid) then
      raise exception 'An official account already exists. Ask the Main Admin to review its access.' using errcode='42501';
    end if;
    insert into floodwatch_private.official_memberships(user_id,role) values(v_uid,'official');
    update floodwatch_private.official_invitations set used_at=now(),used_by=v_uid where id=v_i.id;
    insert into floodwatch_private.official_audit(actor_id,action,subject_id) values(v_uid,'INVITE_ACCEPTED',v_i.id);
    return true;
  end if;
  -- Only a brand-new installation with NO adopted admin can use bootstrap.
  if public.is_barangay_admin() and exists (
    select 1 from floodwatch_private.admin_invitations
    where token_hash=v_hash and used_by=v_uid and used_at is not null
  ) then return true; end if;
  if exists (select 1 from floodwatch_private.official_memberships) then
    raise exception 'Use an official invitation from your Main Admin.' using errcode='42501';
  end if;
  if not public.validate_admin_setup_token(p_token) then
    raise exception 'Invitation is invalid, expired, or used.' using errcode='42501';
  end if;
  insert into floodwatch_private.official_memberships(user_id,role) values(v_uid,'main_admin');
  update floodwatch_private.admin_setup set admin_user_id=v_uid,completed_at=now() where singleton;
  update floodwatch_private.admin_invitations set used_at=now(),used_by=v_uid where token_hash=v_hash;
  update floodwatch_private.admin_invitations set revoked_at=now() where used_at is null and revoked_at is null;
  insert into floodwatch_private.official_audit(actor_id,action,subject_id) values(v_uid,'MAIN_ADMIN_INITIALIZED',v_uid);
  return true;
end;
$$;

create or replace function public.list_barangay_officials()
returns table(user_id uuid,email text,full_name text,role text,active boolean,created_at timestamptz)
language plpgsql security definer set search_path = '' as $$
begin
  if not public.is_barangay_main_admin() then raise exception 'Main Admin access required' using errcode='42501'; end if;
  return query select m.user_id,u.email::text,p.full_name,m.role,m.active,m.created_at
    from floodwatch_private.official_memberships m join auth.users u on u.id=m.user_id
    left join public.user_profiles p on p.id=m.user_id order by m.created_at;
end;
$$;
create or replace function public.list_official_invitations()
returns table(id uuid,email text,expires_at timestamptz,created_at timestamptz,revoked_at timestamptz,used_at timestamptz)
language plpgsql security definer set search_path = '' as $$
begin
  if not public.is_barangay_main_admin() then raise exception 'Main Admin access required' using errcode='42501'; end if;
  return query select i.id,i.email,i.expires_at,i.created_at,i.revoked_at,i.used_at
    from floodwatch_private.official_invitations i order by i.created_at desc limit 100;
end;
$$;
create or replace function public.revoke_official_invitation(p_id uuid)
returns boolean language plpgsql security definer set search_path = '' as $$
begin
  perform 1 from floodwatch_private.admin_setup where singleton for update;
  if not public.is_barangay_main_admin() then raise exception 'Main Admin access required' using errcode='42501'; end if;
  update floodwatch_private.official_invitations set revoked_at=now() where id=p_id and used_at is null and revoked_at is null;
  if not found then return false; end if;
  insert into floodwatch_private.official_audit(actor_id,action,subject_id) values(auth.uid(),'INVITE_REVOKED',p_id);
  return true;
end;
$$;
create or replace function public.set_official_active(p_user_id uuid,p_active boolean)
returns boolean language plpgsql security definer set search_path = '' as $$
begin
  perform 1 from floodwatch_private.admin_setup where singleton for update;
  if not public.is_barangay_main_admin() then raise exception 'Main Admin access required' using errcode='42501'; end if;
  if p_active is null then raise exception 'Choose an access state.'; end if;
  if p_user_id=auth.uid() then raise exception 'You cannot deactivate your own Main Admin account.'; end if;
  update floodwatch_private.official_memberships set active=p_active,updated_at=now()
    where user_id=p_user_id and role='official';
  if not found then raise exception 'Official account not found.'; end if;
  insert into floodwatch_private.official_audit(actor_id,action,subject_id)
  values(auth.uid(),case when p_active then 'OFFICIAL_ACTIVATED' else 'OFFICIAL_DEACTIVATED' end,p_user_id);
  return true;
end;
$$;
create or replace function public.transfer_barangay_main_admin(p_user_id uuid)
returns boolean language plpgsql security definer set search_path = '' as $$
begin
  perform 1 from floodwatch_private.admin_setup where singleton for update;
  if not public.is_barangay_main_admin() then raise exception 'Main Admin access required' using errcode='42501'; end if;
  if p_user_id=auth.uid() or not exists (
    select 1 from floodwatch_private.official_memberships m join auth.users u on u.id=m.user_id
    where m.user_id=p_user_id and m.active and m.role='official' and u.email_confirmed_at is not null
  ) then raise exception 'Choose a different active, verified official.'; end if;
  update floodwatch_private.official_memberships set role='official',updated_at=now() where user_id=auth.uid();
  update floodwatch_private.official_memberships set role='main_admin',updated_at=now() where user_id=p_user_id;
  update floodwatch_private.admin_setup set admin_user_id=p_user_id where singleton;
  update floodwatch_private.official_invitations set revoked_at=now() where used_at is null and revoked_at is null;
  insert into floodwatch_private.official_audit(actor_id,action,subject_id) values(auth.uid(),'MAIN_ADMIN_TRANSFERRED',p_user_id);
  return true;
end;
$$;

revoke all on function public.create_official_invitation(text,integer), public.list_barangay_officials(),
  public.list_official_invitations(), public.revoke_official_invitation(uuid), public.set_official_active(uuid,boolean),
  public.transfer_barangay_main_admin(uuid) from public, anon;
grant execute on function public.create_official_invitation(text,integer), public.list_barangay_officials(),
  public.list_official_invitations(), public.revoke_official_invitation(uuid), public.set_official_active(uuid,boolean),
  public.transfer_barangay_main_admin(uuid) to authenticated;

drop policy "Only resident accounts submit reports" on public.flood_reports;
create policy "Only resident accounts submit reports" on public.flood_reports as restrictive
for insert to authenticated with check (not public.is_barangay_official_account());

-- Attribute reviews server-side. Clients cannot forge the reviewer UUID.
alter table public.flood_reports add column reviewed_by uuid references auth.users(id) on delete set null,
  add column reviewed_at timestamptz;
create or replace function floodwatch_private.audit_report_moderation()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
  if tg_op='INSERT' then
    new.reviewed_by := null; new.reviewed_at := null;
    return new;
  end if;
  if tg_op='DELETE' then
    if public.is_barangay_admin() then
      insert into floodwatch_private.official_audit(actor_id,action,subject_id) values(auth.uid(),'REPORT_DELETED',old.id);
    end if;
    return old;
  end if;
  if public.is_barangay_admin() then
    if new.status is distinct from old.status then
      new.reviewed_by := auth.uid(); new.reviewed_at := now();
      insert into floodwatch_private.official_audit(actor_id,action,subject_id) values(auth.uid(),'REPORT_STATUS_' || new.status,new.id);
    else
      new.reviewed_by := old.reviewed_by; new.reviewed_at := old.reviewed_at;
    end if;
    if new.deleted_at is distinct from old.deleted_at or new.archived_at is distinct from old.archived_at then
      insert into floodwatch_private.official_audit(actor_id,action,subject_id) values(auth.uid(),'REPORT_ARCHIVE_OR_TRASH_CHANGED',new.id);
    end if;
  elsif tg_op='UPDATE' then
    new.reviewed_by := old.reviewed_by; new.reviewed_at := old.reviewed_at;
  end if;
  return new;
end;
$$;
revoke all on function floodwatch_private.audit_report_moderation() from public, anon, authenticated;
create trigger audit_report_moderation before insert or update or delete on public.flood_reports
for each row execute function floodwatch_private.audit_report_moderation();

create or replace function public.list_official_activity()
returns table(actor_email text,action text,subject_id uuid,created_at timestamptz)
language plpgsql security definer set search_path = '' as $$
begin
  if not public.is_barangay_main_admin() then raise exception 'Main Admin access required' using errcode='42501'; end if;
  return query select u.email::text,a.action,a.subject_id,a.created_at
    from floodwatch_private.official_audit a left join auth.users u on u.id=a.actor_id
    order by a.created_at desc,a.id desc limit 50;
end;
$$;
revoke all on function public.list_official_activity() from public, anon;
grant execute on function public.list_official_activity() to authenticated;

commit;
