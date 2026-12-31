# SCARLET v0.0.7 — 9 Bug Fixes from Independent Audit

- Fixed `.scar` script self-recursion stack-overflow risk with global `activeScriptDepth` cap (`MAX_SCRIPT_DEPTH = 4`) and fixed `$ab` vs `$a` variable prefix collision via regex interpolation
- Fixed `notif clear <id>` index mismatch by assigning sequential IDs post-filter and caching a thread-safe `id -> key` snapshot
- Fixed Share Sheet silently dropping `"text/plain; charset=utf-8"` intents (`startsWith("text/plain")`)
- Requested SOS location permission proactively on `sos set <num>` so GPS coordinates are ready before an actual emergency
- Added Android 14/15 SELinux W^X (`EACCES`) diagnostic guidance in `ScarletShizuku.kt`
- Wired `config` Control Center's backup button to full SAF `export` (`scarlet-backup.json`) and capped imported notes/scripts at 100 entries each
- Fixed `ScarletOnboardingView` custom `locklen` cycling + added dedicated Step 5 auto-relock row; added dirty-exit confirmation & cursor auto-scroll in `ScarletEditorView`
- Re-tinted `ScarletQrOverlayView` caption on theme switches, updated fallback version strings to `0.0.7`, and added WhatsApp country-code tip
