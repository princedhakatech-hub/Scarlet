# SCARLET v0.0.18 — Termux Bridge, Category Gating, Media/Alarm/Usage/Clip/Files, Gestures & Tab History Control

- **Termux Bridge (`tx`):** Run Linux commands directly in Termux via `com.termux.RUN_COMMAND` (`tx <cmd>`, `tx status`, `tx setup`).
- **Category-Level Gating (`gate cat`) & 6 New Recipe Packs:** Instantly gate `social`, `entertainment`, `games`, or `all` (disabling is gated behind the long string). Adds `fin`, `nav`, `dev`, `edu`, `work`, and `util` starter packs via `cmd seed <pack|all>`.
- **Media & Volume CLI:** Zero-permission `vol [0..100|+|up|-|down]`, `mute`, `unmute`, `play`, `pause`, `next`, `prev`.
- **System Clock Alarms & Timers:** `alarm <HH:MM> [label]` and `remind <Nm|Ns|HH:MM> [label]` via `AlarmClock`.
- **Opt-In Screen-Time Tracker (`usage`):** `usage` & `usage setup` using `PACKAGE_USAGE_STATS` (never auto-requested; filters out ALL gated apps/games and shows only `(+N gated apps hidden)`).
- **In-RAM Clipboard History (`clip`):** Max 20 snippets strictly in RAM (never persisted; skips `EXTRA_IS_SENSITIVE` clips on API 33+). Supports `clip`, `clip use <n>`, `clip qr <n>`, `clip note <n>`, `clip clear`.
- **Upgraded `=` Calculator:** Percentages (`18% of 4500`, `4500 + 18%`), base conversions (`0xff`, `0b1010`, `255 to hex|bin|oct`), power `^`, and offline unit conversions (`km/mi`, `m/ft`, `cm/in`, `kg/lb`, `g/oz`, `c/f`, `l/gal`, `gb/mb`, `hr/min`, `min/sec`).
- **Terminal Gestures:** Pinch-to-zoom font scale (`sm`/`md`/`lg`), horizontal swipe left/right tab switching (`tab next`/`prev`, avoiding left drawer edge), and double-tap scrollback to toggle keyboard.
- **Local File Browser (`files`):** Lists internal `notes/`, `scripts/`, and `recipes.json` (`files open <n>`) plus SAF `files pick`/`dl`/`docs` (zero `MANAGE_EXTERNAL_STORAGE`).
- **Per-Tab Clear & History Management:** `tab prev`, `tab clear`, `tab clear <1..5>` (wipes only the targeted tab), plus `history` / `hist`, `history rm <n>`, and `history clear`.
