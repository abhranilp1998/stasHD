# Sideload releases

Stashd is distributed as an APK through [GitHub Releases](https://github.com/abhranilp1998/stasHD/releases). Keep the same signing key for every update. Signing a replacement with another key prevents an in-place update; increasing versionCode and keeping the key allows Android to preserve app data. [Android signing documentation](https://developer.android.com/studio/publish/app-signing).

## Preview distribution

The Android picker and sharing preview has its own package and signer. For an in-place update from rc.3, use the original preview build machine and its existing Android debug keystore. The preview certificate's SHA-256 digest is `e044c94c7435b155825b4bded3159f21536a6f1823cc1a56e1a33fc2c278432b`. Other developers can use `./gradlew assemblePreview` to test on a separate emulator. A new debug certificate cannot update the installed preview.

### Optional Google Drive access for preview testers

Android file selection and sharing work without signing in to Stashd. The **Google Drive** button in a configured preview enables direct Drive access for approved testers. Live sign-in, consent and a real folder download still need verification. Shipping the APK alone does not register it with Google.

1. Open [Clients in the existing Stashd project](https://console.cloud.google.com/auth/clients?project=stashd-514916). Check that the Drive API is enabled. Add a separate **Android** OAuth client for package `com.abhranil.stashd.preview` and preview SHA-1 `B2:88:BF:19:45:53:B5:DF:D0:A4:9A:77:0B:48:21:2C:38:0C:0B:AB`. Keep the permanent package's Android client in place. A local build signed with another key needs its own matching registration. See [Google's certificate guidance](https://developers.google.com/android/guides/client-auth).
2. Check the project's OAuth audience, add authorized test accounts while in Testing, and confirm `https://www.googleapis.com/auth/drive.readonly` under Data Access. Public OAuth verification remains open.
3. Reuse the same **Web application** client ID used by the signed rc.2 Drive build in this project. Supply only the public ID. Never supply a client secret. Use `STASHD_PREVIEW_WEB_CLIENT_ID` or set `stashd.previewWebClientId` in your user-level `~/.gradle/gradle.properties`. The environment variable takes priority. An empty value disables direct Drive access. Preview builds ignore the main app's `STASHD_WEB_CLIENT_ID` and `stashd.webClientId`.

### Package the preview

Use Python 3.9+, JDK 17, Android SDK 36 with Build Tools 36.0.0, and the GitHub CLI on macOS or Linux. Set `ANDROID_HOME` to the SDK directory. The packager uses no permanent signing credentials. For distribution, explicitly load the verified rc.2 Web client ID from a local file containing only that ID. Keep the file outside version control.

```sh
STASHD_PREVIEW_WEB_CLIENT_ID="" python3 scripts/package_preview.py --local-only
export STASHD_PREVIEW_WEB_CLIENT_ID="$(cat output/rc2-signed/web-client-id.txt)"
python3 scripts/package_preview.py --local-only   # Configured local rehearsal
python3 scripts/package_preview.py                # Release assets, no upload
unset STASHD_PREVIEW_WEB_CLIENT_ID
```

- `--local-only` permits uncommitted edits and writes to `output/local-only/`. Keep those builds private. The recorded commit identifies the base revision when `sourceDirty` is true.
- The default command requires the explicit preview environment variable, a clean checkout, the exact commit on GitHub and a successful latest `checks.yml` run for that commit. It writes to `output/releases/v0.4.0-rc.4-preview/` for version code 8. The version and code come from the app's Gradle configuration. The packager checks the embedded ID against the pinned rc.2 digest. The `googleDriveConfigured` field in `build-info.json` records configuration only.
- Both commands run the JVM tests, debug and preview lint, and the minified preview build. They verify the APK identity, signer, source revision, Android share actions, R8 mapping, 16 KB alignment and asset hashes. Hardware and live Google checks require separate evidence.

Review [preview notes](releases/preview.md) and the seven files before publishing a separate `-preview` **prerelease** for the commit in `build-info.json`. Attach only the APK, `release-certificate.pem`, `build-info.json`, `R8-mapping.txt`, `USER-GUIDE.md`, `PHONE-TEST-CHECKLIST.md` and `SHA256SUMS.txt`. Download the public APK again and verify its SHA-256 against the staged file. The permanent release scripts below apply only to the two permanent-key packages.

## Packages

| Build | Package | Purpose |
|---|---|---|
| Preview | `com.abhranil.stashd.preview` | Android picker, sharing and optional Google Drive for registered testers. Signed with the preview debug certificate. |
| Release | `com.abhranil.stashd` | Real Google Drive. Build fails if the Web OAuth client ID or signing configuration is missing. |
| Demo release | `com.abhranil.stashd.demo` | Sample Drive data and real local file writes. Labelled **Stashd Demo**; can coexist with the real app. |

Demo releases are not evidence that live OAuth or real Drive downloads work. Release candidates remain prereleases until the acceptance checklist in DEPLOY.md is completed.

## Permanent signing key

On this Windows account, run once with PowerShell 7:

```powershell
pwsh -File scripts/Setup-ReleaseSigning.ps1
```

The key lives at `$env:USERPROFILE\.stashd\signing\stashd-release.p12`, outside the checkout. Its random password is protected by Windows DPAPI for this account. The directory is accessible to this user and SYSTEM. The script never overwrites an existing key. Only the public certificate is committed in `docs/release-certificate.pem`.

Back up the `.p12` key in your normal secure backup and save its password in a password manager. To copy the password locally, run `pwsh -File scripts/Copy-SigningPassword.ps1`; save it, then clear the clipboard. A DPAPI file by itself will not recover the password after reinstalling Windows. Do not put keys or passwords in Git, issues, release assets, or chat. The key stays on the build PC; GitHub Actions does not receive it.

Public release certificate:

- SHA-1: `DE:0F:11:C3:CC:0C:C4:5D:C1:49:06:86:B9:6B:78:D1:3C:DA:A5:7C`
- SHA-256: `FC:47:4F:48:53:E8:EB:B5:C2:2A:C9:00:77:DC:BA:99:14:51:EC:F3:A6:EE:AB:0F:60:57:A1:E9:2C:46:71:3C`

Register this SHA-1 and package `com.abhranil.stashd` in the Android OAuth client. A debug SHA-1 does not authorize this release key.

## Google Cloud setup

1. Open [Google Cloud Console](https://console.cloud.google.com/), select or create a Stashd project, and enable **Google Drive API**.
2. In **Google Auth Platform**, configure the app for **External / Testing**. Add the Google account you will use on the phone to test users. Add `https://www.googleapis.com/auth/drive.readonly` under Data Access.
3. Under **Clients**, create an **Android** client with package `com.abhranil.stashd` and the release SHA-1 above.
4. Create a **Web application** client. Copy its **Client ID**, not its client secret. No server or redirect URI is used by this Android app.
5. Run `pwsh -File scripts/Set-WebClientId.ps1 -ClientId '…apps.googleusercontent.com'`. This stores only the public ID locally for the release script. Alternatively, use `stashd.webClientId` in Gradle's user properties or the `STASHD_WEB_CLIENT_ID` environment variable. Never supply a client secret to this app.

Testing accounts can require renewed consent after seven days. Downloads must request consent from the resumed app, then continue. Personal-use exceptions and the unverified-app warning are described by [Google](https://support.google.com/cloud/answer/13464323); publishing a GitHub APK does not itself verify the OAuth application.

## Build and verify

```powershell
pwsh -File scripts/Build-Release.ps1 -Demo # signed sample-data APK
pwsh -File scripts/Build-Release.ps1       # signed real-Drive APK; needs OAuth ID
```

The script runs unit tests and lint, builds with R8/resource shrinking, verifies the APK signature against the committed public certificate, checks 16 KB ZIP and native ELF alignment, and verifies the package name. It writes the APK, SHA256SUMS.txt, public certificate, build-info.json, R8-mapping.txt, USER-GUIDE.md and PHONE-TEST-CHECKLIST.md under `output/releases/`. `-SkipChecks` is for local iteration; publishing always runs the checks. Python 3 is required for the native-library check.

CI independently runs tests, lint and a debug build on Linux. CI artifacts are reports, not installable release downloads.

## Publish to GitHub

Install the official [GitHub CLI](https://cli.github.com/) and authenticate using its normal browser flow:

```powershell
gh auth login --web --git-protocol https
pwsh -File scripts/Publish-Release.ps1 -Demo          # draft demo prerelease
pwsh -File scripts/Publish-Release.ps1                # draft real-Drive release candidate
pwsh -File scripts/Publish-Release.ps1 -Publish       # publish after acceptance
```

Commit and push the reviewed source first. The script targets that exact commit, attaches the verified files, and makes versions containing a suffix such as `-rc.1` prereleases. Review notes live in `docs/releases/` and must describe the checks actually completed. Never present a sample-data APK as the real app.

## Install or update

Download the APK from the release page on the phone. If Android asks, allow installation from the browser/file manager you used. Verify its SHA-256 against SHA256SUMS.txt if checking the download manually.

An existing debug APK normally has a different key from the permanent release. Do not uninstall a build containing important state without exporting or otherwise recording what you need; files in the chosen shared destination remain separate from app data. Demo and real releases use different package IDs and do not replace each other.

For USB testing, `adb install -r path/to/Stashd.apk` updates a same-key installation. Developer-verification install paths depend on Android version, region and distribution; [Android's current guidance](https://developer.android.com/developer-verification/guides) covers limited distribution, advanced sideloading and ADB. Do not infer that every non-Play install is exempt.


Public rollout gates, owner steps and physical-device acceptance are maintained in [PUBLIC-LAUNCH.md](PUBLIC-LAUNCH.md). CI uses a disposable key for its minified sample checks; it cannot produce a permanent-key update. The publisher requires successful checks on the reviewed remote commit and uploads only the seven allowlisted artifacts, including the handbook and phone checklist.
