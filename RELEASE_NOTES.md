# SCARLET v0.0.39 — Live-Device Hotfixes (`zenMode`, Removed `FOCUS`, Stuck Banner & Rescue Migration)

- **Removed `FOCUS` Preset & Added Safe `NORMAL` / `RESET` Preset:**
  - Completely removed `"focus"` from `ScarletPrefs`, `ScarletBackup`, `ScarletDrawerView`, `MainActivity`, and `ScarletCommandCatalog`.
  - Added one-tap **`NORMAL`** (`preset normal` / `preset reset`) to restore `blood` theme, `md` font, `SHELL` keyboard, `zenMode = false`, empty HUD, timestamps, prism bg, preview bar, popup, and `blood` sound — without EVER weakening gates, `autoGateGames`, `challengeLength`, or `relockPolicy`.
  - **Zero presets set `zenMode = true`!** `DEV (KB)` clearly labels its keyboard switch and notes how to return to `SHELL` instantly.
- **Fixed Blank Screen Trap in `zenMode` (`TerminalView.kt`):**
  - `setZenMode()` no longer hides `scrollView` (`View.INVISIBLE`). Active prompt, cursor, typed text, and latest 4 output lines stay **100% visible**; zen mode only hides older scrollback history.
  - Updated `config` subtitle to `"hide old history (keeps prompt visible)"`.
- **Fixed Stuck Post-Update `UPDATED -> vX.Y.Z [FULL LOG]` Banner (`MainActivity.kt`):**
  - Added wall-clock `postUpdateExpiresAtMs` deadline so `onResume()` hides the banner immediately if 15s elapsed while paused/asleep, or reschedules the remaining duration cleanly.
- **One-Time Rescue Migration (`ScarletPrefs` `CURRENT_CONFIG_VERSION = 4`):**
  - Automatically resets trapped `zenMode = false`, `keyboardMode = "shell"`, clears `"DEEP FOCUS"` pinned HUD and `"focus"` preset on upgrade without touching security gates or lock settings.
- **Tap-to-Clear Pinned HUD:** Tapping the top `HUD :: ...` bar clears pinned text cleanly (`timer` / `TMP` countdowns stay protected).
