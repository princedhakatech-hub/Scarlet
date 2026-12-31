# SCARLET v0.0.6 — End-to-End Connectivity Audit & Hardening

- Added `onRequestPermissionsResult()` handling so granting `READ_CONTACTS` automatically retries the pending `call`/`contact`/`sms`/`wa` command, and granting GPS confirms readiness for SOS
- Closed **Lock Screen isolation gaps**: strictly guarded `openConfig()`, `openEditor()`, `showOnboarding()`, `openDashboard()`, and `handleShareIntent()` with `prefs.isLocked` checks (shared text queues silently until unlocked!)
- Added explicit `ACTION_UNKNOWN` branch in `MainActivity.kt` (all 45 Blood action codes `0..44` explicitly handled) + `unalias`/`unmacro` missing-argument usage hints in Blood core and Kotlin fallback
- Added live header/divider theme re-tinting on `ScarletDashboardView`, `ScarletOnboardingView`, and `ScarletDrawerView`
- Tightened `ScarletBackup` import validation (key length/whitespace guards + 100-entry cap on aliases/macros)
