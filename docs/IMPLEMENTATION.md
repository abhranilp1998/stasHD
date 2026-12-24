# Stashd Preview · 0.4.0-rc.4

## Release decision

Distribute a GitHub prerelease with Android’s picker as the default, optional Google authorization and one-way manual sync. Keep the [permanently signed rc.2](https://github.com/abhranilp1998/stasHD/releases/tag/v0.4.0-rc.2) installation separate. The preview’s Android OAuth client registration, tester eligibility and live consent remain unverified.

| Entry point | Decision and trade-off |
|---|---|
| Files or Folder | Use Android’s [Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files). It grants a selected tree and its descendants where supported. Providers control availability. Android 11+ restricts certain roots, so suggest a subfolder such as Documents/Stashd. |
| Share from another app | Accept up to 100 readable files for review. [Android share grants](https://developer.android.com/reference/androidx/core/content/FileProvider) can expire when the receiving activity stack finishes. Keep access temporary and avoid a second full copy in app storage. For future retries, prefer Files. |
| Paste or share a Drive link | Offer an external app or browser. For a folder, offer in-app browsing through optional Google authorization. A link alone grants no access and never starts a batch. |
| Google Picker | A future option for individual files. [Mobile Google Picker](https://developers.google.com/workspace/drive/picker/guides/desktop-mobile-picker) supports folder selection with `drive.file`. Its documented result is the picked IDs. We cannot assume access to every existing descendant or arbitrary pasted link. |
| Direct Drive browser | Eligible testers can try **My Drive** or a folder link after Google sign-in and separate [restricted `drive.readonly`](https://developers.google.com/workspace/drive/api/guides/api-specific-auth) consent. Verify the [Android OAuth client](https://developer.android.com/identity/authorization) for `com.abhranil.stashd.preview` and its own signing SHA-1. Public use requires eligibility, branding and [scope review](https://developers.google.com/identity/protocols/oauth2/production-readiness/restricted-scope-verification). |
| Sync to device | Reuse a finished picker or Drive selection for one fresh scan per request. Compare contents and keep changes as numbered copies. This costs reads and disk space but protects previous versions. Temporary shares cannot be replayed. |

## Interaction design

**Save a copy** puts Files and Folder first. **Google Drive → Continue with Google** makes the account choice explicit before read-only consent. Shared files open a review with a temporary-access warning. Start requires a selection and destination. **History → Sync to device → Sync now** keeps each refresh deliberate. There is no scheduled or two-way sync. The Drive API reads only. A cloud destination may sync saved files elsewhere.

The app and [download site](../site/index.html) share the arrow mark, Outfit headings, Inter labels, dark surfaces, mint actions and blue accents. Explicit labels distinguish the preview, temporary access and recovery actions. A disabled Start button alone cannot explain a missing step, so each empty section also gives instructions. Verify legibility, focus order and reachability at 200% text on hardware.

## Acceptance and rollout

These are checks to perform. Record observed outcomes separately in [release evidence](DEPLOY.md).

1. **Prove the transfer.** Test nested files, duplicate names, unknown and zero sizes, a changed partial and a stalled read. Compare bytes independently and inspect skipped items and leftover temporary files. Measure extra reads on large cloud transfers.
2. **Exercise each entry point.** On [both phones](PHONE-TEST-CHECKLIST.md), try providers, shares, links and optional sign-in. Check cancellation, ineligible accounts and revoked consent. Repeat sync after a same-size edit, addition and removal. Verify old copies survive, unchanged files do not multiply and expired shares require fresh input.
3. **Verify distribution.** Rehearse an in-place rc.3 preview update with history and a paused batch. Keep the main app installed. On a clean commit with passing CI, [package and verify](RELEASING.md) version code 8. Publish only preview assets, then check the public APK digest and site links. Supersede a regression with a higher version code and the same signer.
4. **Keep production separate.** Android [discourages debug certificates for publishing](https://developer.android.com/studio/publish/app-signing). Limit this signer to testing. Follow [owner actions](PUBLIC-LAUNCH.md) for permanent signing, distribution registration, verified domain and support details, Google review, live consent and actual Drive transfers. Preview evidence cannot establish direct Drive acceptance.

See [architecture](ARCHITECTURE.md) for persistence, scheduling and verification.
