// Isolated PostgreSQL/PGlite tests; no production connections or real users.
// npm install --prefix tmp/admin-setup-tests --no-package-lock @electric-sql/pglite @playwright/test
// node admin-web/tests/database.test.cjs
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { PGlite } = require('../../tmp/admin-setup-tests/node_modules/@electric-sql/pglite');
const root = path.resolve(__dirname, '../..');
const ids = {
  legacy: '00000000-0000-4000-8000-000000000001',
  resident: '00000000-0000-4000-8000-000000000002',
  official: '00000000-0000-4000-8000-000000000003',
  unverified: '00000000-0000-4000-8000-000000000004',
  staff: '00000000-0000-4000-8000-000000000005',
  other: '00000000-0000-4000-8000-000000000006',
};
let count = 0;
const db = new PGlite();
const scalar = async (sql, args = []) => Object.values((await db.query(sql, args)).rows[0])[0];
const ok = (value, label) => { assert.ok(value, label); console.log(`PASS ${++count}: ${label}`); };
async function denied(sql, args = [], label = 'request denied') {
  await assert.rejects(() => db.query(sql, args));
  console.log(`PASS ${++count}: ${label}`);
}
async function as(role, id) {
  await db.exec('reset role');
  await db.query("select set_config('request.jwt.claim.sub', $1, false)", [id || '']);
  await db.exec(`set role ${role}`);
}
async function generate() {
  await as('postgres');
  const link = await scalar("select public.create_admin_setup_link('http://localhost:8080/admin-account.html', 24)");
  return { link, token: new URL(link).hash.slice('#setup='.length) };
}
(async () => {
  try {
    // Minimal Supabase platform fixtures. Application policies/RPCs below are
    // loaded from the actual migration files, not copied test implementations.
    await db.exec(`
      create role anon;
      create role authenticated;
      create role service_role bypassrls;
      -- Supabase grants new public routines to these roles by default. The
      -- migration must explicitly revoke those grants for privileged RPCs.
      alter default privileges in schema public grant all on routines to anon, authenticated, service_role;
      create schema auth;
      create schema storage;
      grant usage on schema public, auth, storage to anon, authenticated, service_role;
      create table auth.users (id uuid primary key, email text, email_confirmed_at timestamptz, raw_user_meta_data jsonb default '{}');
      create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid $$;
      create function auth.email() returns text language sql stable security definer as $$ select email from auth.users where id = auth.uid() $$;
      create table public.user_profiles (id uuid primary key, full_name text, phone_number text);
      create table public.flood_reports (
        id uuid primary key default gen_random_uuid(), user_id uuid not null,
        status text, severity integer, latitude double precision, longitude double precision,
        flood_level text, image_url text
      );
      create table public.flood_alerts (id uuid primary key default gen_random_uuid(), title text, message text, severity text default 'ADVISORY', is_active boolean default true, created_at timestamptz default now());
      create table storage.buckets (id text primary key, name text, public boolean, file_size_limit bigint, allowed_mime_types text[]);
      create table storage.objects (id uuid primary key, bucket_id text, name text);
      create function storage.foldername(text) returns text[] language sql as $$ select string_to_array($1, '/') $$;
      grant all on public.flood_reports, public.flood_alerts, public.user_profiles, storage.objects to authenticated;
      create publication supabase_realtime;
    `);
    for (const [name, id] of Object.entries(ids)) {
      await db.query('insert into auth.users values ($1,$2,$3,$4)', [id,
        name === 'legacy' ? 'floodwatchstaana@gmail.com' : `${name}@example.invalid`,
        name === 'unverified' ? null : new Date().toISOString(), '{}']);
    }
    for (const name of [
      '20260910120000_update_admin_access_and_realtime.sql',
      '20260920010000_harden_report_submission_and_storage.sql',
      '20260920030000_add_safe_report_withdrawal.sql',
      '20260924010000_add_report_trash.sql',
      '20260924020000_add_admin_permanent_trash_delete.sql',
      '20260924030000_add_report_archive.sql',
      '20261129010000_one_time_barangay_admin_setup.sql',
    ]) await db.exec(fs.readFileSync(path.join(root, 'supabase/migrations', name), 'utf8'));
    ok(true, 'migration applies over existing moderation policies and functions');
    await as('authenticated', ids.legacy);
    ok(await scalar('select public.is_barangay_admin()'), 'legacy admin UUID preserved until handover');
    await as('authenticated', ids.resident);
    ok(!await scalar('select public.is_barangay_admin()'), 'resident has no admin role');
    await denied('select * from floodwatch_private.admin_invitations', [], 'resident cannot read invite hashes');
    await denied("select public.create_admin_setup_link('http://localhost:8080/admin-account.html',24)", [], 'resident cannot generate invite');
    await as('anon');
    await denied("select public.create_admin_setup_link('http://localhost:8080/admin-account.html',24)", [], 'anonymous cannot generate invite');
    await denied("select public.claim_barangay_admin(repeat('a',64))", [], 'anonymous cannot claim admin');
    await as('postgres');
    await denied("select public.create_admin_setup_link('http://insecure.example/admin-account.html',24)", [], 'non-local HTTP setup URLs rejected');
    await denied("select public.create_admin_setup_link('https://example.com/admin-account.html?unexpected=1',24)", [], 'query-bearing setup URLs rejected');
    await denied("select public.create_admin_setup_link('https://example.com/admin-account.html',0)", [], 'invalid expiry rejected');
    const first = await generate();
    ok(/^[0-9a-f]{64}$/.test(first.token), 'generator returns high-entropy fragment token');
    ok(!(await scalar('select token_hash from floodwatch_private.admin_invitations limit 1')).includes(first.token), 'database stores only token hash');
    await as('anon');
    ok(await scalar('select public.validate_admin_setup_token($1)', [first.token]), 'valid link accepted');
    ok(!await scalar('select public.validate_admin_setup_token($1)', ['invalid']), 'invalid link rejected');
    const second = await generate();
    await as('anon');
    ok(!await scalar('select public.validate_admin_setup_token($1)', [first.token]), 'link rotation revokes previous link');
    await as('postgres');
    await db.exec("update floodwatch_private.admin_invitations set expires_at = now() - interval '1 second' where revoked_at is null");
    await as('anon');
    ok(!await scalar('select public.validate_admin_setup_token($1)', [second.token]), 'expired link rejected');
    const current = await generate();
    await as('authenticated', ids.unverified);
    await denied('select public.claim_barangay_admin($1)', [current.token], 'unverified user cannot activate');
    await as('authenticated', ids.official);
    await denied('select public.claim_barangay_admin($1)', [first.token], 'revoked link cannot activate');
    await denied('select public.claim_barangay_admin($1)', [second.token], 'expired link cannot activate');
    await as('postgres');
    await db.query("update auth.users set raw_user_meta_data = '{\"role\":\"admin\"}' where id = $1", [ids.resident]);
    await as('authenticated', ids.resident);
    ok(!await scalar('select public.is_barangay_admin()'), 'forged metadata cannot elevate resident');
    const report = await scalar(`insert into public.flood_reports(user_id,status,severity,latitude,longitude,flood_level)
      values(auth.uid(),'PENDING',1,14.5,121.1,'LOW') returning id`);
    ok(Boolean(report), 'resident can still submit valid pending report');
    await denied(`insert into public.flood_reports(user_id,status,severity,latitude,longitude,flood_level)
      values(auth.uid(),'VERIFIED',1,14.5,121.1,'LOW')`, [], 'resident cannot self-verify at submission');
    ok((await db.query("update public.flood_reports set status = 'VERIFIED' where id = $1 returning id", [report])).rows.length === 0, 'resident cannot approve report');
    await denied("insert into public.flood_alerts(title) values('Unauthorized')", [], 'resident cannot post alert');
    await as('authenticated', ids.official);
    ok(await scalar('select public.claim_barangay_admin($1)', [current.token]), 'confirmed invite holder activates');
    ok(await scalar('select public.claim_barangay_admin($1)', [current.token]), 'same-user activation retry is idempotent');
    ok(await scalar('select public.is_barangay_admin()'), 'new admin role recognized');
    ok(!await scalar('select public.admin_registration_open()'), 'registration closes after activation');
    ok((await db.query("update public.flood_reports set status = 'VERIFIED' where id = $1 returning id", [report])).rows.length === 1, 'new admin approves report');
    ok(Boolean(await scalar("insert into public.flood_alerts(title) values('Test only') returning id")), 'new admin can post alert');
    await denied(`insert into public.flood_reports(user_id,status,severity,latitude,longitude,flood_level)
      values(auth.uid(),'PENDING',1,14.5,121.1,'LOW')`, [], 'admin cannot submit resident reports');
    ok(await scalar('select public.archive_report($1)', [report]), 'new admin can archive');
    ok(await scalar('select public.unarchive_report($1)', [report]), 'new admin can unarchive');
    ok(!await scalar('select public.permanently_delete_trashed_report($1)', [report]), 'cannot permanently delete untrashed report');
    ok(await scalar('select public.soft_delete_report($1)', [report]), 'new admin can trash');
    ok(await scalar('select public.restore_trashed_report($1)', [report]), 'new admin can restore');
    await scalar('select public.soft_delete_report($1)', [report]);
    await as('authenticated', ids.resident);
    ok((await db.query('select id from public.flood_reports where id = $1', [report])).rows.length === 0, 'resident cannot read trashed report');
    await denied('select public.claim_barangay_admin($1)', [current.token], 'second account cannot reuse invite');
    await denied('select public.soft_delete_report($1)', [report], 'resident cannot call moderation RPC');
    await as('authenticated', ids.legacy);
    ok(!await scalar('select public.is_barangay_admin()'), 'old admin session loses access after handover');
    await denied('select public.permanently_delete_trashed_report($1)', [report], 'old admin cannot call delete RPC');
    await as('authenticated', ids.official);
    ok(await scalar('select public.permanently_delete_trashed_report($1)', [report]), 'new admin can purge trashed report');
    await as('postgres');
    await denied("select public.create_admin_setup_link('http://localhost:8080/admin-account.html',24)", [], 'generator cannot reopen completed setup');
    const policies = (await db.query("select qual, with_check from pg_policies where schemaname = 'public'")).rows;
    ok(!JSON.stringify(policies).includes('floodwatchstaana@gmail.com'), 'no remaining email-based application policy');
    await db.exec(fs.readFileSync(path.join(root, 'supabase/migrations/20261129020000_multiple_barangay_officials.sql'), 'utf8'));
    await as('authenticated', ids.official);
    ok(await scalar('select public.is_barangay_main_admin()'), 'existing activated admin becomes Main Admin');
    ok(await scalar('select public.admin_registration_open()'), 'invitation-based registration remains available for multiple officials');
    await denied('select public.set_official_active($1,false)', [ids.official], 'Main Admin cannot deactivate self');
    const invite = await scalar("select public.create_official_invitation(' STAFF@example.invalid ',24)");
    const secondInvite = await scalar("select public.create_official_invitation('staff@example.invalid',24)");
    ok(!await scalar('select public.validate_admin_setup_token($1)', [invite.token]), 'reissuing for same email revokes earlier invitation');
    ok(await scalar('select public.validate_admin_setup_token($1)', [secondInvite.token]), 'new official invitation validates');
    const otherInvite = await scalar("select public.create_official_invitation('other@example.invalid',24)");
    ok(await scalar('select public.validate_admin_setup_token($1)', [secondInvite.token]), 'inviting another email does not revoke first staff invitation');
    await as('authenticated', ids.resident);
    await denied('select public.claim_barangay_admin($1)', [secondInvite.token], 'wrong email cannot claim a forwarded official invitation');
    await denied('select * from public.list_barangay_officials()', [], 'resident cannot list officials');
    await denied("select public.create_official_invitation('attacker@example.invalid',24)", [], 'resident cannot invite officials');
    await as('authenticated', ids.staff);
    ok(await scalar('select public.claim_barangay_admin($1)', [secondInvite.token]), 'invited verified staff joins as official');
    ok(await scalar('select public.is_barangay_admin()'), 'new official can moderate');
    ok(!await scalar('select public.is_barangay_main_admin()'), 'official cannot self-promote to Main Admin');
    await denied('select * from public.list_official_activity()', [], 'official cannot read management activity');
    await denied("select public.create_official_invitation('attacker@example.invalid',24)", [], 'official cannot invite other officials');
    await denied('select public.transfer_barangay_main_admin($1)', [ids.staff], 'official cannot transfer Main Admin to self');
    await as('authenticated', ids.official);
    const members = (await db.query('select * from public.list_barangay_officials()')).rows;
    ok(members.length === 2, 'Main Admin and official coexist');
    await denied("select public.create_official_invitation('staff@example.invalid',24)", [], 'cannot invite an existing member again');
    await scalar('select public.set_official_active($1,false)', [ids.staff]);
    await denied('select public.transfer_barangay_main_admin($1)', [ids.staff], 'cannot transfer Main Admin to inactive official');
    await as('authenticated', ids.staff);
    ok(!await scalar('select public.is_barangay_admin()'), 'deactivation invalidates existing-session admin permissions');
    ok(await scalar('select public.is_barangay_official_account()'), 'disabled official remains non-resident account');
    await denied('select public.claim_barangay_admin($1)', [secondInvite.token], 'old accepted invitation cannot reactivate disabled official');
    await denied("insert into public.flood_alerts(title) values('Blocked')", [], 'disabled official cannot post alerts');
    await denied(`insert into public.flood_reports(user_id,status,severity,latitude,longitude,flood_level)
      values(auth.uid(),'PENDING',1,14.5,121.1,'LOW')`, [], 'disabled official cannot become resident by submitting reports');
    await as('authenticated', ids.official);
    await scalar('select public.set_official_active($1,true)', [ids.staff]);
    ok(await scalar('select public.revoke_official_invitation($1)', [otherInvite.id]), 'Main Admin can revoke unaccepted invite');
    await as('authenticated', ids.other);
    await denied('select public.claim_barangay_admin($1)', [otherInvite.token], 'revoked invitation rejected');
    await as('authenticated', ids.official);
    const expiring = await scalar("select public.create_official_invitation('other@example.invalid',24)");
    await as('postgres');
    await db.query("update floodwatch_private.official_invitations set expires_at=now()-interval '1 second' where id=$1", [expiring.id]);
    await as('authenticated', ids.other);
    await denied('select public.claim_barangay_admin($1)', [expiring.token], 'expired official invitation rejected');
    await as('authenticated', ids.official);
    const beforeTransfer = await scalar("select public.create_official_invitation('other@example.invalid',24)");
    ok(await scalar('select public.transfer_barangay_main_admin($1)', [ids.staff]), 'Main Admin can hand control to verified active official');
    ok(!await scalar('select public.is_barangay_main_admin()') && await scalar('select public.is_barangay_admin()'), 'previous Main Admin remains official but loses management privileges');
    await denied("select public.create_official_invitation('other@example.invalid',24)", [], 'previous Main Admin cannot issue new invitations');
    await as('authenticated', ids.staff);
    ok(await scalar('select public.is_barangay_main_admin()'), 'new Main Admin recognized immediately');
    ok(!await scalar('select public.validate_admin_setup_token($1)', [beforeTransfer.token]), 'handover revokes outstanding invitations');
    await as('authenticated', ids.resident);
    const reviewed = await scalar(`insert into public.flood_reports(user_id,status,severity,latitude,longitude,flood_level,reviewed_by)
      values(auth.uid(),'PENDING',1,14.5,121.1,'LOW','${ids.staff}') returning id`);
    ok(await scalar('select reviewed_by is null from public.flood_reports where id=$1', [reviewed]), 'resident cannot forge reviewer on submission');
    await as('authenticated', ids.staff);
    await db.query('update public.flood_reports set status=$1,reviewed_by=$2 where id=$3', ['VERIFIED',ids.other,reviewed]);
    ok(await scalar('select reviewed_by=$1 from public.flood_reports where id=$2', [ids.staff,reviewed]), 'reviewer comes from authenticated actor, not client input');
    const activity = (await db.query('select * from public.list_official_activity()')).rows;
    ok(activity.some(a => a.action === 'REPORT_STATUS_VERIFIED' && a.actor_email === 'staff@example.invalid'), 'moderation audit records actual reviewer');
    await as('anon');
    await denied('select * from public.list_barangay_officials()', [], 'anonymous cannot enumerate official identities');
    await denied("select public.create_official_invitation('a@example.invalid',24)", [], 'anonymous cannot create invitation');
    await as('postgres');
    ok(await scalar("select count(*)=1 from floodwatch_private.official_memberships where role='main_admin' and active"), 'exactly one Main Admin remains after transfer');
    await db.exec(fs.readFileSync(path.join(root, 'supabase/migrations/20261130010000_safe_official_account_deletion.sql'), 'utf8'));
    await as('anon');
    await denied('select public.prepare_official_account_deletion($1,$2)', [ids.official,'official@example.invalid'], 'anonymous cannot prepare deletion');
    await as('authenticated', ids.resident);
    await denied('select public.prepare_official_account_deletion($1,$2)', [ids.official,'official@example.invalid'], 'resident cannot delete official');
    await as('authenticated', ids.official);
    await denied('select public.prepare_official_account_deletion($1,$2)', [ids.staff,'staff@example.invalid'], 'official cannot delete Main Admin');
    await db.query('update public.flood_reports set status=$1 where id=$2',['DISMISSED',reviewed]);
    await as('authenticated', ids.staff);
    await denied('select public.prepare_official_account_deletion($1,$2)', [ids.staff,'staff@example.invalid'], 'Main Admin cannot delete self');
    await denied('select public.prepare_official_account_deletion($1,$2)', [ids.resident,'resident@example.invalid'], 'cannot target resident account');
    await denied('select public.prepare_official_account_deletion($1,$2)', [ids.official,'official@example.invalid'], 'active official must first be deactivated');
    await scalar('select public.set_official_active($1,false)', [ids.official]);
    await denied('select public.prepare_official_account_deletion($1,$2)', [ids.official,'wrong@example.invalid'], 'confirmation email must match server record');
    await as('postgres');
    await db.query("insert into public.flood_reports(user_id,status) values($1,'PENDING')",[ids.official]);
    await as('authenticated', ids.staff);
    await denied('select public.prepare_official_account_deletion($1,$2)', [ids.official,'official@example.invalid'], 'owned resident reports block deletion');
    await as('postgres');
    await db.query('delete from public.flood_reports where user_id=$1',[ids.official]);
    await db.exec('alter table storage.objects add column owner_id text');
    await db.query('insert into storage.objects(id,owner_id) values(gen_random_uuid(),$1)',[ids.official]);
    await as('authenticated', ids.staff);
    await denied('select public.prepare_official_account_deletion($1,$2)', [ids.official,'official@example.invalid'], 'owned files block deletion');
    await as('postgres');
    await db.query('delete from storage.objects where owner_id=$1',[ids.official]);
    await denied('delete from auth.users where id=$1',[ids.official],'Auth deletion blocked without intent');
    await as('authenticated', ids.staff);
    ok(await scalar('select public.prepare_official_account_deletion($1,$2)',[ids.official,'official@example.invalid']) === ids.official,'Main Admin prepares exact inactive official');
    ok(await scalar('select public.prepare_official_account_deletion($1,$2)',[ids.official,'official@example.invalid']) === ids.official,'failed Auth deletion can be retried');
    await denied('select public.set_official_active($1,true)',[ids.official],'pending deletion cannot be reactivated');
    await denied('select public.transfer_barangay_main_admin($1)',[ids.official],'pending deletion cannot become Main Admin');
    await as('postgres');
    const reportsBefore = await scalar('select count(*) from public.flood_reports');
    // Simulates Auth API database deletion, not actual hosted Auth/email delivery.
    await db.query('delete from auth.users where id=$1',[ids.official]);
    ok(await scalar('select count(*) from public.flood_reports')===reportsBefore,'account deletion preserves all reports');
    ok(await scalar('select reviewed_by=$1 from public.flood_reports where id=$2',[ids.official,reviewed]),'reviewer UUID retained after deletion');
    ok(await scalar("select exists(select 1 from floodwatch_private.official_audit where action='OFFICIAL_ACCOUNT_DELETED' and subject_id=$1)",[ids.official]),'completed deletion audit retained');
    await as('authenticated',ids.official);
    ok(!await scalar('select public.is_barangay_admin()') && await scalar('select public.is_barangay_official_account()'),'deleted user old JWT cannot become admin or resident');
    await as('authenticated',ids.staff);
    ok(!(await db.query('select * from public.list_barangay_officials()')).rows.some(x=>x.user_id===ids.official),'deleted Auth user no longer listed');
    const again=await scalar("select public.create_official_invitation('official@example.invalid',24)");
    ok(!!again.token,'same email can receive new invitation after Auth deletion');
    await as('postgres');
    await db.exec(fs.readFileSync(path.join(root, 'supabase/migrations/20261209010000_delete_official_invitations.sql'), 'utf8'));
    await as('anon');
    await denied('select public.delete_official_invitation($1)', [again.id], 'anonymous cannot delete invitations');
    await as('authenticated', ids.resident);
    await denied('select public.delete_official_invitation($1)', [again.id], 'resident cannot delete invitations');
    await as('authenticated', ids.official);
    await denied('select public.delete_official_invitation($1)', [again.id], 'removed official cannot delete invitations');
    await as('authenticated', ids.staff);
    ok(await scalar('select public.delete_official_invitation($1)', [again.id]), 'Main Admin deletes pending invitation');
    ok(!await scalar('select public.validate_admin_setup_token($1)', [again.token]), 'deleted invitation cannot be used');
    ok(!await scalar('select public.delete_official_invitation($1)', [again.id]), 'repeat deletion safely returns false');
    ok(await scalar('select public.delete_official_invitation($1)', [secondInvite.id]), 'accepted invitation may be removed without deleting account');
    ok(await scalar('select public.is_barangay_main_admin()'), 'deleting accepted invitation preserves membership');
    ok(await scalar('select public.delete_official_invitation($1)', [otherInvite.id]), 'revoked invitation may be removed');
    ok(await scalar('select public.delete_official_invitation($1)', [expiring.id]), 'expired invitation may be removed');
    ok((await db.query('select * from public.list_official_activity()')).rows.some(x => x.action === 'INVITE_DELETED' && x.subject_id === again.id), 'invitation deletion keeps audit trail');
    await as('postgres');
    await db.exec(fs.readFileSync(path.join(root, 'supabase/migrations/20261209020000_authorize_invitation_email.sql'), 'utf8'));
    await as('anon');
    await denied('select public.authorize_official_invitation_email($1)', ['a'.repeat(64)], 'anonymous cannot authorize invitation mail');
    await as('authenticated', ids.resident);
    await denied('select public.authorize_official_invitation_email($1)', ['a'.repeat(64)], 'resident cannot authorize invitation mail');
    await as('authenticated', ids.staff);
    const mailInvite = await scalar("select public.create_official_invitation('mail@example.invalid',24)");
    const mail = await scalar('select public.authorize_official_invitation_email($1)', [mailInvite.token]);
    ok(mail.email === 'mail@example.invalid' && !mail.token, 'mail recipient comes from private invitation record');
    await denied('select public.authorize_official_invitation_email($1)', [mailInvite.token], 'same invitation email rate limited');
    await scalar('select public.revoke_official_invitation($1)', [mailInvite.id]);
    await denied('select public.authorize_official_invitation_email($1)', [mailInvite.token], 'revoked invitation cannot be emailed');
    await denied('select public.authorize_official_invitation_email($1)', ['x'.repeat(64)], 'malformed token rejected');
    await as('postgres');
    await db.exec(`insert into floodwatch_private.official_audit(actor_id,action) select '${ids.staff}', 'INVITE_EMAIL_ATTEMPT' from generate_series(1,19)`);
    await as('authenticated', ids.staff);
    const limited = await scalar("select public.create_official_invitation('limit@example.invalid',24)");
    await denied('select public.authorize_official_invitation_email($1)', [limited.token], 'actor hourly mail limit survives creation of new invitations');
    await as('postgres');
    await db.exec(fs.readFileSync(path.join(root, 'supabase/migrations/20261210010000_invitation_email_prefill.sql'), 'utf8'));
    await as('anon');
    const prefill = await scalar('select public.get_admin_setup_invitation($1)', [limited.token]);
    ok(prefill.email === 'limit@example.invalid' && Object.keys(prefill).length === 1, 'valid invitation exposes only bound email before sign-in');
    await denied('select public.get_admin_setup_invitation($1)', ['x'.repeat(64)], 'invalid token cannot disclose email');
    await denied('select public.get_admin_setup_invitation($1)', [mailInvite.token], 'revoked token cannot disclose email');
    await denied('select public.get_admin_setup_invitation($1)', [again.token], 'deleted token cannot disclose email');
    await as('postgres');
    await db.query("update floodwatch_private.official_invitations set expires_at=now()-interval '1 second' where id=$1", [limited.id]);
    await as('anon');
    await denied('select public.get_admin_setup_invitation($1)', [limited.token], 'expired token cannot disclose email');
    await as('postgres');
    await db.exec(fs.readFileSync(path.join(root, 'supabase/migrations/20261210020000_remove_official_access.sql'), 'utf8'));
    await db.query("insert into floodwatch_private.official_memberships(user_id,role) values($1,'official')", [ids.resident]);
    const preservedReports = await scalar('select count(*) from public.flood_reports');
    const preservedUsers = await scalar('select count(*) from auth.users');
    const preservedProfiles = await scalar('select count(*) from public.user_profiles');
    const preservedFiles = await scalar('select count(*) from storage.objects');
    await as('anon');
    await denied('select public.remove_official_access($1)', [ids.resident], 'anonymous cannot remove official access');
    await as('authenticated', ids.other);
    await denied('select public.remove_official_access($1)', [ids.resident], 'resident cannot remove official access');
    await as('authenticated', ids.resident);
    await denied('select public.remove_official_access($1)', [ids.resident], 'ordinary official cannot remove access');
    await as('authenticated', ids.staff);
    await denied('select public.remove_official_access($1)', [ids.staff], 'Main Admin cannot remove own role');
    await denied('select public.remove_official_access($1)', [ids.resident], 'active official must be deactivated first');
    await denied('select public.remove_official_access($1)', [ids.official], 'deletion tombstone cannot be removed');
    await scalar('select public.set_official_active($1,false)', [ids.resident]);
    ok(await scalar('select public.remove_official_access($1)', [ids.resident]) === ids.resident, 'inactive official access removed without deleting resident');
    await denied('select public.remove_official_access($1)', [ids.resident], 'repeat removal safely rejected');
    ok(!(await db.query('select * from public.list_barangay_officials()')).rows.some(x => x.user_id === ids.resident), 'removed official disappears from list');
    await as('authenticated', ids.resident);
    ok(!await scalar('select public.is_barangay_admin()'), 'existing session has no admin privileges');
    ok(!await scalar('select public.is_barangay_official_account()'), 'resident eligibility restored');
    await as('postgres');
    ok(await scalar('select count(*) from auth.users') === preservedUsers, 'Auth accounts preserved');
    ok(await scalar('select count(*) from public.user_profiles') === preservedProfiles, 'profiles preserved');
    ok(await scalar('select count(*) from public.flood_reports') === preservedReports, 'reports preserved');
    ok(await scalar('select count(*) from storage.objects') === preservedFiles, 'uploaded files preserved');
    ok(await scalar("select exists(select 1 from floodwatch_private.official_audit where action='OFFICIAL_ACCESS_REMOVED' and subject_id=$1)", [ids.resident]), 'access removal audited');
    await as('postgres');
    await db.exec(fs.readFileSync(path.join(root, 'supabase/migrations/20261212010000_flood_alert_expiry.sql'), 'utf8'));
    await as('authenticated', ids.resident);
    await denied("select public.post_flood_alert_with_expiry('Flood','Testing','WARNING',1)", [], 'resident cannot post timed alerts');
    await as('authenticated', ids.staff);
    await denied("select public.post_flood_alert_with_expiry('Flood','Testing','WARNING',999)", [], 'unsupported alert duration rejected');
    const timedAlert = await scalar("select public.post_flood_alert_with_expiry('Flood','Testing','WARNING',24)");
    ok(await scalar('select expires_at > now() from public.flood_alerts where id=$1', [timedAlert]), 'admin alert has future expiry');
    await as('postgres');
    await db.query("update public.flood_alerts set expires_at=now()-interval '1 minute' where id=$1", [timedAlert]);
    await as('authenticated', ids.resident);
    ok(!await scalar('select exists(select 1 from public.flood_alerts where id=$1)', [timedAlert]), 'expired alert hidden from resident by database policy');
    await as('authenticated', ids.staff);
    ok(await scalar('select exists(select 1 from public.flood_alerts where id=$1)', [timedAlert]), 'admin retains access to expired alert record');
    const manual = await scalar("select public.post_flood_alert_with_expiry('Manual','Keep this','WATCH',6)");
    await as('postgres');
    const legacy = await scalar("insert into public.flood_alerts(title,is_active) values ('Legacy',false) returning id");
    await db.exec(fs.readFileSync(path.join(root, 'supabase/migrations/20261212030000_flood_alert_history.sql'), 'utf8'));
    ok(await scalar("select end_reason='unknown' and deactivated_at is null from public.flood_alert_history where alert_id=$1",[legacy]), 'no guessed reason or timestamp for old alerts');
    await db.exec("update public.flood_alerts set is_active=false where is_active is true and expires_at<=now()");
    ok(await scalar("select end_reason='expired' and deactivated_at>=expires_at from public.flood_alert_history where alert_id=$1",[timedAlert]), 'expiry job records actual deactivation time');
    await as('authenticated',ids.staff);
    await db.query("update public.flood_alerts set is_active=false where id=$1",[manual]);
    await db.query("update public.flood_alerts set is_active=false, message='Edited' where id=$1",[manual]);
    ok(await scalar("select count(*)=1 and bool_and(end_reason='manual' and deactivated_at is not null and message='Keep this') from public.flood_alert_history where alert_id=$1",[manual]), 'official sees original snapshot once for manual deactivation');
    await denied("update public.flood_alert_history set title='Edit'", [], 'staff cannot rewrite history');
    await denied("delete from public.flood_alert_history", [], 'staff cannot remove alert history');
    await as('authenticated',ids.resident);
    ok(!await scalar('select exists(select 1 from public.flood_alert_history)'), 'resident cannot read alert history');
    await as('postgres');
    const boundaryId = await scalar('select gen_random_uuid()');
    await db.query(`insert into public.flood_alert_history(alert_id,created_at,end_reason) values
      ($1,'2026-12-11 15:59:59+00','unknown'),
      ($1,'2026-12-11 16:00:00+00','unknown'),
      ($1,'2026-12-13 00:00:00+08','expired')`, [boundaryId]);
    await db.exec(fs.readFileSync(path.join(root, 'supabase/migrations/20261212040000_alert_history_start_date.sql'), 'utf8'));
    const countBoundary = () => scalar('select count(*)::int from public.flood_alert_history where alert_id=$1',[boundaryId]);
    ok(await countBoundary() === 3, 'reporting cutoff preserves old snapshots');
    await as('authenticated', ids.staff);
    ok(await countBoundary() === 2 && await scalar("select min(created_at)=timestamptz '2026-12-12 00:00:00+08' from public.flood_alert_history where alert_id=$1",[boundaryId]), 'official sees midnight Manila and later dates only');
    await as('authenticated', ids.resident);
    ok(await countBoundary() === 0, 'cutoff does not grant residents history access');
    await as('postgres');
    await db.query(`insert into public.flood_alert_history(alert_id,created_at,end_reason) values
      ($1,'2026-12-12 09:29:59+00','manual'),
      ($1,'2026-12-12 09:30:00+00','expired')`, [boundaryId]);
    await db.exec(fs.readFileSync(path.join(root, 'supabase/migrations/20261212050000_alert_history_start_1730_pht.sql'), 'utf8'));
    ok(await countBoundary() === 5, '5:30 PM cutoff preserves all snapshots');
    await as('authenticated',ids.staff);
    ok(await countBoundary() === 2 && await scalar("select min(created_at)=timestamptz '2026-12-12 17:30:00+08' from public.flood_alert_history where alert_id=$1",[boundaryId]), 'includes 5:30 PM PHT and later but not 5:29:59 PM');
    await as('authenticated',ids.resident);
    ok(await countBoundary() === 0, 'residents still cannot read history');
    // Phase 4.1: isolated object metadata and real policies, never remote files.
    await as('postgres');
    const sqlFile = name => db.exec(fs.readFileSync(path.join(root,'supabase',name),'utf8'));
    await sqlFile('migrations/20260920020000_remove_permissive_storage_demo_policies.sql');
    await sqlFile('migrations/20261011020000_add_original_report_images.sql');
    await db.exec('alter table storage.objects enable row level security; grant select on storage.objects to anon');
    await sqlFile('rollout/image-privacy/prepare.sql');
    const reportBucket = 'flood-reports', avatarBucket = 'profile-images';
    const photo = file => ids.resident + '/' + file + '.jpg';
    const original = photo('original'), annotated = photo('annotated'), orphan = photo('retry');
    const link = name => 'https://example.invalid/storage/v1/object/public/flood-reports/' + name;
    const canRead = name => scalar('select exists(select 1 from storage.objects where name=$1)',[name]);
    const upload = (bucket,name) => db.query('insert into storage.objects(id,bucket_id,name) values(gen_random_uuid(),$1,$2)',[bucket,name]);
    await as('authenticated',ids.resident);
    for (const file of [original,annotated,orphan]) await upload(reportBucket,file);
    await upload(avatarBucket,photo('avatar'));
    ok(await canRead(photo('avatar')), 'owner reads own profile');
    ok((await db.query("update storage.objects set name=name where name=$1 returning id",[photo('avatar')])).rows.length===1,'owner replaces own profile');
    const photoReport = await scalar("insert into public.flood_reports(user_id,status,severity,latitude,longitude,flood_level,image_url,original_image_url) values($1,'PENDING',1,14.5,121.1,'LOW',$2,$3) returning id",[ids.resident,link(annotated),link(original)]);
    ok(await canRead(original) && await canRead(annotated),'owner reads pending pair');
    await db.query("delete from storage.objects where bucket_id=$1",[reportBucket]);
    ok(!await canRead(orphan) && await canRead(original) && await canRead(annotated),'retry cleanup only removes orphan');
    ok((await db.query("update storage.objects set name=name where name=$1 returning id",[annotated])).rows.length===0,'no evidence overwrite');
    await as('anon');
    ok(!await canRead(original) && !await canRead(photo('avatar')),'no anonymous listing');
    await as('authenticated',ids.other);
    ok(!await canRead(photo('avatar')) && !await canRead(original) && !await canRead(annotated),'other resident cannot view pending report or avatar');
    await denied("insert into storage.objects(id,bucket_id,name) values(gen_random_uuid(),$1,$2)",[reportBucket,orphan],'cross-owner upload denied');
    await as('authenticated',ids.staff);
    ok(await canRead(annotated) && await canRead(original) && !await canRead(photo('avatar')), 'official can moderate pending photos but not private avatars');
    await as('postgres');
    await db.query("update public.flood_reports set status='VERIFIED' where id=$1",[photoReport]);
    await as('authenticated',ids.other);
    ok(await canRead(original) && !await canRead(annotated),'verified map preview only');
    await as('postgres');
    await db.query("update public.flood_reports set original_image_url=null where id=$1",[photoReport]);
    await as('authenticated',ids.other);
    ok(await canRead(annotated),'legacy single-image verified fallback');
    await as('postgres');
    await db.query('update public.flood_reports set archived_at=now() where id=$1',[photoReport]);
    await as('authenticated',ids.other);
    ok(!await canRead(annotated),'archive hides map evidence');
    await as('authenticated',ids.staff);
    ok(await canRead(annotated),'official retains archive review');
    await as('postgres');
    await sqlFile('rollout/image-privacy/rollback.sql');
    await sqlFile('rollout/image-privacy/prepare.sql');
    ok(true,'storage policies can roll back and reapply');
    console.log(`\n${count} database checks passed. No live database contacted.`);
  } finally { await db.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });
