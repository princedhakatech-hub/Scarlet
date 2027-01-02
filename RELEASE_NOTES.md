# SCARLET v0.0.41 — Restored Prism Background & Real Inline Ghost-Text Autosuggestions

- **One-Time Visual Rescue Migration (`ScarletPrefs` `CURRENT_CONFIG_VERSION = 5`):**
  - Restores **`prism background` (`ON`)**, **`inline suggestions` (`ON`)**, and **`command timestamps` (`ON`)** that were left stuck `[OFF]` by old `v0.0.38` presets (`FOCUS`/`MINIMAL`/`NIGHT`).
  - Never touches `gated_packages`, `autoGateGames`, `challengeLength`, or `relockPolicy`.
- **Fish / PowerShell-Style Inline Ghost-Text Autosuggestions (`TerminalView.kt`):**
  - Shows dim inline suggestion text **strictly AFTER the full-size red `█` cursor** when typing at end of line (keeps cursor 100% full-size!).
  - Supports `= <expr>` live math (`= 2+2█  → 4`), app verbs (`open wa█tsapp`, `info`, `gate`, `allow`, `allow-temp`), command/recipe prefix completions (`up█date`), and bare-word visible app/command matches (`phone█  → open phonepe`).
  - **Privacy & security safe:** Zero suggestions on lock screen, zero suggestions for `pass`/`pay`/`reply`, zero gated/hidden app or game names ever leaked.
  - Press **`TAB`** (or tap the bottom suggestion strip) to accept directly. Fixed `24dp` strip height keeps typing buttery smooth with zero bounce.
- **Clearer Control Center Label (`ScarletConfigView.kt`):** Renamed `"live preview bar"` to **`"inline suggestions"`** (`"ghost text after cursor + match strip"`).
