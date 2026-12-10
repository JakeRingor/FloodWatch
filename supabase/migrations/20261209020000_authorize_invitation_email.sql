-- Authorize and rate-limit each email attempt using durable audit records.
begin;
create or replace function public.authorize_official_invitation_email(p_token text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_invite floodwatch_private.official_invitations%rowtype;
begin
  perform 1 from floodwatch_private.admin_setup where singleton for update;
  if not public.is_barangay_main_admin() then
    raise exception 'Main Admin access required' using errcode='42501';
  end if;
  if p_token is null or p_token !~ '^[0-9a-f]{64}$' then
    raise exception 'Invalid invitation' using errcode='22023';
  end if;
  select * into v_invite from floodwatch_private.official_invitations
    where token_hash=encode(sha256(convert_to(p_token,'UTF8')), 'hex') for update;
  if not found or v_invite.created_by <> auth.uid() or v_invite.used_at is not null
    or v_invite.revoked_at is not null or v_invite.expires_at <= now() then
    raise exception 'Invitation is unavailable. Create a new invitation.' using errcode='22023';
  end if;
  if exists(select 1 from floodwatch_private.official_audit
    where action='INVITE_EMAIL_ATTEMPT' and subject_id=v_invite.id
      and created_at > now()-interval '60 seconds')
    or (select count(*) from floodwatch_private.official_audit
      where action='INVITE_EMAIL_ATTEMPT' and actor_id=auth.uid()
        and created_at > now()-interval '1 hour') >= 20 then
    raise exception 'Email invitation limit reached. Wait before sending again, or use Copy link.' using errcode='P0001';
  end if;
  insert into floodwatch_private.official_audit(actor_id,action,subject_id)
    values(auth.uid(),'INVITE_EMAIL_ATTEMPT',v_invite.id);
  return jsonb_build_object('email',v_invite.email,'expires_at',v_invite.expires_at);
end;
$$;
revoke all on function public.authorize_official_invitation_email(text) from public, anon, authenticated;
grant execute on function public.authorize_official_invitation_email(text) to authenticated;
commit;
