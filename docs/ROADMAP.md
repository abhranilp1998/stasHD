# Stashd priorities

Current candidate: **0.4.0-rc.4-preview**. The immediate goal is dependable selected-file and folder downloads on the owner's phone, installed from GitHub Releases. [DEPLOY.md](DEPLOY.md) records completed checks and remaining acceptance work.

## Implemented

- Android’s picker for files and folders, plus temporary access to files shared from another app. Both paths work without signing in to Stashd.
- Optional **Google Drive** access in configured previews, with sign-in and separate read-only Drive consent. Browse **My Drive** or use a folder link. Supported links can also open in Drive or a browser.
- **History → Sync to device → Sync now** rechecks a saved picker or Drive selection once. It compares content and adds new or numbered copies while preserving earlier files. Temporary shares are excluded.
- Persistent selections, recursive expansion, folder structure, duplicate-file handling and distinct destination names.
- Resumable transfers, actual partial-file checksum verification, bounded retries, storage failures and cancellation of stalled network reads.
- Room migrations from download-capable schema v4 through v7, plus recovery when the app dies between file rename and database completion.
- One active batch, Pause/Resume/Cancel, destination repair, History and retries that open the selected batch.
- Android 14+ user-initiated jobs and WorkManager fallback on Android 8–13.
- Permanent local signing key, distinct signed demo package, release checks and GitHub publishing scripts.

The owner confirmed Google sign-in on a physical Samsung running permanently signed rc.2. The **Open a Drive folder** screen was visible. Drive API access, Preview sign-in and physical-phone transfer and sync checks remain open.

## Before regular use

- Confirm the preview package and signing certificate have a separate Android OAuth client in the Stashd project. Check tester eligibility and complete the [public launch actions](PUBLIC-LAUNCH.md).
- Verify **My Drive**, a shared folder link and actual downloaded bytes with an eligible account. Run manual sync twice with controlled additions, edits and removals. Keep picker and Drive results separate.
- Run the physical-phone checks in [SETUP.md](../SETUP.md), including background execution, network loss, notification actions, access renewal and a same-key update.
- Back up the permanent signing key and its password outside this PC.
- Verify and publish the next candidate from the reviewed source, then complete phone acceptance before stable promotion.

## Later functionality

- Google Docs/Sheets/Slides export; these currently appear as skipped items.
- Empty-directory creation, very large/deep folder acceptance and removable-storage testing.
- Several simultaneous files and a multi-batch queue.
- Per-file progress details, Open folder from History and accessibility acceptance on a phone.
- General HTTP sources, scheduled transfers and optional network/speed controls.

Review target SDK requirements again before changing distribution channels.
