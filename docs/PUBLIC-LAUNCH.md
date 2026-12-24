# Public launch: owner actions and acceptance gates

Candidate: 0.4.0-rc.4-preview. Keep it a prerelease until the gates below have evidence. A build or sample-data transfer does not establish live Google acceptance.

## What the owner must do

1. Choose a public support email and a domain you control. Supply them for the homepage and privacy policy. Review PRIVACY-DRAFT.md; do not publish its contact placeholders.
2. Open https://console.cloud.google.com/auth/overview?project=stashd-514916 using the personal/Stashd account, not CoralERP Mobility. Both Android and Web clients already exist. Check Branding, Audience, Data Access and Verification Center. Verify domain ownership, publish consistent branding, and request restricted-scope review for drive.readonly before unrestricted public use.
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

One file and one batch at a time; Google-native document export and empty-directory copying remain unsupported and are explained before download. Name-and-size skip is not content verification. App backup is disabled; uninstall/clear-data loses history/queue, while shared destination files are separate. No automated sync, scheduled transfer or general HTTP downloader is advertised.

## Primary references

- Google restricted-scope verification: https://developers.google.com/identity/protocols/oauth2/production-readiness/restricted-scope-verification
- Sign-in branding: https://developers.google.com/identity/branding-guidelines
- Android developer verification: https://developer.android.com/developer-verification/guides
- Android signing: https://developer.android.com/studio/publish/app-signing
