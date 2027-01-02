# SCARLET v0.0.35 — 3-Pass Backend Wiring & Feedback Audit Fixes

- **Fixed Critical `hotspot on|off` Shizuku Bug (`MainActivity.kt`):** Removed wrong `cmd wifi set-wifi-enabled` command that would have toggled **Wi-Fi** instead of Hotspot when Shizuku is installed. `wifi`/`data`/`bt` use `svc wifi|data|bluetooth`; `hotspot on|off` honestly opens the native tethering panel with clear manual-toggle note.
- **Fixed Silent Panel Fallback Failure (`MainActivity.kt`):** Checks return value of `actions.openSettingsPanel(panelArg)` inside the Shizuku fallback branch and reports `[err] <target> panel unavailable` if the panel cannot open.
- **Fixed Dropped Background `tx` Output While Locked (`MainActivity.kt`):** Queues up to 5 RAM-only background Termux results in `pendingTermuxResults` when `isLockVisible()` is `true` and drains them immediately on unlock.
- **Added 1-Tap `[COPY]` Quick Tool in Drawer (`ScarletDrawerView.kt`):** `[COPY] copy last output` wired directly to safe `copy last`.
- Full 3-pass audit verified: `64/64` Blood actions, `7/7` `@export`, `9/9` JNI `external fun`, `0` empty click/catch handlers, `0` `onDraw()` allocations, `0` `android.util.Log` calls, `0` unguarded `openHomeSettings()`, `0` forbidden permissions.
