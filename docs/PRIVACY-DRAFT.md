# Stashd privacy policy — owner review draft

This draft must receive a public support contact and publication domain before it is used for public OAuth verification. It is not a claim that Google has verified Stashd.

Stashd copies files and folders to a destination you choose. You can use the Android file picker or share files from another app without signing in to Stashd.

Optional **Google Drive** access in Preview requires a registered Android client and an eligible account. Google sign-in identifies your account. A separate permission, `drive.readonly`, lets Stashd read metadata and download files across your accessible Drive. Stashd uses this permission to browse **My Drive**, open shared folder links, and download or sync your selections. Its Drive API integration cannot upload, edit or delete files. If you choose to open a link externally, Android passes the link to another app or browser.

The Android picker gives access to selected files or a folder and its contents. The provider handles access to its own account and content. Stashd stores the selected document locations and keeps read permissions for retries, repeat downloads and manual sync. Removing the last related History record releases source-only permissions. Destination permissions are separate.

When another app shares files with Stashd, file addresses are held in memory while needed for the transfer. History keeps names, temporary identifiers and transfer results. Access can expire. To copy the files again, share them again from the original app.

**History → Sync to device → Sync now** rechecks a finished picker or Drive selection once. Stashd may reread entire files from the source and destination to compare contents. This can use network data. New files are copied and changed versions can be saved as numbered copies. Earlier copies remain in place. Stashd does not schedule further checks, send local edits back to the source or mirror deletions. Temporary shares cannot be synced.

The app stores the selected account email, recent folder metadata, browser selections, destination path mappings, download queue, history and pending cleanup locally. Records can include file names, IDs, resource keys, sizes, dates and checksums. Downloaded and temporary files are stored in the destination selected through Android's folder picker. A cloud destination can send files and names to its own service. Choose device storage for a local copy. Access tokens are held in app memory. Google Play services manages its authorization grant. Google identity services are also subject to Google's own privacy policy.

Stashd has no developer-run data-upload or analytics server. It does not sell Google user data, use it for advertising, or use it to train generalized AI models. Its use of Google data is limited to providing the user-facing download features and complies with the Google API Services User Data Policy, including the Limited Use requirements.

Optional notifications can show file names, progress and transfer controls. Android network and background capabilities support transfers. The folder grant permits creating files, resuming temporary files, renaming completed downloads and deleting unfinished app files inside the chosen folder.

Signing out clears account access and cached Drive folder listings; local files and download history remain. Individual finished records can be removed from History with an explanation of unfinished-file cleanup. Uninstalling or clearing app data removes local app metadata; files in the shared destination are separate. Android app backup is disabled. Google access can be revoked at https://myaccount.google.com/connections.

The user may explicitly export a diagnostic summary to a chosen location. It contains app/Android versions, batch states and aggregate counts, not account email, filenames, tokens or folder links. Support issues are public on GitHub; do not include private files or links in an issue.

Owner contact: [REQUIRED: public support email]. Publication domain: [REQUIRED: verified domain]. Effective date: [REQUIRED: date published].
