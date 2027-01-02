# SCARLET v0.0.20 — Real-Device `call mom` Fix, Contact Aliases & Full-App Logical Safety Audit

- **Fixed `call mom` Calling the Wrong Person (3 Root Causes):**
  - `ScarletContacts.searchContacts()` now scans up to **250** matching rows BEFORE sorting (no longer truncated alphabetically at 12 rows!) and ranks `exact -> word-boundary (\bmom\b) -> prefix -> substring`.
  - Never silently auto-dials/SMS/WhatsApps a non-exact substring hit (even if `matches.size == 1`)! Always shows `[1] Name (Phone)` confirmation picker unless matched by exact name, contact alias, or direct phone number.
  - Added persisted **contact nicknames** (`contact set <alias> <num|name>`, `contact list`, `contact rm <alias>`), checked FIRST in `call`/`sms`/`wa`/`contact` and synced in `scarlet-backup.json` (`contact_aliases`).
- **Full-App Logical Vulnerability Fixes:**
  - `SystemActions.resolveInstalledApp()` only auto-executes on exact label/package match; non-exact/fuzzy single hits now require `[1]` confirmation across `open`, `info`, `gate`, `allow`, and `allow-temp`.
  - `ScarletNotifService` (`reply <id>` / `notif clear <id>`) no longer silently falls back to a fresh notification query on stale IDs.
  - `switchToSession()` & `tab new`/`close` clear pending pickers (`clearPendingMatches()`), and `clearPendingMatches()` clears stale `pendingPermRetry`.
  - `executeRecipeConfirmed()` passes `tempUnlocks` for `"app"` / `"shortcut"` recipes so `allow-temp` works consistently.
  - `ScarletRecipes.substituteTemplate()` uses single-pass regex replacement (prevents placeholder injection across args).
  - `handleAlarmCommand()` guards `remind` duration bounds (`1..1440m` / `1..86400s`) before multiplying to prevent `Int` overflow.
  - `handleTempAllowCommand("cancel")` prefers exact package/label match over substring `contains()`.
  - `handleFilesCommand("open")` verifies file existence before launching editor.
  - `applyGateChange(add = false)` honestly warns when removing an app that remains auto-gated as a game.
