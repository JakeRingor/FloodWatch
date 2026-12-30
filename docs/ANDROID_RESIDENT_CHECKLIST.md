# FloodWatch Android resident checklist

Huling update: 2026-12-30 · Priority 4 · **v1.2.2 (Build 5) — published.** Handa na ang dokumentasyon; hiwalay ang pormal na pagtanggap ng barangay.

[Project handover](FLOODWATCH_HANDOVER.md) · [Technical maintenance guide](MAINTENANCE_GUIDE.md) · [Signed v1.2.2 APK](https://github.com/VoidnessRez/FloodWatch-Download/releases/download/v1.2.2/FloodWatch.apk)

**Susunod:** Itala ang mga responsable sa access, backup at suporta. Gamitin ang [turnover record](FLOODWATCH_HANDOVER.md#turnover-record) sa orientation. Hindi kailangang ulitin ang mga naipasang test para lang makumpleto ang dokumentasyon.

### Turnover · mga natapos

- [x] **Priority 1 — Functionality:** Kinumpirma ng may-ari ang Cloudflare email verification, pagpapalit ng password, pagtanggap ng bago at pagtanggi sa luma. Parehong dumating sa Gmail ang invitations mula sa Cloudflare at x10Hosting.
- [x] **Priority 2 — UI:** Naipatupad ang anim na bilingual na antas ng baha. Hiwalay ang obserbasyon ng residente at ang opsyonal na AI estimate sa cm.
- [x] **Priority 3 — Optional:** Ipinagpaliban ang mga karagdagang feature. Hindi kailangan ng bagong development cycle para sa turnover.
- [x] **Priority 4 — Release:** Signed v1.2.2 installed over v1.2.1. Tugma ang buong APK mula sa [kasalukuyang QR](https://github.com/VoidnessRez/FloodWatch-Download/releases/latest/download/FloodWatch.apk) sa na-install na file. Nasa gurs ang Android changes at dalawang Edge Functions. Na-update ang tatlong dokumento.
- [x] Nakatalang v1.2.2 QA: 87 unit tests, 7 Android checks at 7 offline verification-page checks. Tingnan ang progress log para sa saklaw ng bawat run. Huwag ipamahagi ang v1.2 (Build 3) dahil sa photo-analysis crash.

### Para sa pagpirma at turnover

- [x] **Privacy:** Private na ang production flood-reports at profile-images. Na-verify ang settings at policies sa Storage API at database.
- [x] **Targeted photo verification — PASSED:** Sa physical phone na may v1.2.2 (Build 5), lumabas ang sariling profile picture, annotated photo sa My Reports at larawan ng verified report ng ibang account sa Alerts. Nakita rin ng Official ang report thumbnail sa Cloudflare.
- [ ] **Access at recovery:** Italaga ang Main Admin, maintenance contact at backup owner. Itala ang recovery procedure, iskedyul ng backup, retention at rollback owner. Huwag ilagay ang password o signing key sa dokumento.
- [ ] **Orientation:** Ipakita ang QR, download website, pagreport, pag-review at tamang paggamit ng alerts. Itala ang natanggap na access, mga limitasyon, petsa at pagpirma ng beneficiary.

### Naunang ebidensiya at mga limitasyon

Ang mga hindi naka-check sa ibaba ay mga tiyak na puwang sa ebidensiya o follow-up kapag may pagbabago o insidente. Hindi ito panibagong full testing plan. Ang resulta ng dating bersyon o emulator ay hindi awtomatikong resulta ng signed v1.2.2.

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

### 1.2.1 photo crash fix
- [x] Two physical v1.2 crash records show a native JNI null-class abort in ONNX Runtime OrtSession.run during wheel analysis. The signed v1.2 DEX lacked expected class names. Added the ONNX Runtime R8 keep rule. Version 1.2.1 contains the expected TensorInfo, OnnxJavaType and result types.
- [x] Offline unsigned release build, 85/85 JVM tests and release lint passed. Separate minified x86_64 harness with the app ML code and models completed three demo images without an abort. No wheel found in these three samples; not a measurement or submission test.
- [x] Signed 1.2.1 installed with the same signer. Owner reported no crash on the phone photo retest.
- [ ] Verify capture and gallery separately, draft restore and a positive wheel example. Verify report lifecycle in isolated staging. No production operations.

- [x] Signed APK on physical phone: after owner saved the release certificate entry, Maps SDK started without the previous authorization failure in fresh logs. 24/25 sampled map regions had detailed imagery, not a blank base map.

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

- [x] Gumagana ang [download website](https://floodwatch-download.pages.dev/) na may gabay sa pag-install at ang [direktang QR link](https://github.com/VoidnessRez/FloodWatch-Download/releases/latest/download/FloodWatch.apk). Pareho ang target na APK. Na-verify ang checksum ng download mula sa QR.
- [ ] Hindi pa naitala ang pag-install mula sa browser gamit ang phone camera scan. Iba ito sa nakumpletong in-place update.

### 2026-12-29 18:29 PHT — Physical signed APK, no test submissions
- [x] Installed APK matched the verified 1.2 release hash. On the existing session, Home, My Reports, Alerts, Profile and Report opened. Pending, Verified and All filters selected and loaded. Home restored after checks.
- [x] Home and Report maps showed detail. Zoom in/out, pan, GPS recenter and numeric elevation observed. Weather values displayed; Temperature, Clouds and Rain controls activated. Cloud and rain data accuracy not verified.
- [x] All six depth selections worked one at a time. Camera opened with preview and capture control enabled. Closed without a photo and returned to Home. No test draft or report created.
- [x] No fatal exception or Maps authorization failure in the sampled app logs. One graphics snapshot: 32 janky frames out of 2,188; not a sustained performance test. Separate offline JVM regression: 85/85.
- [ ] Capture, framing after shutter and device AI inference skipped at owner request. No login/logout, settings changes, real uploads, withdrawals, admin mutations or live notifications performed. Production backend configured; previous emulator tests do not replace physical staging tests.

### Earlier evidence · v1.2.1 and staging

- [x] Source branch: `gurs`. The v1.2.1 fix supersedes the v1.2 baseline at `0ba1334`. Use Git LFS for the wheel model. Restore approved local configuration separately.
- [x] 85/85 debug JVM tests passed and the instrumentation package built. Release lint reported no issues after ten fixes and one documented LiteRT version exception. Version 1.4.2 retains 32-bit x86 JNI support absent in 2.5.0.
- [x] Signed APK 1.2.1 (4) passed signature v2 and ZIP integrity checks. All three AI assets matched source. See [release identity](FLOODWATCH_HANDOVER.md#release-identity).
- [x] Private storage in Docker: Android report upload, local admin image preview and verification, other resident viewing only the verified original. Public reads blocked. Admin mock suite 115/115.
- [x] Profile replacement, logout, cross-account denial and owner restoration passed with synthetic images. A 300-second URL expired; a fresh load succeeded. This is renewal on load, not a background timer.
- [x] Earlier read-only comparison matched 29 migration versions. This is not proof of current production state or approval to change bucket visibility.

### Device and service evidence · remaining details

Retest these on the appropriate authorized environment. Preserve the distinction between the QA variant and the signed release.

- [x] Cloudflare email verification ng bagong resident account — user confirmed sa signed 1.2.2.
- [ ] Kumpirmahin ang eksaktong destination ng mobile confirmation deep link.
- [ ] Advanced session restore at role restrictions (login at logout passed sa Test 1)
- [ ] Remember Me on/off pagkatapos ng restart; pagkatapos ng logout at paglipat ng account A → B, walang reports o notification history ni A sa private views ni B
- [x] Password change, login gamit ang bagong password at pagtanggi sa dating password — user confirmed sa signed 1.2.2.
- [ ] Kumpirmahin ang eksaktong reset deep link sa physical device.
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

### Reference for future changes and recovery

- [ ] Verify recovery of the signing key without sharing it. Confirm signer, version, release channel and developer registration. A differently signed debug build cannot receive this APK as an in-place update.
- [ ] Verify clean installation and a supported upgrade separately. Confirm session and data retention. Never discard drafts to resolve a signing conflict.
- [ ] Check Maps configuration for the release certificate and measure two-device verification to visible map marker and Alerts. Use designated test devices only for notifications.
- [ ] Confirm parity of hosted admin files, authentication settings and browser cache. Test a fresh official session, archive, restoration, role changes, token renewal and missing media.
- [ ] Plan full recovery separately: inventory legacy clients, obtain authorization for database and object backups, and rehearse restoration. The production privacy change backed up settings and policies only.
- [ ] Confirm beneficiary acceptance, support contacts and rollback owner. Further production changes or live alerts require separate authorization.

## Progress log

**2026-12-30 · Priority 4 — Resident download website and QR verified:** After the owner deployed the site, the homepage and logo returned HTTP 200. The live HTML matched the prepared page. Its button and the existing direct QR use the same GitHub Latest asset. The button redirected to v1.2.2/FloodWatch.apk (HTTP 200, 316,496,502 bytes). The earlier full QR download matched the signed APK checksum. This closes the earlier 522 and deployment item. Next: show both routes during beneficiary orientation.

**2026-12-30 · Priority 4 — Resident download page (local only):** The public Pages address returned HTTP 522; the dashboard showed no first deployment. Backed up the previous site. Replaced the fixed v1.2.1 link and stale metadata with GitHub latest APK and release-detail links. ZIP integrity passed (index.html and logo.jpg at root). HEAD checks followed both links to v1.2.2, HTTP 200. For future releases, attach FloodWatch.apk and mark the release Latest. No production change. Follow-up completed in the deployment entry above.

**2026-12-30 · Priority 4 — Targeted photo verification PASSED:** After both buckets became private, Android v1.2.2 displayed the custom avatar, owner report with wheel overlay and another resident’s verified photo in Alerts. Aggregate counts confirmed two distinct report owners. A Cloudflare Official saw the verified thumbnail in Brave. Read-only display checks only; no new upload, anonymous denial test or x10Hosting display check. Updated all three turnover documents. Next: assign support and recovery owners and record acceptance.

**2026-12-30 10:41 PHT · Priority 4 — Production Storage Privacy:** Owner approved settings and policy backup only, not database or image copies. Saved before/after metadata locally outside Git. Applied staged report policy, removed broad report reads and report overwrites, kept owner profile rules and file limits. Confirmed both buckets public=false, seven policies and RLS on storage.objects and flood_reports. No live user photo tests. This supersedes older public-bucket status notes. Next: targeted role-based display confirmation; older public-only clients need an update.

**2026-12-30 · Priority 4 — documentation only:** Aligned the checklist, handover and maintenance guide with v1.2.2 (5), the direct APK QR, official email delivery and deployed function versions. Earlier results retained; no tests rerun or production changes. Next: privacy decision, support assignments and beneficiary sign-off.

**2026-12-30 · Priority 4 — turnover review:** Compared the local checklist with handover, maintenance and official-account records. Prioritized remaining acceptance work. No new device tests, production access, publication or push.

**2026-12-30 · Priority 4 — published:** Both QR PNGs decoded to the GitHub latest asset URL, which redirected to v1.2.2/FloodWatch.apk. HTTP 200, 316,496,502 bytes. Full download SHA-256 b708530800336ed3cd98131dfd80cb89d714ecf10a86ced9ff60522796897286 matched the locally verified release APK and prior device install. No physical scan or browser installation in this check.

**2026-12-30 · Priority 4 — pre-publication:** Decoded the existing QR and downloaded its target (HTTP 200). Still v1.2.1, not v1.2.2. Both APKs are 316,496,502 bytes; compare SHA-256, not file size. Local v1.2.2 matches the phone installation. Source backup and public APK publication are separate.

**2026-12-30 · Priority 4:** User confirmed on signed 1.2.2 that Cloudflare verified a new account, password change succeeded, the new password worked and the old one was rejected. Exact app-return routes not separately observed. No publication or production changes by assistant.

**2026-12-30 · Priority 4:** Verified release signature and installed v1.2.2 (5) over v1.2.1 (4) via adb install -r without clearing data. Installed base APK SHA-256 matched local file: b708530800336ed3cd98131dfd80cb89d714ecf10a86ced9ff60522796897286. No launch, live auth test or publication.

**2026-12-30 · Priority 1/4 — v1.2.2 (5):** Resident signup now targets https://floodwatch-admin.pages.dev/email-verified.html. Forgot Password and Profile share the existing com.example.floodwatch://reset-password constant. Pre-edit files backed up locally. Isolated debug build: 87/87 unit tests, 7/7 offline landing page checks and 7/7 Android 14 emulator checks including signup, callback handling, session and entry regression, SDK login, Forgot Password and recovery UI. First harness stalled before signup; removing redundant pre-test session setup allowed two successful flows. Disposable GoTrue + Postgres + SMTP catcher rejected unconfirmed login and old password, accepted the new one. Redirect destination checked without following public URLs; landing page and Android handoff tested separately, not a live browser-to-app round trip. No live email, production settings, signing, push or publication. Profile reset button not separately exercised.

**2026-12-30 · Priority 4 — stopped at user request.** Isolated debug v1.2.1 (4), not the public signed APK. 85 JVM tests passed. All 40 selected offline checks passed on APIs 26, 27, 28, 29, 30, 31, 32, 34 and 36 after reruns (26/34 offline Home initially skipped; 36 first instrumentation startup ANR before tests). Includes UI, local sessions, drafts, offline retry and bundled AI fixtures. Package-name example excluded for QA ID. Separate virtual camera capture passed on 27/28/36, timed out on 29/30/31 (cause unknown), interrupted on 32. Synthetic GPS passed on 27–31 and 36. API 33 interrupted, 35/37 not run. No live login, map tiles, report writes, realtime, push or full signed acceptance verified. Temporary QA builds, images and AVDs cleaned; logs retained locally.

**2026-12-30 · Priority 4:** Gradle and signed APK v1.2.1 (4) both specify minimum API 26; APK includes ARMv7, ARM64, x86 and x86_64 native libraries. Static check only; full Android 8.0/8.1 functionality unverified.

**2026-12-30 · Priority 4:** Resident distribution simplified to GitHub releases/latest/download/FloodWatch.apk. HTTP 200, full SHA-256 matched signed 1.2.1 (4). Both PNGs decoded correctly. Keep the same asset name for future latest releases. No deployment or phone test.

**2026-12-30 · Priority 4:** Public GitHub link in Download-Site.zip returned HTTP 200, 316496502 bytes; full download SHA-256 matched signed v1.2.1 (4) and page checksum. Draft QR decoded locally to https://floodwatch-download.pages.dev/ (proposed only). No Pages deployment or live app testing performed.

**2026-12-30 · Priority 4:** User screenshot shows public FloodWatch-Download repo with no releases. Updated local page and verified ZIP for VoidnessRez, tag v1.2.1 and FloodWatch.apk. Next: prepare release draft; public download, deployment and QR scan remain untested.

**2026-12-30 · Priority 4:** Local apksigner verification passed; version 1.2.1 (4), min SDK 26 and APK hash match release record. ZIP integrity passed (index.html and logo.jpg only). Proposed hostname and GitHub release link not confirmed. No upload or deployment; scan, download and installation through this path untested.

**2026-12-29 18:50 PHT · Priority 1/4:** Release notes aligned with the ONNX fix and successful phone retest. Admin source unchanged. Confirm wheel overlay and eligible depth measurements before acceptance. No hosted deployment.

**2026-12-29 18:48 PHT · Priority 1/4:** Owner confirmed the photo crash did not recur on 1.2.1. No FloodWatch crash since update in available logs and no matching AI failures in the current app log sample. This does not verify the measurement or submission.

**2026-12-29 18:47 PHT · Priority 1/4:** USB package and SHA-256 checks matched the signed 1.2.1 release. Actual capture and gallery regression still pending.

**2026-12-29 18:43 PHT · Priority 1/4:** Signed 1.2.1 (4) verified with same release signer and expected ONNX class descriptors. APK SHA-256: 7560cab9d35eb8448078b3f8f760caacf0cdc74548d7b7712d2fbd24a895660d. Phone update and camera retest pending.

**2026-12-29 18:38 PHT · Priority 1/4:** Confirmed v1.2 native photo crash and prepared unsigned 1.2.1. Phone remains on 1.2; no report changes. Signing and physical retest pending.

**2026-12-29 18:29 PHT · Priority 4:** Signed phone checks passed for maps, weather controls, GPS recenter, navigation, filters, six depth options and camera preview. No capture by request. Physical staging write tests pending.

**2026-12-29 18:21 PHT · Priority 1/4:** Physical APK hash matched the signed candidate. Home Map nonblank on validated Wi-Fi after owner configuration change. No screenshot or location saved. Load speed and map interactions not measured. No app or backend changes.

**2026-12-29 18:06 PHT · Priority 1/4:** Physical signed APK Maps authorization failure confirmed by filtered diagnostics. No key value or device ID recorded. No app, backend or Cloud configuration change. Retest pending.

| Date | Completed work and limits |
|---|---|
| 2026-12-19 to 2026-12-26 | Earlier authentication, UI, dashboard, alerts, image access, packaging and stability checks established the baseline. Device and hosted checks remained separate. |
| 2026-12-27 | Isolated private-bucket rehearsal, observed-depth workflow and wheel confidence review. No production switch. |
| 2026-12-28 | Independent photo review, dataset cleanup, model experiments and isolated end-to-end QA. No new accuracy guarantee. |
| 2026-12-29 | Single-wheel refinement, realtime refresh, camera framing and private-media retest. Emulator timings cover app data, not map rendering on a real phone. |
| 2026-12-29 | Release source backed up, Android 1.2 signed and verified offline. Production remains on hold. |
| 2026-12-29 18:00 PHT | Priority 4: reviewed the three Markdown documents for publication. Removed local-only evidence links and device or backup details. Next: physical release acceptance and recovery checks. |
