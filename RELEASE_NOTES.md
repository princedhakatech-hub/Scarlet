# SCARLET v0.0.23 — Phase 2: 4-Tab Control Center & Full Backend Wiring

- **4-Tab OLED Control Center (`config`):** Rebuilt `ScarletConfigView` into **`[UI]` · `[LOCK]` · `[TOOLS]` · `[SYS]`** — zero endless scrolling, 2-line rows (title + subtitle), Split-Complementary semantic badge colors (`EMERALD_OK` `[ON]`/`[OK]`, muted `BADGE_OFF` `[OFF]`/`[NONE]`, crimson `[GATED]`, brushed-gold `[SETUP]`/`[TMP]`/`[UPDATE]`), and removed faint right-edge scrollbar artifact.
- **Inline Prompt Symbol Presets:** Tap `>`, `$`, `₹`, `λ`, `&`, `#` directly inside `[UI]` tab.
- **Live Backend Status Wiring (`[LOCK]` & `[TOOLS]`):** Shows live counts & status for **Contact Aliases**, **Dynamic Recipes**, **Termux Bridge**, **Notification Access**, **Usage Access**, **Default UPI App**, **Temp Unlocks**, **Category Quick-Gates** (`social`/`entertainment`), and **Storage (`df`)**. All weakening toggles remain gated behind `onRequireGate(...)`.
- **Live-Phone Polish Fixes (spotted on `v0.0.22` vivo V2240 screenshots):**
  - Reset contextual bottom bar back to `CONFIG | GUIDE | DRAWER | LOCK | HIDE KB` immediately after picking a Command Guide category.
  - Clean 2-line Command Guide menu layout (zero awkward `padEnd` mid-word wrapping on 1080p!).
  - Single-line startup banner (`SCARLET v0.0.23 [blood native]`).
  - Added extra top scrollback padding so text never kisses the top hairline.
