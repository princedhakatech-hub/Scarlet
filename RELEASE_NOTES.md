# SCARLET v0.0.33 — 2-Pass Diagnostic Audit Fixes

- **Fixed Bare-Domain Bug (`E105` vs `E202`):** `diagnoseMissingRecipe()` now checks `BARE_URL_REGEX` FIRST (incl. `example.com`, `github.com/user/repo`, `youtube.com/shorts`, `localhost:8080`, `.xyz`/`.uk`/`.gg`/`.tv` — safely excluding recipe packs `.go`/`.tg`/`.pay`/`.mesh`/`.sh`/`.docs`/`.incog`).
- **Fixed `msgs` Silent-No-Echo Bug:** Moved `terminalView.appendCommand(displayCmd)` and `history.add(...)` before the `msgs` early return so `msgs` / `msgs wa|tg|sms|mail` echo and record cleanly in history.
- **Sliding-Window Caret Alignment (`ScarletDiagnostics.format()`):** Long lines (>36 cols) now slide cleanly with `…` while preserving exact `~~~~` underline alignment and true column numbering.
- **Added `E102 UnknownSubcommand` (`did you mean:`):** Wired across `cmd` (`cmd lss` → `cmd ls`), `cmd seed`, `kb`, `history`, `clip`, and `files`, plus upgraded `open <missing>`, `locklen`, `= <bad>`, `cmd cat/rm/run/add` to full semantic cards.
- Only `comm` auto-seeds on first launch; zero new permissions; zero ABI churn.
