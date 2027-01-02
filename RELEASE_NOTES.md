# SCARLET v0.0.45 — Exact `allow-temp` Auto-Relock & Force-Return Watchdog

- **Fixed `allow-temp <app> <1..120>m` Not Re-Gating or Pulling Back on Android 15 / vivo Funtouch OS:**
  - Replaced inexact Doze-delayed `setAndAllowWhileIdle(...)` with exact **`AlarmManager.setAlarmClock(...)`** scheduling (Doze-exempt, wakes device on the exact second; falls back to `setExactAndAllowWhileIdle` and `setAndAllowWhileIdle` if revoked).
  - Added bounded **`ScarletTempWatchdogService`** (`foregroundServiceType="specialUse"`, active **ONLY** while at least one temp unlock is live — zero idle battery drain!). Ticks every `1s`, immediately removes expired apps from `tempUnlocks`, triggers force-return, and calls `stopSelf()` the moment no timers remain.
  - Upgraded the expiry notification to **`CATEGORY_ALARM` / `IMPORTANCE_HIGH` / `VISIBILITY_PUBLIC`** with **`fullScreenIntent`** + vibration + explicit `MainActivity` launch (`CATEGORY_HOME` fallback when Scarlet is default Home).
  - Added `BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, and `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` re-arming so active timers survive reboots/updates cleanly.
  - Handles **multiple simultaneous temp unlocks**: earliest expiry wakes first, then automatically reschedules the next remaining timer.
- **Transparent Permissions & Setup Readiness:**
  - Added only required Android 15 timer permissions: `POST_NOTIFICATIONS`, `SCHEDULE_EXACT_ALARM`, `USE_FULL_SCREEN_INTENT`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `RECEIVE_BOOT_COMPLETED`, `WAKE_LOCK`.
  - Still **ZERO** `ACCESSIBILITY_SERVICE`, **ZERO** `SYSTEM_ALERT_WINDOW`, **ZERO** `MANAGE_EXTERNAL_STORAGE`, **ZERO** `RECORD_AUDIO`, **ZERO** `READ_PHONE_STATE`.
  - Added live **`temp-unlock watchdog` (`[READY]` / `[SETUP]`)** status row inside `config -> [LOCK]` and inline readiness hints in `allow-temp list`.
