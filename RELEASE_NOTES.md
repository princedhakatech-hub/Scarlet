# SCARLET v0.0.32 — Universal Diagnostic & Error Engine

- **Universal PowerShell/Rust-Style Diagnostics (`ScarletDiagnostics.kt`):**
  - Compact mobile OLED error cards with semantic color coding, exact column number, and **`~~~~` caret underline** aligned directly under the offending token.
  - **`E101 CommandNotFound`** — Levenshtein edit-distance + Blood `scarlet_fuzzy_score` `did you mean:` suggestions across built-ins, aliases, macros, and saved recipes.
  - **`E105 BareUrl`**, **`E106 BareMath`**, **`E107 BarePhone`**, **`E108 LinuxCommand`**, **`E109 SyntaxError`** (`;` vs `&&`, unclosed `"`).
  - **`E201 UnseededPack`** (`fin`, `nav`, `dev`, `edu`, `work`, `util` → tells you to run `cmd seed <pack>`), **`E202 RecipeNotFound`**, **`E203 InvalidRecipeId`**, **`E204 InvalidRecipeType`**.
  - **`E301 MissingArgument`**, **`E302 InvalidArgument`**, **`E401 AppNotInstalled`**, **`E402 PermissionRequired`**, **`E403 StaleIndex`**, **`E501 BlockedByGate`**.
- **Fixed Ugly `cannot launch android` Bug:** `comm.mesh` and other `app` recipes now check `isPackageInstalled(pkg)` first and emit **`E401 AppNotInstalled`** naming the full package (e.g., `offline mesh chat (Briar) (org.briarproject.briar.android)`) with exact `cmd add <id> app <pkg>` rebind tip.
- Only `comm` auto-seeds on first launch (other packs stay manual as requested). Zero new permissions, zero ABI churn.
