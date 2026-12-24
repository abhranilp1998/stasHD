# Stashd

Save selected Google Drive files and folders to your Android phone. Folder downloads are expanded recursively, overlapping selections are deduplicated, and partial downloads can resume.

**[Install Stashd Preview](https://abhranilp1998.github.io/stasHD/)** · Android 8+ · **0.4.0-rc.4**

Use Android’s picker for files and folders or share up to 100 files from another app. Paste or share a Google Drive link to open it in Drive or your browser, then choose the files to copy. Direct folder browsing in Stashd requires the separately signed Drive build. [Preview instructions](docs/releases/preview.md) · [Implementation plan and system design](docs/IMPLEMENTATION.md). Direct Google OAuth verification and full physical-phone acceptance remain open. See [owner actions and launch gates](docs/PUBLIC-LAUNCH.md).

## Install

Use the APK attached to [GitHub Releases](https://github.com/abhranilp1998/stasHD/releases). Release candidates are marked as prereleases.

- **Stashd Preview** (`com.abhranil.stashd.preview`) uses the Android file picker and a separate debug certificate. Choose **Files** or **Folder**, choose another location, then tap **Start download**. No sample data or Stashd sign-in is required. Available locations depend on installed providers.
- **Stashd** (`com.abhranil.stashd`): real Google Drive; requires the configured OAuth project.
- **Stashd Demo** (`com.abhranil.stashd.demo`): generated sample files, clearly labelled, with no Google sign-in. It can coexist with Stashd.

Stashd and Stashd Demo use a permanent signing certificate. The preview cannot update either package. Updates keep the same key and increase versionCode. A debug APK normally uses a different key and cannot be replaced by a release APK in place. See [signing and release instructions](docs/RELEASING.md).

[User handbook](docs/USER-GUIDE.md) · [Phone testing checklist](docs/PHONE-TEST-CHECKLIST.md)

## Direct Google Drive workflow

1. Sign in and grant read-only Drive access.
2. Paste a Drive folder link and select files or folders.
3. Choose a destination folder on the phone.
4. Review the permission explanations and exclusions, then start the download. Pause keeps partial files; Cancel removes unfinished partials when storage permits, keeps completed files, and retains any cleanup failures for recovery in Help.

The app supports nested paths, shortcuts, resource-key links, retry/backoff, size/MD5 verification, and History with per-file retry. Android 14+ normally uses user-initiated data-transfer jobs. Older versions and offline-capable picker transfers use WorkManager. When permission or consent is needed, Downloads provides the recovery action.

One batch and one file run at a time. Google Docs/Sheets/Slides export is not implemented; skipped files and reasons appear in History. Remote files must be accessible to the selected Google account.

## Verification

See [current release evidence](docs/DEPLOY.md). Earlier results follow.

- The previous 0.3.1 candidate passed 177 JVM tests on Windows; Android lint reported zero issues.
- The installed Android 13 emulator upgrade from database v4 to v6 kept a paused batch, all 12 tasks, saved picks and 90,112 partial bytes exactly.
- That upgraded app resumed and completed 12 files (43,800,000 bytes). Independent checks matched every byte to the generated sample and found no remaining partial files.
- The minified signed demo ran on an API 37 / 16 KB emulator; Android user-stop recovery required explicit Resume.
- Signed demo packaging passed certificate, package-name, SHA-256, ZIP alignment and 64-bit native ELF alignment checks.

These checks do not substitute for live Google authorization or a physical phone. Current acceptance evidence and remaining checks are in [DEPLOY.md](docs/DEPLOY.md).

## Development

Kotlin / Jetpack Compose, Room v7, OkHttp, Hilt and WorkManager. minSdk 26, targetSdk 35, compileSdk 36; JDK 17 and Android SDK are required.

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
pwsh -File scripts/Build-Release.ps1 -Demo
```

On macOS or Linux, use `./gradlew testDebugUnitTest lintDebug assemblePreview lintPreview` with the SDK available through `ANDROID_HOME`. The preview APK is under `app/build/outputs/apk/preview/`. The preview excludes the Web client ID even on a configured machine. Run `python3 scripts/package_preview.py` on the original preview build machine to verify the release assets.

Debug builds use sample data for the Drive browser unless configured for real Drive. Real releases fail the build when signing or the Web OAuth client ID is missing. Signing keys and passwords stay outside Git and are not sent to GitHub Actions.

- [Public launch and owner actions](docs/PUBLIC-LAUNCH.md)
- [Privacy policy draft for owner review](docs/PRIVACY-DRAFT.md)
- [Setup and device checks](SETUP.md)
- [Build, sign and publish APKs](docs/RELEASING.md)
- [Architecture](docs/ARCHITECTURE.md)
- [Changelog](CHANGELOG.md)
- [Longer-term roadmap](docs/ROADMAP.md)

Actual upgrade-test captures are in [acceptance screenshots](docs/screenshots/acceptance/). The older images in `docs/screenshots/01-*` through `07-*` are design mockups, not evidence of running-app behavior.
