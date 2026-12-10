begin;

-- Remove the staff role, not the resident identity or its data.
create function public.remove_official_access(p_user_id uuid)
returns uuid language plpgsql security definer set search_path='' as $$
declare v_member floodwatch_private.official_memberships%rowtype; v_email text;
begin
  perform 1 from floodwatch_private.admin_setup where singleton for update;
  if not public.is_barangay_main_admin() then
    raise exception 'Main Admin access required' using errcode='42501';
  end if;
  if p_user_id=auth.uid() then raise exception 'You cannot remove your own Main Admin access.'; end if;
  select * into v_member from floodwatch_private.official_memberships where user_id=p_user_id for update;
  if not found or v_member.role <> 'official' then raise exception 'Only Official access can be removed.'; end if;
  if v_member.active then raise exception 'Deactivate the Official before removing access.'; end if;
  if v_member.deletion_pending then raise exception 'Account deletion has started. Access removal is unavailable.'; end if;
  select email into v_email from auth.users where id=p_user_id for update;
  if v_email is null then raise exception 'Account no longer exists. Refresh the list.'; end if;

  update floodwatch_private.official_invitations set revoked_at=now()
    where revoked_at is null and (created_by=p_user_id or lower(email)=lower(v_email));
  update floodwatch_private.admin_invitations set revoked_at=now()
    where used_by=p_user_id and revoked_at is null;
  delete from floodwatch_private.official_memberships where user_id=p_user_id;
  insert into floodwatch_private.official_audit(actor_id,action,subject_id)
    values(auth.uid(),'OFFICIAL_ACCESS_REMOVED',p_user_id);
  return p_user_id;
end; $$;
revoke all on function public.remove_official_access(uuid) from public,anon;
grant execute on function public.remove_official_access(uuid) to authenticated;
commit;
