"""Prepare an isolated, local-only admin website and empty-project SQL bundle.

This script never connects to Supabase, edits the production configuration, or
changes the CLI's linked project. Run from any directory; output is under tmp/.
"""
import hashlib
import re
import shutil
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "admin-web"
OUTPUT = ROOT / "tmp" / "floodwatch-test"
WEB = OUTPUT / "admin-web"
TEST_URL = "https://qwxqicnnyvrsmsjbylsl.supabase.co"
TEST_KEY = "sb_publishable_d7sA4e2EMeFluFnqN2F-mQ_AqDidK8d"


def build_sql():
    migrations = ROOT / "supabase" / "migrations"
    initial_name = "20260810173817_remote_schema.sql"
    initial = (migrations / initial_name).read_text(encoding="utf-8")
    # The historical production snapshot includes global/extension operations
    # which must NOT be replayed against a newly provisioned Supabase project.
    initial = re.sub(r"^DROP EXTENSION .*;\s*$", "", initial, flags=re.M)
    initial = re.sub(r"^ALTER DEFAULT PRIVILEGES .*;\s*$", "", initial, flags=re.M)
    initial = re.sub(
        r"CREATE FUNCTION public\.rls_auto_enable\(\).*?GRANT ALL ON FUNCTION public\.rls_auto_enable\(\) TO service_role;",
        "", initial, flags=re.S,
    )
    initial = re.sub(r"CREATE EVENT TRIGGER ensure_rls.*?EXECUTE FUNCTION public\.rls_auto_enable\(\);", "", initial, flags=re.S)
    initial += "\nSET LOCAL check_function_bodies = true;\n"
    # Admin account/report testing only. No weather jobs, production push
    # webhooks, external HTTP calls, or production user/report data are copied.
    selected = [p for p in sorted(migrations.glob("*.sql"))
                if initial_name < p.name < "20261012000000"
                or p.name in ("20261129010000_one_time_barangay_admin_setup.sql",
                              "20261129020000_multiple_barangay_officials.sql")]
    guard = """-- FLOODWATCH-TEST ONLY: qwxqicnnyvrsmsjbylsl
-- Run once in the EMPTY test project's SQL Editor as postgres.
-- No passwords or production user data are included. Do not run on production.
begin;
do $$
begin
  if exists (
    select 1 from pg_class c join pg_namespace n on n.oid = c.relnamespace
    where n.nspname = 'public' and c.relkind in ('r', 'p')
  ) or exists (select 1 from auth.users)
    or to_regnamespace('floodwatch_private') is not null then
    raise exception 'STOP: this bootstrap requires a completely empty test project. Do not run it on an existing or live FloodWatch database.';
  end if;
end;
$$;
"""
    parts = [guard, "-- Sanitized initial application schema\n" + initial]
    for migration in selected:
        sql = migration.read_text(encoding="utf-8")
        # Keep every statement under one outer transaction. Do not remove
        # PL/pgSQL BEGIN/END blocks (only standalone BEGIN; and COMMIT;).
        sql = re.sub(r"^\s*(?:begin|commit);\s*$", "", sql, flags=re.I | re.M)
        parts.append(f"\n-- Source: {migration.name}\n{sql}")
    parts.append("""
-- Bootstrap does not need publicly callable trigger functions.
revoke all on function public.handle_new_user() from public, anon, authenticated;
commit;
select 'FloodWatch-Test schema ready. Configure Auth redirects, then generate your setup link.' as result;
""")
    return "\n".join(parts)


def main():
    source_hash = hashlib.sha256((SOURCE / "auth-client.js").read_bytes()).hexdigest()
    WEB.mkdir(parents=True, exist_ok=True)
    for filename in ["index.html", "app.js", "style.css", "auth-client.js",
                     "admin-account.html", "admin-account.js", "email-verified.html", "officials.js"]:
        shutil.copy2(SOURCE / filename, WEB / filename)
    shutil.copytree(SOURCE / "assets", WEB / "assets", dirs_exist_ok=True)
    client = (WEB / "auth-client.js").read_text(encoding="utf-8")
    client, count = re.subn(
        r"(supabase\.createClient\(\s*)'[^']*'(,\s*)'[^']*'",
        lambda m: f"{m[1]}'{TEST_URL}'{m[2]}'{TEST_KEY}'", client, count=1,
    )
    if count != 1:
        raise RuntimeError("Could not locate public client settings. Test copy not ready.")
    client = client.replace("'floodwatch-admin-auth'", "'floodwatch-test-admin-auth'")
    (WEB / "auth-client.js").write_text(client, encoding="utf-8")
    # Visibly distinguish the test deployment on every relevant page.
    for filename in ["index.html", "admin-account.html"]:
        html = (WEB / filename).read_text(encoding="utf-8")
        html = html.replace("<title>", "<title>TEST ONLY | ")
        html = html.replace("<body>", '<body>\n<div class="test-environment-banner" role="note">TEST DATABASE ONLY &middot; qwxqicnnyvrsmsjbylsl &middot; Dummy data only</div>')
        (WEB / filename).write_text(html, encoding="utf-8")
    with (WEB / "style.css").open("a", encoding="utf-8") as file:
        file.write("\n.test-environment-banner { background: #fff3cd; color: #513d00; padding: 10px 16px; text-align: center; font: 600 12px/1.5 sans-serif; overflow-wrap: anywhere; position: relative; z-index: 20; }\n")
    (OUTPUT / "01-create-test-database.sql").write_text(build_sql(), encoding="utf-8")
    (OUTPUT / "02-generate-setup-link.sql").write_text(
        "-- Run ONLY in FloodWatch-Test after 01-create-test-database.sql succeeds.\n"
        "select public.create_admin_setup_link('http://localhost:8081/admin-account.html', 24);\n",
        encoding="utf-8",
    )
    (OUTPUT / "START-TEST.ps1").write_text(
        "$ErrorActionPreference = 'Stop'\n"
        "Write-Host 'Test admin-web: http://localhost:8081/ (Ctrl+C to stop)'\n"
        "python -m http.server 8081 --bind 127.0.0.1 --directory (Join-Path $PSScriptRoot 'admin-web')\n",
        encoding="utf-8",
    )
    assert source_hash == hashlib.sha256((SOURCE / "auth-client.js").read_bytes()).hexdigest()
    assert 'jhjkfkgixkqbofehwwtn' not in (WEB / 'auth-client.js').read_text(encoding='utf-8')
    print(f"Test website: {WEB}")
    print(f"Database SQL: {OUTPUT / '01-create-test-database.sql'}")
    print("Start with: .\\tmp\\floodwatch-test\\START-TEST.ps1")
    print("Production web configuration and linked CLI project were not changed.")
    print("Database SQL has NOT been applied to the hosted test project.")


if __name__ == "__main__":
    main()
