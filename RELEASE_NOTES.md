# SCARLET v0.0.22 — Phase 1 Hotfix (`TerminalView` init crash)

- **Critical Fix:** Moved `rebuildBottomBar()` after `imeView` initialization inside `TerminalView.init` (fixes `NullPointerException: ScarletImeView.getVisibility()` crash on launch in `v0.0.21`).
- Preserves everything from Phase 1 (`v0.0.21`): `ACCESS_NETWORK_STATE` (`WIFI`/`5G`/`4G` telemetry fix), Split-Complementary Editorial Dark palette, interactive tab bar (`[1]`, `2`, `3`, `+`), tappable update banner, welcome card, clickable bottom action bar, `wifi`/`data`/`hotspot`/`bt`/`airplane`/`location` commands, and single-match contact auto-action.
