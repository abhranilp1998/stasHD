# Stashd privacy policy — owner review draft

This draft must receive a public support contact and publication domain before it is used for public OAuth verification. It is not a claim that Google has verified Stashd.

Stashd downloads selected Google Drive files and folders to a location chosen on an Android device. Google sign-in identifies the account. Separate drive.readonly authorization permits reading metadata and downloading accessible Drive files. Google grants access across Drive; the app downloads the user's selections and does not write to Drive.

The Android file picker can also provide selected files or an entire folder tree without signing in to Stashd. The chosen provider handles access to its own account and content. Stashd stores the selected document locations and keeps read permissions for retry and repeat downloads. Removing the last related History record releases source-only permissions. Destination permissions are separate.

The app stores the selected account email, recent folder metadata, browser selections, destination path mappings, download queue/history and any pending unfinished-file cleanup locally. Downloaded and temporary files are stored in the destination selected through Android's folder picker. Access tokens are held in app memory; Google Play services manages its authorization grant. Google identity services are also subject to Google's own privacy policy.

Stashd has no developer-run data-upload or analytics server. It does not sell Google user data, use it for advertising, or use it to train generalized AI models. Its use of Google data is limited to providing the user-facing download features and complies with the Google API Services User Data Policy, including the Limited Use requirements.

Optional notifications show download progress and controls. Android network/background capabilities support transfers. The folder grant permits creating files, resuming temporary files, renaming completed downloads and deleting unfinished app files inside the chosen folder.

Signing out clears account access and cached Drive folder listings; local files and download history remain. Individual finished records can be removed from History with an explanation of unfinished-file cleanup. Uninstalling or clearing app data removes local app metadata; files in the shared destination are separate. Android app backup is disabled. Google access can be revoked at https://myaccount.google.com/connections.

The user may explicitly export a diagnostic summary to a chosen location. It contains app/Android versions, batch states and aggregate counts, not account email, filenames, tokens or folder links. Support issues are public on GitHub; do not include private files or links in an issue.

Owner contact: [REQUIRED: public support email]. Publication domain: [REQUIRED: verified domain]. Effective date: [REQUIRED: date published].
