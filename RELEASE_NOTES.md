# SCARLET v0.0.42 — Show ALL Possible Commands in Hints & `help`

- **Scrollable ALL-Matches Hint Strip (`TerminalView.kt`):**
  - Replaced `.take(4)` truncation with a fixed `24dp` `HorizontalScrollView` strip showing the exact match count + **ALL matching commands/apps** (`hint (14) -> cmd | clip | clear | call | ...`). Zero layout bounce, zero typing lag, full-size red `█` cursor preserved.
  - `mergedCompletions()` now includes **all command names & aliases from `ScarletCommandCatalog.ENTRIES`** alongside `tabBuiltins` and installed recipes (`comm.*`, etc.), so zero valid commands are ever missing.
- **Smart `help` / `commands` / `?` / `man` Ghost Hints:**
  - Typing `help` / `commands` / `?` shows inline ghost text **`  → [1-9 | all | <cmd>]`** right after the big red `█` cursor and lists all category slugs in the scrollable hint strip.
  - Typing `help <partial>` or `man <partial>` autocompletes against all catalog command names, aliases, category slugs, and installed recipes.
- **ALL Possible Commands Listed Right Inside `help` (`ScarletCommandCatalog.kt`):**
  - `help` menu (`buildMenu`) now prints every actual command name inline under each `[1]..[9]` category header (`open · apps · info · cam · dialer`, etc.) plus installed dynamic recipes (`comm.*`).
  - `help all` / `commands all` (`buildAllCompact`) now appends a **`[cmd] Dynamic Recipes (N)`** section listing every installed recipe (still keeping **only `comm`** auto-seeded on day one).
- **Includes `v0.0.41`:** v5 visual rescue migration (`prism background`, `inline suggestions`, `command timestamps` back `[ON]`) and Fish/PowerShell inline ghost-text autosuggestions.
