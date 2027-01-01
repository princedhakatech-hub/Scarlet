# SCARLET v0.0.8 — Keyboard Overhaul & Auto-Update Fix

- Redesigned `Mode.LOCK` keyboard into a clean 5-row layout with zero duplicate keys, taller thumb-friendly keys, and a real visible `SPACE` key (`CLR` on Scarlet's lock screen; `SYM` symbol cycling on system password fields)
- Eliminated duplicate keys across all `SHELL` / `CODE` / `SYM1` / `SYM2` layouts and renamed cryptic `[____]` spacebar label to `SPACE` (keeping horizontal cursor trackpad scrub)
- Added quiet background auto-update check on launch, unlock, and resume (5-minute ETag cooldown) with `[update] vX.Y.Z available` notice in console
- Added one-tap `check update` / `[UPDATE -> vX.Y.Z]` row inside `config` Control Center
- Auto-resumes verified cached APK installation immediately after granting `Install unknown apps` permission, with `Intent.ACTION_INSTALL_PACKAGE` fallback
- Fixed `Signing Cert SHA-256` extraction in `.github/workflows/release.yml` and added strict 64-hex validation
