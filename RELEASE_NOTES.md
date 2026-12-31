# SCARLET v0.0.5 — Contacts, Live Notifications, Voice, Shizuku & SOS

- **Contacts & Calling (`call`, `contact`, `sms`, `wa`)** with fuzzy `[1..6]` disambiguation and strictly on-demand `READ_CONTACTS` / `CALL_PHONE` permissions (defaults to safe dialer/compose intents)
- **Live Notifications in Console (`notif`, `notif <app>`, `notif clear [id]`, `notif setup`)** via `ScarletNotifService` (`NotificationListenerService`)
- **Voice-to-Command (`voice`)** using Android's `RecognizerIntent` (zero `RECORD_AUDIO` permission!) with `[y/N]` confirmation on call/SMS/SOS commands
- **Shizuku Bridge (`sh <cmd>`)** with clean timeout & zero-crash setup instructions when Shizuku/`rish` is absent
- **Emergency SOS (`sos`, `sos set <num>`)** with mandatory `[y/N]` confirmation, optional last-known GPS coordinates, prefilled/direct SMS, and dialer handoff
- All 11 selected features complete (`#3, #4, #5, #6, #9, #11, #12, #13, #14, #16, #17`) — zero `READ_PHONE_STATE`, zero `RECORD_AUDIO`
