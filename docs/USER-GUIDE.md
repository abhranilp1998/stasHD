# Stashd handbook — 0.4.0-rc.4

Stashd saves selected Google Drive files and folders to your Android phone. It creates local copies and leaves Drive originals unchanged. It is not automatic sync or a complete Drive backup.

## Android picker and preview

Install **Stashd Preview** beside the main app for early testing. This separate app uses a debug certificate. It opens **Save a copy** immediately. Update over rc.3 Preview to keep History and the saved destination.

1. Tap **Files** to select one or more files. Open the Android file picker menu and choose a connected storage provider. To copy a folder and its subfolders, tap **Folder** instead. Providers can limit selection to individual files.
2. Choose a writable destination outside the source folder. Enable **Unmetered networks only** to wait for a suitable network. Local copies can run offline when this option is off.
3. Tap **Start download**. Use **Downloads** for progress or **History** to view and retry saved work. Files that cannot resume safely restart at the beginning.

Stashd retains read access to selected sources for retry and repeat downloads. Removing the last corresponding History record releases source-only access. Saved files remain in the destination. For a local copy, choose a folder on this phone. A cloud destination may sync copies to your account. When a source lacks a checksum, Resume reads the whole source to verify the saved file. This can use additional network data.

## Share or open a link in Preview

- From another app, select up to 100 files and choose **Share** or **Send a copy** if offered. Select **Stashd Preview**, check the files and destination, then tap **Start download**. Keep Stashd open. The sending app controls temporary access, and the transfer can use your current network. If interrupted and access is lost, cancel any active batch and share again. Completed shares stay in History for viewing. To repeat, share again.
- Tap **Open a Drive link** and paste a drive.google.com file or folder link, or share a link to Stashd Preview. Tap **Open in Drive or browser**. Select the actual files through **Files** or send copies back. Opening a link by itself starts no download. Stashd Preview never asks you to sign in to Google.

## Install or update the main app

1. On your phone, open [GitHub Releases](https://github.com/abhranilp1998/stasHD/releases) and choose the regular Stashd APK for direct Drive links. The [rc.2 Drive candidate](https://github.com/abhranilp1998/stasHD/releases/tag/v0.4.0-rc.2) has its own installation and sign-in requirements.
2. Open the APK. If Android asks, permit installation from the browser/file manager you used. Install over your existing release to keep history and the queue.
3. If Android reports a conflicting package/signature, stop before uninstalling. A debug APK may use another signing key; uninstalling or clearing app data loses its history and queue. Shared downloaded files are separate.

Android 8 or newer is required. Real sign-in uses Google Play services and a Google account allowed by the OAuth project's current access settings. **Stashd Demo** is a separate package with generated files and no Google sign-in; it does not test real Drive authorization.

## First download with a Drive link

1. Tap **Continue with Google**, choose your personal account, and approve read-only Drive access. If you cancel, tap Continue to try again.
2. In Google Drive, copy the link to a folder you can access. Paste it into Stashd and open it.
3. Tap folder names to browse; tick checkboxes to select. **Download this whole folder** includes its descendants. Nothing downloads until you confirm.
4. Tap **Review download**, then choose a local destination such as **Downloads/Stashd**. Create a subfolder if Android disables selecting the storage or Downloads root. See [Android's folder-picker restrictions](https://developer.android.com/training/data-storage/shared/documents-files#access-restrictions_1).
5. Review the options: **Keep folder structure** preserves paths; **Unmetered networks only** waits for a suitable connection; **Skip files already on phone** matches name and size, not file contents.
6. Tap **Start download**. You can decline notifications and use the Downloads screen for controls. When finished, check completed/failed/skipped counts, then use **Open destination folder** or an individual **Open** button.

The contextual guide can be hidden. Replay it from **Help and permissions → Use the guide** after reaching the guide's last step.

## Permissions explained

| Access | Purpose |
|---|---|
| Google account | Identifies the account used for Drive. |
| Read-only Drive | Google grants read access across Drive; Stashd downloads only your selections. It cannot edit or delete Drive originals. |
| Chosen destination folder | Lets Stashd write local files, verify/resume partials, rename completed files and remove its unfinished files. |
| Notifications | Optional progress and Pause/Cancel controls. Android also manages background transfer jobs. |

Account email, recent-folder metadata, selections and history stay on the phone. Drive tokens are held in memory; Google Play services manages its authorization grant. Stashd has no developer-run upload or analytics server.

## Controls and recovery

| Action or situation | What happens / what to do |
|---|---|
| **Pause → Resume** | Keeps partial files and continues them. Resume checks existing bytes first; a large partial can take time before network progress appears. |
| **Cancel** | Keeps completed files and removes unfinished partials where storage permits. Failed cleanup remains available in Help. |
| Network loss / unmetered-only wait | Keep the app installed; Android reschedules eligible work when the required connection returns. |
| Android Stop / reboot / interrupted work | Reopen Stashd, read the status and tap **Resume** when offered. A user stop must not silently restart work. |
| Drive consent expired or revoked | Tap **Resume**, approve the Google request, and continue. If asked, sign in first. |
| Destination access lost | Use **Choose folder**. Choosing the original folder retains partials; another destination restarts unfinished files. Completed files remain at their original location. |
| Storage full | Free space, then Resume. |
| History retry | Retry one/all failed files. **Download again** creates a new batch and skips existing name-and-size matches. |
| Remove from History | Removes the record, not completed downloaded files. Outstanding cleanup must be resolved first. |
| Sign out / switch account | Pauses active work and clears account access/cached listings. Files and history remain. The new account must be able to access the same sources before resuming. |

## Limits and support

One batch and one file run at a time. Google Docs/Sheets/Slides export and empty-directory copying are unsupported; review skipped reasons in History. A name-and-size match is not checksum verification. There is no queue/history backup or automatic sync. Uninstalling or clearing app data loses the queue/history.

Use **Help → Export diagnostic summary** for a redacted JSON report. It excludes emails, filenames, folder links and tokens. Report problems through [GitHub Issues](https://github.com/abhranilp1998/stasHD/issues), including version, phone/Android version, steps and expected versus actual behavior. Crop private details from screenshots.

For testing, follow [the phone checklist](PHONE-TEST-CHECKLIST.md). Public OAuth verification, public support/domain details, signing backup and physical-phone acceptance remain separate [owner tasks](PUBLIC-LAUNCH.md).
