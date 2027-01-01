# SCARLET v0.0.10 — Universal Customizable Prompt Symbol

- **Universal Prompt Symbol (`ACTION_PROMPT = 50`):** Customize your shell prompt with any symbol, currency sign, Unicode glyph, or emoji — `prompt $`, `prompt ₹`, `prompt λ`, `prompt 🩸`, `prompt reset`, or bare `prompt` to view presets & status.
- **Control Center Preset Picker:** Added a clickable **`prompt symbol`** row inside `config` cycling `>`, `$`, `₹`, `#`, `λ`, `»`, `→`, `€`, `⚡`, `🩸` (with live instant re-render across both the active prompt and scrollback echoes).
- **Backup & Safety Sync:** Exports/imports `prompt_symbol` in `scarlet-backup.json` with shared control-char sanitization and length cap (8 code points / 16 UTF-16 chars).
- Preserves all `v0.0.9` features & UX fixes: inverted app-gate lock, dual-screen `PHONE`/`CAM` icons, UPI `pay`/`scan`, WhatsApp/messaging `msgs` + `reply` `RemoteInput`, natural scrolling, flowing CMD prompt, top-right `⌄` hide-keyboard button, and zero-duplicate keyboard with `SPACE`.
