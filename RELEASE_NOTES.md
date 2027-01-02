# SCARLET v0.0.37 — Plain-English `README.md` & GitHub Release Changelog Button

- **Full Beginner-Friendly `README.md`:** Added a complete, plain-English guide in the repo root covering every feature, command tables, the `comm`-only day-one recipe engine (`cmd`), diagnostic error codes (`E101–E501`), Termux/Shizuku, custom Hacker Keyboard, honest Android limits, exact language breakdown, and GitHub Actions build instructions.
- **GitHub Release Changelog Button (`[LOG]` / `[FULL LOG]`):**
  - **Before update:** Split the amber update banner into `[INSTALL]` (left) and a bordered **`[LOG]`** button (right) that opens that exact GitHub release page.
  - **Right after update:** Shows a sleek **`UPDATED -> vX.Y.Z   [FULL LOG]   [×]`** banner that auto-hides after **15 seconds** (or dismisses instantly on `[×]`), plus a 1-line scrollback tip.
  - **Always available later:** Permanent **`release changelog`** (`[LOG]`) row inside **`config` → `[SYS]`**, plus CLI commands **`update log`**, **`update notes`**, **`update changelog`**, and **`changelog`** (prints cached release bullets and opens the validated GitHub URL).
- **Fail-Closed URL Validation (`ScarletUpdater.kt`):** Only opens URLs matching `https://github.com/princedhakatech-hub/Scarlet/releases/` (no whitespace, `@`, or backslashes).
- **Preserves `v0.0.36` & `v0.0.35`:** Keeps `seedCommPackIfNeeded()` (only `comm` auto-loads), all `E101–E501` counter-audit fixes, hotspot Shizuku fix, panel feedback, Termux queue, Drawer `[COPY]`, zero third-party runtime deps, and zero new permissions.
