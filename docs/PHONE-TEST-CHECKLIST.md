# Phone testing · Stashd Preview 0.4.0-rc.4

Test the [preview APK](https://github.com/abhranilp1998/stasHD/releases/tag/v0.4.0-rc.4-preview), version code 8, on Android 13 and OnePlus/OxygenOS Android 16. Record each phone, OS build, app version and result separately. Mark each check **Pass**, **Fail** or **Blocked** with a reason. Keep evidence from the [permanently signed rc.2](https://github.com/abhranilp1998/stasHD/releases/tag/v0.4.0-rc.2) separate. These are planned checks.

## Setup and first copy

- [ ] Use disposable source files and a separate local destination. Include an empty file, a binary with a known checksum, a file over 250 MB, nested folders, duplicate names and an empty folder. Add a Google Doc for Drive tests.
- [ ] Before updating rc.3 Preview, record History and paused progress. Update without uninstalling. Confirm both Preview and the main app still open. Report any signature conflict without clearing data.
- [ ] Start without Google sign-in. Try **Files** and **Folder** separately. Cancel and retry each picker. Repeat locally offline. Try an installed cloud provider and record whether it offers folders.
- [ ] Compare returned files against originals using SHA-256. Check paths, zero-byte files, duplicate names, skipped documents, empty folders and absence of unfinished files after success. Confirm an all-skipped batch reports no new copies.

## Shares and Drive links

- [ ] Share one file and then several files. Check review appears before any transfer. Start, compare bytes and verify History offers neither repeat nor sync for temporary shares.
- [ ] Interrupt a temporary share and let access expire. Confirm the app asks for a new share and saved copies remain.
- [ ] Paste and share Drive links. Check external opening requires a tap. Try an unrelated URL. Opening a link must never enqueue files by itself.

## Optional direct Drive access

Preview Android OAuth registration and tester eligibility are unverified. Record sign-in, consent and transfer separately. Continue picker checks even if Google access is blocked.

- [ ] Confirm the Android OAuth client matches `com.abhranil.stashd.preview` and its signing SHA-1. Verify the intended personal Google account is an allowed tester.
- [ ] Tap **Google Drive → Continue with Google**. Cancel sign-in and decline separate read-only consent. Check picker access remains available. Retry and verify the correct account and scope.
- [ ] On Home, open **Browse My Drive** without a link and confirm the correct account’s files appear. Separately open an authorized folder link. Test nested browsing, mixed selection, overlapping shortcuts and whole-folder download. Compare final files independently.
- [ ] Revoke the grant in [Google account connections](https://myaccount.google.com/connections) and test reauthorization. Sign out or switch accounts. Verify recent listings disappear, history remains and Drive work requires valid access.

## Manual sync

Repeat these checks with an Android picker folder and an authorized Drive folder.

- [ ] Finish the initial copy. Open **History → Sync to device**, cancel and check no batch started.
- [ ] Add a nested file, edit one file without changing its size, leave another unchanged and remove one from the source. Choose **Sync to device → Sync now**. Compare the new file and numbered revision with their sources. Verify all earlier copies remain intact.
- [ ] Repeat without edits. Check identical versions are skipped. Edit a local file and verify Drive stays unchanged. Confirm no scheduled or reverse sync runs.
- [ ] Remove the original History entry while a later picker sync remains. Recheck access, then test a revoked source permission. Record cloud rereads and network use.

## Recovery and usability

- [ ] Exercise Pause and immediate Resume, Cancel after a completed file, and a same-key update while paused. Check retained bytes, completed files, unfinished cleanup and final hashes.
- [ ] Test Wi-Fi loss, reconnect, metered networks, screen lock, app switching, swipe-away, system Stop, force-stop and reboot. Check an explicit user stop requires manual recovery. Record battery restrictions before changing settings.
- [ ] Deny notifications and check in-app controls. Then allow notifications and test their actions, including opening an older batch. Test individual retry, retry all, repeat and removal in History.
- [ ] Revoke destination access. Restore the original folder, then separately try another folder. Test low space and cleanup recovery. For multi-GB files and deep trees record throughput, stalls and storage use.
- [ ] Test 200% text, landscape, TalkBack focus, progress announcements, guide replay and reduced motion. Verify controls stay reachable and legible.

Report reproduction steps, expected and observed results, network conditions and whether files survived. Use **Help → Export diagnostic summary** if useful. Remove private file names, links, account information and credentials before sharing evidence.
