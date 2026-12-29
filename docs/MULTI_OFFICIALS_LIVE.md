# Multiple official accounts in FloodWatch

This replaces the one-account limit for the existing Sta. Ana deployment. It does not combine multiple barangays. Existing resident accounts, reports and alerts stay in the same database.

## Admin hosting and Edge Functions (2026-12-30, deployed)

Both `send-official-invitation` and `delete-official-account` import
`supabase/functions/_shared/admin-origin.mjs`. Package it with each function
and keep JWT verification enabled. Browser requests are restricted to
`https://floodwatch-admin.pages.dev` and `https://floodwatch-admin.x10.mx`.
Emailed links use the requesting site; clients without an Origin default to
Cloudflare and still require authorization. Supabase Auth redirect settings
do not configure these functions. Production versions: invitation v5, deletion v4.
Both are active with JWT verification enabled. OPTIONS returned 204 with the
matching origin for both sites on both functions. The email provider accepted
one production test invitation from each Main Admin dashboard. The second
(x10Hosting) replaced the unused Cloudflare invitation to the same address.
The recipient confirmed both emails arrived in Gmail. Invitation acceptance
was not tested. No production deletion test was run.

Offline checks: `node --test admin-web/tests/invitation-email.test.mjs admin-web/tests/delete-official-origin.test.mjs`.
These use test doubles, not provider delivery or hosted Auth deletion.
Check invitation SMTP acceptance separately from inbox delivery. Revoke any
pending invitation whose private link was shared unintentionally.

## Main Admin and Officials

The existing verified live administrator, `floodwatchstaana@gmail.com`, is preserved as Main Admin when the migrations are applied. Do not create a replacement account or copy test accounts into production.

- Main Admin can manage reports and alerts, create/revoke invitations, deactivate/reactivate Officials, and transfer Main Admin to an active verified Official.
- Officials have individual email/password accounts and can manage reports and alerts, but cannot invite users or change account permissions.
- Residents cannot enter the admin dashboard or elevate themselves through signup metadata.
- Deactivated Officials lose database moderation permissions immediately. Their existing Auth account is retained; password reset does not restore access. The dashboard also rechecks access when focused and every 60 seconds.

## Invite another official

1. Sign in to the live admin website using the Main Admin account.
2. Open **Manage Officials**.
3. Enter the staff member's exact email and choose an expiry of 24 hours, 3 days or 7 days.
4. Select **Create invitation link**, then **Copy link**. Send it privately to the intended staff member. The application does not automatically email this invitation.
5. The staff member opens the link, creates their account using the invited email, confirms the email, then activates the account. Supabase sends the confirmation email during signup.

Each invitation is single-use and bound to its email. Inviting another person does not invalidate existing invitations. Reissuing an invitation for the same email revokes that email's older unused invitation. Links are displayed only when created; revoke and recreate one if it is lost. Existing confirmed accounts can use **Already registered?** rather than signing up again.

Registration remains visible but is not public admin registration: email confirmation alone is not sufficient to become an Official.

## Account management and turnover

### Permanent deletion of an Official

The 20261130010000 migration and `delete-official-account` Edge Function add Main Admin-only deletion. Deactivate the Official first, choose **Delete Account**, type the exact email, and accept the permanent-deletion confirmation. The server validates the signed-in user and role; no service-role key is shipped to the website.

Main Admin, resident-only accounts, and accounts owning resident reports or uploaded files are blocked. Successful deletion removes the Auth login and cascading profile/device records. Reviewer UUIDs, audit events, and inactive membership tombstones remain for history and stale-token protection. This is account removal, not complete personal-data erasure. Reusing the email requires a new invitation and signup, generating a new Auth ID.

If Auth deletion fails after preparation, the account remains inactive and cannot be reactivated or promoted. Refresh and retry Delete Account; do not manually remove its membership. Deployment itself does not delete any account. Local tests simulate Auth deletion and browser responses; no actual live account deletion was performed during deployment.

Apply only the new migration, deploy the Edge Function, and publish the refreshed website ZIP. Do not rerun the original bootstrap bundle.

**Deactivate** is reversible and does not delete reports or Auth users. The Main Admin cannot deactivate their own account. **Transfer Main Admin** promotes the selected verified active Official and demotes the current Main Admin to Official, within one transaction. All outstanding invitations are revoked during transfer. The new Main Admin can then deactivate the previous staff account if appropriate.

Report status changes record `reviewed_by` and `reviewed_at` on the server. Manage Officials includes recent account and moderation activity. Client-supplied reviewer IDs are not trusted. All officials in this deployment operate on Sta. Ana reports; no cross-barangay tenancy has been added.

## Live email configuration

Keep email confirmation enabled and preserve existing mobile redirects. Add these exact URLs to the live project's Auth redirect allow-list:

```text
https://floodwatch-admin-staana.netlify.app/admin-account.html?mode=confirm
https://floodwatch-admin-staana.netlify.app/admin-account.html?mode=reset
```

SMTP must allow delivery to the official's address. Never turn off confirmation to work around email delivery. The mobile callback remains `email-verified.html`; the admin callback does not open the Android app. See the official [Supabase redirect documentation](https://supabase.com/docs/guides/auth/redirect-urls).

## Deployment and verification

`scripts/prepare_admin_live.py` creates an allow-listed website ZIP, a SHA-256 manifest, a preflight query, and an atomic migration bundle under `tmp/floodwatch-live-release`. It does not deploy anything. The website ZIP excludes tests, SQL files, temporary files, old ZIPs and credentials. Its only connection key is the existing public anon key.

The live database baseline must include migrations through `20261012030000`. Apply the two new migrations in order, or the prepared atomic bundle:

- `20261129010000_one_time_barangay_admin_setup.sql`
- `20261129020000_multiple_barangay_officials.sql`

The atomic bundle records both versions in migration history and refuses to run if setup already exists or the verified existing admin is missing. Do not rerun an empty-project bootstrap on live. The preflight snapshot under `supabase/backups/multi-officials` contains moderation function/policy definitions and counts, not a full data backup.

Publish the prepared archive to the existing `floodwatch-admin-staana` Netlify project, not a new project. Keep the prior Netlify deployment available for frontend rollback. Do not blindly revert the database after new officials have joined; review the role records first.

Verify Main Admin sign-in, invitation creation, new Official confirmation/activation, report permissions, and deactivation. The automated database and browser tests cover these flows without sending emails or touching hosted data. Real SMTP delivery still needs an invited user to complete confirmation.

For a final-defense demo on the live site, demonstrate account invitations with consenting participants and real, accessible email addresses. **Do not post dummy reports or flood alerts to production**: these may reach real residents. This update does not add a sandboxed report-demo mode.

Android source now rejects both active and deactivated official accounts as resident accounts. The updated APK must be built and distributed separately; deploying the website does not update already installed mobile apps.
