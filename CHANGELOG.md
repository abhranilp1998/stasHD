# Changelog

## 0.4.0-rc.4

- Accept up to 100 files from the Android Share menu in Stashd Preview. Review the files and destination before starting. Shared file addresses stay in memory and must be shared again after access expires.
- Offer **Google Drive** in explicitly configured previews. Eligible testers can browse **My Drive** or open a Drive folder link after sign-in and separate read-only consent. Preview needs its own Android OAuth client for the preview package and certificate. Supported links can also open in Drive or a browser.
- Add **History → Sync to device → Sync now** for finished picker and Drive downloads. A single pass compares contents, adds new files and keeps changed versions as numbered copies. Existing copies stay in place. Temporary shares are excluded.
- Check the saved temporary file against the source before renaming. For sources without a supplied checksum, resume rereads the source prefix and appends the remaining bytes. A corrupt partial triggers a fresh copy.
- Keep the preview package and signer, increase version code to 8, and verify the seven assets against the exact commit and passing Android checks.

## 0.4.0-rc.3

- Add Stashd Preview, an independent Android package signed with a debug certificate. It copies selected files and directory trees through Android document providers, including offline local copies.
- Use the same queue, integrity checks and History for picker and Drive sources. Release source-only grants after the last History record is removed.
- Read Drive responses off the UI thread and handle rejected tokens, incomplete lists, destination changes, storage errors and interrupted transfers.
- Restore the intended download after sign-in or a notification. Keep selection controls reachable at large font sizes and reopen saved files from History.
- Increase version code to 7. The release build still requires its original key and Google configuration.

## 0.4.0-rc.2

- Preserve saved partial-byte counts when Pause or a network failure interrupts remote metadata refresh before the downloader reports its offset.
- Explain when an all-skipped batch saved no new files, show successful zero-byte batches at 100%, and handle Help links safely when no browser is available.
- Add the beginner handbook and a separate, unfilled acceptance checklist for Android 16 and Android 13. Include both in release assets and the checksum manifest.
- Increase versionCode to 6 for same-key updates from rc.1. Public OAuth and physical-phone acceptance remain separate gates.

## 0.4.0-rc.1

- Serialize transfer controls and activate retries atomically; refresh changed remote metadata and maintain independent retry budgets.
- Preserve an acknowledged Pause/Cancel against late expansion, retry, failure and completion callbacks; a completed batch cannot be paused or cancelled afterward.
- Migrate to Room v7, move browser drafts out of saved instance state and retain failed-cleanup metadata.
- Recover scheduling/storage failures; stabilize provider-resolved folder names; correct notification destinations, retained bytes and result accounting.
- Add contextual first-download guidance, a replayable guide, permission/privacy help, responsive large-text layouts and system-scaled Compose motion.
- Open saved files/folders, repeat completed batches, report network waits and export a redacted diagnostic summary.
- Freeze release source, allowlist published assets, archive R8 mappings and add minified/device UI CI checks.
- Keep public launch gated on owner OAuth/domain verification and physical-phone acceptance.


Earlier milestones use IST (UTC+5:30). From M3, `versionName` matches the milestone (`0.3.0-m3`, versionCode 3). See [release acceptance](docs/DEPLOY.md) for the latest device and Google checks.

## [0.3.1-rc.1] – 2026-11-16

### Download and recovery fixes
- Interrupt stalled HTTP body reads when pausing or cancelling, and wait for readers before file cleanup.
- Persist file-verification information before final rename; recover a completed rename without making a duplicate.
- Keep distinct Drive folders separate when names are identical, differ by case, or sanitize identically. Persist parent IDs for new selections.
- Recheck actual partial-file bytes with the platform MessageDigest. Old saved MD5 states cannot hide changed prefixes; the legacy implementation remains only in test fixtures.
- Reconcile orphaned active downloads after process death and expose consent and destination repair in Downloads. Honor Android’s user-stop exit record even when a scheduled job survives, before either scheduler resumes copying.
- Route History retry, Download again and notification actions to the intended batch. Failed preparation can be started again.
- Migrate schema v5→v6 without losing queues/history; installed v4→v6 upgrade and resumed file contents were checked on Android 13.

### Release delivery
- Permanent local signing key, public certificate, signed APK verification, SHA-256 manifests, 16 KB ZIP/ELF checks and repeatable release scripts.
- Separate signed Stashd Demo package; real builds fail when OAuth/signing configuration is missing.
- GitHub CI for unit tests, lint, debug build and native page alignment. Signing keys remain outside Git and CI.
- Correct dark-screen text/system-bar contrast, replace fabricated welcome progress with instructions, and hide the notification design preview in release builds.
- 177 tests and zero lint issues at the recorded local verification. Real Google/physical-phone acceptance remains separate; see docs/DEPLOY.md.

## [0.3.0-m3] – 2026-11-16 (M3 code: hardening without Cloud credentials)
Commits `3496eb2` … `34e732b`. Not run on a phone yet (no emulator on the build box); see [docs/DEPLOY.md](docs/DEPLOY.md).

### Added
- **Deploy-readiness audit** (`3496eb2`): [docs/DEPLOY.md](docs/DEPLOY.md), the 2026 rules (developer verification, targetSdk, UIDT/FGS, OAuth Testing limits, signing, R8, 16 KB pages) checked against the code, with blockers and nice-to-haves.
- **Real Room migrations** (`d194e1c`): schema v5 with `Migration(4, 5)`; the destructive fallback is limited to pre-M2 v1–v3. `MigrationTest` builds a v4 DB with a paused batch, migrates it and checks that nothing was lost.
- **Faster resume** (`f052fed`): a pure-Kotlin `ResumableMd5` whose midstate is saved every 8 MB in `file_task.md5State`. A resume hashes only the bytes after the checkpoint; a missing or bad checkpoint falls back to hashing the whole partial. The final md5 check against Drive is unchanged.
- **Browser hardening** (`82e61ec`):
  - The path and selection survive process death (JSON in `SavedStateHandle`).
  - 429/5xx listings retry up to 3 times with the downloader's backoff (Retry-After honoured), showing "Drive is busy. Trying again…".
  - Pull to refresh keeps the current list on screen and says so if the refresh fails.
  - A shortcut and its target (or two shortcuts to one item) can't both be picked; a note says which pick already covers it.
- **Sign out / switch account** (`529edf3`): an account menu on Home. Signing out pauses the active download (`AUTH`, resumable), revokes the cached token, clears Credential Manager state, and forgets the email, cached listings and recent folders. Switching opens the account picker right away.
- **History** (`39c4c8c`): a Room-backed list of batches grouped by day, with counts, failed and skipped files with plain-language reasons, "Retry N failed", a per-file retry, "Download again" for cancelled/failed batches (a new batch with skip-existing on), and "Remove".
- **Release build** (`097e4a1`): signing config read from `stashd.release.*` in `~/.gradle/gradle.properties` (`TODO(release-signing)`; no keystore in the repo; unsigned without them). Resource shrinking is on. R8 rules cover Credential Manager, Google ID and serializers. `assembleRelease` passes, and signing was checked with a throwaway key that wasn't kept.

### Changed
- **The notification's Resume opens the app** (`456d754`), which then resumes. Android 14+ only allows a UIDT job to be scheduled while the app is visible.
- Version 0.3.0-m3, versionCode 3 (`34e732b`).
- 154 unit tests (134 at M2).

## [0.3.0-m2] – 2026-11-14 (dependable downloading)
Commits `b99194c` … `90dc6e3`.

### Added
- **Cloud setup markers** (`b99194c`): every credential touchpoint is tagged `TODO(cloud-setup)`, with a greppable list in SETUP.md. Demo mode keeps working without credentials.
- **Media download** (`7a4cd3d`):
  - `files.get?alt=media` with Range and `Accept-Encoding: identity`; the 206 / `Content-Range` reply is validated.
  - A 200 to a Range request means a restart; 416 and Drive's `cannotDownloadFile`, `cannotDownloadAbusiveFile`, `downloadQuotaExceeded` and `fileNotDownloadable` get their own errors.
  - New `fileMetadata`.
  - `FakeDriveRepository` now serves real throttled bytes and includes a Google Doc and a shortcut.
- **Resumable `FileDownloader` and destinations** (`5914699`):
  - `.stashdpart` temp + rename, Range resume, remote-change restart, size + md5 verification.
  - Free-space pre-check, ENOSPC → storage full, revoked SAF access detected.
  - `NameSanitizer` (illegal characters, 200-byte cap, "(2)" collisions); `SafDestination` built on DocumentFile.
- **Selection expansion** (`5ef13c3`): recursive, keeps relative paths (or flattens), dedups by target id (selected folder, shortcuts, multi-parent), cycle-safe, Docs and download-disabled files skipped with a reason.
- **Room v4** (`f0c0356`): `download_batch`, `download_item` and `file_task` with resume offsets and failure reasons; one active batch enforced in a transaction.
- **Batch runner and controller** (`72f7db7`):
  - Bounded retries with jittered exponential backoff and Retry-After.
  - Network loss hands the batch back to the scheduler.
  - One restart on checksum mismatch.
  - Terminal per-file errors with saved reasons; batch pauses for storage full, folder access lost, and auth/consent.
  - Pause/resume/cancel (cancel deletes partials, keeps finished files) and "retry failed files".
- **Schedulers** (`a82e1fb`):
  - A UIDT `DownloadJobService` on Android 14+ (`RUN_USER_INITIATED_JOBS`), with a WorkManager dataSync fallback; both share `DownloadExecution`.
  - Progress, paused and finished notifications, with Pause/Resume/Cancel actions.
- **UI wiring** (`90dc6e3`):
  - "Start download" and "Download this folder" create a batch, and the app asks for notification permission on 13+.
  - The Downloads screen shows the Room batch with live speed and ETA, Pause/Resume/Cancel/Retry, and the failed files.
  - SETUP.md now covers download behaviour and the phone checklist.

### Removed
- The M0 demo download worker (demo mode now downloads real generated bytes through the real pipeline).

### Changed
- `FileTreeDestination` moved to test sources. WorkManager's JobScheduler id range is set to 1000–5000 so it can't collide with the UIDT job ids (7000–7999).

### Tests
- 134 unit tests (75 at M1b).

## [0.2.1-m1b] – 2026-11-14 (M1a defect fixes)
- **Auth** (`d6be0ca`): the cached Drive token is keyed by account and dropped on account change.
- **Drive** (`1a6dbdd`): shortcuts keep their own identity; the target is stored separately.
- **Browser** (`922add2`): explicit incomplete listings (page cap, `incompleteSearch`) with Continue/Retry, never cached as complete.
- **Home** (`4d80916`): superseded link validation is cancelled and late responses are ignored.
- **Browser** (`be9af17`): "Download this folder" for the linked root and the open folder, in the same selection model.
- **Docs** (`59bca4e`): SETUP.md for M1b.
- DB schema v3 (shortcut target columns).

## [0.2.0-m1a] – 2026-11-14 (auth and browsing)
- **Cache** (`4dbc730`): Drive nodes keyed by file id, with a parent→child edge table (fixes the M0 "parent root loses nested folder" bug). DB v2.
- **Net** (`66b972d`): `Authorization`, cookies and resource keys redacted from HTTP logging.
- **Drive** (`4ce322e`): OkHttp `DriveRepository`: files.get, paginated files.list, resource keys.
- **Auth** (`ee83839`): sign-in, then the AuthorizationClient `drive.readonly` consent flow.
- **Links** (`5d35217`): URL-decoded `resourcekey`, empty keys ignored; parser tests.
- **Browser** (`495b7a5`): real folder navigation with resource keys end to end.
- **Docs** (`04e7275`): SETUP.md for M1a (demo mode, `stashd.fakeDrive` flag, live test checklist).

## [0.1.0-m0] – 2026-11-13 (scaffold)
- `a85519e`: project scaffold with Compose Material 3, Hilt, Room, WorkManager, the theme, 7 placeholder screens from the mockups, a demo foreground download worker, and SETUP.md.
