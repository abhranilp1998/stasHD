# Stashd Preview for Android · 0.4.0-rc.4

Save files and folders to your phone, then check for updates whenever you choose. Android’s picker is the default. Google sign-in is optional.

## Install or update

1. On Android 8 or newer, open the [preview release](https://github.com/abhranilp1998/stasHD/releases/tag/v0.4.0-rc.4-preview) and download the APK. This prerelease uses a debug certificate for testing.
2. Open the download and tap **Install** or **Update**. Android may ask you to allow installs from that browser or file manager. You can disable this permission afterward.
3. Update over rc.3 Preview to keep History. The [permanently signed rc.2](https://github.com/abhranilp1998/stasHD/releases/tag/v0.4.0-rc.2) has a separate installation and queue. If Android reports a signature conflict, keep the existing app installed and report the issue.

## Save a copy

1. Tap **Files** for one or more files. Open the picker menu to find connected providers such as Google Drive. Tap **Folder** for a folder with its subfolders where supported.
2. Tap **Choose destination**. Choose a separate writable folder beside the source. Avoid its parent, which can put copies back inside the source. Try **Documents/Stashd** if Android disables a storage root. For a local copy, choose device storage. A cloud destination can send copies to its own service.
3. Tap **Start download**. Check **Downloads** for progress and controls. Open **History** to view saved files, skips and failures.

**Unmetered networks only** waits for a suitable network. Leave it off for offline local copies. **Skip matching names and sizes** can miss edits that keep the original file size.

## Sync to device

1. In **History**, find a finished picker or Drive download. Tap **Sync to device**, then **Sync now**. Keep the original source accessible and allow space for new versions.
2. Check the new batch in **Downloads**. Stashd rescans selected folders and rechecks selected files. It compares content, skips matches, adds new files and saves changes as numbered copies. Removing a source file leaves saved copies in place.

Each sync runs once. Stashd never schedules future checks, copies local edits back or uploads through the Drive API. Sync and Resume may reread whole files and use network data. Use sync for same-size edits. When restarting a failed or cancelled download, **Download again** can skip matches by name and size alone.

## Share files or open a link

- **Files from another app.** Choose up to 100 files and tap **Share** or **Send a copy** where offered. Select **Stashd Preview**, review the files and destination, then tap **Start download**. Keep Stashd open. Transfers can use the current network. If temporary access expires, cancel the active share and share again. Temporary shares cannot be synced or repeated from History.
- **Drive link.** Paste or share a drive.google.com file or folder link. Choose **Open in Drive or browser** and share the files back or use **Files**. To browse a folder in Stashd, try the optional sign-in below. Opening a link alone starts no download.

## Optional Google Drive access

The preview requires a matching Android OAuth client registration, Google Play services and an eligible tester account. Preview registration and account eligibility remain unverified. If sign-in fails or you decline, return to **Files** or **Folder**.

1. Tap **Google Drive → Continue with Google**. Choose your account and review the separate permission to read and download files across Drive. Stashd uses it to browse folders and copy or sync your selections.
2. On Home, tap **Browse My Drive** to browse without a link, or paste a folder link your account can access. Tap folder names to browse, tick checkboxes to select, or use **Download this whole folder**.
3. Tap **Review download**, choose the destination and review the options. **Keep folder structure** preserves paths. Tap **Start download** to confirm.

## Controls and recovery

| Situation | What to do |
|---|---|
| Pause or system stop | Reopen **Downloads** and tap **Resume**. Partial files are kept. Checking them can take time, and a file may need to restart. |
| Cancel | Completed files stay. If unfinished files remain, restore folder access and retry cleanup in Help. |
| Storage full or folder access lost | Free space or choose the original folder again to retain partials. A different destination restarts unfinished files. |
| Network or Google access interrupted | Restore the connection. If asked, sign in or renew consent before resuming. |
| Failed picker or Drive files | Retry one or all failed files in History. |
| Sign out | Active Drive work pauses. Stashd clears the selected account, cached token and listings. History and files remain. Revoke the grant separately in [Google account connections](https://myaccount.google.com/connections). |

## Privacy and support

Stashd stores the selected email, recent folder metadata, selections and history locally. It keeps access tokens in memory. Optional notifications can show file names. There is no developer-run backend. Removing the last related History entry releases picker source-only permissions. Destination permissions are separate. Clearing app data or uninstalling loses the queue and history. Saved copies remain in the destination. [Privacy policy](https://abhranilp1998.github.io/stasHD/privacy.html)

One batch and one file run at a time. Empty folders are skipped. Export Google Docs, Sheets or Slides in the original app first.

Use **Help → Export diagnostic summary** for version details, counts and states. Report problems through [GitHub Issues](https://github.com/abhranilp1998/stasHD/issues). Include the app version, Android version and steps to reproduce. Omit private files, links, account details and tokens.
