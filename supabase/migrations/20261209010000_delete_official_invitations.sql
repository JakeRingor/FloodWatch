-- Delete invitation records only; preserve memberships, Auth users and audit.
begin;
create or replace function public.delete_official_invitation(p_id uuid)
returns boolean language plpgsql security definer set search_path = '' as $$
begin
  -- Serialize with claims, revocation and Main Admin transfers.
  perform 1 from floodwatch_private.admin_setup where singleton for update;
  if not public.is_barangay_main_admin() then
    raise exception 'Main Admin access required' using errcode = '42501';
  end if;
  delete from floodwatch_private.official_invitations where id = p_id;
  if not found then return false; end if;
  insert into floodwatch_private.official_audit(actor_id, action, subject_id)
    values(auth.uid(), 'INVITE_DELETED', p_id);
  return true;
end;
$$;
revoke all on function public.delete_official_invitation(uuid) from public, anon, authenticated;
grant execute on function public.delete_official_invitation(uuid) to authenticated;
commit;
