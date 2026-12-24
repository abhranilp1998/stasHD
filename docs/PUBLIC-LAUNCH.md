# Public launch: owner actions and acceptance gates

Keep **0.4.0-rc.4-preview** a prerelease while these checks remain open. The owner confirmed Google sign-in on a physical Samsung running permanently signed rc.2. The **Open a Drive folder** screen was visible. Drive API access and Preview sign-in remain unverified.

## Enable optional Google Drive in Preview

1. In [Stashd’s Google Auth Platform clients](https://console.cloud.google.com/auth/clients?project=stashd-514916), check for a separate Android OAuth client for `com.abhranil.stashd.preview` and SHA-1 `B2:88:BF:19:45:53:B5:DF:D0:A4:9A:77:0B:48:21:2C:38:0C:0B:AB`. Create that client if missing. Keep the existing permanent package registration.
2. Confirm the Drive API is enabled and the test account is eligible under Audience. In Testing, add each approved tester. Check the read-only Drive scope under Data Access. Follow the [preview build configuration](RELEASING.md#optional-google-drive-access-for-preview-testers) to reuse the signed rc.2 Web client.
3. On a phone with Google Play services, try **Google Drive → Continue with Google**. Record sign-in and Drive consent separately. Check **My Drive**, a shared folder link and a verified file transfer. The Android picker and sharing remain available without Google sign-in.

## What the owner must do

1. Choose a public support email and a domain you control. Supply them for the homepage and privacy policy. Review PRIVACY-DRAFT.md; do not publish its contact placeholders.
2. Open the [Stashd project](https://console.cloud.google.com/auth/overview?project=stashd-514916) using the personal Stashd account. Check Branding, Audience, Data Access and Verification Center. Verify domain ownership, publish consistent branding, and request restricted-scope review for `drive.readonly` before unrestricted public use.
3. Record the live Google sign-in/consent and a real folder download for Google's demonstration video. The app downloads accessible files to the device, makes no Drive writes and has no developer-run data server. Explain why arbitrary nested shared-folder browsing requires drive.readonly rather than drive.file. Google decides the verification outcome and whether an assessment is applicable.
4. Check Android Developer Console's developer-verification/package-registration requirements for the public distribution regions. Complete identity steps in Google's own console. Register the permanent release identity; do not create a replacement signing key.
5. Back up C:\Users\Abhranil\.stashd\signing\stashd-release.p12 separately from the project, and save its password in a password manager. Run scripts/Copy-SigningPassword.ps1 locally to copy it, save it, then clear the clipboard. A DPAPI file alone is not portable recovery. Do not send secrets in chat.
6. Check whether either phone already contains Stashd downloads/history before replacing an APK. Test the same-key candidate on OnePlus/OxygenOS Android 16 and the Android 13 phone. Keep this evidence device-specific.
7. Choose an application license if developer reuse is intended. Public APK installation and open-source redistribution are different permissions; no license has been selected on your behalf.

Use the [handbook](USER-GUIDE.md) and record results with the [phone testing checklist](PHONE-TEST-CHECKLIST.md).

## Phone acceptance (both devices)

- [ ] Sign in with an allowed personal test account; confirm correct account and read-only consent. Decline/cancel each prompt and recover without losing work.
- [ ] Paste a real folder link, browse nested folders and shortcuts, select mixed files/folders and review destination/options. Confirm the guide is skippable and replayable.
- [ ] Download a small controlled folder, including a zero-byte file, duplicate names and unsupported Google-native documents. Compare actual bytes/checksums and exclusions.
- [ ] Use **History → Sync to device → Sync now** on finished picker and Drive batches. Check a new file, same-size edit and removed source. Confirm earlier copies remain, unchanged content is skipped and a second unchanged run creates no duplicates. Temporary shares must have no sync action.
- [ ] Pause/Resume/Cancel; rapid Pause then Resume; screen lock; Wi-Fi loss/restoration; metered network; app swipe-away; system Stop; reboot; low storage; destination permission loss/regrant.
- [ ] Reauthorize after Google access is revoked/expired; switch accounts and confirm old recent-folder/cache data disappears.
- [ ] Check individual retry, retry all, already-existing files and changed remote files. Counts, kept bytes and messages must match disk state.
- [ ] Open downloaded files/folder and notification destinations, including retrying an older batch after a newer one.
- [ ] Update over the old same-key release without uninstalling. Verify history, paused queue and partial bytes; resume to byte-identical completion.
- [ ] Test 200% text, landscape, TalkBack, reduced/disabled motion and keyboard/gesture navigation. Measure frame pacing and responsiveness on hardware, not the software-rendered emulator.
- [ ] Check a multi-GB transfer and a large/deep tree. Check removable storage if it is advertised as supported.

## Release operations

- Require Android checks before merging main; review diffs. CI builds a minified sample with a disposable key, never the permanent key.
- Build from a frozen reviewed commit. Publish only the APK, public certificate, build-info, R8 mapping, handbook, phone checklist and checksum manifest through the allowlisted script. The script rejects changed source and commits without successful GitHub Actions.
- Preserve R8 mapping for crash diagnosis. Help exports a redacted diagnostic summary without emails, file names or folder links. Users can report problems through GitHub Issues.
- A failed rollout should be superseded by a higher-versionCode same-key build; do not instruct users to uninstall and lose their queue/history.

## Deliberate limits

One file and one batch run at a time. Google-native document export and empty-directory copying remain unsupported. Ordinary name-and-size skipping can miss same-size edits. Manual sync compares content once, can reread whole files, and preserves earlier copies. It does not schedule future checks, mirror deletions or upload local edits through the Drive API. A cloud destination may sync copies independently. Clearing app data or uninstalling removes history and the queue. Files in the destination remain separate.

## Primary references

- Google restricted-scope verification: https://developers.google.com/identity/protocols/oauth2/production-readiness/restricted-scope-verification
- Sign-in branding: https://developers.google.com/identity/branding-guidelines
- Android developer verification: https://developer.android.com/developer-verification/guides
- Android signing: https://developer.android.com/studio/publish/app-signing
