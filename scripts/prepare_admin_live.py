"""Build allow-listed live website archive and an atomic two-migration bundle.

This prepares files only. Deployment always requires a separately verified live
project and an explicit CLI/browser action. No secrets or test data are copied.
"""
from pathlib import Path
import re
import json
import zipfile
import hashlib

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "tmp" / "floodwatch-live-release"
OUT.mkdir(parents=True, exist_ok=True)
files = ["index.html", "style.css", "app.js", "auth-client.js", "officials.js",
         "admin-account.html", "admin-account.js", "email-verified.html",
         "assets/floodwatch-logo.jpg"]
assert 'https://jhjkfkgixkqbofehwwtn.supabase.co' in (ROOT / 'admin-web/auth-client.js').read_text()
with zipfile.ZipFile(OUT / "floodwatch-admin-live.zip", "w", zipfile.ZIP_DEFLATED) as archive:
    for name in files:
        source = ROOT / 'admin-web' / name
        assert 'qwxqicnnyvrsmsjbylsl' not in source.read_bytes().decode('utf-8', errors='ignore')
        archive.write(source, name)

preflight = """select jsonb_build_object(
  'setup_installed',to_regclass('floodwatch_private.admin_setup') is not null,
  'multi_installed',to_regclass('floodwatch_private.official_memberships') is not null,
  'legacy_admin_ready',(select count(*) from auth.users where lower(email)='floodwatchstaana@gmail.com' and email_confirmed_at is not null),
  'report_count',(select count(*) from public.flood_reports),
  'alert_count',(select count(*) from public.flood_alerts),
  'policies',(select jsonb_agg(to_jsonb(p)) from pg_policies p where schemaname='public' and tablename in ('flood_reports','flood_alerts')),
  'functions',(select jsonb_agg(jsonb_build_object('name',p.proname,'sql',pg_get_functiondef(p.oid)))
    from pg_proc p join pg_namespace n on n.oid=p.pronamespace
    where n.nspname='public' and p.proname in ('soft_delete_report','restore_trashed_report','archive_report','unarchive_report','permanently_delete_trashed_report','withdraw_own_pending_report')),
  'migration_versions',(select jsonb_agg(version order by version) from supabase_migrations.schema_migrations)
) as preflight;
"""
(OUT / 'preflight.sql').write_text(preflight, encoding='utf-8')
parts = ["""-- LIVE FloodWatch only: jhjkfkgixkqbofehwwtn
-- Both new migrations are atomic. No reports/alerts/users are inserted or deleted.
begin;
set local lock_timeout='10s';
do $$ begin
  if to_regclass('floodwatch_private.admin_setup') is not null then
    raise exception 'Already installed or partially installed; inspect before deploying again.';
  end if;
  if not exists(select 1 from auth.users where lower(email)='floodwatchstaana@gmail.com' and email_confirmed_at is not null) then
    raise exception 'Existing verified admin not found; refusing to risk admin lockout.';
  end if;
  if not exists(select 1 from supabase_migrations.schema_migrations where version='20261012030000') then
    raise exception 'Unexpected migration baseline; inspect before deploying.';
  end if;
end; $$;
"""]
for filename in ['20261129010000_one_time_barangay_admin_setup.sql', '20261129020000_multiple_barangay_officials.sql']:
    sql = (ROOT / 'supabase/migrations' / filename).read_text(encoding='utf-8')
    parts.append(re.sub(r'^\s*(?:begin|commit);\s*$', '', sql, flags=re.I | re.M))
    version, name = filename.removesuffix('.sql').split('_', 1)
    parts.append(f"insert into supabase_migrations.schema_migrations(version,name,statements) values ('{version}','{name}',ARRAY[$migration_source${sql}$migration_source$]);")
parts.append("commit;\nselect 'Multi-official migration applied' as result;")
(OUT / 'deploy-live.sql').write_text('\n'.join(parts), encoding='utf-8')
manifest = {name: hashlib.sha256((ROOT / 'admin-web' / name).read_bytes()).hexdigest() for name in files}
(OUT / 'manifest.json').write_text(json.dumps(manifest, indent=2), encoding='utf-8')
print(f'Archive: {OUT / "floodwatch-admin-live.zip"}')
print(f'Atomic migration: {OUT / "deploy-live.sql"}')
print('Prepared only; nothing deployed.')
