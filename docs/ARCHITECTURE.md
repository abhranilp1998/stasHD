# Stashd architecture

One Kotlin Android module contains the Compose UI, repositories, Room database and transfer engine. The [rc.4 preview plan](IMPLEMENTATION.md) explains the product and distribution choices.

```mermaid
flowchart TD
    A[Android picker] --> D[Review source and destination]
    B[Shared files] --> D
    C[Drive link in preview] --> X[Open externally after confirmation]
    E[Main app Google consent and Drive browser] --> D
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
- **Link.** Preview accepts selected drive.google.com file, folder and open links. It rebuilds an HTTPS URL with the identifier and optional resource key. A user tap launches a fresh external intent. This path creates no batch.
- **Direct Drive.** The main app uses Credential Manager and separate read-only authorization. `SourceRepository` routes Android identifiers to the provider and Drive IDs to the configured Drive repository. Signing out pauses direct Drive work, clears cached credentials, drafts and Drive listings, and retains history and saved files. [Clearing cached tokens differs from revoking Google access](https://developers.google.com/android/reference/com/google/android/gms/auth/api/identity/AuthorizationClient). Help links to Google account connections.

## Queue and storage

`DownloadController` records the picks and batch before scheduling. Only one batch is active, including paused work. Expansion deduplicates overlapping target IDs and shortcuts. Folder identities and a shared name reservation set keep similarly named files and folders distinct. One file runs at a time.

`FileDownloader` writes a `.stashdpart` through the destination provider. With a source MD5, it can request just the remaining range after refreshing metadata. Without a checksum, it reads the entire source to compute a reference, including the retained prefix, while writing only missing bytes. Resume can therefore consume additional bandwidth.

After closing the writer, the downloader reads the saved file through EOF, checks length and MD5, records verification details and renames the file. Recovery after a rename checks the final file against expected size and digest. The optional skip rule compares name and size only. Pause keeps partials. Cancel preserves completed files and records unsuccessful cleanup for Help.

Room v7 retains migrations from v4. Version 5 added legacy digest checkpoints, now ignored. Version 6 added finalization evidence and selected-parent IDs. Version 7 added retries, browser drafts and cleanup records. Only pre-download development schemas 1–3 use destructive fallback.

## Scheduling and packaging

Android sources without a network constraint use WorkManager so local copies can run offline. Shares omit the unmetered-only option because access is temporary. Network-constrained work prefers [user-initiated data transfer jobs](https://developer.android.com/develop/background-work/background-tasks/uidt) on Android 14+. Earlier versions and refused jobs use WorkManager. Both call the same runner. Startup recovery reconciles orphaned work and user stops. Notification actions route to the relevant Downloads screen for consent or recovery.

The non-debuggable preview uses its own application ID and a debug certificate. Gradle forces its Web client ID empty, and dependency injection selects only the Android provider. The main release requires permanent signing and a Web client ID. Demo uses a third package with sample data. See [release procedures](RELEASING.md).
