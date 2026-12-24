# Phone testing — Stashd 0.4.0-rc.4

Test **Stashd Preview** code **8** for the preview checks. Record the version of the separately signed **Stashd** APK for the direct Drive checks. Mark each result **Pass / Fail / Blocked**; explain blocked steps. Nothing below is pre-marked as passed. [Handbook](USER-GUIDE.md) · [Release](https://github.com/abhranilp1998/stasHD/releases).

| Device | Android / OS build | Installed Stashd version | Result |
|---|---|---|---|
| OnePlus daily driver | Android 16 / OxygenOS: ___ | ___ | Not run |
| Second phone | Android 13 / build: ___ | ___ | Not run |

## Preview checks

- [ ] Confirm **Stashd Preview** installs alongside the main app. Check both packages still open.
- [ ] Select multiple files and a nested folder in separate runs. Compare a zero-byte file and a binary to the originals. Repeat locally without network access.
- [ ] Try a Drive file through the Android picker where offered. Record the provider and whether it offers folder selection.
- [ ] Retry after interruption, deny notifications, reopen History, repeat with skip enabled, and remove a finished record. Check saved copies remain.

- [ ] Update rc.3 Preview without uninstalling. Verify saved work remains accessible.
- [ ] Share one file, then several files to Stashd Preview. Review before starting, check the completed bytes and confirm History asks for a new share to repeat.
- [ ] Share a Drive link and try an unrelated URL. Only a valid Drive link offers to open externally. No file is queued by opening a link.
- [ ] Interrupt a temporary share. After access expires, verify Stashd asks for a fresh share.

## Prepare for direct Drive testing

- [ ] Use your personal/Stashd Google account, not CoralERP Mobility. While access is restricted, confirm this account is an allowed test user in the OAuth project.
- [ ] Prepare a small personal Drive folder: a text file, a zero-byte file, a binary with known contents, two nested folders containing identically named files with different contents, one empty folder, and a Google Doc. Keep a source copy/checksums on the PC.
- [ ] Have a larger file (at least 250 MB) for interruption tests. Use disposable test copies and enough free space.
- [ ] If Stashd is already installed, record history and a paused batch's progress **before updating**. Do not uninstall or clear data. A debug-key conflict must be reported rather than worked around by deleting valuable state.

## Core checks — both phones

| Done | Test | Expected result |
|---|---|---|
| [ ] | Install/update from the release APK | Correct version; existing same-key history, selections and paused queue remain. |
| [ ] | Welcome, sign-in and consent | Purpose and read-only scope are clear. Cancel/decline and retry without a crash; the intended Google account is used. |
| [ ] | Browse/select/review | Folder names open; checkboxes select; parent/shortcut overlaps do not produce duplicate downloads. Selection can be cleared without affecting Drive. |
| [ ] | Folder picker | Create/select a local subfolder, grant access, and return to review. Cancel the picker and retry safely. |
| [ ] | Decline notifications | Downloads and in-app controls still work. Enable notifications later and check Pause/Cancel plus notification body navigation. |
| [ ] | Complete the small folder | Supported files have correct paths/content. Google Docs and empty folders are omitted; skipped reasons/counts are clear. |
| [ ] | Verify downloaded bytes | Compare the downloaded binary/text to the originals; zero-byte file stays zero bytes. Also download it alone: successful completion shows 100%. No .stashdpart remains after a successful batch. |
| [ ] | Pause a larger file, then Resume | Progress remains stable while paused, partial bytes stay, and Resume completes byte-identically. Try Pause again immediately after Resume. |
| [ ] | Cancel during a later file | Completed files remain; unfinished partials disappear or pending cleanup explains how to recover. |
| [ ] | Network off/on | Work waits/retries without corrupting files. With unmetered-only enabled, a metered connection waits. |
| [ ] | Lock screen / use another app | Observe background progress or an explained recoverable state. Record default OxygenOS battery behavior before changing settings. |
| [ ] | System Stop / force-stop, then reopen | No silent restart after a user stop; saved work is recoverable through explicit Resume. |
| [ ] | Reboot during an unfinished batch | Reopen; completed files and queue remain, and Resume completes correctly. |
| [ ] | History / file opening | Correct counts and failures; individual files and destination open. Retry one/all failed files, Download again and Remove behave as described in the handbook. |
| [ ] | Skip existing / all unsupported | Existing files are not overwritten. An all-skipped batch does not claim that new files were saved. |
| [ ] | Guide and layout | Hide/replay the guide; test landscape and 200% text. Buttons remain reachable, scrolling works and explanations are readable. |
| [ ] | Motion and accessibility | Check normal and disabled/reduced animations; TalkBack labels/focus and progress are understandable. Record jank or dropped taps on the actual phone. |

On the PC, compare each original and the phone's downloaded copy (copied back over USB) with `Get-FileHash -Algorithm SHA256 'path-to-file'`. Matching filenames/sizes alone do not establish matching contents.

## Recovery and longer checks

- [ ] Revoke Stashd's Google grant in Google account connections, then Resume and reapprove. Do not send tokens or passwords.
- [ ] Sign out/switch account: old recent folders disappear; local files/history remain; paused work requires access through the selected account.
- [ ] Revoke/lose the destination grant. Restore the original folder and Resume; separately test choosing a different folder for unfinished files.
- [ ] Test insufficient space with disposable files; free space and recover. Resolve pending cleanup through Help.
- [ ] Test a multi-GB file and a large/deep folder; record throughput, battery impact and any unexplained stall. Check removable storage only if you intend to use it.
- [ ] Check that an update over a paused same-key installation resumes correctly. If this was a first install, record this check as **Not tested**, not Pass.

## Return the results

For each failure: app version; phone and Android/OS build; numbered reproduction steps; expected/actual behavior; network/storage conditions; screenshot or recording with private details removed; **Help → Export diagnostic summary** if available. Include whether files/history were preserved and whether retry recovered.

Google/domain approvals and signing-key backup are tracked in [PUBLIC-LAUNCH.md](PUBLIC-LAUNCH.md). A successful demo or emulator run does not complete these phone checks.
