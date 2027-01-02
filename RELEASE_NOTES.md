# SCARLET v0.0.40 — Drawer Removed, Onboarding Bypass Fixed & Config Reorganized

- **Removed Slide-Out Drawer Completely (`-800+` lines):**
  - Deleted `ScarletDrawerView.kt`, `openDrawer()`, `pin` CLI, `pinned_drawer_cmds` backup writer (legacy backups safely ignored), and left-edge `systemGestureExclusionRects` — restoring clean full-edge Android back gestures!
  - Bottom bar simplified to 4 crisp buttons: **`CONFIG` | `GUIDE` | `LOCK` | `HIDE KB`**.
  - Tapping the top-left `scarlet:~` header now opens **`stats` dashboard**; **`CTRL+d`** opens **`config`**.
  - `ACTION_DRAWER = 30` remains reserved in Blood/JNI ABI (`64/64` intact); typing `drawer` prints a clean hint pointing to `CONFIG`, `GUIDE`, or `commands`.
- **Fixed Critical Security Bypass in `setup` (`ScarletOnboardingView.kt`):**
  - Removed unguarded Step 4 (`Lock string length`) and Step 5 (`Auto-relock policy`) cycling.
  - Only Steps 1–3 (`Default Home Launcher`, `System-wide Scarlet IME`, `Install unknown apps`) remain in onboarding, with a clear note pointing lock settings to gated `config -> [LOCK]`.
- **Reorganized Control Center (`ScarletConfigView.kt`):**
  - **`[UI]`:** Added 5-chip **`presets`** row (`NORMAL | COMM | DEV (KB) | NIGHT | MINIMAL`, zero `zenMode=true`, zero gate weakening) + **`// KEYBOARD (INSIDE SCARLET)`** section.
  - **`[TOOLS]`:** Added **`// PERMISSIONS & BRIDGES`** (`msgs`, `usage`, `termux`, and **new `shizuku bridge (sh)`**) + **`// WORKSPACE`** (`diagnostics & stats`, `notes`, `scripts`, `files`).
  - **`[SYS]`:** Renamed IME toggle clearly to **`system-wide keyboard (for other apps)`**.
- **Dead Code & Catalog Cleanup:**
  - Deleted unused `ScarletPrefs.exportConfigJson()`.
  - Merged `exit-launcher` into `normal`, removed `"code"` from `note` aliases, moved `net` into Category `[5] Hardware, Network & Quick Settings` (`1 -> 9` strictly ordered), and removed `drawer`/`pin`.
