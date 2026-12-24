# Stashd implementation and system design

## Release goal

A user can install the app beside the signed release, choose real files or a folder, choose a separate destination, and save byte-accurate copies. The app shows progress and recovery, keeps completed files and lets the user reopen them. Existing Drive folder links continue to use Google's read-only API on registered builds.

| Phase | Work | Evidence required |
| --- | --- | --- |
| 1. Establish the baseline | Compare the GitHub release to the pinned certificate, hashes, version and source. Launch it separately. | The public APK launches and a cancelled Google prompt returns to the app. |
| 2. Connect sources | Keep Google calls off the UI thread, reject stale credentials and add Android document selection. | A real provider can supply files and a directory. No Google token or sample data is needed for picker selections. |
| 3. Persist and recover | Share the planner, Room queue, workers and destination code. Preserve partial ownership and give users a route back to blocked downloads. | Test interrupted writes, resumed ranges, retries, cleanup, and final file bytes. |
| 4. Ship a preview | Build the non-debuggable preview with the debug certificate, its own package ID, and an explicit preview label. | Install without removing the public version. Compare source and destination, including nested and empty files. |
| 5. Promote separately | The owner tests direct OAuth and hardware, then uses the existing release key on reviewed source with passing CI. | Complete the [phone checklist](PHONE-TEST-CHECKLIST.md) and [public launch review](PUBLIC-LAUNCH.md). |

## Data path

```mermaid
flowchart TD
    A[Drive link and Google consent] --> B[Drive REST v3]
    C[Android document picker] --> D[Read grants for files or a tree]
    B --> E[Selection and destination review]
    D --> E
    E --> F[DownloadController and Room v7]
    F --> G[UIDT or WorkManager]
    G --> H[BatchRunner and SelectionExpander]
    H --> I[SourceRepository]
    I --> B
    I --> D
    H --> J[FileDownloader]
    J --> K[Destination tree and temporary file]
    K --> L[Verify and rename]
    L --> F
    F --> M[Downloads, History and notifications]
```

The provider owns account access in picker mode. A cloud provider must be installed and signed in to offer its files. Providers decide whether they expose folder trees. A selected tree includes its descendants. Stashd stores source read grants when the user starts a batch and keeps them while History needs them for retry or repeat. The destination has its own read/write grant. Removing the last reference releases unused read-only grants.

Room stores Android document URIs in the existing item and task identifiers. Google IDs cannot contain a URI scheme. The router sends only picker URIs to Android and keeps direct link resolution on Drive. No new backend, remote file store, or database migration is needed. Both modes share name allocation, duplicate removal, cancellation, finalization and recovery. One batch runs at a time.

## Operations

One Android engineer can build and verify the preview. The Google project owner and a phone tester can perform the two remaining acceptance tracks in parallel. The preview does not interrupt installed users. An update of the release package must use the permanent certificate and a higher version code. If a release regresses, issue another same-key update and retain user data. Check redacted diagnostics for repeated pauses, failed saves and pending cleanup after rollout. See [verification evidence](DEPLOY.md) for the boundary between tested behavior and outstanding work.
