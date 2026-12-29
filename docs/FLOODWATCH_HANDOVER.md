# FloodWatch project handover

**29 December 2026 · Android 1.2.1 (versionCode 4) · Priority 4**

**Use 1.2.1 (4), not 1.2 (3).** The earlier build crashed during photo analysis. Keep the ONNX Runtime JNI rule in `app/proguard-rules.pro`. The signed update matched the installed APK and the owner reported no crash on retest. Wheel overlay, depth accuracy and full staging acceptance remain separate checks. Production rollout is on hold.

[Master checklist](ANDROID_RESIDENT_CHECKLIST.md) · [Technical maintenance guide](MAINTENANCE_GUIDE.md) · [Storage transition](../supabase/rollout/image-privacy/README.md)

## Start here on another PC

1. Open the existing FloodWatch repository or clone the **gurs** branch with Git LFS installed. Check for versionCode 4 or newer. Commit `0ba1334` predates the photo crash fix.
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
| Artifact | Signed release `FloodWatch.apk` · 316,496,502 bytes · APK signature v2 · no debug or test-only flag |
| APK SHA-256 | `7560cab9d35eb8448078b3f8f760caacf0cdc74548d7b7712d2fbd24a895660d` |
| Public signer SHA-256 | `9bac60550d17a0a61ad32f4c37647d3d454b9fb4395f1964801e1c3dd33cf1f8` |
| Native libraries | LiteRT and ONNX present for ARMv7, ARM64, x86 and x86_64. Three model files matched their sources. |
| Rebuild checks | 85/85 debug JVM tests passed. Release lint reported no issues after ten fixes and one documented dependency exception. LiteRT 1.4.2 retains 32-bit x86 support missing from 2.5.0. |

The two SHA-256 values serve different purposes: compare the **file** hash when copying this APK, and the **certificate** fingerprint when verifying future releases. The old debug certificate differs. Do not uninstall the debug app before protecting unsent reports and local drafts. Prefer a clean test device.

Verify that the approved release key can be recovered from an encrypted backup. Store the password separately. Never create a replacement key for a routine update.

## Four project priorities

| Priority | Implemented or verified | Still open |
|---|---|---|
| 1. Functionality | Verified reports refresh on subscription, reconnect and change, with a 30-second fallback while visible. Shared reports prefer original photos. | Check actual two-device delivery and recovery on a real network. Validate depth estimates against measured water levels. |
| 2. UI redesign | Camera preview and JPEG share a viewport. The capture controls are outside the image. The form has six bilingual observed-depth choices. | Compare all four image edges before and after capture in both orientations. Test larger text and both themes. |
| 3. Optional features | Existing features stay in scope for regression testing. | Defer new features unless requested. |
| 4. Final testing and release | Local signing, build checks and isolated private-media workflow passed. | Physical acceptance, distribution registration, old-client transition, hosted admin parity, recovery plan and approval. |

The selected depth is a resident observation, not the AI result. Keep the choices from ankle through above-waist separate from the photo annotation. Use one eligible wheel only. A preview circle is not enough to report centimeters. Never infer zero depth from a missing estimate.

## Next test session

Keep this nine-test order in the tracker. Record the build, environment, device, evidence and outcome for each check. Do not reuse a previous pass for an untested build.

| # | Area | What to check next |
|---|---|---|
| 1 | Authentication | Sign-in, confirmation and reset links, restart, logout and account switch. Preserve resident and official role boundaries. |
| 2 | Profile picture | Pick a real image, replace it, switch accounts and confirm that cached pixels and private reads do not cross accounts. |
| 3 | Report flood and AI | Capture from a safe location, compare framing, confirm GPS and permissions, then check observed depth, wheel annotation and withheld estimates. |
| 4 | My Reports | Restore a draft after rotation and process death. Interrupt an upload, retry once and check for duplicates. Test withdrawal. |
| 5 | Dashboard and Maps | Verify map rendering, recenter and the 24-hour report window. Check the Maps configuration against the intended signing certificate. |
| 6 | Mobile to admin | Submit as one staging resident, verify as an official and check visibility as another resident. Test archive and restoration. |
| 7 | Alerts and notifications | Time verification to visible list and map marker. Test reconnect, expiry and opt-in delivery only to designated staging devices. |
| 8 | Profile and settings | Check preferences, privacy and session recovery across restarts and account changes. |
| 9 | Performance | Measure launch, map and photo latency, memory, battery and slow-network behavior on the actual device. |

If the signed artifact points to production, do **not** use it for a staging submission. Use a separately configured QA build and label its results accordingly. Do not send a live alert, publish a build, change bucket visibility or modify hosted services without explicit approval.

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
