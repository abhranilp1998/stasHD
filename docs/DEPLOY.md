# Release acceptance

## 0.4.0-rc.4 preview · 25 December 2026

Version code 8 keeps the separate rc.3 preview identity. An earlier rc.4 rehearsal covered the Android picker, sharing and copy verification. At that point 247 local tests passed and both debug and preview lint reported zero issues. Packaging verified the pinned preview signer, 16 KB APK and native alignment and seven files. The configured OAuth and manual sync rehearsal passed 258 tests and both lint variants, including mocked My Drive, consent and account-change cases. Final packaging repeats those checks after CI.

On an API 37 emulator with 16 KB pages, rc.3 copied an empty file, 27 bytes of text and an 8 MiB nested binary. The first rc.4 build installed over it. History retained the completed batch and the destination was available. Selecting the text and empty files together in Android Files and sharing to Stashd opened a review. Neither shared copy appeared before Start. Both completed and their SHA-256 values matched the originals. Only the picker batch offered a repeat. This exercise used the local provider and the pre-release APK. It does not establish Google account access.

### Google account and device evidence

| Build | Observed | Still to verify |
|---|---|---|
| Permanently signed rc.2 on a physical Samsung | The owner confirmed Google sign-in. The **Open a Drive folder** screen was visible. | Read-only Drive consent, an API response, folder contents and downloaded bytes. |
| rc.4 Preview | The optional **Google Drive** configuration uses the same public Web client as rc.2 and a different Android package and signer. | [Preview Android client registration](RELEASING.md#optional-google-drive-access-for-preview-testers), tester eligibility, sign-in, consent, **My Drive**, shared folder links and file transfers. |

Check each package separately. In Preview, confirm that declining Google access still leaves the Android picker available. Use a controlled Drive folder to compare downloaded paths, file contents and exclusions.

### Manual sync acceptance

On the API 37 emulator, History offered sync for the durable picker batch only. After a cancellation check, a single pass saved a new nested text file and a numbered revision of the 27-byte file, skipped the unchanged 8 MiB file and retained the empty file removed from the source. SHA-256 checks confirmed the new content and both 27-byte versions. An unchanged repeat saved zero files, skipped three and preserved all five destination files.

Test **History → Sync to device → Sync now** separately for a finished picker download and a finished Drive download. Add one source file, edit another without changing its size and remove a third. Verify one new file, a numbered copy of the edit and preservation of the old copies. Repeat without changes and check that no extra copies appear. Confirm that temporary shares offer no sync action. Record the package, device, provider and outcome for each run.

## 0.4.0-rc.3 preview · 25 December 2026

- Version code 7, package `com.abhranil.stashd.preview`, debug certificate, minified and non-debuggable. The existing signed Stashd installation is separate.
- JDK 17 on macOS passed all 229 JVM/Robolectric tests. Both debug and preview lint reports show zero issues. Built the preview and the debug instrumentation APK.
- An isolated API 37 emulator with 16 KB pages ran the preview alongside the public rc.2 app. Android's picker supplied a folder with an empty file, a 22-byte text file and a nested 16 MiB binary. With notifications denied the preview completed 3/3. Pulling the result back and comparing directories found all 16,777,238 bytes identical, with matching paths and no partial files. An in-place preview reinstall preserved History. Download again skipped the three existing matches without duplicating files.
- The public rc.2 release matched all six checksums, its expected source commit and the pinned permanent certificate. On the clean emulator, Continue with Google reached Google Play services account setup. Cancelling returned to Welcome.
- Live Google Drive authorization, cloud-provider behavior and physical-device acceptance remain unverified. The preview is for testing Android picker transfers. It does not replace the signed Drive APK. See the [plan](IMPLEMENTATION.md) and [phone checklist](PHONE-TEST-CHECKLIST.md).

## Previous releases

Candidate: **0.3.1-rc.1**, versionCode 4. Evidence recorded on 16 November 2026. This checklist separates completed checks from work that needs the owner's Google account or physical phone.

## Completed locally

| Check | Evidence |
|---|---|
| Unit/regression tests | 177 tests passed on Windows/JDK 17. Covers stalled socket cancellation, rename-before-DB recovery, distinct folder allocation, changed partial bytes, consent recovery, destination repair and exact-batch routing. |
| Android lint | Zero issues. |
| Debug APK | Built and installed on Android 13. |
| Real upgrade | Installed the candidate over an older schema-v4 APK without uninstalling. Schema became v6; the paused batch, 12 tasks, saved selection and 90,112 partial bytes matched the pre-update snapshot exactly. |
| Resume after upgrade | Completed all 12 files, 43,800,000 bytes. Independently compared every downloaded byte with the deterministic sample generator; paths and sizes matched and no `.stashdpart` files remained. |
| History | The completed batch and its actual counts were visible in the running app. |
| Permanent key | Created outside Git; password protected locally with Windows DPAPI. Public certificate is in `release-certificate.pem`. |
| Signed demo APK | R8/resource shrinking, one signer matching the pinned certificate, expected demo package, SHA-256 manifest and ZIP alignment verified. |
| Signed UIDT runtime | Installed the minified signed demo on an API 37 emulator with 16 KB pages. A user stop left a recoverable pause; the retained job was cancelled and explicit Resume continued the batch. |
| Real-Drive package | Built with the supplied Web client ID, signed by the permanent key, installed and launched on API 37. Welcome displays Continue with Google; live sign-in remains untested. |
| UIDT interruptions | On the signed demo, Stop at 7.14 MB produced a system pause and removed the retained job. Explicit Resume continued, screen-off progress advanced to 22.53 MB, Wi-Fi loss requeued at 23.65 MB, and restoring Wi-Fi completed 12/12 files. All 43,800,000 bytes matched the expected sample and no partials remained. |
| Native page alignment | All four arm64/x86_64 native libraries have 16 KB-aligned ELF LOAD segments. |

The Android 13 upgrade test used a read-only clone of the existing AVD. Its low-storage reserve threshold was reduced inside the disposable clone to allow installation; the original AVD was not modified.

## Pending before regular real-Drive use

- [ ] Install the signed APK on the owner's physical phone and sign in using an allowed test account.
- [ ] Complete a small real-Drive nested folder download and check its files.
- [ ] Check Pause/Resume, screen lock, network loss, notification actions and app/process stop on that phone.
- [ ] Regrant a destination after access is lost; check consent renewal when Google asks for it.
- [ ] Confirm a same-key update preserves the phone's history and queue.

Do not mark these complete based on unit tests, design screenshots, or a successful APK build. Record the actual Android version and result when they are exercised.

## Runtime behavior and platform rules

- **Task Manager Stop is not a pause callback.** Android says it kills the process without calling `onStopJob()` and prevents automatic rescheduling. Stashd reconciles an orphaned active batch when reopened and exposes explicit Resume. [Android UIDT documentation](https://developer.android.com/develop/background-work/background-tasks/uidt).
- **Consent renewal needs UI.** Auth/consent failures pause the batch. Resume requests the necessary consent from the resumed Downloads screen before scheduling work. OAuth Testing restrictions and personal-use exceptions are described by [Google's app-state documentation](https://developers.google.com/identity/protocols/oauth2/production-readiness/overview) and [verification exceptions](https://support.google.com/cloud/answer/13464323).
- **A key is permanent release infrastructure.** Register the release certificate's SHA-1 in the Android OAuth client and use the same key for later APK updates. [Android signing documentation](https://developer.android.com/studio/publish/app-signing).
- **Sideload rules vary by region and install path.** Use current guidance for limited distribution, advanced sideloading and ADB. Do not assume all non-Play installs are exempt. [Android developer verification](https://developer.android.com/developer-verification/guides).

Target SDK remains 35 and compile SDK 36. This project is not being submitted to Play; a Play deadline is not an acceptance test for this sideloaded APK. OEM battery management, removable storage and prolonged background transfers still need physical-device evidence.

## Publishing

See [RELEASING.md](RELEASING.md). Publish the signed APK, SHA256SUMS.txt, public certificate and build-info.json from the reviewed source commit. Keep candidates as prereleases until real-use acceptance is complete. Demo releases must retain their separate package and sample-data label.

## 0.4.0-rc.1 engineering verification — rechecked 2026-12-16

- 187 unit/Robolectric tests passed. Five additional regressions cover completion versus Pause/Cancel, expansion versus Pause/Cancel and commands arriving after completion. Room v4-through-v7 migration retains queued/history data and initializes independent retry counters.
- Lint reports no issues after the resource, dependency-catalog and KTX cleanup.
- Both instrumented first-use tests passed on Android 13 on 14 December at 200% text size with animator duration scale zero: permission-guide navigation/replay and selection/destination controls remained reachable. The assertions explicitly wait for asynchronous folder resolution.
- The hosted emulator startup timed out before UI assertions. CI now uses a pinned emulator-runner action with explicit KVM setup and current SwiftShader options; the device-check script retains logs and device properties before teardown. A successful hosted check is still required before uploading a release.
- The API 37 Espresso run failed in the test framework's removed InputManager.getInstance API, before app assertions; it is not recorded as a pass. CI uses API 35. The Android 13 disposable session's low-storage reserve was reduced and caches trimmed for installation; no physical phone or saved AVD was changed.
- The real-Drive minified candidate built and passed signature/pinned-certificate, package, checksum, ZIP and 16 KB native alignment checks. Release assets include R8 mapping. Rebuild from the final committed source before uploading; no dirty build should be promoted.
- Current running-app screenshots are in [production captures](screenshots/production/). These show sample-data UI, not live Google authentication or hardware animation performance.

Public OAuth verification, domain/contact details, signing backup confirmation and physical-phone acceptance remain owner gates. Follow [PUBLIC-LAUNCH.md](PUBLIC-LAUNCH.md); do not promote this candidate to an unrestricted stable release based on these checks.


## rc.1 final evidence and rc.2 review

Hosted [rc.1 checks](https://github.com/abhranilp1998/stasHD/actions/runs/49858284753) ultimately passed: 187 unit tests, lint and both API 35 first-use UI tests. The signed API 37 / 16 KB sample completed 24 files / 87,600,000 byte-exact bytes after Pause/Resume and repeated low-memory process kills. Google background services were temporarily disabled in that disposable 2 GB guest to finish the offline sample. This is not physical-phone or live Google evidence.

rc.2 adds a metadata-refresh cancellation regression, accurate all-skipped completion text, safe Help links, version code 6 and downloadable guides. Release scripts require successful CI for the exact committed source and include the handbook/checklist in the asset hashes. Use [PHONE-TEST-CHECKLIST.md](PHONE-TEST-CHECKLIST.md) for the remaining hardware and Google checks; leave untested cases unmarked.
