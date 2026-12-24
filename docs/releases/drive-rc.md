# Stashd 0.4.0-rc.3

Production hardening and a guided Compose experience. This remains a release candidate: public OAuth verification and physical-phone acceptance have not been completed.

- Serialized download controls and transactional History retry activation; independent persisted retry budgets; fresh metadata before new transfers; truthful retained-byte and skipped-file reporting.
- Atomic Pause/Cancel transitions prevent late expansion, retry, failure or completion from restarting stopped work. Pausing a batch that has already completed leaves it completed.
- Room v7 retains v4/v5/v6 queues/history, stores large browser selections outside Android saved state and journals pending cleanup.
- Stable SAF directory naming, checked partial deletion, visible cleanup/recovery and correct batch notification destinations.
- Guided first-use cards on real screens, replayable walkthrough, permission/privacy help, scrollable large-text layouts and motion that follows Compose/system duration scaling.
- Open saved files/destination, repeat completed downloads, current network waiting state and redacted diagnostic export.
- Frozen-source release checks, explicit asset allowlist, R8 mapping archive and minified CI verification with a disposable signing key.

See docs/PUBLIC-LAUNCH.md for owner actions, deliberate limits and phone acceptance. No sample/emulator result should be represented as live Google verification.


rc.3 adds optional Android file and folder selection, offline local copies, source permission cleanup, main-thread Drive fixes, safer recovery and History access. Version code 7 updates the existing permanent-key installation. Stashd Preview uses a different package and remains separate.

Start here: [User handbook](https://github.com/abhranilp1998/stasHD/blob/v0.4.0-rc.3/docs/USER-GUIDE.md) · [Phone testing checklist](https://github.com/abhranilp1998/stasHD/blob/v0.4.0-rc.3/docs/PHONE-TEST-CHECKLIST.md). Both are also attached with checksums. Run the checklist on the Android 16 OnePlus and Android 13 phone; report Pass / Fail / Blocked with device and app versions.

The release is built from merged main after successful CI. build-info.json identifies the exact source commit; the APK retains the permanent signing key. Current automated results are linked from the release commit's GitHub Actions. Live Google authorization and physical-phone acceptance remain unconfirmed here.
