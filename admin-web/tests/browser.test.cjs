// Local UI tests with mocked Supabase. Never sends email or accesses production.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const http = require('node:http');
const { chromium } = require('../../tmp/admin-setup-tests/node_modules/@playwright/test');
const root = path.resolve(__dirname, '..');
const token = 'a'.repeat(64);
let checks = 0;
const ok = (value, label) => { assert.ok(value, label); console.log(`PASS ${++checks}: ${label}`); };

function mockSdk(options) {
  const user = { id: 'test-user', email: 'official@example.invalid', email_confirmed_at: '2026-11-29T00:00:00Z' };
  const state = window.testState = {
    open: true, valid: true, session: null, isAdmin: false, calls: [], ...options
  };
  window.supabase = { createClient: () => {
    if (location.hash.includes('access_token')) history.replaceState(null, '', location.pathname + location.search);
    const client = {
      rpc: async (name, args) => {
        state.calls.push({ name, args });
        if (state.missingMigration) return { error: { code: 'PGRST202' } };
        if (name === 'admin_registration_open') return { data: state.open };
        if (name === 'validate_admin_setup_token') return { data: state.valid && state.open };
        if (name === 'get_admin_setup_invitation') return { data: { email: state.bootstrap ? null : 'official@example.invalid' } };
        if (name === 'is_barangay_admin') return { data: state.isAdmin };
        if (name === 'is_barangay_main_admin') return { data: state.isMain === true };
        if (name === 'list_barangay_officials') return { data: state.members || [] };
        if (name === 'list_official_invitations') return { data: state.invitations || [] };
        if (name === 'list_official_activity') return { data: [] };
        if (name === 'delete_official_invitation') {
          if (state.inviteDeleteError) return { error: { message: 'Invitation deletion failed.' } };
          state.invitations = state.invitations.filter(i => i.id !== args.p_id);
          return { data: true };
        }
        if (name === 'remove_official_access') {
          if (state.removeError) return { error: { message: 'Access removal failed.' } };
          state.members = state.members.filter(m => m.user_id !== args.p_user_id);
          return { data: args.p_user_id };
        }
        if (name === 'create_official_invitation') return { data: { token: 'b'.repeat(64), email: args.p_email, expires_at: '2027-01-01T00:00:00Z' } };
        if (name === 'set_official_active') { state.members.find(m => m.user_id === args.p_user_id).active = args.p_active; return { data: true }; }
        if (name === 'transfer_barangay_main_admin') { state.isMain = false; return { data: true }; }
        if (name === 'claim_barangay_admin') {
          if (!state.session?.user?.email_confirmed_at || !state.valid) return { error: { message: 'Not allowed' } };
          state.isAdmin = true; state.open = false;
          return { data: true };
        }
        throw new Error('Unexpected RPC: ' + name);
      },
      functions: { invoke: async (name, { body }) => {
        state.calls.push({ name, body });
        if (name === 'send-official-invitation') {
          if (state.mailError) return { error: { context: { json: async () => ({ error: 'SMTP unavailable. Use Copy link.' }) } } };
          return { data: { accepted: true } };
        }
        if (state.deleteError) return { error: { context: { json: async () => ({ error: 'Deletion blocked for test.' }) } } };
        state.members = state.members.filter(m => m.user_id !== body.user_id);
        return { data: { deleted: true } };
      } },
      auth: {
        onAuthStateChange: () => ({}),
        getSession: async () => ({ data: { session: state.session } }),
        getUser: async () => ({ data: { user: state.session?.user || null } }),
        signOut: async () => { state.session = null; return {}; },
        signInWithPassword: async args => {
          state.calls.push({ name: 'signInWithPassword', email: args.email });
          if (state.loginError) return { error: { message: 'Invalid login credentials' } };
          state.session = { user: { ...user, email: args.email } };
          return { data: state.session };
        },
        signUp: async args => {
          state.calls.push({ name: 'signUp', email: args.email, options: args.options });
          return { data: { user, session: state.autoConfirm ? { user } : null } };
        },
        resend: async args => { state.calls.push({ name: 'resend', ...args }); return {}; },
        resetPasswordForEmail: async (email, options) => { state.calls.push({ name: 'resetPasswordForEmail', email, options }); return {}; },
        updateUser: async () => { state.calls.push({ name: 'updateUser' }); return {}; }
      },
      from: () => {
        const chain = new Proxy({}, { get: (_, name) => name === 'then' ? resolve => resolve({ data: [], error: null }) : () => chain });
        return chain;
      },
      channel: () => { const chain = { on: () => chain, subscribe: () => chain }; return chain; },
      removeChannel: async () => {}
    };
    return client;
  } };
}

const server = http.createServer((req, res) => {
  const pathname = decodeURIComponent(new URL(req.url, 'http://localhost').pathname);
  const file = path.resolve(root, '.' + (pathname === '/' ? '/index.html' : pathname));
  if (!file.startsWith(root + path.sep)) { res.writeHead(403).end(); return; }
  fs.readFile(file, (error, data) => {
    if (error) { res.writeHead(404).end(); return; }
    const type = { '.html': 'text/html', '.js': 'application/javascript', '.css': 'text/css', '.jpg': 'image/jpeg' }[path.extname(file)] || 'application/octet-stream';
    res.writeHead(200, { 'Content-Type': type }); res.end(data);
  });
});

(async () => {
  let browser;
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  const errors = [];
  try {
    browser = await chromium.launch({ channel: 'msedge', headless: true });
    async function pageFor(url, state = {}, pending = null, viewport) {
      const context = await browser.newContext({ viewport: viewport || { width: 1280, height: 900 } });
      await context.addInitScript(({ state, pending }) => {
        window.testOptions = state;
        if (pending) localStorage.setItem('floodwatch-pending-admin-setup', JSON.stringify(pending));
      }, { state, pending });
      await context.route('**/*', route => {
        const url = route.request().url();
        if (url.startsWith(base)) return route.continue();
        if (url.includes('@supabase/supabase-js')) return route.fulfill({ contentType: 'application/javascript', body: `(${mockSdk.toString()})(window.testOptions);` });
        return route.abort(); // Explicitly prohibit live API/email traffic.
      });
      const page = await context.newPage();
      page.on('pageerror', error => errors.push(error.message));
      await page.goto(base + url);
      await page.waitForFunction(() => window.testState && !document.querySelector('button:disabled'));
      return page;
    }
    const publicPage = await pageFor('/admin-account.html');
    await publicPage.getByRole('heading', { name: 'Setup invitation required' }).waitFor();
    ok(!await publicPage.locator('#registerForm').isVisible(), 'no public admin signup form without invitation');
    const closed = await pageFor('/admin-account.html', { open: false });
    await closed.getByRole('heading', { name: 'Registration is closed' }).waitFor();
    ok(!await closed.locator('#registerForm').isVisible(), 'closed setup hides signup form');
    const invalid = await pageFor(`/admin-account.html#setup=${token}`, { valid: false });
    await invalid.getByText('This setup link is invalid, expired, or already used.', { exact: false }).waitFor();
    ok(!await invalid.locator('#registerForm').isVisible(), 'invalid or expired invitation cannot show signup form');
    const missing = await pageFor('/admin-account.html', { missingMigration: true });
    await missing.getByText('Admin setup is not deployed yet.', { exact: false }).waitFor();
    ok(true, 'missing migration gives actionable message');

    const signup = await pageFor(`/admin-account.html#setup=${token}`, {}, null, { width: 390, height: 844 });
    await signup.locator('#registerForm').waitFor({ state: 'visible' });
    ok(!signup.url().includes(token), 'invite removed from browser address bar before SDK loading');
    ok(await signup.evaluate(() => document.documentElement.scrollWidth <= innerWidth), 'signup form fits mobile viewport');
    await signup.locator('#officialName').fill('Barangay Staff');
    ok(await signup.locator('#setupEmail').inputValue() === 'official@example.invalid', 'invitation email automatically filled from RPC');
    ok(await signup.locator('#setupEmail').evaluate(el => el.readOnly), 'invitation email is read-only');
    await signup.locator('#setupEmail').evaluate(el => { el.value = 'tampered@example.invalid'; });
    await signup.locator('#setupPassword').fill('test-only-password');
    await signup.getByRole('button', { name: 'Show password', exact: true }).click();
    ok(await signup.locator('#setupPassword').getAttribute('type') === 'text', 'Show reveals password');
    ok(await signup.locator('#setupPasswordConfirm').getAttribute('type') === 'password', 'confirmation stays masked independently');
    await signup.getByRole('button', { name: 'Hide password', exact: true }).click();
    ok(await signup.locator('#setupPassword').getAttribute('type') === 'password' && await signup.locator('#setupPassword').inputValue() === 'test-only-password', 'Hide masks without changing value');
    await signup.getByRole('button', { name: 'Show confirm password', exact: true }).click();
    ok(await signup.locator('#setupPasswordConfirm').getAttribute('type') === 'text', 'confirm password can be revealed');
    await signup.getByRole('button', { name: 'Hide confirm password', exact: true }).click();
    await signup.locator('#setupPasswordConfirm').fill('not-the-same-password');
    await signup.getByRole('button', { name: 'Create account & send confirmation' }).click();
    await signup.getByText('Passwords do not match.', { exact: true }).waitFor();
    ok(!(await signup.evaluate(() => testState.calls)).some(call => call.name === 'signUp'), 'password mismatch never calls signup');
    await signup.locator('#setupPasswordConfirm').fill('test-only-password');
    await signup.getByRole('button', { name: 'Create account & send confirmation' }).click();
    await signup.locator('#resumeForm').waitFor({ state: 'visible' });
    const signupCall = (await signup.evaluate(() => testState.calls)).find(call => call.name === 'signUp');
    ok(signupCall.email === 'official@example.invalid', 'signup ignores tampered input and rechecks bound email');
    ok(await signup.locator('#resumeEmail').inputValue() === 'official@example.invalid' && await signup.locator('#resumeEmail').evaluate(el => el.readOnly), 'resume email also filled and locked');
    ok(signupCall.options.emailRedirectTo.endsWith('admin-account.html?mode=confirm'), 'confirmation redirects to web callback, not Android');
    ok(!JSON.stringify(signupCall.options).includes(token) && !signupCall.options.data.role, 'signup metadata contains no invite secret or admin role');
    ok(!await signup.locator('#setupPassword').inputValue(), 'password cleared after signup');
    ok(!(await signup.evaluate(() => testState.calls)).some(call => call.name === 'claim_barangay_admin'), 'signup alone never grants admin');
    ok(!(await signup.evaluate(() => localStorage.getItem('floodwatch-pending-admin-setup'))).includes('test-only-password'), 'password is not persisted in setup storage');
    await signup.getByRole('button', { name: 'Resend confirmation email' }).click();
    await signup.getByText('Confirmation requested, but inbox delivery is not confirmed.', { exact: false }).waitFor();
    ok((await signup.evaluate(() => testState.calls)).some(call => call.name === 'resend'), 'resend confirmation works');
    await signup.locator('#resumePassword').fill('test-only-password');
    await signup.getByRole('button', { name: 'Sign in & activate admin account' }).click();
    await signup.locator('#activatePanel').waitFor({ state: 'visible' });
    ok((await signup.locator('#activationIdentity').textContent()).includes('official@example.invalid'), 'activation explicitly identifies account before turnover');
    await signup.getByRole('button', { name: 'Activate this barangay admin account' }).click();
    await signup.getByRole('heading', { name: 'Admin account activated' }).waitFor();
    ok(await signup.evaluate(() => localStorage.getItem('floodwatch-pending-admin-setup')) === null, 'successful activation removes stored invite');

    const verifiedUser = { user: { id: 'official', email: 'official@example.invalid', email_confirmed_at: '2026-11-29T00:00:00Z' } };
    const confirmed = await pageFor('/admin-account.html?mode=confirm#access_token=fake&type=signup', { session: verifiedUser }, { token, email: 'official@example.invalid' });
    await confirmed.locator('#activatePanel').waitFor({ state: 'visible' });
    ok(true, 'email callback in another tab restores invite and offers activation');
    const otherBrowser = await pageFor('/admin-account.html?mode=confirm#access_token=fake&type=signup', { session: verifiedUser });
    await otherBrowser.getByRole('heading', { name: 'Setup invitation required' }).waitFor();
    ok((await otherBrowser.locator('#accountDescription').textContent()).includes('original setup link'), 'different browser is instructed to reopen original invite');
    const wrongUser = await pageFor('/admin-account.html?mode=confirm#access_token=fake&type=signup', { session: { user: { ...verifiedUser.user, email: 'wrong@example.invalid' } } }, { token, email: 'official@example.invalid' });
    await wrongUser.locator('#resumeForm').waitFor({ state: 'visible' });
    ok(!await wrongUser.locator('#activatePanel').isVisible(), 'callback for wrong email cannot accidentally claim slot');
    const recovery = await pageFor('/admin-account.html?mode=reset#access_token=fake&type=recovery', { session: verifiedUser });
    await recovery.locator('#resetForm').waitFor({ state: 'visible' });
    await recovery.locator('#newPassword').fill('new-test-password');
    await recovery.locator('#newPasswordConfirm').fill('new-test-password');
    await recovery.getByRole('button', { name: 'Save new password' }).click();
    await recovery.getByRole('heading', { name: 'Password updated' }).waitFor();
    ok(true, 'recovery works even after SDK consumes callback fragment');
    const expiredRecovery = await pageFor('/admin-account.html?mode=reset');
    await expiredRecovery.locator('#forgotForm').waitFor({ state: 'visible' });
    ok(!await expiredRecovery.locator('#resetForm').isVisible(), 'missing recovery session cannot update password');
    const errorLink = await pageFor('/admin-account.html?mode=confirm#error=access_denied&error_description=Expired+link');
    await errorLink.getByRole('heading', { name: 'Email link unavailable' }).waitFor();
    ok((await errorLink.locator('#accountMessage').textContent()).includes('Expired link'), 'email callback error is not displayed as success');
    const forgot = await pageFor('/admin-account.html?mode=forgot');
    await forgot.locator('#forgotEmail').fill('official@example.invalid');
    await forgot.getByRole('button', { name: 'Send password reset link' }).click();
    await forgot.getByText('If this email has an account,', { exact: false }).waitFor();
    ok((await forgot.evaluate(() => testState.calls)).some(call => call.name === 'resetPasswordForEmail' && call.options.redirectTo.endsWith('mode=reset')), 'password recovery uses admin callback');

    const login = await pageFor('/index.html', { open: false });
    ok(!await login.locator('#createAdminAccount').isVisible(), 'login hides registration after completed setup');
    await login.locator('#adminEmail').fill('resident@example.invalid');
    await login.locator('#adminPassword').fill('resident-password');
    await login.getByRole('button', { name: 'Show password', exact: true }).click();
    ok(await login.locator('#adminPassword').getAttribute('type') === 'text', 'login password can be shown');
    await login.getByRole('button', { name: 'Hide password', exact: true }).click();
    ok(await login.locator('#adminPassword').getAttribute('type') === 'password' && await login.locator('#adminPassword').inputValue() === 'resident-password', 'login password can be hidden without changing value');
    await login.locator('#adminSignIn').click();
    await login.getByText('This account does not have admin access.', { exact: false }).waitFor();
    ok(!await login.locator('#dashboard').isVisible(), 'resident cannot enter admin dashboard');
    const admin = await pageFor('/index.html', { open: false, isAdmin: true, session: verifiedUser });
    await admin.locator('#dashboard').waitFor({ state: 'visible' });
    ok(true, 'restored admin session is checked via database RPC before dashboard');

    ok(!await admin.locator('#manageOfficials').isVisible(), 'ordinary official does not see account management');
    const manager = await pageFor('/index.html', { open: true, isAdmin: true, isMain: true, session: verifiedUser, members: [
      { user_id: 'official', email: 'official@example.invalid', full_name: 'Main Staff', role: 'main_admin', active: true },
      { user_id: 'staff2', email: 'staff2@example.invalid', full_name: '<img src=x onerror=alert(1)>', role: 'official', active: true }
    ] });
    await manager.locator('#manageOfficials').click();
    await manager.locator('#officialRows tr').first().waitFor();
    ok(await manager.locator('#officialRows tr').count() === 2, 'Main Admin sees both accounts');
    ok(await manager.locator('#officialRows img').count() === 0, 'official names render as text, not executable HTML');
    await manager.locator('#officialInviteEmail').fill('newstaff@example.invalid');
    await manager.getByRole('button', { name: 'Send invitation via email' }).click();
    await manager.locator('#createdInvitation').waitFor({ state: 'visible' });
    ok((await manager.locator('#officialInviteLink').inputValue()).includes('#setup='), 'manager receives single-use link');
    ok((await manager.locator('#createdInvitationDetails').textContent()).includes('newstaff@example.invalid'), 'invitation identifies intended email');
    await manager.getByText('Invitation accepted by the email provider.', {exact:false}).waitFor();
    ok((await manager.evaluate(() => testState.calls)).some(c => c.name === 'send-official-invitation' && c.body.token === 'b'.repeat(64)), 'backend receives invitation token, not arbitrary message or recipient');
    await manager.evaluate(() => testState.mailError = true);
    await manager.getByRole('button', { name: 'Send invitation via email' }).click();
    await manager.getByText('SMTP unavailable. Use Copy link.', {exact:false}).waitFor();
    ok(await manager.locator('#createdInvitation').isVisible(), 'SMTP failure retains Copy link fallback');
    manager.on('dialog', dialog => dialog.accept());
    await manager.getByRole('button', { name: 'Deactivate', exact: true }).click();
    await manager.getByRole('button', { name: 'Reactivate', exact: true }).waitFor();
    ok(true, 'Main Admin can deactivate official through management screen');
    await manager.getByRole('button', { name: 'Reactivate', exact: true }).click();
    await manager.getByRole('button', { name: 'Transfer Main Admin', exact: true }).waitFor();
    await manager.getByRole('button', { name: 'Transfer Main Admin', exact: true }).click();
    await manager.locator('#officialsDialog').waitFor({ state: 'hidden' });
    ok(!await manager.locator('#manageOfficials').isVisible(), 'handover removes former Main Admin management UI');

    const deletion = await pageFor('/index.html', { isAdmin: true, isMain: true, session: verifiedUser, members: [
      { user_id: 'official', email: 'official@example.invalid', role: 'main_admin', active: true },
      { user_id: 'staff2', email: 'staff2@example.invalid', role: 'official', active: false }
    ] });
    await deletion.locator('#manageOfficials').click();
    await deletion.evaluate(() => {
      document.getElementById('officialActivity').replaceChildren(...Array.from({ length: 60 }, (_, i) => {
        const li = document.createElement('li'); li.textContent = `Activity entry ${i + 1}`; return li;
      }));
    });
    const activityScroll = await deletion.locator('#officialActivity').evaluate(el => {
      el.scrollTop = 100;
      return { height: el.clientHeight, overflowing: el.scrollHeight > el.clientHeight, scrolled: el.scrollTop > 0, focusable: el.tabIndex === 0 };
    });
    ok(activityScroll.height <= 280 && activityScroll.overflowing && activityScroll.scrolled && activityScroll.focusable, 'activity list has bounded keyboard-accessible independent scroll');
    const removeAccess = deletion.getByRole('button', { name: 'Remove official access', exact: true });
    await removeAccess.waitFor();
    ok(await deletion.getByRole('button', { name: 'Delete Account', exact: true }).count() === 0, 'Delete Account button is absent');
    ok(await removeAccess.count() === 1, 'only inactive Official has Remove official access');
    deletion.once('dialog', d => d.dismiss());
    await removeAccess.click();
    await deletion.getByText('No changes made.', { exact: true }).waitFor();
    ok(!(await deletion.evaluate(() => testState.calls)).some(c => c.name === 'remove_official_access'), 'cancel does not remove access');
    deletion.on('dialog', d => d.accept());
    await deletion.evaluate(() => testState.removeError = true);
    await removeAccess.click();
    await deletion.getByText('Access removal failed.', { exact: true }).waitFor();
    ok(await deletion.locator('#officialRows tr').count() === 2, 'failed removal keeps official listed');
    await deletion.evaluate(() => testState.removeError = false);
    await removeAccess.click();
    await deletion.getByText('Official access removed.', { exact: false }).waitFor();
    ok(await deletion.locator('#officialRows tr').count() === 1, 'successful removal refreshes list');
    ok(!(await deletion.evaluate(() => testState.calls)).some(c => c.name === 'delete-official-account'), 'removing access never invokes account deletion');

    const invites = await pageFor('/index.html', { isAdmin: true, isMain: true, session: verifiedUser,
      invitations: ['Pending', 'Revoked', 'Accepted', 'Expired'].map((state, i) => ({
        id: String(i), email: `staff${i}@example.invalid`, expires_at: state === 'Expired' ? '2020-01-01' : '2099-01-01',
        revoked_at: state === 'Revoked' ? '2026-01-01' : null, used_at: state === 'Accepted' ? '2026-01-01' : null
      })) });
    await invites.locator('#manageOfficials').click();
    await invites.locator('#invitationRows tr').first().waitFor();
    ok(await invites.getByRole('button', { name: 'Delete', exact: true }).count() === 4, 'Delete offered for all invitation states');
    invites.once('dialog', d => d.dismiss());
    await invites.getByRole('button', { name: 'Delete', exact: true }).first().click();
    await invites.getByText('No changes made.', {exact:true}).waitFor();
    ok(!(await invites.evaluate(() => testState.calls)).some(c => c.name === 'delete_official_invitation'), 'cancel invitation delete does not call server');
    invites.on('dialog', d => d.accept());
    await invites.evaluate(() => testState.inviteDeleteError = true);
    await invites.getByRole('button', { name: 'Delete', exact: true }).first().click();
    await invites.getByText('Invitation deletion failed.', {exact:true}).waitFor();
    ok(await invites.locator('#invitationRows tr').count() === 4, 'failed delete keeps invitations');
    await invites.evaluate(() => testState.inviteDeleteError = false);
    await invites.getByRole('button', { name: 'Delete', exact: true }).first().click();
    await invites.getByText('Invitation deleted.', {exact:false}).waitFor();
    ok(await invites.locator('#invitationRows tr').count() === 3, 'successful delete refreshes invitation list');
    const preview = await pageFor(`/admin-account.html#setup=${token}`, {}, null, { width: 1280, height: 900 });
    await preview.locator('#registerForm').waitFor({ state: 'visible' });
    fs.mkdirSync(path.join(root, '../tmp/admin-setup-tests'), { recursive: true });
    await preview.screenshot({ path: path.join(root, '../tmp/admin-setup-tests/setup-desktop.png'), fullPage: true });
    const mobilePreview = await pageFor(`/admin-account.html#setup=${token}`, {}, null, { width: 390, height: 844 });
    await mobilePreview.locator('#registerForm').waitFor({ state: 'visible' });
    await mobilePreview.screenshot({ path: path.join(root, '../tmp/admin-setup-tests/setup-mobile.png'), fullPage: true });
    ok(errors.length === 0, 'no uncaught browser errors: ' + errors.join(', '));
    console.log(`\n${checks} browser checks passed. Supabase mocked; no real emails sent.`);
  } finally {
    if (browser) await browser.close();
    await new Promise(resolve => server.close(resolve));
  }
})().catch(error => { console.error(error); process.exitCode = 1; });
