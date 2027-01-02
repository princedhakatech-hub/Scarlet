# SCARLET v0.0.36 — Counter-Audit Fixes (`E402`, `E501`, Subdomains & Case-Insensitive Carets)

- **Wired Both Previously Dead Diagnostic Helpers (`MainActivity.kt`):**
  - `E402 PermissionRequired` now fires on Notification Listener off (`msgs`/`notif`), Usage Access off (`usage`), and denied `READ_CONTACTS`.
  - `E501 BlockedByGate` now fires cleanly when a lock/gate is cancelled before completion.
- **Upgraded `BARE_URL_REGEX` (`ScarletDiagnostics.kt`):** Now detects multi-label subdomains, multi-part TLDs, ports & query strings (`mail.google.com`, `en.wikipedia.org`, `docs.github.com`, `api.example.com:8443`, `example.co.in`, `example.com?q=1` → **`E105 BareUrl`**) while still keeping recipe packs (`.go`, `.tg`, `.pay`, `.mesh`, `.sh`, `.docs`, `.incog`) safe!
- **Case-Insensitive Carets Across All 6 Helpers:** `COMM.MESH`, `CMD ADD BAD`, etc. now underline the exact token instead of defaulting to `col 1`.
- **Escaped Quotes `\"` & Parenthesized Phones:** Fixed quote-parity and `;` scanning to skip `\"`, and extended `BARE_PHONE_REGEX` for `(555) 123-4567`.
- **Upgraded More High-Value Raw `[err]` Sites:** `alarm 25:99` (`E302`), `remind 99999m` (`E302`), `allow-temp` duration/app (`E302`/`E401`), `kb sound`/`popup` (`E302`), `history rm 99` (`E403`), `tab clear 9` (`E403`), and `tab claer` (`E102` → `tab clear`).
- Builds cleanly on `v0.0.35` (hotspot Shizuku fix, panel feedback, Termux queue & Drawer `[COPY]`).
