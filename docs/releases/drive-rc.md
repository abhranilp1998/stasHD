# Stashd 0.4.0-rc.1

Production hardening and a guided Compose experience. This remains a release candidate: public OAuth verification and physical-phone acceptance have not been completed.

- Serialized download controls and transactional History retry activation; independent persisted retry budgets; fresh metadata before new transfers; truthful retained-byte and skipped-file reporting.
- Atomic Pause/Cancel transitions prevent late expansion, retry, failure or completion from restarting stopped work. Pausing a batch that has already completed leaves it completed.
- Room v7 retains v4/v5/v6 queues/history, stores large browser selections outside Android saved state and journals pending cleanup.
- Stable SAF directory naming, checked partial deletion, visible cleanup/recovery and correct batch notification destinations.
- Guided first-use cards on real screens, replayable walkthrough, permission/privacy help, scrollable large-text layouts and motion that follows Compose/system duration scaling.
- Open saved files/destination, repeat completed downloads, current network waiting state and redacted diagnostic export.
- Frozen-source release checks, explicit asset allowlist, R8 mapping archive and minified CI verification with a disposable signing key.

See docs/PUBLIC-LAUNCH.md for owner actions, deliberate limits and phone acceptance. No sample/emulator result should be represented as live Google verification.
