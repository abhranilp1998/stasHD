# Stashd

Save selected files and folders to your Android phone. Stashd includes subfolders, removes overlapping selections and lets you resume interrupted downloads.

**[Install Stashd Preview](https://abhranilp1998.github.io/stasHD/)** · Android 8+ · **0.4.0-rc.4**

Use Android’s picker or share up to 100 files from another app without signing in to Stashd. Eligible testers can also try **Google Drive** to browse **My Drive** or open a shared folder link. Preview registration and account eligibility still need confirmation.

[Preview instructions](docs/releases/preview.md) · [Implementation and system design](docs/IMPLEMENTATION.md) · [Public launch checklist](docs/PUBLIC-LAUNCH.md)

## Install

Use the APK attached to [GitHub Releases](https://github.com/abhranilp1998/stasHD/releases). Release candidates are marked as prereleases.

- **Stashd Preview** (`com.abhranil.stashd.preview`) uses a separate debug certificate. Choose **Files** or **Folder**, pick a writable destination outside the source, then tap **Start download**. Choose device storage for a local copy. The locations offered depend on installed providers.
- **Stashd** (`com.abhranil.stashd`) is the permanently signed Drive app. Its Android OAuth registration is separate from Preview.
- **Stashd Demo** (`com.abhranil.stashd.demo`) uses labelled sample files without Google sign-in. It can coexist with Stashd.

Stashd and Stashd Demo use a permanent signing certificate. The preview cannot update either package. Updates keep the same key and increase versionCode. A debug APK normally uses a different key and cannot be replaced by a release APK in place. See [signing and release instructions](docs/RELEASING.md).

[User handbook](docs/USER-GUIDE.md) · [Phone testing checklist](docs/PHONE-TEST-CHECKLIST.md)

## Optional Google Drive access in Preview

Direct access needs Google Play services, a [separate Android OAuth client for the preview package and signing certificate](docs/RELEASING.md#optional-google-drive-access-for-preview-testers), and an eligible Google account. If sign-in fails or you decline consent, return to **Files** or **Folder**.

1. Choose **Google Drive → Continue with Google**. Review the separate permission to read and download files across your accessible Drive.
2. Tap **Browse My Drive** or paste a Drive folder link. Select files or folders.
3. Choose a destination folder on the phone.
4. Review the permission explanations and exclusions, then start the download. Pause keeps partial files. Cancel removes unfinished partials when storage permits, keeps completed files, and retains any cleanup failures for recovery in Help.

Already have a link? Choose **Open a Drive link** or share the link to Preview. For a folder, choose **Browse in Stashd** when available. For a file or folder, **Open in Drive or browser** passes the link to another app.

## Sync to device

Open **History**, choose a finished picker or Drive download and tap **Sync to device → Sync now**. Stashd rechecks the saved selection once. It compares file contents, skips matching copies, adds new files and keeps changes as numbered copies when a name is taken. Deleted source files stay in the destination. A sync can reread entire files and use network data.

Stashd does not schedule future syncs or send device changes back to the source. Temporary shares expire and must be shared again. Ordinary **Skip matching names and sizes** can miss same-size edits.

## Transfer behavior

The app supports nested paths, shortcuts, resource-key links, retries and file verification. Android 14+ normally uses user-initiated data-transfer jobs. Older versions and offline-capable picker transfers use WorkManager. When permission or consent is needed, Downloads provides the recovery action.

One batch and one file run at a time. Google Docs/Sheets/Slides export is not implemented; skipped files and reasons appear in History. Remote files must be accessible to the selected Google account.

## Verification

The owner confirmed Google sign-in on a physical Samsung using permanently signed rc.2. The **Open a Drive folder** screen was visible. Drive API access, a live folder transfer and Preview sign-in remain unverified. See [current release evidence](docs/DEPLOY.md). Earlier results follow.

- The previous 0.3.1 candidate passed 177 JVM tests on Windows; Android lint reported zero issues.
- The installed Android 13 emulator upgrade from database v4 to v6 kept a paused batch, all 12 tasks, saved picks and 90,112 partial bytes exactly.
- That upgraded app resumed and completed 12 files (43,800,000 bytes). Independent checks matched every byte to the generated sample and found no remaining partial files.
- The minified signed demo ran on an API 37 / 16 KB emulator; Android user-stop recovery required explicit Resume.
- Signed demo packaging passed certificate, package-name, SHA-256, ZIP alignment and 64-bit native ELF alignment checks.

## Development

Kotlin / Jetpack Compose, Room v7, OkHttp, Hilt and WorkManager. minSdk 26, targetSdk 35, compileSdk 36; JDK 17 and Android SDK are required.

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
pwsh -File scripts/Build-Release.ps1 -Demo
```

On macOS or Linux, use `./gradlew testDebugUnitTest lintDebug assemblePreview lintPreview` with the SDK available through `ANDROID_HOME`. The preview APK is under `app/build/outputs/apk/preview/`. Local preview builds default to picker and sharing. To enable Google Drive, explicitly set `STASHD_PREVIEW_WEB_CLIENT_ID` or the user Gradle property `stashd.previewWebClientId`. Packaging a public preview requires the environment variable and the existing preview signing key. Follow [the packaging instructions](docs/RELEASING.md#package-the-preview).

Debug builds use sample data for the Drive browser unless configured for real Drive. Real releases fail the build when signing or the Web OAuth client ID is missing. Signing keys and passwords stay outside Git and are not sent to GitHub Actions.

- [Public launch and owner actions](docs/PUBLIC-LAUNCH.md)
- [Privacy policy draft for owner review](docs/PRIVACY-DRAFT.md)
- [Setup and device checks](SETUP.md)
- [Build, sign and publish APKs](docs/RELEASING.md)
- [Architecture](docs/ARCHITECTURE.md)
- [Changelog](CHANGELOG.md)
- [Longer-term roadmap](docs/ROADMAP.md)

Actual upgrade-test captures are in [acceptance screenshots](docs/screenshots/acceptance/). The older images in `docs/screenshots/01-*` through `07-*` are design mockups, not evidence of running-app behavior.
