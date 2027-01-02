# SCARLET v0.0.26 — Zero-IPC Key Popup, Radio Telemetry & Emoji Page

- **Silky 120 FPS Key Popup (`ScarletImeView`):** Replaced per-keypress `GradientDrawable` allocation, `PopupWindow.update()` Binder IPC, and `ViewPropertyAnimator` churn with a single static full-width transparent `Canvas` overlay (`PopupBubbleView`) that draws cached-paint bubbles with `invalidate()` only — zero Binder IPC, zero allocations, zero stutter on FuntouchOS 15.
- **Upgraded Top Header Telemetry (`SystemActions` + `TerminalView` + `MainActivity`):**
  - Replaced confusing `CELL` fallback label with **`DATA`** (keeping `WIFI`, `5G`, `4G`, `3G`, `2G`, `ETH`, `NET`, `OFF`).
  - Added zero-permission **`BT`** (muted when Bluetooth radio ON-idle) and **`BT+`** (amber bold when BT audio device connected), plus **`HP`** for wired/USB headsets.
  - Added safe best-effort **`AP`** badge (amber bold) when hotspot/SoftAP is active.
- **Keyboard Polish & Emoji Page (`ScarletImeView`):**
  - Added **`EMO`** (`symPage = 3`) in `SHELL`/`CODE` modes with 20 zero-duplicate everyday emojis (`👍 ❤️ 😂 🔥 🙏 👌 ✅ ⚡ 🩸 🎯 📌 🚀 📞 📍 ₹ ⏰ 🔒 📁 💬 ✨`).
  - Brightened and enlarged utility arrows (`← → ↑ ↓`) and hide (`⌄`) glyph (`13.5dp`, `TEXT_MAIN`).
- Pure `#000000` OLED black stays default.
