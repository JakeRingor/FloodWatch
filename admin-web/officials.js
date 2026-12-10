/* Official management RPCs require Main Admin privileges on the server. */
(() => {
  const sb = window.FloodWatchAuth.client;
  const $ = id => document.getElementById(id);
  let mainAdmin = false;
  let busy = false;
  let refreshVersion = 0;
  $('inviteOfficialForm').querySelector('button[type="submit"]').textContent = 'Send invitation via email';

  async function rpc(name, args) {
    const { data, error } = await sb.rpc(name, args);
    if (error) throw new Error(error.message || 'Unable to manage officials.');
    return data;
  }
  function status(text, error = false) {
    $('officialStatus').textContent = text;
    $('officialStatus').classList.toggle('is-error', error);
  }
  async function action(work) {
    if (busy) return;
    busy = true;
    $('officialsDialog').querySelectorAll('button:not([data-close])').forEach(b => { b.disabled = true; });
    status('Please wait...');
    try { await work(); }
    catch (error) { status(error.message, true); }
    finally {
      busy = false;
      $('officialsDialog').querySelectorAll('button').forEach(b => { b.disabled = false; });
    }
  }
  function cell(row, value) {
    const td = document.createElement('td');
    td.textContent = value == null ? '' : String(value);
    row.append(td);
    return td;
  }
  function button(container, label, handler) {
    const button = document.createElement('button');
    button.type = 'button'; button.className = 'official-action'; button.textContent = label;
    button.addEventListener('click', () => action(handler));
    container.append(button);
  }
  const date = value => new Date(value).toLocaleString();
  async function refresh() {
    const version = ++refreshVersion;
    const [members, invitations, activity] = await Promise.all([
      rpc('list_barangay_officials'), rpc('list_official_invitations'), rpc('list_official_activity')
    ]);
    if (version !== refreshVersion || !mainAdmin) return;
    $('officialRows').replaceChildren();
    for (const member of members) {
      const row = document.createElement('tr');
      cell(row, member.email); cell(row, member.full_name || '—');
      cell(row, member.role === 'main_admin' ? 'Main Admin' : 'Official');
      cell(row, member.active ? 'Active' : 'Deactivated');
      const actions = cell(row, '');
      if (member.role === 'official') {
        button(actions, member.active ? 'Deactivate' : 'Reactivate', async () => {
          if (!confirm(`${member.active ? 'Deactivate' : 'Reactivate'} ${member.email}? ${member.active ? 'Their admin access will stop immediately.' : 'They will regain report-management access.'}`)) { status('No changes made.'); return; }
          await rpc('set_official_active', { p_user_id: member.user_id, p_active: !member.active });
          await refresh(); status('Official access updated.');
        });
        if (member.active) button(actions, 'Transfer Main Admin', async () => {
          if (!confirm(`Transfer Main Admin to ${member.email}? You will remain an Official but lose account-management access. All pending invitations will be revoked. This person must transfer the role back if needed.`)) { status('No changes made.'); return; }
          await rpc('transfer_barangay_main_admin', { p_user_id: member.user_id });
          await refreshAccess();
          alert('Main Admin transferred. Your account can still manage reports.');
        });
        if (!member.active) button(actions, 'Remove official access', async () => {
          if (!confirm(`Remove official access for ${member.email}?\n\nThis removes them from the Officials list, but KEEPS their mobile/resident login, profile, reports, uploaded files, and review history. Old invitation links will stop working. A new invitation is required to grant official access again.`)) { status('No changes made.'); return; }
          await rpc('remove_official_access', { p_user_id: member.user_id });
          $('createdInvitation').hidden = true; $('officialInviteLink').value = '';
          await refresh();
          status('Official access removed. The mobile/resident account and all existing data were preserved.');
        });

      }
      $('officialRows').append(row);
    }
    $('invitationRows').replaceChildren();
    for (const invitation of invitations) {
      const row = document.createElement('tr');
      const state = invitation.used_at ? 'Accepted' : invitation.revoked_at ? 'Revoked' : new Date(invitation.expires_at) <= new Date() ? 'Expired' : 'Pending';
      cell(row, invitation.email); cell(row, state); cell(row, date(invitation.expires_at));
      const actions = cell(row, '');
      if (state === 'Pending') button(actions, 'Revoke', async () => {
        if (!confirm(`Revoke the pending invitation for ${invitation.email}?`)) { status('No changes made.'); return; }
        await rpc('revoke_official_invitation', { p_id: invitation.id });
        // Do not leave an invalid invitation in the copy-link panel.
        $('createdInvitation').hidden = true; $('officialInviteLink').value = '';
        await refresh(); status('Invitation revoked.');
      });
      button(actions, 'Delete', async () => {
        if (!confirm(`Delete the invitation for ${invitation.email} from Recent invitations? Any unused link will stop working. This does NOT delete the staff account or remove its access. Audit history is retained.`)) { status('No changes made.'); return; }
        await rpc('delete_official_invitation', { p_id: invitation.id });
        $('createdInvitation').hidden = true; $('officialInviteLink').value = '';
        await refresh(); status('Invitation deleted. Staff accounts and access were not changed.');
      });
      $('invitationRows').append(row);
    }
    $('officialActivity').replaceChildren();
    for (const entry of activity) {
      const item = document.createElement('li');
      item.textContent = `${date(entry.created_at)} · ${entry.actor_email || 'System'} · ${entry.action.replaceAll('_', ' ')}${entry.subject_id ? ` · ${entry.subject_id}` : ''}`;
      $('officialActivity').append(item);
    }
  }
  function clear() {
    refreshVersion++;
    $('officialsDialog').close();
    $('officialRows').replaceChildren(); $('invitationRows').replaceChildren(); $('officialActivity').replaceChildren();
    $('createdInvitation').hidden = true; $('officialInviteLink').value = ''; $('officialInviteEmail').value = '';
  }
  async function refreshAccess() {
    mainAdmin = await rpc('is_barangay_main_admin') === true;
    $('manageOfficials').hidden = !mainAdmin;
    $('adminRoleDisplay').textContent = mainAdmin ? 'Main Admin' : 'Official';
    if (!mainAdmin) clear();
  }
  $('manageOfficials').addEventListener('click', () => {
    if (!mainAdmin) return;
    $('officialsDialog').showModal();
    action(async () => { await refresh(); status('Invite each staff member using their own email address.'); });
  });
  $('closeOfficials').addEventListener('click', () => clear());
  $('officialsDialog').addEventListener('cancel', () => clear());
  $('refreshOfficials').addEventListener('click', () => action(async () => { await refresh(); status('List refreshed.'); }));
  $('inviteOfficialForm').addEventListener('submit', event => {
    event.preventDefault();
    action(async () => {
      $('createdInvitation').hidden = true; $('officialInviteLink').value = '';
      const email = $('officialInviteEmail').value.trim();
      const result = await rpc('create_official_invitation', { p_email: email, p_hours: Number($('officialInviteHours').value) });
      if (!mainAdmin || !$('officialsDialog').open) return;
      const link = new URL(window.FloodWatchAuth.accountUrl());
      link.hash = new URLSearchParams({ setup: result.token }).toString();
      $('officialInviteLink').value = link.href;
      $('createdInvitationDetails').textContent = `For ${result.email} only. Expires ${date(result.expires_at)}.`;
      $('createdInvitation').hidden = false;
      await refresh();
      status('Invitation created. Sending email...');
      // Keep this exact link visible even if SMTP fails; never create a second
      // invitation automatically, since doing so revokes the first one.
      try {
        const { data, error } = await sb.functions.invoke('send-official-invitation', { body: { token: result.token } });
        if (error) {
          let detail = 'Email delivery could not be confirmed. Use Copy link to send this invitation privately.';
          try { detail = (await error.context.json()).error || detail; } catch (_) {}
          throw new Error(detail);
        }
        if (!data?.accepted) throw new Error('Email delivery could not be confirmed. Use Copy link.');
        status('Invitation accepted by the email provider. Ask the official to check Inbox and Spam. Copy link is available as backup. New accounts still need signup email confirmation.');
      } catch (error) {
        status(`${error.message || 'Email could not be sent.'} Your invitation link below is still available.`, true);
      }
    });
  });
  $('copyOfficialInvite').addEventListener('click', () => action(async () => {
    try { await navigator.clipboard.writeText($('officialInviteLink').value); status('Invitation copied. Send it privately to the invited official.'); }
    catch (_) { $('officialInviteLink').focus(); $('officialInviteLink').select(); status('Select the link and copy it manually.'); }
  }));
  window.FloodWatchOfficials = { refreshAccess, clear };
})();
