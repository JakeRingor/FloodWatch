# FloodWatch project handover

**30 December 2026 · Android v1.2.2 (versionCode 5) · Published**

For the residents and barangay staff of Sta. Ana, Taytay, Rizal. The signed Android application is available now. This record documents delivery; it does not certify formal beneficiary acceptance.

[Master checklist](ANDROID_RESIDENT_CHECKLIST.md) · [Technical maintenance guide](MAINTENANCE_GUIDE.md) · [Official accounts](MULTI_OFFICIALS_LIVE.md)

## What the barangay receives

| Audience | Entry point | What to do |
|---|---|---|
| Residents | [Latest APK — same destination as the QR](https://github.com/VoidnessRez/FloodWatch-Download/releases/latest/download/FloodWatch.apk) | Use an Android 8.0+ phone. Open FloodWatch.apk, follow Android prompts, register and confirm the email. Ask the maintainer for help if installation is blocked. |
| Officials | [Cloudflare primary](https://floodwatch-admin.pages.dev/) · [x10Hosting backup](https://floodwatch-admin.x10.mx/) | Sign in with an individual official account. Check existing reports and alerts before making changes. Both sites use the same backend. |
| Main Admin | Manage Officials | Invite each official privately. A new invitation for the same email invalidates the previous unused link. Revoke unused test invitations. Delivery is not proof of role activation. |
| Maintainer | [Source on gurs](https://github.com/JakeRingor/FloodWatch/tree/gurs) · [v1.2.2 release](https://github.com/VoidnessRez/FloodWatch-Download/releases/tag/v1.2.2) | Android changes: `afff7c7`. Official functions: `8bd6ab9`. Source and public APK releases are separate. |

**During orientation:** Show residents how to report from a safe location, distinguish observed depth from AI estimates, and check My Reports, Home and Alerts. Show staff how to review reports and manage alert expiry using examples, not live test alerts. If a report appears missing, check My Reports before submitting again.

**What changed:** New resident signup confirmations use Cloudflare. Password recovery still returns to the Android app. The owner confirmed verification and password changes on the phone. Both official dashboards delivered invitations to the test inbox. No production account was deleted.

## Start here on another PC

1. Open the existing FloodWatch repository or clone the **gurs** branch with Git LFS installed. For this release, confirm versionName 1.2.2 and versionCode 5. Commit `0ba1334` predates the photo crash fix.
2. Check the working tree before editing. Preserve uncommitted work. Back up affected files outside Git before UI changes. Never discard local changes to match this snapshot.
3. Restore approved local configuration for the intended environment. Android needs SDK 37, the Gradle wrapper, a compatible JDK and the property names in [the maintenance guide](MAINTENANCE_GUIDE.md). Never copy credentials into a chat or commit the local configuration. Check the Firebase project separately.
4. Use an isolated backend and synthetic accounts for QA. Confirm the client URL, package, notification settings, device target and absence of production delivery before opening an app or submitting anything. Stop if isolation cannot be verified.
5. Read the project instructions if present and use the master checklist for current results. Check whether local fixtures are available before repeating a test. A fresh checkout does not contain the APK, keystore, private backups or historical QA logs.

```powershell
git branch --show-current
git status --short
git rev-parse --short HEAD
git lfs pull
git lfs ls-files
```

Check that all three models are real binary files under `app/src/main/assets/`: `floodwatch_model.tflite`, `efficientdet_lite0.tflite` and `wheel_detector.onnx`. The wheel model uses Git LFS. Keep the EfficientDet license and notice with the asset.

## Release identity

| Check | Verified result |
|---|---|
| Android package | `com.example.floodwatch` · min SDK 26 · target 37 |
| Version | v1.2.2 · Build 5 · Android 8.0 or later; not all device models tested |
| Artifact | [Signed FloodWatch.apk](https://github.com/VoidnessRez/FloodWatch-Download/releases/download/v1.2.2/FloodWatch.apk) · 316,496,502 bytes · installed over v1.2.1 |
| APK SHA-256 | `b708530800336ed3cd98131dfd80cb89d714ecf10a86ced9ff60522796897286` |
| Public signer SHA-256 | `9bac60550d17a0a61ad32f4c37647d3d454b9fb4395f1964801e1c3dd33cf1f8` (release certificate on record) |
| Existing evidence | 87 unit tests, 7 emulator checks on Android 14 and 7 offline verification-page checks passed. QR download matched the signed APK and phone installation. |

The two SHA-256 values serve different purposes: compare the **file** hash when copying this APK, and the **certificate** fingerprint when verifying future releases. The old debug certificate differs. Do not uninstall the debug app before protecting unsent reports and local drafts. Prefer a clean test device.

Verify that the approved release key can be recovered from an encrypted backup. Store the password separately. Never create a replacement key for a routine update.

## Four project priorities

| Priority | Implemented or verified | Still open |
|---|---|---|
| 1. Functionality | Verified reports refresh on subscription, reconnect and change, with a 30-second fallback while visible. Shared reports prefer original photos. | Check actual two-device delivery and recovery on a real network. Validate depth estimates against measured water levels. |
| 2. UI redesign | Camera preview and JPEG share a viewport. The capture controls are outside the image. The form has six bilingual observed-depth choices. | Compare all four image edges before and after capture in both orientations. Test larger text and both themes. |
| 3. Optional features | Existing features stay in scope for regression testing. | Defer new features unless requested. |
| 4. Final testing and release | Signed APK published and QR download verified. | Record ownership, recovery, media privacy decision and beneficiary acceptance. |

The selected depth is a resident observation, not the AI result. Keep the choices from ankle through above-waist separate from the photo annotation. Use one eligible wheel only. A preview circle is not enough to report centimeters. Never infer zero depth from a missing estimate.

## Turnover record

Complete this table with the beneficiary. Record roles or approved contact references only. Transfer access separately; do not paste passwords, private links, personal records or keys here.

| Decision or receipt | Assigned person / date / reference |
|---|---|
| Barangay representative and Main Admin; individual access received | __________________ |
| Maintainer and escalation channel for login, reports or alert failures | __________________ |
| Custodians for Supabase, both hosts, GitHub, Firebase and Google Maps | __________________ |
| Signing-key custodian and separate encrypted recovery location | __________________ |
| Backup schedule, retention, restore and rollback owner | __________________ |
| Photo privacy decision, interim controls, responsible owner and due date | __________________ |
| Orientation completed; materials and known limitations acknowledged | __________________ |
| Beneficiary acceptance and date; outstanding actions | __________________ |

**Media privacy is a separate decision.** Both buckets were public at the last recorded check. Do not assume a signed URL makes a public bucket private. Document the approved policy and any interim controls before collecting sensitive resident photos. See the [storage procedure](../supabase/rollout/image-privacy/README.md). Nothing in this guide authorizes production changes.

**Known limits:** The prior v1.2.1 camera automation timed out on Android 10–12 emulators. The cause is unconfirmed. Known-depth accuracy, physical QR installation from the browser and full device coverage are not established. The app is not a guarantee that a route is safe. Use the checklist for targeted follow-up, not a repeat of every completed test.

## Evidence and limits

- **Synchronization:** Six synthetic realtime runs measured 133–165 ms to Home data and 172–576 ms to the Alerts list. With events withheld, each screen caught up in about 28 seconds. The measurements exclude real map drawing, push delivery and production network latency.
- **Private media:** Local Docker Auth, Postgres, PostgREST and Storage ran with private test buckets. Android uploaded two synthetic photos. Local Edge displayed the official preview and verified the report. Another resident could read the original only after verification. The verification test polled the feed; it was not a Realtime timing test.
- **Profile and expiry:** The emulator used a synthetic image in the profile upload flow, not the system picker. Replacement, account isolation and owner restoration passed. A 300-second link failed after 306 seconds; a fresh link worked. Android displayed the fixture on fresh loads before and after expiry.
- **Deployment:** An earlier read-only comparison matched 29 migration versions. Both production buckets were public at that check. This is historical evidence, not a current status guarantee. The policy preparation script is outside migrations. Rehearse recovery and check compatibility before seeking cutover approval.

## Where to continue

| Path relative to the repository | Purpose |
|---|---|
| `app/src/main/java/com/example/floodwatch/` | Resident UI, repositories, image loading, notifications and AI |
| `app/src/main/res/` | Layouts, strings, drawables and themes |
| `app/src/test/` and `app/src/androidTest/` | JVM tests and Android instrumentation |
| `app/build.gradle.kts` and `gradle/libs.versions.toml` | Version, packaging, runtime dependency constraints |
| `admin-web/` | Separate official client. Check complete deployment files, not just an HTML/JS patch. |
| `supabase/` | Migrations, functions, templates and staged storage changes |
| `docs/` | [Push setup](PUSH_NOTIFICATION_SETUP.md), maintenance guide and four-priority checklist |

For failed tests, preserve the smallest redacted reproduction. Record any untested live or device checks as pending. The [maintenance guide](MAINTENANCE_GUIDE.md) covers backup, rollback and incident response.
