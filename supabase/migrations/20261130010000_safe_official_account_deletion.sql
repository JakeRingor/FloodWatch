-- Auth deletion is performed ONLY by the server-side Auth Admin API.
begin;
alter table floodwatch_private.official_memberships
  add column deletion_pending boolean not null default false;
-- Keep inactive UUID tombstones so old JWTs cannot become resident accounts.
alter table floodwatch_private.official_memberships drop constraint official_memberships_user_id_fkey;
alter table floodwatch_private.official_invitations drop constraint official_invitations_created_by_fkey;
-- Preserve reviewer attribution after Auth deletion. UUIDs are not credentials.
alter table public.flood_reports drop constraint flood_reports_reviewed_by_fkey;

create function floodwatch_private.protect_deleting_official()
returns trigger language plpgsql set search_path='' as $$
begin
  if old.deletion_pending and (not new.deletion_pending or new.active or new.role <> 'official') then
    raise exception 'Account deletion has started. Retry Delete Account; reactivation is unavailable.';
  end if;
  return new;
end; $$;
create trigger protect_deleting_official before update on floodwatch_private.official_memberships
for each row execute function floodwatch_private.protect_deleting_official();

create function public.prepare_official_account_deletion(p_user_id uuid,p_email text)
returns uuid language plpgsql security definer set search_path='' as $$
declare v_email text; v_member floodwatch_private.official_memberships%rowtype;
begin
  perform 1 from floodwatch_private.admin_setup where singleton for update;
  if not public.is_barangay_main_admin() then raise exception 'Main Admin access required' using errcode='42501'; end if;
  if p_user_id=auth.uid() then raise exception 'You cannot delete your own Main Admin account.'; end if;
  select * into v_member from floodwatch_private.official_memberships where user_id=p_user_id for update;
  if not found or v_member.role <> 'official' then raise exception 'Only Official accounts can be deleted.'; end if;
  if v_member.active then raise exception 'Deactivate the Official first, then choose Delete Account.'; end if;
  select email into v_email from auth.users where id=p_user_id for update;
  if v_email is null then raise exception 'Account no longer exists. Refresh the list.'; end if;
  if p_email is null or lower(trim(p_email)) <> lower(v_email) then raise exception 'Confirmation email does not match.'; end if;
  if exists(select 1 from public.flood_reports where user_id=p_user_id) then
    raise exception 'Account owns resident reports. Keep it deactivated to preserve those reports.';
  end if;
  if exists(select 1 from storage.objects o where coalesce(to_jsonb(o)->>'owner_id',to_jsonb(o)->>'owner')=p_user_id::text) then
    raise exception 'Account owns uploaded files. Keep it deactivated; deletion requires a separate data review.';
  end if;
  update floodwatch_private.official_memberships set deletion_pending=true,updated_at=now() where user_id=p_user_id;
  update floodwatch_private.official_invitations set revoked_at=now()
    where revoked_at is null and (created_by=p_user_id or lower(email)=lower(v_email));
  update floodwatch_private.admin_invitations set revoked_at=now() where used_by=p_user_id and revoked_at is null;
  if not v_member.deletion_pending then
    insert into floodwatch_private.official_audit(actor_id,action,subject_id)
      values(auth.uid(),'OFFICIAL_DELETION_REQUESTED',p_user_id);
  end if;
  return p_user_id;
end; $$;
revoke all on function public.prepare_official_account_deletion(uuid,text) from public,anon;
grant execute on function public.prepare_official_account_deletion(uuid,text) to authenticated;

-- Final guard and audit execute in the SAME transaction as Auth Admin deletion.
create function floodwatch_private.guard_official_auth_deletion()
returns trigger language plpgsql security definer set search_path='' as $$
declare v_member floodwatch_private.official_memberships%rowtype;
begin
  select * into v_member from floodwatch_private.official_memberships where user_id=old.id for update;
  if not found then return old; end if;
  if v_member.role <> 'official' or v_member.active or not v_member.deletion_pending then
    raise exception 'Use the approved Main Admin Delete Account flow for Officials.';
  end if;
  if exists(select 1 from public.flood_reports where user_id=old.id) then
    raise exception 'Deletion blocked to preserve resident reports.';
  end if;
  insert into floodwatch_private.official_audit(actor_id,action,subject_id)
    values(null,'OFFICIAL_ACCOUNT_DELETED',old.id);
  return old;
end; $$;
create trigger guard_official_auth_deletion before delete on auth.users
for each row execute function floodwatch_private.guard_official_auth_deletion();
revoke all on function floodwatch_private.protect_deleting_official(),floodwatch_private.guard_official_auth_deletion() from public,anon,authenticated;
commit;
