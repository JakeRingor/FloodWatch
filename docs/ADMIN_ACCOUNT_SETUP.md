# Barangay admin setup and testing

**Current version:** The live deployment now targets multiple individual Officials, managed by a Main Admin. See [Multiple official accounts](MULTI_OFFICIALS_LIVE.md) for the current flow. The one-account instructions below describe the original bootstrap/testing flow; do not use them to reopen production registration or replace an existing Main Admin.

This adds one self-created admin account for the existing **Sta. Ana deployment**. It does not add multiple barangays or multiple official accounts. The staff chooses their email and password; a private, expiring invitation plus verified login is required to activate admin access.

**Local code is implemented. Publishing the website, applying the hosted database migration, and configuring hosted email delivery are separate deployment steps.** Automated tests do not contact the live project or send emails.

## Before a real email test

### Prepared FloodWatch-Test copy

The separate test project is `qwxqicnnyvrsmsjbylsl`. Regenerate its local copy with:

```powershell
python scripts/prepare_admin_test.py
```

This produces `tmp/floodwatch-test/admin-web` with a visible TEST banner and isolated session storage. It does not change the production source settings or the CLI-linked project. For this prepared copy, use **port 8081**, not the generic 8080 examples later in this guide:

1. Open **FloodWatch-Test** in Supabase SQL Editor. Copy all of `tmp/floodwatch-test/01-create-test-database.sql` into a new query and run it as `postgres`. The bundle includes the base schema and admin setup migration; it refuses to run if application tables or Auth users already exist. Do not run it on production. This one-shot test bootstrap is not a replacement for production migration-history management.
2. Keep email confirmation enabled. Add these exact Auth redirect URLs:
   - `http://localhost:8081/admin-account.html?mode=confirm`
   - `http://localhost:8081/admin-account.html?mode=reset`
3. Run `.\tmp\floodwatch-test\START-TEST.ps1`, or `python -m http.server 8081 --bind 127.0.0.1 --directory tmp/floodwatch-test/admin-web`.
4. Run `tmp/floodwatch-test/02-generate-setup-link.sql` in the same test project's SQL Editor. Open its returned link to register, confirm email, and activate the account.

Only the admin website/report schema is prepared here. Production users, reports, weather jobs, and push webhooks are not copied, and the Android project's live connection settings are unchanged. The SQL bundle has been tested in an isolated database; running it against hosted Supabase remains a separate step. SMTP delivery must still be configured for the recipient used in the test.

To recheck the generated SQL locally, run `node admin-web/tests/staging-bootstrap.test.cjs` after preparing the files.

Use a disposable staging Supabase project for repeated tests. **Activating a test account against the live project replaces the current admin and closes setup.** There is deliberately no public reset or second-admin button. Merely serving the website on localhost does NOT make its database local: `admin-web/auth-client.js` currently points to the existing project.

1. Back up the target database before deployment. Verify which project you are connected to.
2. Apply the existing migrations first, then `supabase/migrations/20261129010000_one_time_barangay_admin_setup.sql`. On an existing, up-to-date project, run only this new migration in Supabase SQL Editor as `postgres`, or deploy it through the normal migration workflow. Do not replay all historical migrations on the live database.
3. In Supabase Authentication, enable email/password signup and **Confirm email**. Do not disable confirmation to work around delivery problems. The local `supabase/config.toml` has been updated, but changing that file does not update hosted Auth settings. Without confirmation enabled, the Auth service can automatically confirm new addresses; the database cannot distinguish that from actual email ownership. [Supabase signup reference](https://supabase.com/docs/reference/javascript/auth-signup).
4. Configure SMTP for the intended recipients. The default Supabase sender restricts delivery to project-team addresses and has strict rate limits. Barangay staff should not be made project administrators just to receive email; use custom SMTP. [Supabase SMTP guide](https://supabase.com/docs/guides/auth/auth-smtp).
5. Add the appropriate confirmation and password-recovery URLs to Authentication's redirect allow-list. Preserve all existing mobile redirects. [Supabase redirect guide](https://supabase.com/docs/guides/auth/redirect-urls).

For the existing hosted website:

```text
https://floodwatch-admin-staana.netlify.app/admin-account.html?mode=confirm
https://floodwatch-admin-staana.netlify.app/admin-account.html?mode=reset
```

For a local web test:

```text
http://localhost:8080/admin-account.html?mode=confirm
http://localhost:8080/admin-account.html?mode=reset
```

Use the same hostname throughout: `localhost` and `127.0.0.1` have different browser storage and redirect URLs. For a staging host, substitute that host in both URLs. If using customized email templates, preserve the Supabase confirmation URL rather than hardcoding the mobile verification page.

## Start the website for testing

For a staging project, set its **public project URL and anon/publishable key** in `admin-web/auth-client.js`. Never place a service-role key in browser code. The mobile app has separate build configuration; point that to the same staging project when testing mobile separation.

From the project root:

```powershell
python -m http.server 8080 --bind 127.0.0.1 --directory admin-web
```

Open `http://localhost:8080/`. The Create Barangay Admin Account link should explain that an invitation is required. Do not open the HTML using `file://`.

Deploy the contents of `admin-web` for hosted testing. **Exclude `tests/` and old ZIP archives from the publish artifact.** Include the new `auth-client.js`, `admin-account.html`, and `admin-account.js`; do not publish only `index.html`. The existing `email-verified.html` is still the mobile callback and is intentionally unchanged.

## Generate the one-time link

After applying the migration, run this in the **target project's Supabase SQL Editor**:

```sql
select public.create_admin_setup_link(
  'http://localhost:8080/admin-account.html',
  24
);
```

For real turnover, use the published website URL instead:

```sql
select public.create_admin_setup_link(
  'https://floodwatch-admin-staana.netlify.app/admin-account.html',
  24
);
```

The result is the link to copy privately to the assigned staff. It expires after 24 hours; allowed lifetimes are 1 to 168 hours. Creating another link **revokes all previous unused links**. Once activation completes, the generator refuses to make another link.

The link authorizes whoever holds it to claim the account; it is not bound to a preselected email. Do not put it in screenshots, public chat, source control, or a shared document. The generator is executable only by deployment-level roles, not by anonymous users or signed-in residents.

## Staff registration flow

1. Open the private setup link. The secret fragment is removed from the address bar and retained temporarily in browser storage; keep the original link separately until setup succeeds.
2. Enter the assigned staff name, barangay-controlled email, and password (12 to 128 characters).
3. Click **Create account & send confirmation**.
4. Open the confirmation email. If it opens in the same browser, the page can recover the pending invitation and show the confirmed email.
5. Click **Activate this barangay admin account**. This is the point where the database replaces the old admin and permanently closes registration.
6. Return to admin sign in and open the dashboard.

If confirmation opens on another device/browser, reopen the original setup link there, choose **Already registered?**, and sign in with the verified account. Do not create the account again. If the address already belongs to an existing account, sign in with that account's existing password or use Forgot Password; possession of an invitation is still required. Prefer a dedicated barangay email rather than converting a resident's personal account.

The developer does not choose or see the staff's password. A deployment owner still has privileged database/project access until ownership and recovery arrangements are handed over.

## Manual acceptance checks

- Opening the registration page without an invitation does not offer a signup form.
- Invalid, expired, or rotated invitations are rejected.
- Signing up or confirming an email alone does not grant admin access.
- A resident cannot open the admin dashboard, approve reports, call moderation RPCs, or generate invitations.
- Successful activation closes registration and revokes the previous account's admin permissions, including from an already-issued session.
- The new admin can view reports, approve/reject, archive, trash/restore, and post alerts. Test alerts/reports only in staging; production alerts can trigger push notifications.
- A consumed invitation cannot grant access to a second account. Retrying the same successful claim for the same account is harmless.
- Forgot Password sends a reset link to the web callback; password changes do not grant an admin role.
- A resident signup in the Android app still uses the existing mobile confirmation callback.
- The updated Android app rejects the admin account at login, session restore, and Home startup. Apply the migration before installing this app build. Role lookup requires a connection and fails closed if unavailable.

## Automated local checks

Run from the repository root. Dependencies live under `tmp`, not in the production website:

```powershell
npm.cmd install --prefix tmp/admin-setup-tests --no-package-lock @electric-sql/pglite@0.6.1 @playwright/test@1.65.1
node admin-web/tests/database.test.cjs
node admin-web/tests/browser.test.cjs
.\gradlew.bat :app:compileDebugKotlin --offline
```

The database suite runs actual migration SQL in isolated PostgreSQL/PGlite with minimal Supabase platform fixtures. The browser suite uses local Microsoft Edge and mocked Supabase responses, blocks external API traffic, and saves desktop/mobile screenshots under `tmp/admin-setup-tests/`. These checks do not prove real SMTP delivery or hosted Auth configuration; complete those checks in staging before turnover.

## Access model and recovery

Private database tables hold the one admin UUID and hashed invitation tokens. Row-level security and moderation functions use the UUID lookup, not an email allow-list or editable signup metadata. The old verified admin UUID is preserved during migration and replaced only after successful activation. Reports and alerts are not deleted by this migration.

Admin versus resident is an **account permission boundary**, not a guarantee about the physical client used to send an HTTP request. The official account is blocked from resident report submission at the database and from mobile screens in the updated app. Public/verified flood information remains readable under existing policies.

After setup, use password recovery for normal access recovery. If the barangay loses its email as well, the database/project owner must perform a separately verified administrative recovery; do not reopen registration publicly or delete the active Auth user. The active admin has a protective foreign-key reference. For repeated setup tests, use a fresh disposable test database rather than resetting the live singleton.
