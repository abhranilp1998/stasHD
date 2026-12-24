# Stashd Preview · 0.4.0-rc.4

## Release decision

Distribute the Android picker and sharing workflow as a GitHub prerelease. This lets people save real files without granting Stashd account-wide Drive access. Keep the direct Drive app on its own release track. The preview cannot browse or download a folder from a link alone.

| Entry point | Decision and trade-off |
|---|---|
| Files or Folder | Use Android’s [Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files). It grants a selected tree and its descendants where supported. Providers control availability. Android 11+ restricts certain roots, so suggest a subfolder such as Documents/Stashd. |
| Share from another app | Accept up to 100 readable files for review. [Android share grants](https://developer.android.com/reference/androidx/core/content/FileProvider) can expire when the receiving activity stack finishes. Keep access temporary and avoid a second full copy in app storage. For future retries, prefer Files. |
| Paste or share a Drive link | Open a validated link in Drive or a browser after a tap. Ask the user to select the actual files or share copies back. Available actions depend on the sending app. |
| Google Picker | A future option for individual files. [Mobile Google Picker](https://developers.google.com/workspace/drive/picker/guides/desktop-mobile-picker) supports folder selection with `drive.file`. Its documented result is the picked IDs. We cannot assume access to every existing descendant or arbitrary pasted link. |
| Direct Drive browser | Keep Google sign-in and [restricted `drive.readonly`](https://developers.google.com/workspace/drive/api/guides/api-specific-auth) in the separate main app. Public availability depends on eligibility, brand and [scope verification](https://developers.google.com/identity/protocols/oauth2/production-readiness/restricted-scope-verification). |

## Interaction design

**Save a copy** groups Source and Save to in order. Files and Folder have equal prominence. Opening a Drive link is secondary because it leaves the app. Shared files open a review with a temporary-access warning. Start download requires a selection and destination. The screen explains that a destination provider may sync copies elsewhere.

The app and [download site](../site/index.html) share the arrow mark, Outfit headings, Inter labels, dark surfaces, mint actions and blue accents. Explicit labels distinguish the preview, temporary access and recovery actions. A disabled Start button alone cannot explain a missing step, so each empty section also gives instructions. Verify legibility, focus order and reachability at 200% text on hardware.

## Acceptance and rollout

These are checks to perform. Record observed outcomes separately in [release evidence](DEPLOY.md).

1. **Prove the transfer.** Test nested files, duplicate names, unknown and zero sizes, a changed partial and a stalled read. Compare bytes independently and inspect skipped items and leftover temporary files. Measure extra reads on large cloud transfers.
2. **Exercise each entry point.** Try a real Drive provider, a second provider, single and multiple shares, expired access and invalid input. Verify links leave the app only after confirmation and never start a transfer. Check process death, network loss, storage pressure and revoked destination access on [both phones](PHONE-TEST-CHECKLIST.md).
3. **Verify distribution.** Rehearse an in-place rc.3 preview update with history and a paused batch. Keep the main app installed. On a clean commit with passing CI, [package and verify](RELEASING.md) version code 8. Publish only preview assets, then check the public APK digest and site links. Supersede a regression with a higher version code and the same signer.
4. **Keep production separate.** Android [discourages debug certificates for publishing](https://developer.android.com/studio/publish/app-signing). Limit this signer to testing. Follow [owner actions](PUBLIC-LAUNCH.md) for permanent signing, distribution registration, verified domain and support details, Google review, live consent and actual Drive transfers. Preview evidence cannot establish direct Drive acceptance.

See [architecture](ARCHITECTURE.md) for persistence, scheduling and verification.
