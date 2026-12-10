/* Email-bound, single-use invitations. Only the database RPC grants access. */
(() => {
  const { client: sb, accountUrl, isAdmin } = window.FloodWatchAuth;
  const $ = id => document.getElementById(id);
  const passwordToggles = [];
  document.querySelectorAll('input[type="password"]').forEach(input => {
    const wrapper = document.createElement('div');
    wrapper.className = 'password-field';
    input.before(wrapper);
    wrapper.append(input);
    const toggle = document.createElement('button');
    toggle.type = 'button';
    toggle.className = 'password-toggle';
    toggle.setAttribute('aria-controls', input.id);
    const label = document.querySelector(`label[for="${input.id}"]`).textContent;
    const update = visible => {
      input.type = visible ? 'text' : 'password';
      toggle.textContent = visible ? 'Hide' : 'Show';
      toggle.setAttribute('aria-label', `${visible ? 'Hide' : 'Show'} ${label.toLowerCase()}`);
      toggle.setAttribute('aria-pressed', String(visible));
    };
    update(false);
    toggle.addEventListener('click', () => update(input.type === 'password'));
    wrapper.append(toggle);
    passwordToggles.push(() => update(false));
  });
  const storageKey = 'floodwatch-pending-admin-setup';
  const panels = ['registerForm', 'resumeForm', 'activatePanel', 'forgotForm', 'resetForm'];
  const callback = window.FloodWatchCallback || location;
  const params = new URLSearchParams(callback.search);
  const fragment = new URLSearchParams(callback.hash.slice(1));
  let pending = {};
  let invitedEmail = '';
  let busy = false;
  let recoverySession = fragment.get('type') === 'recovery';
  // Capture errors before Supabase removes the callback fragment.
  const callbackError = fragment.get('error_description') || params.get('error_description') ||
    fragment.get('error') || params.get('error');

  function message(text, error = false) {
    $('accountMessage').textContent = text;
    $('accountMessage').classList.toggle('is-error', error);
  }
  function show(panel, title, description) {
    passwordToggles.forEach(hide => hide());
    panels.forEach(id => { $(id).hidden = id !== panel; });
    $('accountTitle').textContent = title;
    $('accountDescription').textContent = description;
  }
  function savePending() {
    // Only the invite and email, never the password. Needed when the email
    // opens in a second tab. A different browser must reopen the setup link.
    try { localStorage.setItem(storageKey, JSON.stringify(pending)); }
    catch (_) { message('Browser storage is unavailable. Keep your setup link and reopen it after confirming your email.'); }
  }
  function clearPending() {
    pending = {};
    try { localStorage.removeItem(storageKey); } catch (_) {}
  }
  async function run(action) {
    if (busy) return;
    busy = true;
    document.querySelectorAll('button').forEach(button => { button.disabled = true; });
    message('Please wait...');
    try { await action(); }
    catch (error) {
      if ($('accountTitle').textContent === 'Barangay admin setup') {
        show(null, 'Setup unavailable', 'Check your invitation and connection. If the link has expired, ask the deployment owner for a replacement.');
      }
      message(error.message || 'Unable to continue. Please try again.', true);
    }
    finally {
      busy = false;
      document.querySelectorAll('button').forEach(button => { button.disabled = false; });
    }
  }
  async function rpc(name, args) {
    const { data, error } = await sb.rpc(name, args);
    if (error) {
      if (error.code === 'PGRST202' || error.code === '42883') {
        throw new Error('Admin setup is not deployed yet. Ask the deployment owner to apply the database migration first.');
      }
      throw error;
    }
    return data;
  }
  async function requireInvite() {
    if (!/^[0-9a-f]{64}$/.test(pending.token || '') ||
        await rpc('validate_admin_setup_token', { p_token: pending.token }) !== true) {
      throw new Error('This setup link is invalid, expired, or already used. Ask your Main Admin for a new invitation.');
    }
    const invitation = await rpc('get_admin_setup_invitation', { p_token: pending.token });
    invitedEmail = invitation.email || '';
    for (const id of ['setupEmail', 'resumeEmail']) {
      $(id).readOnly = Boolean(invitedEmail);
      if (invitedEmail) $(id).value = invitedEmail;
    }
  }
  function checkPassword(password, confirmation) {
    if (password.length < 12 || password.length > 128) throw new Error('Use a password with 12 to 128 characters.');
    if (password !== confirmation) throw new Error('Passwords do not match.');
  }
  async function signedInUser() {
    const { data, error } = await sb.auth.getUser();
    if (error || !data.user) throw new Error('Please confirm your email, then sign in with the account you created.');
    return data.user;
  }
  async function activationReady() {
    const user = await signedInUser();
    if (!user.email_confirmed_at) throw new Error('Please confirm your email before activating your account.');
    const expectedEmail = invitedEmail || pending.email;
    if (expectedEmail && user.email.toLowerCase() !== expectedEmail.toLowerCase()) {
      await sb.auth.signOut({ scope: 'local' });
      showResume();
      throw new Error('Sign in with the email you used for this setup.');
    }
    show('activatePanel', 'Activate barangay official', 'This invitation adds your own official account without replacing other officials. Check that this is the email invited by your Main Admin.');
    $('activationIdentity').textContent = `Admin account: ${user.email}`;
    message('Email confirmed. Your password is not shared with the developers.');
  }
  function showResume() {
    show('resumeForm', 'Finish admin setup', 'Already have a FloodWatch account (including the mobile app)? Sign in with its existing password. New accounts must confirm their email first. Keep the original setup link until activation succeeds.');
    $('resumeEmail').value = invitedEmail || pending.email || '';
  }

  $('registerForm').addEventListener('submit', event => {
    event.preventDefault();
    run(async () => {
      const name = $('officialName').value.trim();
      const password = $('setupPassword').value;
      checkPassword(password, $('setupPasswordConfirm').value);
      if (!name) throw new Error('Enter the assigned staff name.');
      await requireInvite();
      const email = invitedEmail || $('setupEmail').value.trim();
      const { error: signOutError } = await sb.auth.signOut({ scope: 'local' });
      if (signOutError) throw signOutError;
      const { data, error } = await sb.auth.signUp({
        email, password,
        options: { data: { full_name: name }, emailRedirectTo: accountUrl('confirm') }
      });
      $('setupPassword').value = '';
      $('setupPasswordConfirm').value = '';
      if (error) throw error;
      pending.email = email;
      savePending();
      showResume();
      if (data.session) {
        await sb.auth.signOut({ scope: 'local' });
        throw new Error('Deployment configuration issue: email confirmation must be enabled in Supabase Auth before testing admin setup. No admin access was granted.');
      }
      message('Check your inbox and spam folder for the confirmation link. If this email already has an account, use its existing password or Forgot Password.');
    });
  });

  $('showResume').addEventListener('click', () => { showResume(); message(''); });
  $('switchAccount').addEventListener('click', () => run(async () => {
    await sb.auth.signOut({ scope: 'local' });
    pending.email = invitedEmail;
    savePending();
    showResume();
    message('Enter the intended barangay account.');
  }));
  $('resumeForm').addEventListener('submit', event => {
    event.preventDefault();
    run(async () => {
      await requireInvite();
      pending.email = invitedEmail || $('resumeEmail').value.trim();
      savePending();
      const { error } = await sb.auth.signInWithPassword({ email: pending.email, password: $('resumePassword').value });
      $('resumePassword').value = '';
      if (error) throw error;
      await activationReady();
    });
  });
  $('activateAccount').addEventListener('click', () => run(async () => {
    await activationReady();
    // Claim is authoritative, atomic, and safe to retry after network failure.
    if (await rpc('claim_barangay_admin', { p_token: pending.token }) !== true) throw new Error('Activation did not complete. Please try again.');
    clearPending();
    show(null, 'Admin account activated', 'Your official account is ready. You can now monitor and review reports from the admin website.');
    message('Your invitation has been used. Other officials can join with their own invitations. Use the sign-in link below.');
  }));
  $('resendConfirmation').addEventListener('click', () => run(async () => {
    await requireInvite();
    if (!$('resumeEmail').reportValidity()) { message('Enter your email first.', true); return; }
    const { error } = await sb.auth.resend({ type: 'signup', email: invitedEmail || $('resumeEmail').value.trim(), options: { emailRedirectTo: accountUrl('confirm') } });
    if (error) throw error;
    message('Confirmation requested, but inbox delivery is not confirmed. Already verified your FloodWatch email? Sign in with your existing password instead; no new signup confirmation may be sent. Otherwise check spam. If nothing arrives, ask the Main Admin to check Supabase Auth logs and SMTP delivery settings before retrying.');
  }));
  $('forgotForm').addEventListener('submit', event => {
    event.preventDefault();
    run(async () => {
      const { error } = await sb.auth.resetPasswordForEmail($('forgotEmail').value.trim(), { redirectTo: accountUrl('reset') });
      if (error) throw error;
      message('If this email has an account, you will receive a password reset link. Check your inbox and spam folder.');
    });
  });
  $('resetForm').addEventListener('submit', event => {
    event.preventDefault();
    run(async () => {
      if (!recoverySession) throw new Error('Open a fresh password reset link from your email.');
      const password = $('newPassword').value;
      checkPassword(password, $('newPasswordConfirm').value);
      const { error } = await sb.auth.updateUser({ password });
      if (error) throw error;
      $('newPassword').value = '';
      $('newPasswordConfirm').value = '';
      recoverySession = false;
      await sb.auth.signOut({ scope: 'local' });
      show(null, 'Password updated', 'Return to admin sign in and use your new password. If setup is still pending, reopen your original setup link.');
      message('Your password has been changed.');
    });
  });
  // Keep the callback synchronous: calling Auth inside it can deadlock the SDK.
  sb.auth.onAuthStateChange(event => { if (event === 'PASSWORD_RECOVERY') recoverySession = true; });

  run(async () => {
    try { pending = JSON.parse(localStorage.getItem(storageKey) || '{}') || {}; } catch (_) { pending = {}; }
    if (fragment.has('setup')) {
      pending = { token: fragment.get('setup') };
      savePending();
      history.replaceState(null, '', location.pathname);
    }
    if (callbackError) {
      show(null, 'Email link unavailable', 'Reopen your original setup link to resend confirmation, or request another password reset.');
      throw new Error(callbackError);
    }
    const { data, error } = await sb.auth.getSession(); // waits for callback parsing
    if (error) throw error;
    if (params.get('mode') === 'forgot') {
      show('forgotForm', 'Forgot password', 'Receive a secure password reset link at your account email.');
      message('');
      return;
    }
    if (params.get('mode') === 'reset' || recoverySession) {
      if (!data.session || !recoverySession) {
        show('forgotForm', 'Request a password reset', 'Your reset link is missing or expired. Request a new one below.');
      } else {
        show('resetForm', 'Set a new password', 'Use a strong password that you do not share with other services.');
      }
      message('');
      return;
    }
    if (data.session && await isAdmin()) {
      // Existing members can return to the dashboard without claiming a link.
      if (!fragment.has('setup') && !pending.token) {
        show(null, 'Admin account ready', 'Your account already has admin access. Return to sign in to open the dashboard.');
        message('');
        return;
      }
    }
    const open = await rpc('admin_registration_open');
    if (!open) {
      clearPending();
      show(null, 'Registration is closed', 'The barangay admin account has already been set up. Use sign in or Forgot Password.');
      message('');
      return;
    }
    if (!pending.token) {
      show(null, 'Setup invitation required', 'Ask your Main Admin for an invitation for your email address. If you confirmed your email in another browser, reopen that original setup link here and sign in to finish.');
      message('Public admin registration is not available.');
      return;
    }
    await requireInvite();
    if (params.get('mode') === 'confirm' && data.session) {
      await activationReady();
    } else if (pending.email) {
      showResume();
      message('Confirm your email, then sign in to finish setup.');
    } else {
      show('registerForm', 'Create barangay admin account', 'For the assigned Sta. Ana barangay staff only. Your email must be confirmed before admin access is granted.');
      message(invitedEmail ? 'Valid invitation. Your invited email is filled in automatically and cannot be changed.' : 'Valid setup invitation.');
    }
  });
})();
