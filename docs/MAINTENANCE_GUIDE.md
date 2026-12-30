# FloodWatch Technical Maintenance Guide

Technical procedures for the Android app, administrator web panel, Supabase backend, and notification service.

**Android v1.2.2 (versionCode 5) · Published · 30 December 2026**

For authorized maintainers. This Markdown revision supersedes the October Word edition. Use the [handover record](FLOODWATCH_HANDOVER.md#turnover-record) to assign owners, backup schedules, recovery targets and support contacts. The [master checklist](ANDROID_RESIDENT_CHECKLIST.md) records completed checks and limits. Chapter 6 and Appendix A are for future changes, not instructions to repeat v1.2.2 testing.

## Current release and support routes

- **Download website:** [FloodWatch for residents](https://floodwatch-download.pages.dev/) is a separate Cloudflare Pages project, `floodwatch-download`, not the admin site. On 30 December 2026 the homepage and logo returned HTTP 200 after the first deployment. The live button resolved to the v1.2.2 APK. The QR goes straight to GitHub and works independently of Pages.
- **Distribution:** The [resident QR destination](https://github.com/VoidnessRez/FloodWatch-Download/releases/latest/download/FloodWatch.apk) follows the latest GitHub release. For a future update, keep the exact asset name `FloodWatch.apk` and mark the approved release **Latest**. Compare the download with the signed artifact by SHA-256, not rounded file size. The [v1.2.2 record](FLOODWATCH_HANDOVER.md#release-identity) contains the fixed download link, checksum and signer.
- **Future releases:** No Pages upload or QR reprint is needed while the repository, latest asset URL and filename stay the same. Check the final version and file hash after publication. If only the site fails, check the production deployment in `floodwatch-download`. If both routes fail, check the GitHub release and attachment first. Do not change the admin site or Supabase to fix a download link.
- **Source:** [gurs](https://github.com/JakeRingor/FloodWatch/tree/gurs) records Android changes at `afff7c7` and official-account functions at `8bd6ab9`. A source push does not update the public APK or deploy either website.
- **Admin outage:** Open [Cloudflare](https://floodwatch-admin.pages.dev/) first. If only that host is unavailable, use [x10Hosting](https://floodwatch-admin.x10.mx/) manually. Both use the same Supabase data. Switching hosts neither restores data nor redirects existing links. Check the current record before repeating an action.

| Symptom | Route and first check |
|---|---|
| Resident confirmation fails | v1.2.2 requests `https://floodwatch-admin.pages.dev/email-verified.html`. The Android return link uses `com.example.floodwatch://verify-email`. Keep legacy callbacks for older clients. |
| Forgot Password or Profile reset fails | Both use `com.example.floodwatch://reset-password`. Check the Auth redirect allowlist and Android link handling, not the official invitation service. |
| Official confirmation or recovery fails | Match the initiating host and exact path: `/admin-account.html?mode=confirm` or `/admin-account.html?mode=reset`. Retain both hosts in the allowlist. |
| Official invitation does not arrive | Main Admin: check pending status and delivery logs separately from resident Auth mail. A new invite invalidates the previous unused link. Never paste invitation links or tokens into incident reports. |

**Official accounts:** The deployment record lists `send-official-invitation` v5 and `delete-official-account` v4. Preserve JWT verification, Main Admin authorization and the exact origins in `supabase/functions/_shared/admin-origin.mjs`. Both hosts delivered invitations; no live deletion was performed. See [official account procedures](MULTI_OFFICIALS_LIVE.md).

## Contents

- [Chapter 1: Introduction and Responsibilities](#chapter-1-introduction-and-responsibilities)
- [Chapter 2: Platform and Configuration](#chapter-2-platform-and-configuration)
- [Chapter 3: Preventive Maintenance](#chapter-3-preventive-maintenance)
- [Chapter 4: Monitoring and Incident Response](#chapter-4-monitoring-and-incident-response)
- [Chapter 5: Backup and Recovery](#chapter-5-backup-and-recovery)
- [Chapter 6: Change and Release Management](#chapter-6-change-and-release-management)
- [Appendix A: Checklists and Command Reference](#appendix-a-checklists-and-command-reference)

## Chapter 1: Introduction and Responsibilities

### 1.1 Purpose and scope

FloodWatch is a community flood-reporting and awareness app for Sta. Ana, Taytay, Rizal. Residents use an Android app to view verified reports and alerts and to submit flood reports. An authorized administrator uses a separate browser-based panel to review reports and manage alerts. This guide covers maintenance of both clients and their shared services.

The maintenance scope includes Supabase Auth, Postgres tables and RLS policies, Storage buckets, Realtime subscriptions, Edge Functions, FCM delivery, Google Maps and Location, OpenWeather, and Open-Meteo elevation. The checked-in repository is evidence of intended configuration, not proof that a production environment is deployed identically.

### 1.2 Who does what

| **Role** | **Core responsibility** |
|----|----|
| Application maintainer | Maintain Android code, dependencies, build configuration, app permissions, release artifacts, and device tests. |
| Backend maintainer | Maintain migrations, data integrity, RLS, Storage policies, Realtime, functions, backups, and recovery tests. |
| Admin panel maintainer | Maintain the static web client, host configuration, authorized access, review workflow, and alert workflow. |
| Incident lead | Classify impact, approve mitigation or rollback, coordinate communication, and close the incident record. |

### 1.3 Operating rules

- Use approved least-privilege accounts and a change record for production work.
- Before modifying data or access rules, confirm the environment, backup state, expected impact, and rollback path.
- Never put service-role keys, Firebase private keys, report photos, or personal data in source control or support tickets.
- Treat community reports as situational information, not an official safety declaration or emergency dispatch.

## Chapter 2: Platform and Configuration

### 2.1 System overview

The Android project is a Kotlin single-module app under app/. The companion admin web client is static HTML, CSS, and JavaScript under admin-web/. Both use Supabase. The Android client also uses Google Maps and Location, weather and elevation APIs, and Firebase Cloud Messaging for push notifications.

| **Component** | **Repository location** | **Operational dependency** |
|----|----|----|
| Android | app/src/main/ and app/build.gradle.kts | Google services; Supabase; weather and elevation APIs; user permissions |
| Admin web | admin-web/ | Static host; Supabase JavaScript client; authorized administrator account |
| Database and Storage | supabase/migrations/ | Postgres schema, RLS, bucket policies, functions and Realtime publication |
| Push delivery | supabase/functions/send-new-report-push/ | FCM, device_push_tokens, webhooks, Edge Function secrets |

### 2.2 Build and secret configuration

The reviewed app/build.gradle.kts declares application ID com.example.floodwatch, minimum SDK 26, compile/target SDK 37, versionName 1.2.2, and versionCode 5. The release build uses minification and resource shrinking. local.properties provides MAPS_API_KEY, OPENWEATHER_API_KEY, SUPABASE_URL, and SUPABASE_ANON_KEY. The Google Services plugin is applied when app/google-services.json exists.

**Important:** The anon key is distributable only because RLS and Storage policies enforce access. Never substitute a service-role key in Android or the admin web client. Keep Firebase service-account JSON outside the repository and deliver it only through approved secret storage.

### 2.3 Data flow and access control

A resident report begins in the Android Report screen, which captures location and photo evidence. The Android client uploads an original and an annotated JPEG to the `flood-reports` bucket, then inserts a pending row in `flood_reports`. The observed depth category is separate from the optional AI estimate in centimeters. A missing estimate does not mean zero depth. The administrator reviews the row and selects a status such as VERIFIED, DISMISSED, INVALID_IMAGE, or INVALID_INFORMATION. Eligible pending reports can be withdrawn through the withdraw_own_pending_report RPC. Verified reports and active flood alerts are then read by resident screens.

Relevant backend areas are public.user_profiles, public.flood_reports, public.flood_alerts, device_push_tokens, Storage buckets, Auth metadata, and Realtime. The SQL migration files define the intended access rules. Verify the applied migration state and test roles before any production release.

### 2.4 Private photo access

The app stores stable image references, not expiring links. Android requests a five-minute signed URL on each load. Reloading requests a fresh link; an idle view does not renew on a timer. The admin client downloads photos using the official’s authenticated session.

**Production baseline · 30 December 2026, 10:41 PHT:** Both `flood-reports` and `profile-images` returned `public=false`. Row-level security was enabled on `storage.objects` and `public.flood_reports`. Seven Storage policies remained. The authorized report read policy replaced broad public reads; report overwrites were removed. Profile owner rules and upload limits were retained.

**Targeted display checks passed after the change:** Android v1.2.2 (Build 5) on a physical phone showed the custom avatar, annotated My Reports image and another account’s verified photo in Alerts. Cloudflare in Brave showed the verified thumbnail under the Official role. The checks did not cover x10Hosting, new uploads or anonymous access in production.

Expected access by role (not a list of completed production tests):

| Test identity | Report photo | Profile photo |
|---|---|---|
| Owner | Own original and annotation | Own avatar, including replacement |
| Other resident | Only the original for an active verified report, or the single image for a legacy report | No access to another resident’s avatar |
| Authorized official | Report evidence for review | No access to another resident’s avatar through this role |
| Anonymous | No public download or listing | No public download or listing |

For a blank photo, check the configured origin, bucket, owner folder, filename, report status and current session. Compare the actual object with the stored reference. Do not log signed URLs or make the bucket public as a shortcut.

### 2.5 Notifications

The repository includes an Edge Function named send-new-report-push. The deployment notes specify INSERT webhooks for flood_reports and flood_alerts and an UPDATE webhook for flood_reports. FCM token registration requires the Android app to run with notification permission and an enabled preference. A notification fault can therefore originate in the app, token row, webhook, function, Firebase credential, or device permission.

## Chapter 3: Preventive Maintenance

### 3.1 Daily checks

1. Confirm Android login and the admin page load against the intended backend. Use a designated test account, not a resident account.
2. Check new Auth, database, API, Storage, Edge Function, and app crash errors. Record time and environment for any increase.
3. Inspect the pending report queue and active alerts. Verify that an expired or inactive alert is not presented as current.
4. Run a controlled end-to-end report test when operationally appropriate: submit, review, then confirm status in My Reports. Mark and clean up test data under the approved retention procedure.
5. Check push delivery only on designated opted-in test devices. Do not create public test warnings for residents.

### 3.2 Weekly checks

- Review failed uploads and possible orphan images; investigate before deletion.
- Review report status transitions, archive/trash activity, administrator access, and alert changes for unexpected actions.
- Confirm a fresh read matches Realtime-driven screens after network disconnect and reconnect.
- Review service quotas and utilization: Supabase database and Storage, Maps, OpenWeather, and FCM delivery errors.

### 3.3 Monthly and pre-release checks

- Verify backup completion and perform a staging restore test with recorded results.
- Review dependencies, SDK behavior, API restrictions, and security advisories in staging before updates.
- Test RLS and Storage with unauthenticated, resident, and administrator identities. A client-side hidden button is not an access control.
- Run unit tests, lint, release-build installation, admin workflows, and notification checks.

### 3.4 Health record

A check is complete only when the operator records date and time, environment, app build, test identity, observed result, deviation, and tracking ticket. Do not include personal data in screenshots or logs attached to tickets.

## Chapter 4: Monitoring and Incident Response

### 4.1 Severity

| **Level** | **Example** | **Initial response** |
|----|----|----|
| Critical | Data exposure, incorrect public warning, or most users unable to report | Stop unsafe action, alert incident lead, preserve evidence, consider an approved rollback. |
| Major | Widespread login/report failure or loss of alerts/push | Scope affected component and recent changes; inspect logs and service status. |
| Minor | Single-device UI issue or intermittent external-data failure | Gather reproducible steps, device version, permissions, network and API error. |

### 4.2 Fault isolation

| **Symptom** | **First checks** |
|----|----|
| Login or reset failure | Supabase Auth errors, email-confirmation policy, redirect/deep-link settings, network, and device clock. |
| App closes during photo analysis | Confirm version 1.2.1 or later. Preserve the ONNX Runtime JNI keep rule. Test camera and gallery in a minified build and check My Reports before retrying. |
| Report submission failure | Camera/location permissions, upload size/type, Storage policy, RLS insert policy, and database error. Check for an orphan object. |
| Blank map or weather | Maps key restrictions, Google Play Services, OpenWeather quota/key, connectivity, and external-service status. |
| Admin mutation denied | Account role, RLS policy, request payload, migration state, and database logs. Do not broaden RLS as a quick fix. |
| Delayed verified report | Check verification, archive/deletion, Home’s 24-hour creation window and Alerts’ latest 100. Check Realtime publication, reconnect and the 30-second refresh while visible. Compare with a fresh authorized read. |
| No push | Device permission and opt-in, FCM token, webhook event/authentication, Edge Function logs, and Firebase secret. |

### 4.3 Recovery sequence

1. Record the start time, affected versions, symptoms, last successful operation, and any recent change.
2. Preserve relevant logs and data. Avoid manual SQL or Storage deletion until the affected records and authorization are understood.
3. Isolate app, admin web, backend, push, or external service. Test a safe mitigation in staging when possible.
4. Obtain approval for rollback or restoration. Verify dependent migrations and data compatibility first.
5. Run the post-recovery smoke test and monitor errors. Document root cause, data impact, user communication, and prevention tasks.

## Chapter 5: Backup and Recovery

### 5.1 Backup scope

Retain the release commit/tag, build inputs, migration history, and approved configuration inventory. A recoverable backend copy must cover Postgres data and schema, relevant roles/policies/functions, and Storage object bytes. Database-only recovery may leave report and profile image references broken. Also record Auth redirects/templates, webhooks, Edge Function revision and secrets inventory, Firebase configuration, and admin hosting settings. Record secret locations, not secret values.

### 5.2 Restore safely

1. Declare a data incident and freeze writes or deployment changes as directed by the incident lead.
2. Choose a verified backup from before the fault. Estimate possible data loss and obtain approval.
3. Restore into an isolated staging environment first. Validate row counts, migrations, Auth, RLS, sample reports, Storage objects, functions, and webhooks.
4. Plan production cutover and communication. Restore database and Storage consistently, then deploy compatible functions and clients.
5. Run resident and administrator smoke tests. Preserve original backups and incident evidence until closure.

**Important:** Do not run a rollback SQL file or overwrite production simply because a file is present in supabase/rollback/. The repository does not establish a complete disaster-recovery procedure or an approved recovery point objective.

### 5.3 Continuity during outage

If the backend or external services are unavailable, mark live reports and alerts as unavailable through approved communication channels. Do not present stale map, weather, or risk information as proof that travel is safe. Follow official local emergency procedures independently of the app.

## Chapter 6: Change and Release Management

### 6.1 Plan the change

Open a change record with reason, components, target project, migration list, test evidence, backup, rollback, owner, and maintenance window. Confirm the Supabase project reference and any static-host target before deployment. Keep production and staging credentials separate.

### 6.2 Build and test a future release

From the repository root, use PowerShell. On a fresh checkout, install Git LFS first and restore the approved local configuration. Use a staging project for runtime tests.

```powershell
git lfs pull
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:lintRelease
.\gradlew.bat :app:assembleDebugAndroidTest :app:assembleRelease
```

Building a test APK does not run device tests. This project’s ordinary release build is unsigned. Use Android Studio **Build → Generate Signed App Bundle or APK → APK → release** with the approved signing identity. Keep the keystore outside the repository and its password in a separate password manager. Never replace an established signing key just to fix an installation error.

Verify the actual signed output using the SDK Build Tools on your PATH. Supply the path to the signed APK, not a debug build.

```powershell
$apk = Read-Host "Full path of signed APK"
apksigner verify --verbose --print-certs "$apk"
aapt dump badging "$apk"
Get-FileHash -Algorithm SHA256 -LiteralPath $apk
```

Stop if verification fails, the package or signing certificate differs from the approved release, or the build is debuggable. The APK checksum identifies the file; the certificate fingerprint identifies the signer. Preserve local drafts before any uninstall. A debug-signed installation cannot be updated directly with the new release key.

Test the signed release artifact on supported Android devices because shrinking is enabled. Test login, map, report capture/submission, My Reports, admin review, alert creation/deactivation, and notifications. Confirm RLS with distinct test roles. Review new SQL migrations in sequence and deploy only after staging validation and a fresh backup.

### 6.3 Maintaining private storage

Keep both buckets private. The [storage rollout notes](../supabase/rollout/image-privacy/README.md) describe the original staging procedure, not current production status. The policy script is outside normal migrations. Do not rerun it during routine releases. Its rollback restores broader permissions without changing bucket visibility.

The approved local backup covered settings and policies only. For future recovery, arrange authorized backups of database records and object contents separately. Rehearse in staging before a restore. Check both visibility flags and role policies after recovery. Never reopen public access to fix an older client; direct users to the compatible release.

### 6.4 Deploy and verify

The following steps require an approved change window. Skip components that have not changed.

1. Deploy the approved database migrations to the verified target. Record applied versions and any required data migration result.
2. Deploy the Edge Function and webhooks when changed. Follow the [push setup guide](PUSH_NOTIFICATION_SETUP.md) and verify FCM secret availability without exposing it.
3. Publish the admin web files through the approved hosting workflow. Confirm they point to the intended Supabase project.
4. Distribute the signed Android release through the approved channel. Record commit, versionCode, versionName, signing identity, and artifact checksum.
5. Run resident, admin, data-access, and push smoke tests. Monitor errors and report volume after release.

Record the approved change, actual deployment targets, rollback owner and outcome in the maintenance log. Do not store passwords, private keys or personal data in that log.

## Appendix A: Checklists and Command Reference

### A.1 Daily maintenance record

| **Field** | **Entry** |
|----|----|
| Date and operator | ________ |
| Environment and build | ________ |
| Auth and API health | ________ |
| Reports and alerts | ________ |
| Storage and Realtime | ________ |
| Push and Edge Function | ________ |
| Exceptions and ticket | ________ |

### A.2 Future release acceptance

| **Gate** | **Result** |
|----|----|
| Approved change and backup | Pass / Fail / N/A: ________ |
| Unit tests and lint | Pass / Fail / N/A: ________ |
| Signed release device test | Pass / Fail / N/A: ________ |
| RLS and admin access | Pass / Fail / N/A: ________ |
| Webhook and FCM test | Pass / Fail / N/A: ________ |
| Rollback plan | Pass / Fail / N/A: ________ |
| Post-deploy monitoring | Pass / Fail / N/A: ________ |

### A.3 Key locations

| **Purpose**            | **Path**                                        |
|------------------------|-------------------------------------------------|
| User-facing behavior   | Optional local user guide (not in Git)                            |
| Architecture           | Optional local architecture notes (not in Git)                            |
| Build and dependencies | app/build.gradle.kts; gradle/libs.versions.toml |
| Database changes       | supabase/migrations/                            |
| Push deployment        | docs/PUSH_NOTIFICATION_SETUP.md                 |
| Admin panel            | admin-web/index.html; admin-web/app.js          |

### A.4 Decisions to confirm

- Official support contact, escalation owner, severity response times, and emergency communication channel.
- Production backup frequency, retention, restore mechanism, recovery time objective, and recovery point objective.
- Ownership of both admin hosts, browser support, and responsibility for provisioning and revoking access.
- Auth email-confirmation settings, approved retention/deletion policy, and status of all checked-in migrations.
