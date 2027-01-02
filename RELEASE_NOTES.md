# SCARLET v0.0.21 — Phase 1 UI Overhaul, Telemetry `WIFI/5G` Fix & Connectivity Toggle Commands

- **Fixed `49% OFF` Telemetry Bug:** Added `<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />` (normal install-time permission, zero runtime popup) so `WIFI` / `5G` / `4G` / `3G` display accurately instead of silently catching `SecurityException`.
- **Split-Complementary Editorial Dark Palette:** Upgraded all 5 themes (`blood`, `crimson`, `ember`, `sunlight`, `hud`) with warm ivory commands (`#F5F2F2`), platinum ash body output (`#C9BFC1`), muted graphite-rose meta (`#705E61`), muted sage-emerald `[ok]`/`WIFI`/`⚡` (`#48C78E`), warm brushed gold `[warn]`/`[update]`/`TMP` (`#E6A23C`), and scarlet prompt/errors (`#FF2A3C`).
- **Upgraded Terminal Shell (`TerminalView`):**
  - Color-coded telemetry strip with `·` separators.
  - Real interactive tab bar (`[1]`, `2`, `3`, `+`) with hairline divider & top scrollback padding (tap any chip to jump directly; long-press to clear that single tab).
  - Tappable brushed-gold update banner right below HUD when a newer release exists.
  - Command block spacing, distinct semantic tags (`[ok]`/`[warn]`/`[err]`/`[1]..[6]`), and whisper-dim right-aligned command timestamps (`cmdTimestamps`, default `ON`).
  - Minimal empty-session welcome card with 4 clickable shortcuts (`apps`, `msgs`, `pay`, `commands`).
  - Real clickable bottom action bar (`[CONFIG]` · `[GUIDE]` · `[DRAWER]` · `[LOCK]` · `[KB]`) that transforms into contextual buttons (`[1]..[N] [CANCEL]` or `[YES] [NO]`) during pickers/confirmations.
- **Connectivity Toggle Commands:** Added `wifi on|off`, `data on|off`, `hotspot [on|off]`, `bt on|off`, `airplane`, and `location` — uses Shizuku/rish (`svc`) when installed & permitted, otherwise cleanly opens the exact Android panel/tethering screen with zero fake claims.
- **Contact Matching Preference:** Restored instant action when a contact search returns a single match (or a single exact match among multiple rows), while keeping `contactAliases` (`contact set/list/rm`) first and the full 250-row ranking.
