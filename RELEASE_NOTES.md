# SCARLET v0.0.31 — Unlaggable Fast Typing & Anti-Gmail-Flood `msgs`

- **Unlaggable Fast Typing (`TerminalView` + `ScarletSoundEngine`):**
  - Fixed single-line `previewLine` height (`24dp`, always `View.VISIBLE` with blank text when empty) — eliminates full-screen `requestLayout()` thrash on every keypress!
  - Cached merged completion list (`cachedCompletions`) + `35ms` debounce runnable so rapid bursts skip redundant allocations/recipe scans.
  - Replaced per-character `scrollView.post { fullScroll(...) }` with a zero-work check that only scrolls if actually scrolled away from the bottom; reused a single `SpannableStringBuilder` inside `renderPrompt()`.
  - Cached `ringerMode` via `BroadcastReceiver(AudioManager.RINGER_MODE_CHANGED_ACTION)` (**0 Binder IPC on keypress!**) and moved `soundPool.play()` onto `worker` with stale-play shedding during rapid bursts.
- **Fixed `msgs` Buried by Gmail (`ScarletNotifService` + `MainActivity`):**
  - Skips duplicate `FLAG_GROUP_SUMMARY` cards when real child notifications exist for the same group.
  - Extracts latest `EXTRA_MESSAGES` (`MessagingStyle`) text (fallback: `EXTRA_BIG_TEXT` → `EXTRA_TEXT`).
  - Sorts **newest-first** (`postTime` descending), prioritizes real-time chat/SMS (**WhatsApp, Telegram, Messages, Signal**) ahead of Gmail, caps Gmail to **3 newest** inside `msgs`, raises cap to `16` items, and adds **`msgs wa|tg|sms|mail`** filters.
