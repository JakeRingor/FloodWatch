# FloodWatch Android resident checklist

Huling update: 2026-12-29 18:00 PHT · Priority 4 · Android 1.2 (versionCode 3)

**Status: signed APK verified offline. Hindi pa aprubado ang production rollout.**
Ang mga nakaraang test ay ebidensiya para sa tinukoy na build at environment lamang. Hindi sila kapalit ng acceptance test sa signed release.

[Project handover](FLOODWATCH_HANDOVER.md) · [Technical maintenance guide](MAINTENANCE_GUIDE.md)

**Susunod (Priority 4):** I-verify ang recovery ng signing backup. Gumamit ng malinis na test device at kumpirmahin ang target na backend bago magbukas ng app. Huwag mag-uninstall kung may unsent reports o drafts. Ihiwalay ang staging QA sa production.

### Siyam na test area

| Naunang QA | Resulta at limitasyon |
|---|---|
| 1. Authentication | ✅ Passed — cellphone |
| 2. Profile Picture | ✅ Passed — cellphone |
| 3. Report Flood at AI | ✅ Passed — cellphone |
| 4. My Reports | ✅ Emulator 3/3 · ✅ Walang warning flash sa phone ayon sa user · 🧪 Bilis sa pagbalik |
| 5. Dashboard at Maps | ✅ Emulator 9/9 |
| 6. Mobile to Admin | ✅ Hosted admin UI + synthetic backend 2/2 · 🧪 Staging / live |
| 7. Alerts at Notifications | ✅ Android 14 local 18/18 · ✅ Walang warning flash sa phone ayon sa user · 🧪 Bilis sa pagbalik at staging |
| 8. Profile & Settings | ✅ Android 14 local 23/23 · 🧪 Staging at phone |
| 9. Performance | Local measurements only. Physical ARM64 latency, battery, memory and data retention still pending. |

## 🔴 Priority 1 — Functionality improvements

- [x] Resident authentication, recovery screens, profile editing, report drafts, My Reports and status filters implemented. Retain role restrictions on every client.
- [x] Observed flood depth: six bilingual selections from ankle to above waist. Do not substitute the selected category for the AI estimate.
- [x] Single-wheel review: do not combine wheels. Display centimeters only when the classifier, wheel and waterline checks pass. A missing estimate does not mean zero depth.
- [x] Home and Alerts re-query after verification, subscription and reconnect. The old 60-second cache was removed. The 30-second fallback runs while visible. Home uses a 24-hour creation window; Alerts queries the latest 100 eligible reports.
- [x] Rechecked mixed-case verified status, hidden pending reports, removal and original-only image selection for other residents. The details of these isolated tests are in the handover.
- [ ] Confirm measured depth accuracy and limitations on independent photos with known depth. Keep reviewer identities, image rights records and source photos outside Git. Candidate models are not approved for release by a pilot result alone.
- [ ] Physical QA: compare the four edges of preview and saved photo in both orientations, including the annotated review. Verify GPS and safe capture, gallery selection and camera permission recovery.
- [ ] Recheck drafts after rotation and process death, interrupted uploads and retries, failed cleanup, withdrawal and account changes using the actual release workflow.

## 🟠 Priority 2 — UI redesign

The dashboard, reporting, alerts, My Reports, profile and navigation updates are implemented. The observed-depth panel was checked in both themes at normal and enlarged text sizes. Confirm the height-reference wording with the beneficiary.

| Screen | Plan | Status |
|---|---|---|
| Login | Layout, show/hide password, light at dark mode | ✅ UI |
| Sign Up | Ayusin ang fields, password requirements at validation | ✅ UI |
| Forgot Password | Malinaw na instructions at feedback pagkatapos mag-request | ✅ UI |
| Reset Password | Show/hide password, matching at validation | ✅ UI |
| Camera Capture | Capture, retake, wheel positioning guide at feedback kapag walang nakitang gulong | ✅ Test 3 sa phone · 🧪 Accuracy sa iba’t ibang sasakyan |
| Flood Report Details | Photo, location, depth at wheel analysis; linawing estimate ang resulta | ✅ UI |
| Edit Profile | May kumpirmasyon ng sariling row bago ang name sync. Nananatili ang draft sa rejected save; may hiwalay na Retry kung Auth lang ang pumalya. | ✅ Local fixture · 🧪 Staging |
| Emergency Contact | Save, clear, no-digit validation at paglipat ng account. Hindi minana ang lumang contact na walang owner. Intercepted lang ang dial/SMS intents. | ✅ Emulator · 🧪 Phone |
| Home Zone | Default at simulated GPS, denied permission, radius, restart at clear. Hindi na ipinapalit ang address sa walang zone. | ✅ Local fixture · 🧪 Actual GPS at delivery |
| Terms & Privacy Policy | Readable typography at dark mode | ✅ UI |
| Splash Screen | FloodWatch branding | ✅ UI |
| Confirmation Dialogs | Logout, withdrawal at iba pang confirmation sa parehong theme | ✅ UI |
| Loading, Empty & Error States | Malinaw na feedback kapag naglo-load, walang data o may error | ✅ My Reports skeleton; ibang states kailangang i-review |

- [x] Camera preview and saved JPEG share a viewport. Controls and safety instructions no longer cover the fitted image.
- [ ] Check compact screens, large fonts, keyboard overlap, contrast and light/dark mode on the signed build. Recheck error and empty states.

## 🟡 Priority 3 — Recommended additional improvements

These features are implemented. Test them for regression rather than adding new scope before turnover.

- [x] **Report Image Viewer** — full-screen photo at pinch-to-zoom.
- [x] **Notification History** — hanggang 30 local entries bawat signed-in account. Hindi retroactive o server archive.
- [x] **Flood Risk Legend** — ipaliwanag ang bawat threat level.
- [x] **Loading Skeletons** — My Reports initial load.
- [x] **Offline Data Cache** — huling successful data na may timestamp at babalang maaaring luma na.
- [x] **App Version Information** — version number sa Profile & Settings.
- [x] **Help & FAQ** — gabay sa reporting at wheel analysis.
- [x] **Onboarding** — dismissible guide sa unang Home visit bawat account sa device.

- [ ] Measure startup, repeated image loading, memory, battery and network use on physical ARM64 hardware. Emulator timings do not establish device performance.

## 🧪 Priority 4 — Final testing at release

### Verified locally

- [x] Source baseline: branch `gurs`, commit `0ba1334`. Use Git LFS for the wheel model. Restore approved local configuration separately.
- [x] 85/85 debug JVM tests passed and the instrumentation package built. Release lint reported no issues after ten fixes and one documented LiteRT version exception. Version 1.4.2 retains 32-bit x86 JNI support absent in 2.5.0.
- [x] Signed APK v1.2 (3) passed APK signature v2 verification, integrity and alignment checks. No debug or test-only flag. Three packaged models matched source. Native libraries present for four ABIs. See [release identity](FLOODWATCH_HANDOVER.md#release-identity).
- [x] Private storage in Docker: Android report upload, local admin image preview and verification, other resident viewing only the verified original. Public reads blocked. Admin mock suite 115/115.
- [x] Profile replacement, logout, cross-account denial and owner restoration passed with synthetic images. A 300-second URL expired; a fresh load succeeded. This is renewal on load, not a background timer.
- [x] Earlier read-only comparison matched 29 migration versions. This is not proof of current production state or approval to change bucket visibility.

### Device and service acceptance

Retest these on the appropriate authorized environment. Preserve the distinction between the QA variant and the signed release.

- [ ] Kumpirmahin ang eksaktong destination ng mobile confirmation deep link (signup at email verification passed sa Test 1)
- [ ] Advanced session restore at role restrictions (login at logout passed sa Test 1)
- [ ] Remember Me on/off pagkatapos ng restart; pagkatapos ng logout at paglipat ng account A → B, walang reports o notification history ni A sa private views ni B
- [ ] Reset deep link, bagong password at pagtanggi sa dating password (Forgot Password passed sa Test 1)
- [ ] Recheck actual camera, wheel detection and depth estimation on the signed release (earlier Test 3 passed on a different build).
- [ ] Hiwalay na validation ng accuracy laban sa kilalang sukat
- [ ] GPS accuracy at permissions
- [ ] Report submission, withdrawal at paglabas ng verified status sa mobile
- [ ] Double tap at naputol na koneksyon pagkatapos mag-submit: isang report lang kahit mag-Retry
- [ ] Realtime alert delivery, push notifications at automatic alert expiry
- [ ] Profile editing at emergency contact
- [ ] Home Zone notifications at preferences
- [ ] Slow internet, offline → reconnect, Retry, pull-to-refresh at sync time
- [ ] Delayed Google Maps loading, pan, zoom at weather layers
- [ ] 24-hour report expiry sa risk at map, kasama ang pag-check na nananatili ang history
- [ ] Theme switching, persistence at iba't ibang Android versions at screen sizes

### Before deployment

- [ ] Verify recovery of the signing key without sharing it. Confirm signer, version, release channel and developer registration. A differently signed debug build cannot receive this APK as an in-place update.
- [ ] Verify clean installation and a supported upgrade separately. Confirm session and data retention. Never discard drafts to resolve a signing conflict.
- [ ] Check Maps configuration for the release certificate and measure two-device verification to visible map marker and Alerts. Use designated test devices only for notifications.
- [ ] Confirm parity of hosted admin files, authentication settings and browser cache. Test a fresh official session, archive, restoration, role changes, token renewal and missing media.
- [ ] Inventory legacy clients and object references. Back up database, object bytes, policies and bucket settings, then rehearse restoration. Follow the [private storage procedure](../supabase/rollout/image-privacy/README.md) only after separate authorization.
- [ ] Confirm beneficiary acceptance, support contacts, change window and rollback owner. Verify both bucket flags and access behavior after an approved transition. No deployment or live alerts are authorized by this checklist.

## Progress log

| Date | Completed work and limits |
|---|---|
| 2026-12-19 to 2026-12-26 | Earlier authentication, UI, dashboard, alerts, image access, packaging and stability checks established the baseline. Device and hosted checks remained separate. |
| 2026-12-27 | Isolated private-bucket rehearsal, observed-depth workflow and wheel confidence review. No production switch. |
| 2026-12-28 | Independent photo review, dataset cleanup, model experiments and isolated end-to-end QA. No new accuracy guarantee. |
| 2026-12-29 | Single-wheel refinement, realtime refresh, camera framing and private-media retest. Emulator timings cover app data, not map rendering on a real phone. |
| 2026-12-29 | Release source backed up, Android 1.2 signed and verified offline. Production remains on hold. |
| 2026-12-29 18:00 PHT | Priority 4: reviewed the three Markdown documents for publication. Removed local-only evidence links and device or backup details. Next: physical release acceptance and recovery checks. |
