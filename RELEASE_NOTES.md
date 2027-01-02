# SCARLET v0.0.44 — Removed All 5 Bundled Presets & `preset` CLI

- **Removed Bundled Presets Completely (`ScarletConfigView.kt`, `MainActivity.kt`, `ScarletPrefs.kt`, `ScarletBackup.kt`):**
  - Removed the `presets` chip bar (`NORMAL`, `COMM`, `DEV (KB)`, `NIGHT`, `MINIMAL`), `applyPreset()`, `handlePresetCommand()`, `lastPresetId`, and `preset` entries from `ScarletSuggestEngine`, `TerminalView`, `ScarletCommandCatalog`, `README.md`, and `ScarletBackup` writer.
  - Legacy `last_preset` keys in older backup JSON files are safely ignored during restore.
  - Typing `preset` prints a clean hint: `"presets removed — adjust individual settings in `config` or run `kb shell|code`"`.
- **Clean Individual Settings Preserved:**
  - `config -> [UI]` now starts directly with `theme`, `prompt symbol`, `font scale`, `command timestamps`, `prism background`, `inline suggestions`, `hide status bar`, `zen mode`, `haptic feedback`, `vol-down = CTRL`, and `// KEYBOARD (INSIDE SCARLET)` (`utility row: SHELL/CODE`, `click sound`, `key popup`).
  - `kb shell` / `kb code` remain directly available.
- **Includes ALL of `v0.0.41` + `v0.0.42` + `v0.0.43`:**
  - v5 visual rescue migration (`prism background [ON]`, `inline suggestions [ON]`, `command timestamps [ON]`).
  - Full command names under `[1]..[9]` in `help` + `[cmd] Dynamic Recipes` in `help all`.
  - 20x pre-indexed `ScarletSuggestEngine` + recycled 28-chip tappable strip (`wa` → `wa` + `open whatsapp`, `tab` → ALL `tab` subcommands, zero hidden app leaks).
