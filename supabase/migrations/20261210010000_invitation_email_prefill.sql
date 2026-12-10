begin;
-- The high-entropy invitation is a capability: expose only its bound email,
-- never a list, token hash, Auth status, or other account details.
create or replace function public.get_admin_setup_invitation(p_token text)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare v_email text;
begin
  if public.validate_admin_setup_token(p_token) is not true then
    raise exception 'This setup link is invalid, expired, or already used.' using errcode='22023';
  end if;
  select email into v_email from floodwatch_private.official_invitations
    where token_hash=encode(sha256(convert_to(p_token,'UTF8')), 'hex');
  -- Legacy first-admin bootstrap has no bound email; preserve that flow.
  return jsonb_build_object('email',v_email);
end;
$$;
revoke all on function public.get_admin_setup_invitation(text) from public, anon, authenticated;
grant execute on function public.get_admin_setup_invitation(text) to anon, authenticated;
commit;
