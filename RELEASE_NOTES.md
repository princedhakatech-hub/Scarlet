# SCARLET v0.0.38 — Slide-Out Drawer Overhaul & Workspace Presets

- **Animated, Cutout-Safe Slide-Out Drawer (`ScarletDrawerView.kt`):**
  - Smooth slide-in/out (`170ms`/`150ms`, respects `ScarletPalette.animationsEnabled`), proportional backdrop fade, and horizontal left-swipe drag-to-close with velocity fling.
  - `WindowInsets` (`systemBars() | displayCutout()`) clears punch-hole cameras and bottom gesture bars.
  - Mini v1 Scarlet Prism header (`[×]` close) and sticky inset-safe bottom footer dock: `[GUIDE] · [CONFIG] · [LOG] · [LOCK]`.
  - Reusable `StateListDrawable` press highlights across rows and chips, dynamically themed on every open.
- **Tappable Live Telemetry & Conditional Update Card:**
  - Shows `BAT X%[⚡] · WIFI/DATA (speed) · RAM XG` + active badges (`AP`, `BT+`/`BT`, `HP`, `SIL`/`VIB`); taps straight into `stats`.
  - Shows `UPDATE vX.Y.Z` with split `[INSTALL] | [LOG]` pills only when an update is waiting.
- **One-Tap Tighten-Only Workspace Presets (`// PRESETS` & `preset <id>`):**
  - `FOCUS`, `COMM`, `DEV`, `NIGHT`, and `MINIMAL` (persisted via `last_preset` in backups).
  - **Security invariant:** Presets NEVER remove gated apps, disable `autoGateGames`, shrink `challengeLength`, or set `relockPolicy = "off"`.
- **Upgraded Sessions, Pinned Quick Commands & Zero-Leak Status Pills:**
  - `// SESSIONS (N/5)` with `[+ NEW]`, privacy-redacted last command preview + line count, inline `[CLR]` and `[×]`.
  - `// PINNED` customizable 2-column grid (max 6, synced in backups via `pinned_drawer_cmds`, CLI `pin [list|add|rm|clear]`).
  - `// STATUS` live pills (`TEMP`, `GATED` count-only with zero hidden names leaked, `MSGS`, `USAGE`, `TERMUX`, `SHIZUKU`).
  - `// WORKSPACE` hub: Notes (up to 8 + `[+ NEW]`), `.scar` Scripts (up to 5 + `[RUN]`/`[ALL]`), Recipes (`[LS]`/`[CATS]`, keeping only `comm` auto-seeded), and Files (`[ALL]`/`[DL]`).
