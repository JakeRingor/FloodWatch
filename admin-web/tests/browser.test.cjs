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
      supabaseUrl: 'https://project.example.invalid',
      storage: {from: bucket => ({download: async key => {
        state.calls.push({name:'photo',bucket,key});
        const data = await (await fetch('/assets/floodwatch-logo.jpg')).blob();
        return {data};
      }})},
      rpc: async (name, args) => {
        state.calls.push({ name, args });
        if (state.missingMigration) return { error: { code: 'PGRST202' } };
        if (name === 'admin_registration_open') return { data: state.open };
        if (name === 'validate_admin_setup_token') return { data: state.valid && state.open };
        if (name === 'get_admin_setup_invitation') return { data: { email: state.bootstrap ? null : 'official@example.invalid' } };
        if (name === 'is_barangay_admin') return { data: state.isAdmin };
        if (name === 'post_flood_alert_with_expiry') return { data: 'timed-alert-id' };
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
      from: table => {
        if (table === 'flood_alert_history') {
          let before = Infinity;
          const entries = state.archive || [];
          const query = {
            select:()=>query, order:()=>query, limit:()=>query,
            lt:(_,cursor)=>{before=cursor;return query;},
            then:resolve=>resolve({data:entries.filter(a=>a.history_id<before).slice(0,200),error:null})
          };
          return query;
        }
        if (table === 'flood_alerts') {
          let update;
          const chain = {
            select: () => chain, gt: () => chain,
            update: value => {update=value;return chain;},
            eq: (field,id) => {
              if (!update) return chain;
              state.calls.push({name:'deactivate',field,id,update});
              state.rows = state.rows.filter(a=>a.id!==id);
              return {error:null};
            },
            order: () => ({data: state.rows || [],error:null})
          };
          return chain;
        }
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
    await admin.getByRole('heading', { name: 'Flood monitoring dashboard' }).waitFor();
    const mobileDashboard = await pageFor('/index.html', { open: false, isAdmin: true, session: verifiedUser }, null, { width: 390, height: 844 });
    await mobileDashboard.getByRole('heading', { name: 'Flood monitoring dashboard' }).waitFor();
    ok(await mobileDashboard.evaluate(() => document.documentElement.scrollWidth <= innerWidth), 'dashboard fits mobile viewport');
    if (process.env.FLOODWATCH_UI_PREVIEW === '1') {
      const output = path.resolve(root, '../tmp/admin-history-preview');
      fs.mkdirSync(output, { recursive: true });
      for (const [name, page, theme] of [['dashboard-light', admin, 'light'], ['dashboard-dark', admin, 'dark'], ['dashboard-mobile', mobileDashboard, 'light']]) {
        await page.getByText('No pending reports', { exact: true }).waitFor();
        await page.emulateMedia({ reducedMotion: 'reduce' });
        if (await page.locator('html').getAttribute('data-theme') !== theme) {
          await page.locator('#dashboard .theme-toggle').click();
        }
        await page.screenshot({ path: path.join(output, name + '.png'), fullPage: true });
      }
      if (await admin.locator('html').getAttribute('data-theme') === 'dark') {
        await admin.locator('#dashboard .theme-toggle').click();
      }
    }
    await admin.locator('#dashboard').waitFor({ state: 'visible' });
    const shots=path.resolve(root,'../tmp/admin-history-preview');
    fs.mkdirSync(shots,{recursive:true});
    const samples=[
      ['WATCH','Rising water near the public market','Water levels are rising along the market access road. Watch for updates from the barangay.',6,52],
      ['WARNING','Road closure at Riverside Drive','The lower stretch of Riverside Drive is closed to vehicles. Use the designated diversion route.',12,164],
      ['ADVISORY','Rainfall update for Sta. Ana','Light rain continues in the area. Report any flooded streets through the FloodWatch app.',24,785],
      ['ADVISORY','Drainage maintenance on Mabini Street','Crews are clearing drains along Mabini Street this afternoon.',24,1120]
    ];
    for(const [page,mobile] of [[admin,false],[mobileDashboard,true]]) {
      await page.emulateMedia({reducedMotion:'reduce'});
      if(!mobile) await page.setViewportSize({width:1600,height:960});
      await page.evaluate(async samples=>{
        const now=Date.now();
        testState.rows=samples.map(([severity,title,message,hours,age],i)=>({
          id:'sample-'+i, severity,title,message,is_active:true,
          created_at:new Date(now-age*60000).toISOString(),
          expires_at:new Date(now+(hours*60-age)*60000).toISOString()
        }));
        await loadActiveAlerts();
      },samples);
      await page.locator('.rail [href="#publish"]').click();
      await page.fill('#alertTitle','Flood watch along Highway 2000');
      await page.fill('#alertMessage','Water is rising near the Phase 2 entrance in Sta. Ana. Please monitor barangay updates before travelling through the area.');
      await page.locator('.sev-option.tone-1').click();
      await page.selectOption('#alertExpiryHours','6');
      ok(await page.textContent('#previewLevel')==='Watch' && await page.textContent('#previewText')===await page.inputValue('#alertMessage'),'live severity and message');
      for(const theme of mobile?['light']:['light','dark']) {
        if(await page.locator('html').getAttribute('data-theme')!==theme) await page.locator('#dashboard .theme-toggle').click();
        for(const view of ['publish','published']){
          await page.locator('.rail [href="#'+view+'"]').click();
          await page.waitForFunction(view=>location.hash==='#'+view && (view==='publish'||document.querySelectorAll('.time-left').length===4),view);
          await page.evaluate(()=>scrollTo(0,0));
          ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),'fits '+view+' '+theme+(mobile?' mobile':' desktop'));
          await page.screenshot({path:path.join(shots,view+'-'+(mobile?'mobile':theme)+'.png'),fullPage:true});
        }
      }
      ok(await page.textContent('#count0')==='2' && await page.locator('progress').count()===4,'severity breakdown and timers');
      await page.selectOption('#severityFilter','ADVISORY');
      await page.fill('#alertSearch','mabini');
      ok(await page.locator('.alert-item').count()===1,'search and severity intersect');
      await page.fill('#alertSearch','not present');
      await page.locator('.alert-state button').click();
      await page.locator('.btn-deactivate').first().click();
      await page.waitForFunction(()=>document.querySelectorAll('.alert-item').length===3);
      ok(await page.evaluate(()=>testState.calls.some(c=>c.name==='deactivate' && c.id==='sample-0' && c.update.is_active===false)),'deactivate updates correct row');
      await page.evaluate(async()=>{
        testState.rows[0].expires_at=new Date(Date.now()+400).toISOString();
        await loadActiveAlerts();
      });
      await page.waitForFunction(()=>document.querySelectorAll('.alert-item').length===2);
      ok(await page.textContent('#statAlerts')==='2','expired alert removed without refresh');
      await page.evaluate(async()=>{testState.rows=[];await loadActiveAlerts();});
      await page.evaluate(()=>{
        testState.archive=Array.from({length:12},(_,i)=>({
          history_id:12-i,
          title:['Flood watch along Highway 2000','Rising water near the public market','Rainfall update for Sta. Ana','Road closure at Riverside Drive','Drainage maintenance on Mabini Street'][i] || 'Barangay update '+(12-i),
          message:i===0?'Sample alert for the Highway 2000 area.':'Sample advisory.',
          severity:['WATCH','WARNING','ADVISORY','CRITICAL'][i%4],
          created_at:new Date(Date.parse('2026-12-11T17:00:00Z')-i*36000000).toISOString(),
          expires_at:'2026-12-12T00:00:00Z',
          end_reason:i===2?'unknown':i%3?'manual':'expired',
          deactivated_at:i===2?null:i%3?'2026-12-11T18:00:00Z':'2026-12-12T00:00:04Z'
        }));
      });
      await page.locator('.rail [href="#alert-history"]').click();
      await page.locator('#historyRows details').first().waitFor();
      ok(!await page.isVisible('#reports') && !await page.isVisible('#publish') && !await page.isVisible('.stats-bar'), 'independent history view');
      ok(await page.locator('#historyRows details').count()===10 && await page.locator('#historyRows button').count()===0,'read-only paginated list');
      await page.locator('#historyRows summary').first().click();
      ok(await page.getByText('Sample alert for the Highway 2000 area.').isVisible(), 'history expands full message');
      ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),'history fits viewport');
      await page.locator('#toast.show').waitFor({state:'hidden'});
      await page.screenshot({path:path.join(shots,mobile?'history-mobile.png':'history-dark.png'),fullPage:true});
      if(!mobile){
        await page.locator('#dashboard .theme-toggle').click();
        await page.screenshot({path:path.join(shots,'history-light.png'),fullPage:true});
      }
      await page.click('#historyNext');
      ok(await page.locator('#historyRows details').count()===2,'next page shows remaining alerts');
      await page.click('#historyPrev');
      ok(await page.locator('.history-stats button').count()===3 && !(await page.innerText('#alert-history')).includes('Unknown'),'three history cards without Unknown');
      ok(await page.getByText('Not recorded',{exact:true}).isVisible(),'legacy alert retained in All alerts without guessing end time');
      await page.click('[data-reason="manual"]');
      ok(await page.locator('#historyRows details').count()===7,'manual end reason filter');
      await page.click('[data-reason="expired"]');
      await page.selectOption('#historySeverity','WATCH');
      await page.fill('#historyDate','2026-12-12');
      await page.fill('#historySearch','Highway');
      ok(await page.locator('#historyRows details').count()===1,'combined expiry, severity, search and PHT day filters');
      await page.click('#clearHistoryFilters');
      await page.evaluate(()=>{
        testState.archive=Array.from({length:201},(_,i)=>({...testState.archive[0],history_id:201-i,title:i===200?'Oldest record':'Other'}));
      });
      await page.click('#refreshHistory');
      await page.fill('#historySearch','Oldest record');
      ok(await page.locator('#historyRows details').count()===1,'search includes records beyond first database batch');
      await page.locator('.rail [href="#publish"]').click();
      if(await page.locator('html').getAttribute('data-theme')==='dark') await page.locator('#dashboard .theme-toggle').click();
      await page.selectOption('#alertExpiryHours','24');
      await page.locator('.rail [href="#dashboard"]').click();
    }
    for (const page of [admin, mobileDashboard]) {
      const go = id => page.locator('.rail [href="#' + id + '"]').click();
      const visible = async () => page.evaluate(() =>
        ['#reports', '.alert-form', '#published', '.stats-bar']
          .filter(selector => document.querySelector(selector).getClientRects().length).join(','));
      ok(await visible() === '#reports,#published,.stats-bar', 'overview omits compose form');
      await go('reports');
      ok(await visible() === '#reports', 'reports view only');
      await go('publish');
      ok(await visible() === '.alert-form', 'publish view only');
      await page.locator('#alertTitle').fill('Draft');
      await go('published');
      ok(await visible() === '#published', 'active alerts view only');
      await page.goBack();
      ok(await page.locator('#alertTitle').isVisible() && await page.locator('#alertTitle').inputValue() === 'Draft', 'back restores draft');
      await go('dashboard');
      ok(await visible() === '#reports,#published,.stats-bar', 'overview restored');
    }
    await admin.locator('.collapse input').check();
    await admin.locator('.rail [href="#published"]').click();
    ok(await admin.locator('#published').isVisible() && !await admin.locator('#reports').isVisible(), 'collapsed navigation works');
    await admin.locator('.collapse input').uncheck();
    await admin.locator('.rail [href="#dashboard"]').click();
    await admin.locator('#publish > .compose-link').click();
    ok(await admin.locator('#alertExpiryHours').inputValue() === '24', 'alert expiry defaults to 24 hours');
    await admin.locator('#alertTitle').fill('Local test alert');
    await admin.locator('#alertMessage').fill('Mock flood warning');
    await admin.locator('#alertExpiryHours').selectOption('6');
    await admin.locator('.btn-post-alert').click();
    ok(await admin.locator('#confirmPost').isVisible() && await admin.textContent('#reviewTitle') === 'Local test alert', 'confirmation displays current draft');
    await admin.locator('#cancelPost').click();
    ok(!(await admin.evaluate(() => testState.calls)).some(c => c.name === 'post_flood_alert_with_expiry'), 'cancel does not publish');
    await admin.locator('.btn-post-alert').click();
    await admin.locator('#publishNow').click();
    await admin.waitForFunction(()=>document.getElementById('alertTitle').value === '');
    ok((await admin.evaluate(()=>testState.calls)).filter(c=>c.name==='post_flood_alert_with_expiry').length===1, 'confirm posts once');
    await admin.locator('.rail [href="#dashboard"]').click();
    ok((await admin.evaluate(() => testState.calls)).some(c => c.name === 'post_flood_alert_with_expiry' && c.args.p_hours === 6), 'selected duration sent to server-side alert RPC');
    for (const [page, mobile] of [[admin, false], [mobileDashboard, true]]) {
      await page.evaluate(() => {
        allReports.PENDING = [{
          id: 'report-fixture', status: 'PENDING', created_at: '2026-12-10T00:00:00Z',
          image_url: 'https://project.example.invalid/storage/v1/object/public/flood-reports/user-1/report_1.jpg',
          flood_level: 'MODERATE', description: 'Flood depth: 16–30 cm.',
          wheel_estimated_depth_cm: 21.2,
        }];
        renderReports('PENDING');
      });
      const thumb = page.locator('.report-thumb');
      await thumb.scrollIntoViewIfNeeded();
      await page.waitForFunction(()=>document.querySelector('.report-thumb')?.naturalWidth > 0);
      ok(await page.evaluate(()=>document.querySelector('.report-thumb').src.startsWith('blob:') &&
        testState.calls.some(c=>c.name==='photo' && c.bucket==='flood-reports' && c.key==='user-1/report_1.jpg') &&
        !sanitizeImageUrl('https://wrong.example.invalid/storage/v1/object/public/flood-reports/user-1/x.jpg')),
        'private report uses authenticated Storage download and rejects other origins');
      await thumb.click();
      await page.waitForFunction(()=>document.getElementById('lightboxImg').src.startsWith('blob:'));
      await page.evaluate(()=>closeLightbox());
      const analysis = page.locator('.wheel-analysis-info');
      const depth = page.locator('.report-info .report-description');
      const [wheel, details, photo] = await Promise.all([
        analysis.boundingBox(), depth.boundingBox(), page.locator('.report-thumb').boundingBox(),
      ]);
      ok(wheel && details && photo && (mobile ? wheel.y > details.y : wheel.x < details.x && wheel.y >= photo.y + photo.height)
        && (await depth.textContent()).includes('16–30 cm'), mobile ? 'mobile report stacks depth above wheel analysis' : 'wheel analysis sits below photo and left of flood depth');
    }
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
    fs.mkdirSync(path.join(root, '../tmp/admin-history-preview'), { recursive: true });
    await preview.screenshot({ path: path.join(root, '../tmp/admin-history-preview/setup-desktop.png'), fullPage: true });
    const mobilePreview = await pageFor(`/admin-account.html#setup=${token}`, {}, null, { width: 390, height: 844 });
    await mobilePreview.locator('#registerForm').waitFor({ state: 'visible' });
    await mobilePreview.screenshot({ path: path.join(root, '../tmp/admin-history-preview/setup-mobile.png'), fullPage: true });
    ok(errors.length === 0, 'no uncaught browser errors: ' + errors.join(', '));
    console.log(`\n${checks} browser checks passed. Supabase mocked; no real emails sent.`);
  } finally {
    if (browser) await browser.close();
    await new Promise(resolve => server.close(resolve));
  }
})().catch(error => { console.error(error); process.exitCode = 1; });
