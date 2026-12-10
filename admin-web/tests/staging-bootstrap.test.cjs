// Run `python scripts/prepare_admin_test.py` first. Isolated SQL validation only.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { PGlite } = require('../../tmp/admin-setup-tests/node_modules/@electric-sql/pglite');
const sql = fs.readFileSync(path.resolve(__dirname, '../../tmp/floodwatch-test/01-create-test-database.sql'), 'utf8');
const db = new PGlite();
(async () => {
  try {
    await db.exec(`
      create role anon; create role authenticated; create role service_role bypassrls;
      create schema auth; create schema storage;
      grant usage on schema public, auth, storage to anon, authenticated, service_role;
      create table auth.users(id uuid primary key, email text, email_confirmed_at timestamptz, raw_user_meta_data jsonb default '{}');
      create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('request.jwt.claim.sub',true),'')::uuid $$;
      create function auth.email() returns text language sql stable security definer as $$ select email from auth.users where id=auth.uid() $$;
      create table storage.buckets(id text primary key, name text, public boolean, file_size_limit bigint, allowed_mime_types text[]);
      create table storage.objects(id uuid primary key, bucket_id text, name text);
      create function storage.foldername(text) returns text[] language sql as $$ select string_to_array($1,'/') $$;
      create publication supabase_realtime;
    `);
    await db.exec(sql);
    console.log('PASS: entire staging bootstrap runs against empty Supabase fixtures');
    assert.equal((await db.query('select public.admin_registration_open() as open')).rows[0].open, true);
    assert.equal((await db.query('select admin_user_id from floodwatch_private.admin_setup')).rows[0].admin_user_id, null);
    console.log('PASS: test database starts without any admin or production account');
    const link = (await db.query("select public.create_admin_setup_link('http://localhost:8081/admin-account.html',24) as link")).rows[0].link;
    assert.match(link, /^http:\/\/localhost:8081\/admin-account.html#setup=[a-f0-9]{64}$/);
    console.log('PASS: setup link uses isolated test website port');
    const id = '00000000-0000-4000-8000-000000000001';
    await db.query("insert into auth.users values($1,'test@example.invalid',now(),'{\"full_name\":\"Test Staff\"}')", [id]);
    assert.equal((await db.query('select full_name from public.user_profiles where id=$1', [id])).rows[0].full_name, 'Test Staff');
    console.log('PASS: Auth signup trigger creates the profile');
    await db.query("select set_config('request.jwt.claim.sub',$1,false)", [id]);
    await db.exec('set role authenticated');
    assert.equal((await db.query('select public.claim_barangay_admin($1) as claimed', [link.split('#setup=')[1]])).rows[0].claimed, true);
    await db.query("insert into public.flood_alerts(title,message) values('Dummy alert','Test project only')");
    console.log('PASS: verified account activates and can post a test alert');
    await db.exec('reset role');
    await assert.rejects(() => db.exec(sql), /completely empty test project/);
    await db.exec('rollback');
    assert.equal((await db.query('select count(*)::integer as count from public.flood_alerts')).rows[0].count, 1);
    console.log('PASS: accidental rerun blocked without deleting existing data');
    assert.ok(!/DROP EXTENSION|CREATE EVENT TRIGGER|ALTER DEFAULT PRIVILEGES/.test(sql));
    console.log('PASS: bootstrap excludes global extension and event-trigger changes');
    console.log('7 staging bootstrap checks passed; no hosted database modified.');
  } finally { await db.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });
