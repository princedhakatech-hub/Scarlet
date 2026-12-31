# SCARLET v0.0.2

- Fixed Lock Screen `-`/`SPACE` mismatch trap, added scrollable challenge area, per-character color coding, error shake, smooth progress bar, adaptive `S>` icon, and pure black Android 12+ splash screen
- Fixed Terminal scroll-snap on cursor blink by splitting scrollback from the active prompt, added mid-line `←`/`→` cursor editing, spacebar trackpad scrubbing, hold-to-repeat `BKSP`/arrows, multi-touch keyboard input, and 2-page symbol layers
- Upgraded Blood `0.0.28` core to route all commands (`0..21`) case-insensitively with multi-space collapse, inline unit tests, hardened per-thread JNI bridge, and circuit-breaker fallback guard
- Added live `1..6` app disambiguation, `torch` toggle with `TorchCallback`, `info <app>`, `diag`, `relock screen|5m|15m|30m|off` auto-relock, API 29+ quick panels, and live `TAB` app completion
- Hardened in-app self-updater (`update check --fresh`, single-line `%` progress bar, strict `APK File SHA-256`, HTTPS host allowlist, rotated cert check, age-aware cache cleanup) and 16 KB ELF page alignment in CI
