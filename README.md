# Scarlet

**Scarlet** is a fast, distraction-free **Android Home launcher, command shell, and custom Hacker Keyboard** designed to turn your phone into a calm, pitch-black OLED terminal.

Instead of opening colorful apps and getting pulled into feeds or reels, you **type short commands** to call, message, pay, search, toggle hardware, run scripts, and launch only what you actually need. Distracting apps and games stay **hidden and locked behind a painful, case-sensitive typing string**.

- **Zero third-party runtime libraries** — built purely with Kotlin, **Blood `0.0.28`** (native ARM64 core), and a tiny C JNI bridge.
- **Zero cloud tracking, zero ads, zero analytics** — your notes, contacts, scripts, lock strings, and backups stay on your phone.
- **Always spelled with one `t`: `Scarlet`.**
- **Package ID:** `dev.scarlet.shell` (`arm64-v8a`, Android 9–15 / API 28–35).

---

## Every Feature in Simple English

### 1. Apps, Camera & Dialer (Command-First, No UI Icons)
| What you want to do | Type this | What happens |
| :--- | :--- | :--- |
| Open any app | `open whatsapp` | Launches the app (or asks for the unlock string if it is gated/a game). |
| List visible apps | `apps` or `apps bank` | Lists non-gated apps only. Hidden apps & games show as `(+N gated apps hidden)` with zero names leaked. |
| Check app details | `info <app>` | Shows package info, install source, and permissions summary. |
| Open camera fast | `cam` or `camera` | Opens the phone camera directly. |
| Open dialer fast | `dialer` or `phone` | Opens the phone dialer. |

### 2. Calls, WhatsApp, SMS & Messages
| What you want to do | Type this | What happens |
| :--- | :--- | :--- |
| Call someone | `call mom` | Matches contacts and dials. If multiple match, pick `1`, `2`, etc. |
| Save contact nickname | `contact set mom 9876543210` | Saves a private nickname inside Scarlet (`contact list`, `contact rm mom`). |
| Send SMS | `sms mom on my way` | Opens the pre-filled SMS composer (you tap Send — never sends silently). |
| Message on WhatsApp | `wa mom call me` | Opens the WhatsApp chat composer directly (skips Status, Channels, and Reels). |
| Read unread messages | `msgs` | Shows unread chats newest-first, removes noisy group summaries, puts chats/SMS before email, limits Gmail to 3, caps at 16. |
| Filter unread alerts | `msgs wa`, `msgs tg`, `msgs sms`, `msgs mail` | Shows unread notifications from just that app category. |
| Reply without opening the app | `reply 1 ok coming` | Sends a reply right through Android's notification reply box (`RemoteInput`). Requires Notification Access once (`notif setup`). |

### 3. Web, Chrome, YouTube & Maps
| What you want to do | Type this | What happens |
| :--- | :--- | :--- |
| Google search | `g weather jaipur` | Opens search results in your browser. |
| YouTube search | `yt lo-fi study` | Searches YouTube directly. |
| Open Maps | `map petrol pump` | Searches Google Maps / your maps app. |
| Open a website | `url example.com` | Opens `https://example.com` directly. |

### 4. Payments, UPI & Direct QR Scanners
| What you want to do | Type this | What happens |
| :--- | :--- | :--- |
| Open UPI payment picker | `pay` | Shows your installed UPI apps (GPay, PhonePe, Paytm, BharatPe, BHIM). |
| Pay a UPI ID directly | `pay chai@okaxis 20 coffee` | Opens your UPI app with the ID, amount, and note pre-filled. **Scarlet never reads or touches your UPI PIN or OTP.** |
| Set default UPI app | `pay set gpay` | Uses GPay automatically for `pay <upi>` (`pay list` / `pay status` to view). |
| Jump straight to QR scanner | `scan` or `scan phonepe` | Opens the app's camera QR scanner shortcut directly (`qr scan <app>` also works). |
| Show text as a QR code | `qr hello world` | Generates a quick on-screen QR intent/preview for sharing text. |

### 5. Anti-Doomscroll Locks, Hidden Games & Auto-Return
| What you want to do | Type this | What happens |
| :--- | :--- | :--- |
| Lock the screen now | `lock` or `lk` | Drops into the painful, case-sensitive typing lock screen. |
| Gate an app | `gate instagram` | Hides the app from `apps`, previews, and `TAB` completion, and puts it behind the unlock string. |
| Gate a whole category | `gate cat social on` | Locks/hides a whole category of apps at once (`social`, `games`, etc.). |
| Auto-gate games | `gate games on` / `gate games off` | Detects Android games automatically. Turning it **off** requires typing the long unlock string. |
| Temporarily allow an app | `allow-temp instagram 10m` | Lets you open a gated app for a short countdown, then sends an expiry alert and brings you back. |
| Remove a gate | `allow instagram` | **Protected** by the long unlock string. |
| View hidden gate names | `gates` | **Protected** by the long unlock string so you aren't tempted to peek. |
| Set lock string length | `locklen 24` | Sets challenge length (`12..64` chars). Making it **shorter** requires unlocking first. |
| Set auto-relock rule | `relock gate` | Policies: `gate`, `screen-strict`, `screen`, `5m`, `15m`, `30m`, `off` (`off` is gated). |
| Leave to normal launcher | `normal` or `home` | **Protected** by the long unlock string — there are **zero** unguarded triple-tap or shortcut exits. (Emergency owner escape remains ADB.) |

### 6. Dynamic Recipe Engine (`cmd`) — `comm` Only on Day One
Scarlet includes a clean Linux-style recipe system (`<pack>.<name>`) so you can create your own shortcut commands without waiting for an app update.

- **Only `comm` (12 recipes) auto-loads on first launch:** `comm.call`, `comm.sms`, `comm.msgs`, `comm.reply`, `comm.wa`, `comm.tg`, `comm.email`, `comm.meet`, `comm.zoom`, `comm.ptt`, `comm.voip`, `comm.mesh`.
- **Other starter packs are optional** — nothing bloats your shell until you ask for it:
  - Load one pack: `cmd seed fin`, `cmd seed nav`, `cmd seed dev`, `cmd seed edu`, `cmd seed work`, `cmd seed util`
  - Load everything: `cmd seed all`
- **6 recipe primitives:** `uri`, `share`, `shortcut`, `app`, `macro`, `sh`.
- **Manage recipes:** `cmd list`, `cmd info <id>`, `cmd add <id> <type> <target>`, `cmd rm <id>`, `cmd reset`.

### 7. Universal Diagnostic Error Engine (`E101–E501`)
When you mistype a command, Scarlet explains **what went wrong, points right at it with `~~~~` carets, and suggests the fix** (like Rust / PowerShell):

```text
& mail.google.com
[BareUrl] E105: looks like a website address, not a recipe
  mail.google.com
  ~~~~~~~~~~~~~~~
  hint: try `url mail.google.com`
```

- Covers 16 structured codes across syntax (`E101–E105`), recipes (`E201–E203`), arguments (`E301–E303`), environment/permissions (`E401–E403`), and security gates (`E501`).
- Case-insensitive carets (`COMM.MESH`, `CMD ADD BAD`), skipped escaped quotes (`\"`), subdomain/multi-part TLD/port URL detection, and fuzzy "did you mean" suggestions powered by Blood.

### 8. Hardware, Media, Alarms, Network, Storage & Files
| What you want to do | Type this | What happens |
| :--- | :--- | :--- |
| Flashlight | `torch`, `torch on`, `torch off` | Toggles camera flash (also available as a Quick Settings tile). |
| Quick toggles | `wifi on/off`, `data on/off`, `bt on/off`, `hotspot on/off`, `dnd`, `display`, `sound`, `settings` | Uses Shizuku silently for `wifi`/`data`/`bt` when installed; otherwise opens Android's native settings panel (and honestly tells you for `hotspot`, which requires manual toggle on Android). |
| Media & alarms | `alarm 07:30`, `timer 25`, `media` | Sets alarms, live countdown HUD timers, and controls playback. |
| Network toolkit | `ip`, `net`, `dns <host>`, `ping <host>` | Checks local/connection info, DNS lookup, and host reachability. |
| Storage & cleanup | `df` or `storage`, `storage clean` | Shows a structured 5-section report (internal storage, RAM, Scarlet footprint, cache, breakdown) and safely cleans temp files. |
| Screen-time stats | `usage` or `usage setup` | Opt-in Usage Access summary (hides gated app & game names by count). |
| Browse files | `files` | Lightweight local file browser. |
| RAM clipboard & safe copy | `clip`, `copy`, `copy last`, `copy cmd`, `copy <n>` | Private RAM-only clipboard history + 1-tap safe copying (also `[COPY]` in the Drawer). |
| Emergency SOS | `sos set <num>`, `sos` | Stores and dials your emergency contact quickly. |

### 9. Developer Toolkit, Termux (`tx`) & Shizuku (`sh`)
| What you want to do | Type this | What happens |
| :--- | :--- | :--- |
| Quick calculator | `= 2+2*10` | Instant math evaluation. |
| Dev utilities | `pass`, `hash`, `b64`, `epoch`, `tz` | Password generator (never logged), SHA/MD5 hashing, Base64, Unix epoch, timezone converter. |
| Aliases, macros & chaining | `alias`, `macro`, `cmd1 && cmd2` | Customize shortcuts and chain multiple commands together. |
| Notes, code & scripts | `note main.blood`, `notes`, `script list/new/edit/run/rm` | Built-in editor with `CODE` keyboard row and local runnable scripts. |
| Two-way Termux bridge | `tx <cmd>`, `tx -i <cmd>` | Runs commands in Termux in the background (returns stdout/stderr/exit code, queues results safely if locked!) or interactively in foreground. |
| Shizuku / `rish` | `sh <cmd>`, `sh status`, `sh setup` | Runs privileged shell commands without root when Shizuku is installed and granted. |
| Interactive Command Guide | `commands`, `cmds`, `help`, `?`, `man <cmd>` | Color-coded, 9-category in-shell manual listing every command under each category (plus `help all` with installed dynamic recipes & scrollable ALL-match hint strip). |

### 10. Custom Hacker Keyboard & Physical Keyboard Support
- **True-case keycaps:** Keys visually flip between lowercase and UPPERCASE with Shift (`LOCK`, `SHELL`, and `CODE` modes).
- **Zero-dead-pixel touch accuracy:** Full-width `hitRect` snapping + gap-latching so fast thumb typing never drops keys.
- **Zero-IPC key popup bubble:** 120 FPS Canvas overlay with zero `onDraw()` allocations.
- **Blood-synthesized click sounds:** Custom mechanical/tactile click audio generated natively in Blood (`scarlet_synth_click`) via async `SoundPool`.
- **Symbols & Emojis:** `SYM1`, `SYM2` (20 currency/hacker symbols), and `EMO` (20 unique emojis).
- **Physical / Bluetooth keyboard support:** Full hardware mapping while unlocked (lock screen stays strictly isolated), plus Termux-style **Volume Down = one-shot CTRL**.

### 11. UI, Themes, Prism Artwork & System Telemetry
- **5 Editorial Dark themes:** `blood`, `crimson`, `ember`, `sunlight`, `hud` (all color-coded cleanly across terminal, Drawer, Control Center, and keyboard).
- **4-tab Control Center (`config` / `cfg`):** `[UI]`, `[LOCK]`, `[TOOLS]`, `[SYS]` — every protection-weakening toggle is gated behind the unlock string.
- **Power-user header & live telemetry:** Linux/Termux-style path (`scarlet:~`, `~/s2`, `~/code` — tap to open Drawer) with live battery, steady always-visible network speed (`↓0B/s`..`↑340K/s`), and radio/sound flags (`AP`, `BT`, `BT+`, `DATA`, `HP`, `SIL`, `VIB`).
- **Scarlet Prism logo & watermark:** Custom obsidian-crimson prism launcher icon, Android 12+ splash icon, and subtle console watermark (toggleable in `config`).
- **Clickable tabs, timestamps, 20x merged ghost suggestions & tappable chip strip:** Up to 5 sessions (`tab new|next|close|list|<1..5>`), optional command timestamps, pre-indexed `< 1ms` autosuggestion engine merging commands + subcommands + visible apps + contacts + notes + scripts (e.g. `wa` → `wa` + `open whatsapp`, `tab` → ALL `tab` subcommands, `TAB` or tap any chip; zero hidden apps leaked), 5 safe non-blocking workspace presets via `preset` or `config -> [UI]` (`normal`/`reset`, `comm`, `dev`, `night`, `minimal`), clean 4-button bottom bar (`CONFIG | GUIDE | LOCK | HIDE KB`), and tap the `scarlet:~` header for the `stats` ASCII dashboard.

### 12. Backups, In-App Updates & Full GitHub Changelog
- **Hardened SAF backups:** `export` saves settings, notes, scripts, recipes, and aliases; `import` is gated behind the unlock string with a strict 2 MB size cap.
- **Fail-closed in-app updater (`update`):**
  - Downloads only from official GitHub Releases (`github.com` / `api.github.com` / `*.githubusercontent.com`, HTTPS only, 50 MB cap).
  - Verifies **both** the 64-hex `APK File SHA-256` checksum **and** the exact signing certificate before launching `PackageInstaller`.
  - **Built-in Changelog buttons:**
    - Before updating: split amber banner with **`[INSTALL]`** and **`[LOG]`**.
    - Right after updating: temporary 15-second **`UPDATED -> vX.Y.Z   [FULL LOG]   [×]`** bar.
    - Anytime later: **`config` → `[SYS]` → `release changelog [LOG]`**, or type **`update log`**, **`update notes`**, **`update changelog`**, or **`changelog`**.

---

## Honest Android Limits
Scarlet stays strictly clean and safe — **no root hacks, no Accessibility Service abuse, no shady permissions**:
- Android does not allow normal apps to silently enter your **UPI PIN** or bypass OTP screens (by design, for your safety).
- Android does not let launchers silently place **WhatsApp voice/video calls** or auto-send **SMS** without you tapping Send.
- Android does not let non-system apps toggle **Mobile Hotspot** directly in one tap (`hotspot on|off` opens the native tethering panel honestly).
- Android still lets you pull down the system shade/Quick Settings, and OEM firmware (like Funtouch/MIUI/OneUI) can kill background timers unless battery optimization is disabled (`config` → `[SYS]` → `battery optimization`).
- There are **13** total manifest permissions (zero forbidden permissions, zero `android.util.Log` calls for sensitive data).

---

## Architecture & Language Breakdown

| Language / Layer | Files | Approx. Lines | Role |
| :--- | :---: | :---: | :--- |
| **Kotlin** (`.kt`) | 37 | ~16,000 | Android UI, launcher, IME keyboard, Control Center, recipes, diagnostics, updater |
| **Blood `0.0.28`** (`.blood`) | 2 | ~1,340 | Native ARM64 command router, strict lock matcher, Blood DSP click synth, recipe ID validator, fuzzy scorer |
| **C JNI** (`.c` / `.h`) | 2 | 348 | Tiny 16 KB-aligned JNI bridge linking `libscarlet_core.so` to Kotlin |
| **XML & Gradle KTS** | 14 | 484 | Manifest, themes, adaptive prism icon, splash, build scripts |

- **7 Blood `@export` functions**, **9 JNI `external fun` bindings**, **64 routed action codes (`0..63`)**.

---

## Building & Publishing (GitHub Actions Only)
Scarlet compiles **exclusively on GitHub Actions** (`ubuntu-latest`) — no local Windows APK/Gradle builds required:

1. Add these **3 repository secrets** in GitHub → Settings → Secrets and variables → Actions:
   - `KEYSTORE_BASE64` (base64 of your release `.jks` keystore)
   - `KEYSTORE_PASSWORD`
   - `KEY_ALIAS`
2. Push to `main` and push a version tag (`v0.0.37`):
   ```bash
   git push origin main
   git tag -a v0.0.37 -m "Scarlet v0.0.37"
   git push origin v0.0.37
   ```
3. The **`Build & Publish Scarlet Release APK`** workflow automatically:
   - Installs Blood `0.0.28` + Android SDK 35 + NDK
   - Runs `blood check`, `blood test`, and builds `android-arm64` `libscarlet_core.so`
   - Builds the 16 KB-aligned C JNI bridge (`libscarlet_jni.so`)
   - Compiles, signs, and verifies `zipalign -P 16`, `apksigner` (rejects debug certs!), `aapt2` badging, and SHA-256
   - Publishes `Scarlet-<version>.apk` to GitHub Releases

- **Permanent Signing Cert SHA-256:** `6BE3A6C49BBD767CBC317BC5927CE2DC1343925AF7738E8086297497CAE9687A`
