# Stashd architecture

One Kotlin Android module contains the Compose UI, repositories, Room database and transfer engine. The [rc.4 preview plan](IMPLEMENTATION.md) explains the product and distribution choices.

```mermaid
flowchart TD
    A[Android picker] --> D[Review source and destination]
    B[Shared files] --> D
    C[Drive link in preview] --> X[Open externally after confirmation]
    C -->|Folder| E[Optional Google sign-in and Drive consent]
    E --> V[My Drive or linked folder]
    V --> D
    M -->|Finished picker or Drive batch| S[Confirm Sync now]
    S --> F
    D --> F[DownloadController and Room v7]
    F --> G[WorkManager or UIDT]
    G --> H[BatchRunner and SelectionExpander]
    H --> I[FileDownloader]
    I --> J[Read from provider or Drive API]
    J --> K[Write temporary file and verify saved bytes]
    K --> L[Rename and record completion in Room]
    L --> M[Downloads and History]
```

## Source identity and permissions

- **Picker.** Android returns document URIs for files or a tree. At Start, `PickerGrants` takes persistent read access and Room stores those URIs under `picker:documents`. Removing the last related record releases unused source-only grants. Providers can still revoke access. The destination has a separate persistent read/write grant.
- **Share.** The preview manifest advertises [SEND and SEND_MULTIPLE](https://developer.android.com/develop/ui/compose/sharing/receive). `IncomingShare` validates the stream list, grant flags and content URI shape. `PickerRepository` checks actual read access, including at Start. Only readable files qualify. Room stores file metadata and random `share:` IDs under `picker:share`. The URI map lives in memory until the batch ends or the process dies. A paused transfer needs a valid map and grant. Once access expires, cancel any active batch and share again. The UI and controller disable repeat and retry actions for finished shares.
- **Link.** Preview validates supported drive.google.com links. The external option rebuilds an HTTPS URL with the identifier and optional resource key. A folder can also open through the authorized Drive browser. Neither action starts a transfer.
- **Direct Drive.** Optional Google sign-in uses Credential Manager and separate read-only Drive authorization. From Home, **Browse My Drive** opens the account’s [root folder](https://developers.google.com/workspace/drive/api/guides/folder) without a pasted link. `SourceRepository` routes Android identifiers to the provider and Drive IDs to the configured Drive repository. Signing out pauses Drive work, clears cached credentials, drafts and Drive listings, and retains history and saved files. [Clearing cached tokens differs from revoking Google access](https://developers.google.com/android/reference/com/google/android/gms/auth/api/identity/AuthorizationClient). Help links to Google account connections.

## Manual sync

**History → Sync to device → Sync now** creates one new batch from a finished picker or Drive selection. A `sync:` prefix on the batch root preserves the policy across restarts. The saved picks retain their original IDs and access permissions.

The runner rescans selected folders and refreshes individual files. The downloader compares the planned name and numbered variants using Drive’s MD5 or a SHA-256 computed from the source. It counts each matched copy once per pass. A match skips the file. Changed content gets a numbered copy when the old name is taken. Existing copies survive renames and removals at the source.

Checking cloud files can consume bandwidth. The Drive API performs no uploads. A destination provider can transfer data to its own service. There is no periodic scheduler, reverse sync, deletion propagation or replay of temporary shares. The existing Room schema supports the new batch.

## Queue and storage

`DownloadController` records the picks and batch before scheduling. Only one batch is active, including paused work. Expansion deduplicates overlapping target IDs and shortcuts. Folder identities and a shared name reservation set keep similarly named files and folders distinct. One file runs at a time.

`FileDownloader` writes a `.stashdpart` through the destination provider. With a source MD5, it can request just the remaining range after refreshing metadata. Without a checksum, it reads the entire source to compute a reference, including the retained prefix, while writing only missing bytes. Resume can therefore consume additional bandwidth.

After closing the writer, the downloader reads the saved file through EOF, checks length and MD5, records verification details and renames the file. Recovery after a rename checks the final file against expected size and digest. The optional skip rule compares name and size only. Pause keeps partials. Cancel preserves completed files and records unsuccessful cleanup for Help.

Room v7 retains migrations from v4. Version 5 added legacy digest checkpoints, now ignored. Version 6 added finalization evidence and selected-parent IDs. Version 7 added retries, browser drafts and cleanup records. Only pre-download development schemas 1–3 use destructive fallback.

## Scheduling and packaging

Android sources without a network constraint use WorkManager so local copies can run offline. Shares omit the unmetered-only option because access is temporary. Network-constrained work prefers [user-initiated data transfer jobs](https://developer.android.com/develop/background-work/background-tasks/uidt) on Android 14+. Earlier versions and refused jobs use WorkManager. Both call the same runner. Startup recovery reconciles orphaned work and user stops. Notification actions route to the relevant Downloads screen for consent or recovery.

The non-debuggable preview opens on the picker and uses its own package and debug certificate. A Web client ID enables the Google flow but cannot establish Android client registration or account eligibility. Verify the preview package and signer independently of the permanent-key main app. Demo uses a third package with sample data. See [release procedures](RELEASING.md).
