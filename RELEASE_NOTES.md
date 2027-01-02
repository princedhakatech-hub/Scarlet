# SCARLET v0.0.43 — 20x Pre-Indexed Merged Autosuggestion & Tappable Chip Engine

- **New `ScarletSuggestEngine.kt` (Pre-Indexed, < 1ms Cached, Zero Regex):**
  - **NEVER short-circuits apps behind commands!** Typing **`wa`** merges BOTH the `wa` command AND **`open whatsapp`**; typing **`wha`** shows **`open whatsapp`**; typing **`phone`** shows `phone` AND **`open phonepe`**.
  - **ALL multi-op subcommands surfaced immediately:** Typing **`tab`** shows `tab new | tab next | tab prev | tab close | tab clear | tab list | tab 1..5` (36 multi-op commands mapped!).
  - **5-tier smart ranking:** (1) exact subcommands of typed base command, (2) exact prefix command/alias/recipe/macro matches, (3) visible app prefix matches, (4) word-boundary & fuzzy subsequence matches (`phnp` → `open phonepe`, `whs` → `open whatsapp`), (5) substring matches.
  - **Context-aware args:** contacts (`call`/`sms`/`wa`/`contact`), notes (`note`), scripts (`script run|edit|rm`), visible apps (`open`/`info`/`gate`/`allow`/`allow-temp`), and `help`/`commands`/`man` (catalog + recipes + category slugs).
- **Both UI Layers Preserved & Upgraded (`TerminalView.kt`):**
  - **Layer 1:** Dim inline ghost text strictly AFTER the full-size red `█` cursor.
  - **Layer 2:** Fixed `24dp` horizontally scrollable strip with a **recycled 28-chip pool** (zero per-keystroke `addView()`!), color-coded (`EMERALD` apps, `AMBER` subcommands/help, `WHITE` commands, `SCARLET` calc), match count badge (`8>`), and **tap ANY chip** to fill that exact command/app immediately!
- **Security & Privacy Invariants:** Zero suggestions on lock screen, zero suggestions for `pass`/`pay`/`reply`, zero gated/hidden app or game names ever leaked.
- **Includes `v0.0.42` + `v0.0.41`:** Full command names inline under `[1]..[9]` in `help`, `[cmd] Dynamic Recipes` in `help all`, and v5 visual rescue migration (`prism background`, `inline suggestions`, `command timestamps` back `[ON]`).
