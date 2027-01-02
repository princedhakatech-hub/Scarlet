package dev.scarlet.shell

import java.util.Locale

/**
 * Single source of truth for Scarlet's interactive, color-coded, categorized
 * in-shell Command Guide (`commands`, `cmds`, `help`, `?`, `man <cmd>`).
 * Covers ALL Blood actions 0..63 plus shell syntax (`&&`, `=`, `gate games on|off`, `gate cat`, `exit-launcher`).
 */
object ScarletCommandCatalog {

    enum class Badge(val label: String, val role: TerminalView.SpanRole) {
        INSTANT("INSTANT", TerminalView.SpanRole.BADGE_OK),
        GATED("GATED", TerminalView.SpanRole.BADGE_GATED),
        PERM("PERM", TerminalView.SpanRole.BADGE_WARN),
        SETUP("SETUP", TerminalView.SpanRole.BADGE_WARN),
        SHELL("SHELL", TerminalView.SpanRole.BADGE_OK)
    }

    data class Category(
        val id: Int,
        val slug: String,
        val title: String,
        val shortDesc: String,
        val aliases: List<String> = emptyList()
    )

    data class CommandEntry(
        val name: String,
        val args: String,
        val aliases: List<String>,
        val badge: Badge,
        val summary: String,
        val example: String,
        val example2: String = "",
        val categoryId: Int,
        val keywords: List<String> = emptyList(),
        val actionCodes: List<Int> = emptyList()
    )

    val CATEGORIES: List<Category> = listOf(
        Category(1, "apps", "Apps & Launching", "open, list, inspect apps, camera, dialer", listOf("app", "launch")),
        Category(2, "gate", "Lock, Gates & Security", "anti-doomscroll gates, games & lock policy", listOf("lock", "security", "games")),
        Category(3, "pay", "Payments & QR", "UPI apps, intents, QR scanner & generator", listOf("upi", "qr", "payment", "payments")),
        Category(4, "comms", "Messages, Calls & Alerts", "WhatsApp/SMS/Telegram reply & calls", listOf("msg", "msgs", "whatsapp", "calls", "notif")),
        Category(5, "hw", "Hardware, Network & Quick Settings", "torch, wifi, bt, net, sound, voice & SOS", listOf("hardware", "network", "settings", "sos")),
        Category(6, "web", "Web & Navigation", "search, YouTube without feeds, maps, URLs", listOf("browser", "search", "maps")),
        Category(7, "shell", "Shell, Scripts & Math", "calc, aliases, macros, &&, scripts, notes", listOf("script", "code", "math", "calc")),
        Category(8, "ui", "UI, Tabs, Themes & Prompt", "config, tabs, 5 themes, prompt, HUD, timer", listOf("theme", "themes", "prompt", "tabs")),
        Category(9, "sys", "System, Backup & Updates", "updates, stats, diag, backup & this guide", listOf("system", "update", "backup", "help"))
    )

    val ENTRIES: List<CommandEntry> = listOf(
        // [1] Apps & Launching
        CommandEntry(
            name = "open", args = "<app>", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Launch any app by name (gated apps & games ask for the long string).",
            example = "open whatsapp", example2 = "open notes",
            categoryId = 1, keywords = listOf("launch", "run", "start", "pick"), actionCodes = listOf(7, 18)
        ),
        CommandEntry(
            name = "apps", args = "[filter]", aliases = listOf("ls apps"), badge = Badge.INSTANT,
            summary = "List visible apps only — games & gated apps stay hidden by count.",
            example = "apps", example2 = "apps bank",
            categoryId = 1, keywords = listOf("list", "installed", "hidden"), actionCodes = listOf(10)
        ),
        CommandEntry(
            name = "info", args = "<app>", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Open Android App Info screen (storage, permissions, force stop).",
            example = "info camera", example2 = "info phonepe",
            categoryId = 1, keywords = listOf("details", "uninstall", "storage"), actionCodes = listOf(19)
        ),
        CommandEntry(
            name = "cam", args = "", aliases = listOf("camera"), badge = Badge.INSTANT,
            summary = "Launch the system default Camera directly (zero chooser popup).",
            example = "cam", example2 = "camera",
            categoryId = 1, keywords = listOf("photo", "picture", "snap"), actionCodes = listOf(1)
        ),
        CommandEntry(
            name = "dialer", args = "", aliases = listOf("phone"), badge = Badge.INSTANT,
            summary = "Open the phone dialer pad instantly without unlocking any gate.",
            example = "dialer", example2 = "phone",
            categoryId = 1, keywords = listOf("call", "keypad"), actionCodes = listOf(2)
        ),

        // [2] Lock, Gates & Security
        CommandEntry(
            name = "lock", args = "", aliases = listOf("lk"), badge = Badge.INSTANT,
            summary = "Manually lock Scarlet right now behind the case-sensitive string.",
            example = "lock", example2 = "lk",
            categoryId = 2, keywords = listOf("freeze", "focus", "doomscroll"), actionCodes = listOf(5)
        ),
        CommandEntry(
            name = "normal", args = "", aliases = listOf("home", "exit-launcher", "settings home"), badge = Badge.GATED,
            summary = "Switch to normal Android Home launcher only after typing the long string.",
            example = "normal", example2 = "home",
            categoryId = 2, keywords = listOf("launcher", "exit", "default", "switch"), actionCodes = listOf(48, 13)
        ),
        CommandEntry(
            name = "gate", args = "<app>", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Add an app to the distracting blocklist & hide it from `apps`.",
            example = "gate instagram", example2 = "gate reddit",
            categoryId = 2, keywords = listOf("block", "hide", "restrict"), actionCodes = listOf(49)
        ),
        CommandEntry(
            name = "gate games", args = "on|off", aliases = emptyList(), badge = Badge.GATED,
            summary = "Auto-detect & hide all Android games (`on` instant; `off` gated).",
            example = "gate games on", example2 = "gate games off",
            categoryId = 2, keywords = listOf("games", "auto", "kids", "hide"), actionCodes = listOf(49)
        ),
        CommandEntry(
            name = "gate cat", args = "<social|entertainment|games|all> <on|off>", aliases = emptyList(), badge = Badge.GATED,
            summary = "Bulk-gate entire app categories (`on` instant; `off` requires long string).",
            example = "gate cat social on", example2 = "gate cat entertainment on",
            categoryId = 2, keywords = listOf("category", "social", "ott", "video", "bulk"), actionCodes = listOf(49)
        ),
        CommandEntry(
            name = "gates", args = "", aliases = listOf("gate list"), badge = Badge.GATED,
            summary = "Reveal the hidden list of gated apps & auto-gated games count.",
            example = "gates", example2 = "gate list",
            categoryId = 2, keywords = listOf("blocked", "list", "hidden"), actionCodes = listOf(49)
        ),
        CommandEntry(
            name = "allow", args = "<app>", aliases = emptyList(), badge = Badge.GATED,
            summary = "Remove an app from the gated list so it opens instantly again.",
            example = "allow youtube", example2 = "allow instagram",
            categoryId = 2, keywords = listOf("unblock", "ungate", "unhide"), actionCodes = listOf(49)
        ),
        CommandEntry(
            name = "allow-temp", args = "<app> <1..120>m | list | cancel <app>", aliases = emptyList(), badge = Badge.GATED,
            summary = "Temporarily unlock a gated app, auto-return & re-gate when timer expires.",
            example = "allow-temp youtube 10m", example2 = "allow-temp list",
            categoryId = 2, keywords = listOf("temp", "timed", "temporary", "unlock", "expiry"), actionCodes = listOf(60)
        ),
        CommandEntry(
            name = "locklen", args = "<12..64>", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Set unlock string length (shrinking length requires the long string).",
            example = "locklen 32", example2 = "locklen 48",
            categoryId = 2, keywords = listOf("length", "chars", "harder"), actionCodes = listOf(16)
        ),
        CommandEntry(
            name = "relock", args = "<policy>", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Policy: gate | screen-strict | screen | 5m | 15m | 30m | off (off gated).",
            example = "relock gate", example2 = "relock 15m",
            categoryId = 2, keywords = listOf("timeout", "auto", "policy"), actionCodes = listOf(17)
        ),

        // [3] Payments & QR
        CommandEntry(
            name = "pay", args = "[upi@id] [amt] [note]", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Open default UPI app, or launch official upi://pay chooser (PIN never read).",
            example = "pay", example2 = "pay chai@okaxis 20 tea",
            categoryId = 3, keywords = listOf("upi", "money", "send", "rupees"), actionCodes = listOf(45)
        ),
        CommandEntry(
            name = "pay set", args = "<app>", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Set preferred default UPI app for `pay` and `scan`.",
            example = "pay set phonepe", example2 = "pay set gpay",
            categoryId = 3, keywords = listOf("default", "upi"), actionCodes = listOf(45)
        ),
        CommandEntry(
            name = "pay list", args = "", aliases = listOf("pay status"), badge = Badge.INSTANT,
            summary = "Show all installed UPI apps and your current default choice.",
            example = "pay list", example2 = "pay status",
            categoryId = 3, keywords = listOf("installed", "upi", "status"), actionCodes = listOf(45)
        ),
        CommandEntry(
            name = "gpay", args = "", aliases = listOf("phonepe", "paytm", "bharatpe", "bhim"), badge = Badge.INSTANT,
            summary = "Direct ungated launch for GPay, PhonePe, Paytm, BharatPe, or BHIM.",
            example = "gpay", example2 = "phonepe",
            categoryId = 3, keywords = listOf("google pay", "upi", "bank"), actionCodes = listOf(45)
        ),
        CommandEntry(
            name = "scan", args = "[app]", aliases = listOf("qr scan"), badge = Badge.INSTANT,
            summary = "Launch UPI app's built-in QR scanner shortcut via LauncherApps.",
            example = "scan", example2 = "scan phonepe",
            categoryId = 3, keywords = listOf("qr", "scanner", "upi", "pay"), actionCodes = listOf(46)
        ),
        CommandEntry(
            name = "qr", args = "<text>", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Generate an offline QR code overlay for text, Wi-Fi, or links.",
            example = "qr https://example.com", example2 = "qr hello world",
            categoryId = 3, keywords = listOf("barcode", "share", "offline"), actionCodes = listOf(34)
        ),

        // [4] Messages, Calls & Alerts
        CommandEntry(
            name = "msgs", args = "", aliases = listOf("msg"), badge = Badge.PERM,
            summary = "Show live unread WhatsApp, SMS, Telegram, Signal & Gmail messages.",
            example = "msgs", example2 = "msg",
            categoryId = 4, keywords = listOf("whatsapp", "sms", "unread", "inbox"), actionCodes = listOf(41)
        ),
        CommandEntry(
            name = "reply", args = "<id> <msg>", aliases = emptyList(), badge = Badge.PERM,
            summary = "Direct-reply via RemoteInput without opening WhatsApp (RAM-only).",
            example = "reply 1 on my way", example2 = "reply 2 ok thanks",
            categoryId = 4, keywords = listOf("whatsapp", "send", "respond"), actionCodes = listOf(47)
        ),
        CommandEntry(
            name = "notif", args = "[app|setup|clear [id]]", aliases = emptyList(), badge = Badge.PERM,
            summary = "View, filter, set up, or dismiss live Android notifications.",
            example = "notif setup", example2 = "notif clear 1",
            categoryId = 4, keywords = listOf("alerts", "notifications", "dismiss"), actionCodes = listOf(41)
        ),
        CommandEntry(
            name = "call", args = "<who>", aliases = emptyList(), badge = Badge.PERM,
            summary = "Dial a contact by name or phone number (prompts [1..6] if multiple).",
            example = "call mom", example2 = "call +919876543210",
            categoryId = 4, keywords = listOf("phone", "ring", "dial"), actionCodes = listOf(37)
        ),
        CommandEntry(
            name = "contact", args = "<who> | list | set <alias> <num|name> | rm <alias>", aliases = emptyList(), badge = Badge.PERM,
            summary = "Look up contacts (exact-match safe) or save permanent nicknames like `mom`.",
            example = "contact set mom +919876543210", example2 = "contact list",
            categoryId = 4, keywords = listOf("number", "addressbook", "alias", "nickname", "mom"), actionCodes = listOf(38)
        ),
        CommandEntry(
            name = "sms", args = "<who> <msg>", aliases = emptyList(), badge = Badge.PERM,
            summary = "Open prefilled SMS compose screen to a contact or phone number.",
            example = "sms mom reached home", example2 = "sms +919876543210 hi",
            categoryId = 4, keywords = listOf("text", "message"), actionCodes = listOf(39)
        ),
        CommandEntry(
            name = "wa", args = "<who> <msg>", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Open WhatsApp compose (wa.me link) without browsing Status/Channels.",
            example = "wa mom call me", example2 = "wa +919876543210 hi",
            categoryId = 4, keywords = listOf("whatsapp", "chat"), actionCodes = listOf(40)
        ),

        // [5] Hardware & Quick Settings
        CommandEntry(
            name = "torch", args = "[on|off]", aliases = listOf("flash"), badge = Badge.INSTANT,
            summary = "Toggle rear camera flashlight hardware, or force it on/off.",
            example = "torch", example2 = "torch off",
            categoryId = 5, keywords = listOf("flashlight", "light", "lamp"), actionCodes = listOf(3, 4, 21)
        ),
        CommandEntry(
            name = "wifi", args = "[on|off]", aliases = listOf("bt", "data", "hotspot", "airplane", "location", "dnd", "display", "sound"), badge = Badge.INSTANT,
            summary = "Toggle via Shizuku/rish when available, or open native panel for Wi-Fi, Data, Hotspot, BT, Airplane, GPS, DND, Display, or Sound.",
            example = "wifi off", example2 = "hotspot on",
            categoryId = 5, keywords = listOf("bluetooth", "volume", "brightness", "panel", "tether", "internet", "gps"), actionCodes = listOf(12)
        ),
        CommandEntry(
            name = "settings", args = "", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Open Android System Settings (for default Home, use gated `normal`).",
            example = "settings", example2 = "settings home",
            categoryId = 5, keywords = listOf("android", "preferences"), actionCodes = listOf(11)
        ),
        CommandEntry(
            name = "voice", args = "", aliases = listOf("mic"), badge = Badge.INSTANT,
            summary = "Speak a command via Android's built-in recognizer (zero RECORD_AUDIO).",
            example = "voice", example2 = "mic",
            categoryId = 5, keywords = listOf("speech", "dictate", "talk"), actionCodes = listOf(42)
        ),
        CommandEntry(
            name = "sos", args = "[set <num>]", aliases = emptyList(), badge = Badge.PERM,
            summary = "Confirm & send emergency SMS + GPS link and dial your SOS contact.",
            example = "sos set +919876543210", example2 = "sos",
            categoryId = 5, keywords = listOf("emergency", "gps", "help"), actionCodes = listOf(44)
        ),
        CommandEntry(
            name = "vol", args = "[0..100|+|up|-|down]", aliases = listOf("mute", "unmute", "play", "pause", "next", "prev"), badge = Badge.INSTANT,
            summary = "Zero-permission media volume & playback control (AudioManager).",
            example = "vol 50", example2 = "pause",
            categoryId = 5, keywords = listOf("volume", "music", "media", "audio", "skip"), actionCodes = listOf(54)
        ),
        CommandEntry(
            name = "alarm", args = "<HH:MM> [label]", aliases = listOf("remind"), badge = Badge.INSTANT,
            summary = "Create Clock alarms (`alarm`) or countdown reminders (`remind 10m tea`).",
            example = "alarm 07:30 wake", example2 = "remind 15m stretch",
            categoryId = 5, keywords = listOf("clock", "wake", "reminder", "timer"), actionCodes = listOf(55)
        ),
        CommandEntry(
            name = "net", args = "[ip|dns <host>|ping <host> [n]]", aliases = listOf("ip", "dns", "ping"), badge = Badge.INSTANT,
            summary = "Linux network tools: link status, local IPs, DNS lookup & TCP ping.",
            example = "ip", example2 = "ping 1.1.1.1 3",
            categoryId = 5, keywords = listOf("network", "wifi", "ipv4", "ipv6", "latency", "rtt"), actionCodes = listOf(61)
        ),

        // [6] Web & Navigation
        CommandEntry(
            name = "g", args = "<query>", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Search Google directly in your browser without a cluttered feed.",
            example = "g weather jaipur", example2 = "g android docs",
            categoryId = 6, keywords = listOf("google", "search", "web"), actionCodes = listOf(33)
        ),
        CommandEntry(
            name = "yt", args = "<query>", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Open YouTube search results directly — skips Home & Shorts feed.",
            example = "yt lofi beats", example2 = "yt kotlin tutorial",
            categoryId = 6, keywords = listOf("youtube", "video", "search"), actionCodes = listOf(33)
        ),
        CommandEntry(
            name = "map", args = "<query>", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Search a place or directions directly in Google Maps.",
            example = "map jaipur junction", example2 = "map coffee near me",
            categoryId = 6, keywords = listOf("maps", "directions", "gps", "navigate"), actionCodes = listOf(33)
        ),
        CommandEntry(
            name = "url", args = "<link>", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Open an http/https link directly (blocks unsafe schemes).",
            example = "url github.com", example2 = "url https://blood-lang.org",
            categoryId = 6, keywords = listOf("open", "website", "link"), actionCodes = listOf(33)
        ),

        // [7] Shell, Scripts & Math
        CommandEntry(
            name = "=", args = "<expr|pct|base|unit>", aliases = emptyList(), badge = Badge.SHELL,
            summary = "Inline math, %, hex/bin/oct bases & offline units (km/mi, kg/lb, c/f, gb/mb).",
            example = "= 18% of 4500", example2 = "= 10 km to mi",
            categoryId = 7, keywords = listOf("calc", "math", "eval", "hex", "bin", "unit", "percent"), actionCodes = listOf(26)
        ),
        CommandEntry(
            name = "alias", args = "[k=\"v\"]", aliases = listOf("aliases", "unalias"), badge = Badge.SHELL,
            summary = "Create, list, or delete short custom command shortcuts.",
            example = "alias c=\"cam\"", example2 = "unalias c",
            categoryId = 7, keywords = listOf("shortcut", "custom"), actionCodes = listOf(31)
        ),
        CommandEntry(
            name = "macro", args = "[k \"c1 && c2\"]", aliases = listOf("macros", "unmacro"), badge = Badge.SHELL,
            summary = "Save or run a multi-step command sequence under one word.",
            example = "macro night \"torch off && lock\"", example2 = "unmacro night",
            categoryId = 7, keywords = listOf("workflow", "combo", "sequence"), actionCodes = listOf(32)
        ),
        CommandEntry(
            name = "&&", args = "<c1> && <c2>", aliases = emptyList(), badge = Badge.SHELL,
            summary = "Chain multiple commands on one line (max depth 8, quote-safe).",
            example = "torch off && lock", example2 = "wifi && bt",
            categoryId = 7, keywords = listOf("chain", "pipe", "multi"), actionCodes = emptyList()
        ),
        CommandEntry(
            name = "script", args = "list|new|edit|run|rm", aliases = listOf("scripts"), badge = Badge.SHELL,
            summary = "Write & execute local `.scar` automation scripts with echo & \$vars.",
            example = "script new focus", example2 = "script run focus",
            categoryId = 7, keywords = listOf("scar", "automate", "code"), actionCodes = listOf(36)
        ),
        CommandEntry(
            name = "note", args = "[name]", aliases = listOf("notes"), badge = Badge.SHELL,
            summary = "Open full-screen line-numbered note editor, or list saved notes.",
            example = "note todo.txt", example2 = "notes",
            categoryId = 7, keywords = listOf("editor", "write", "scratch", "txt"), actionCodes = listOf(25)
        ),
        CommandEntry(
            name = "sh", args = "<cmd|status|setup>", aliases = emptyList(), badge = Badge.SETUP,
            summary = "Run ADB-level commands via Shizuku / `rish` (auto Termux W^X relay fallback).",
            example = "sh status", example2 = "sh id",
            categoryId = 7, keywords = listOf("shizuku", "adb", "shell", "rish"), actionCodes = listOf(43)
        ),
        CommandEntry(
            name = "cmd", args = "ls|cats|cat|add|rm|run|seed", aliases = emptyList(), badge = Badge.SHELL,
            summary = "Pure Linux recipe engine: seed comm|fin|nav|dev|edu|work|util|all.",
            example = "cmd seed all", example2 = "comm.tg @alice",
            categoryId = 7, keywords = listOf("recipe", "recipes", "comm", "fin", "nav", "dev", "edu", "work", "util"), actionCodes = listOf(52)
        ),
        CommandEntry(
            name = "tx", args = "[-i] [status|setup|<cmd>]", aliases = emptyList(), badge = Badge.SETUP,
            summary = "Two-way Termux bridge: prints stdout/stderr/exit back (`-i` opens interactive FG).",
            example = "tx uname -a", example2 = "tx -i python",
            categoryId = 7, keywords = listOf("termux", "bash", "linux", "pkg", "python"), actionCodes = listOf(53)
        ),
        CommandEntry(
            name = "copy", args = "[last|cmd|<n>]", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Copy last output block, last command, or line N from bottom (skips sensitive output).",
            example = "copy", example2 = "copy cmd",
            categoryId = 7, keywords = listOf("clipboard", "yank", "cp", "output"), actionCodes = emptyList()
        ),
        CommandEntry(
            name = "pass", args = "[12..64] [--no-sym]", aliases = listOf("hash", "b64", "epoch", "tz"), badge = Badge.SHELL,
            summary = "Offline dev/sec kit: CSPRNG pass (sensitive), hash, Base64, epoch & tz.",
            example = "pass 24", example2 = "tz 14:30 ist to utc",
            categoryId = 7, keywords = listOf("password", "sha256", "md5", "base64", "unix", "timezone"), actionCodes = listOf(62)
        ),
        CommandEntry(
            name = "clip", args = "[list|use|qr|note|clear]", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "In-RAM clipboard history (max 20, skips sensitive passwords/OTPs).",
            example = "clip", example2 = "clip qr 1",
            categoryId = 7, keywords = listOf("clipboard", "copy", "paste", "ram"), actionCodes = listOf(57)
        ),
        CommandEntry(
            name = "files", args = "[ls|open <n>|pick|dl|docs]", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Browse Scarlet notes/scripts/recipes or pick any file via SAF.",
            example = "files", example2 = "files pick",
            categoryId = 7, keywords = listOf("browse", "downloads", "documents", "saf"), actionCodes = listOf(58)
        ),
        CommandEntry(
            name = "history", args = "[list|rm <n>|clear]", aliases = listOf("hist"), badge = Badge.INSTANT,
            summary = "Inspect, delete one entry (`history rm 2`), or wipe command history.",
            example = "history", example2 = "history rm 1",
            categoryId = 7, keywords = listOf("hist", "commands", "delete", "clean"), actionCodes = listOf(59)
        ),

        // [8] UI, Tabs, Themes & Prompt
        CommandEntry(
            name = "config", args = "", aliases = listOf("cfg"), badge = Badge.INSTANT,
            summary = "Open Scarlet Control Center (presets, themes, keyboard, lock, bridges, updates).",
            example = "config", example2 = "cfg",
            categoryId = 8, keywords = listOf("control", "options", "panel"), actionCodes = listOf(22)
        ),
        CommandEntry(
            name = "tab", args = "new|next|prev|close|clear [n]|list|1..5", aliases = listOf("tabs"), badge = Badge.INSTANT,
            summary = "Manage up to 5 sessions; `tab clear <n>` wipes only one tab's scrollback.",
            example = "tab new", example2 = "tab clear 2",
            categoryId = 8, keywords = listOf("session", "sessions", "multi", "clear", "prev"), actionCodes = listOf(23)
        ),
        CommandEntry(
            name = "theme", args = "<preset>", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Switch live OLED skin: blood | crimson | ember | sunlight | hud.",
            example = "theme hud", example2 = "theme ember",
            categoryId = 8, keywords = listOf("color", "skin", "dark", "preset"), actionCodes = listOf(24)
        ),
        CommandEntry(
            name = "prompt", args = "<sym|reset|status>", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Set any prompt symbol, currency glyph, or emoji across all lines.",
            example = "prompt ₹", example2 = "prompt λ",
            categoryId = 8, keywords = listOf("symbol", "arrow", "emoji", "currency"), actionCodes = listOf(50)
        ),
        CommandEntry(
            name = "hud", args = "<text|clear>", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Pin a single-line goal/reminder banner at the top of the shell.",
            example = "hud ship v0.0.15", example2 = "hud clear",
            categoryId = 8, keywords = listOf("banner", "pin", "goal", "note"), actionCodes = listOf(27)
        ),
        CommandEntry(
            name = "timer", args = "<1..180>", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Start a live countdown timer (minutes) inside the pinned top HUD.",
            example = "timer 25", example2 = "hud clear",
            categoryId = 8, keywords = listOf("pomodoro", "countdown", "focus"), actionCodes = listOf(27)
        ),
        CommandEntry(
            name = "preset", args = "[list|normal|comm|dev|night|minimal]", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Apply a safe workspace preset (also in `config -> [UI]`; never hides prompt or weakens gates).",
            example = "preset normal", example2 = "preset dev",
            categoryId = 8, keywords = listOf("mode", "workspace", "normal", "reset", "night", "minimal"), actionCodes = listOf(24)
        ),
        CommandEntry(
            name = "clear", args = "", aliases = listOf("cls"), badge = Badge.INSTANT,
            summary = "Clear visible scrollback & saved scrollback.json (cursor jumps to top).",
            example = "clear", example2 = "cls",
            categoryId = 8, keywords = listOf("wipe", "reset", "clean"), actionCodes = listOf(6)
        ),

        // [9] System, Backup & Updates
        CommandEntry(
            name = "update", args = "[check|fresh|-y|log]", aliases = listOf("changelog"), badge = Badge.INSTANT,
            summary = "Check GitHub Releases, open `update log` (alias: `changelog`), or self-update safely.",
            example = "update", example2 = "update log",
            categoryId = 9, keywords = listOf("upgrade", "release", "apk", "version", "changelog", "notes"), actionCodes = listOf(9)
        ),
        CommandEntry(
            name = "stats", args = "", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Open visual ASCII dashboard (unlocks, RAM, battery, uptime, notes).",
            example = "stats", example2 = "",
            categoryId = 9, keywords = listOf("dashboard", "metrics", "ram"), actionCodes = listOf(29)
        ),
        CommandEntry(
            name = "usage", args = "[list|setup]", aliases = emptyList(), badge = Badge.SETUP,
            summary = "Opt-in screen-time tracker (hides all gated apps & games by count).",
            example = "usage", example2 = "usage setup",
            categoryId = 9, keywords = listOf("screentime", "digital wellbeing", "time"), actionCodes = listOf(56)
        ),
        CommandEntry(
            name = "df", args = "", aliases = listOf("storage", "storage clean"), badge = Badge.INSTANT,
            summary = "Structured storage/RAM/Scarlet footprint report & safe temp cache cleaner.",
            example = "df", example2 = "storage clean",
            categoryId = 9, keywords = listOf("disk", "space", "ram", "cache", "clean", "size"), actionCodes = listOf(63)
        ),
        CommandEntry(
            name = "diag", args = "", aliases = emptyList(), badge = Badge.INSTANT,
            summary = "Run Blood native core self-test and inspect version/cert/trap info.",
            example = "diag", example2 = "",
            categoryId = 9, keywords = listOf("test", "blood", "health", "cert"), actionCodes = listOf(20)
        ),
        CommandEntry(
            name = "sysinfo", args = "", aliases = listOf("si"), badge = Badge.INSTANT,
            summary = "Print compact inline Android OS, Blood core, RAM, battery & lock stats.",
            example = "sysinfo", example2 = "si",
            categoryId = 9, keywords = listOf("system", "info", "version"), actionCodes = listOf(0)
        ),
        CommandEntry(
            name = "setup", args = "", aliases = listOf("onboarding"), badge = Badge.INSTANT,
            summary = "First-run OS permission checklist (Home, system-wide IME, unknown apps).",
            example = "setup", example2 = "onboarding",
            categoryId = 9, keywords = listOf("wizard", "install", "first run"), actionCodes = listOf(28)
        ),
        CommandEntry(
            name = "kb", args = "shell|code", aliases = listOf("ime setup"), badge = Badge.INSTANT,
            summary = "Switch Scarlet Hacker Keyboard utility row, or enable system-wide IME.",
            example = "kb code", example2 = "ime setup",
            categoryId = 9, keywords = listOf("keyboard", "ime", "symbols"), actionCodes = listOf(14, 15)
        ),
        CommandEntry(
            name = "export", args = "", aliases = listOf("import"), badge = Badge.INSTANT,
            summary = "Save/restore `scarlet-backup.json` via SAF (lock string excluded).",
            example = "export", example2 = "import",
            categoryId = 9, keywords = listOf("backup", "restore", "json", "saf"), actionCodes = listOf(35)
        ),
        CommandEntry(
            name = "commands", args = "[1-9|all|<cmd>]", aliases = listOf("cmds", "help", "?", "man"), badge = Badge.INSTANT,
            summary = "Open this interactive color-coded command guide or deep-dive `man <cmd>`.",
            example = "commands", example2 = "man scan",
            categoryId = 9, keywords = listOf("manual", "guide", "docs", "reference"), actionCodes = listOf(51)
        )
    )

    private fun seg(text: String, role: TerminalView.SpanRole, bold: Boolean = false) =
        TerminalView.RichSpan(text, role, bold)

    private fun rline(vararg parts: TerminalView.RichSpan): TerminalView.RichLine {
        val list = parts.toList()
        return TerminalView.RichLine(text = list.joinToString("") { it.text }, spans = list)
    }

    /** All distinct command names & aliases for autocomplete/hint parity. */
    fun allCommandTokens(): List<String> = buildSet {
        for (e in ENTRIES) {
            if (e.name != "&&" && e.name != "=") add(e.name.lowercase(Locale.ROOT))
            for (a in e.aliases) {
                val clean = a.lowercase(Locale.ROOT).trim()
                if (clean.isNotEmpty()) add(clean)
            }
        }
    }.sorted()

    fun buildMenu(customRecipeCount: Int = 0, customRecipeIds: List<String> = emptyList()): List<TerminalView.RichLine> {
        val out = mutableListOf<TerminalView.RichLine>()
        out += rline(seg("━━ SCARLET COMMAND GUIDE (9 CATEGORIES) ━━", TerminalView.SpanRole.HEADER, true))
        for (cat in CATEGORIES) {
            val catEntries = ENTRIES.filter { it.categoryId == cat.id }
            out += rline(
                seg("  [${cat.id}] ", TerminalView.SpanRole.PICKER, true),
                seg(cat.title, TerminalView.SpanRole.CMD, true),
                seg(" (${catEntries.size})", TerminalView.SpanRole.ALIAS)
            )
            out += rline(
                seg("      ${catEntries.joinToString(" · ") { it.name }}", TerminalView.SpanRole.EXAMPLE)
            )
        }
        out += rline(
            seg("  [A] ", TerminalView.SpanRole.PICKER, true),
            seg("All commands", TerminalView.SpanRole.CMD, true),
            seg("  •  ", TerminalView.SpanRole.ALIAS),
            seg("[0] ", TerminalView.SpanRole.PICKER, true),
            seg("Close guide", TerminalView.SpanRole.ALIAS)
        )
        if (customRecipeCount > 0) {
            out += rline(
                seg("  [cmd] ", TerminalView.SpanRole.PICKER, true),
                seg("Dynamic recipes".padEnd(20), TerminalView.SpanRole.CMD, true),
                seg(" $customRecipeCount installed — run `cmd ls` or `help all`", TerminalView.SpanRole.SUMMARY)
            )
            if (customRecipeIds.isNotEmpty()) {
                out += rline(
                    seg("        ${customRecipeIds.sorted().joinToString(" · ")}", TerminalView.SpanRole.EXAMPLE)
                )
            }
        }
        out += rline(
            seg("colors: ", TerminalView.SpanRole.ALIAS),
            seg("cmd", TerminalView.SpanRole.CMD, true),
            seg(" | ", TerminalView.SpanRole.ALIAS),
            seg("<args>", TerminalView.SpanRole.ARGS),
            seg(" | ", TerminalView.SpanRole.ALIAS),
            seg("why", TerminalView.SpanRole.SUMMARY),
            seg(" | ", TerminalView.SpanRole.ALIAS),
            seg("[GATED]", TerminalView.SpanRole.BADGE_GATED, true),
            seg("=string | ", TerminalView.SpanRole.ALIAS),
            seg("[PERM]", TerminalView.SpanRole.BADGE_WARN),
            seg("=perm", TerminalView.SpanRole.ALIAS)
        )
        out += rline(
            seg("pick [1-9], [A]=all, [0]=close, or type any command", TerminalView.SpanRole.EXAMPLE)
        )
        return out
    }

    fun buildCategory(catId: Int): List<TerminalView.RichLine> {
        val cat = CATEGORIES.firstOrNull { it.id == catId } ?: return buildMenu()
        val out = mutableListOf<TerminalView.RichLine>()
        out += rline(seg("━━ [${cat.id}] ${cat.title.uppercase(Locale.ROOT)} ━━", TerminalView.SpanRole.HEADER, true))
        for (e in ENTRIES.filter { it.categoryId == cat.id }) {
            val header = mutableListOf<TerminalView.RichSpan>()
            header += seg("  ${e.name}", TerminalView.SpanRole.CMD, true)
            if (e.args.isNotEmpty()) {
                header += seg(" ${e.args}", TerminalView.SpanRole.ARGS)
            }
            if (e.aliases.isNotEmpty()) {
                header += seg("  (${e.aliases.joinToString(", ")})", TerminalView.SpanRole.ALIAS)
            }
            header += seg("  [${e.badge.label}]", e.badge.role, e.badge == Badge.GATED)
            out += TerminalView.RichLine(header.joinToString("") { it.text }, header)
            out += rline(
                seg("      ${e.summary}", TerminalView.SpanRole.SUMMARY)
            )
            val exLine = if (e.example2.isNotEmpty()) "      ex: ${e.example}  •  ${e.example2}" else "      ex: ${e.example}"
            out += rline(seg(exLine, TerminalView.SpanRole.EXAMPLE))
        }
        out += rline(
            seg("tip: commands <1-9> • man <cmd> • commands all • commands (menu)", TerminalView.SpanRole.ALIAS)
        )
        return out
    }

    fun buildAllCompact(recipes: List<ScarletRecipes.Recipe> = emptyList()): List<TerminalView.RichLine> {
        val out = mutableListOf<TerminalView.RichLine>()
        out += rline(seg("━━ ALL SCARLET COMMANDS (${ENTRIES.size} ENTRIES) ━━", TerminalView.SpanRole.HEADER, true))
        for (cat in CATEGORIES) {
            out += rline(seg("[${cat.id}] ${cat.title}", TerminalView.SpanRole.HEADER, true))
            for (e in ENTRIES.filter { it.categoryId == cat.id }) {
                val parts = mutableListOf<TerminalView.RichSpan>()
                parts += seg("  ${e.name}", TerminalView.SpanRole.CMD, true)
                if (e.args.isNotEmpty()) parts += seg(" ${e.args}", TerminalView.SpanRole.ARGS)
                parts += seg(" [${e.badge.label}]", e.badge.role, e.badge == Badge.GATED)
                parts += seg(" — ${e.summary}", TerminalView.SpanRole.SUMMARY)
                out += TerminalView.RichLine(parts.joinToString("") { it.text }, parts)
            }
        }
        if (recipes.isNotEmpty()) {
            out += rline(seg("[cmd] Dynamic Recipes (${recipes.size})", TerminalView.SpanRole.HEADER, true))
            for (r in recipes.sortedBy { it.id }) {
                val tierRole = when (r.tier) {
                    "HEADLESS" -> TerminalView.SpanRole.BADGE_OK
                    "LINK" -> TerminalView.SpanRole.BADGE_WARN
                    else -> TerminalView.SpanRole.ALIAS
                }
                val parts = listOf(
                    seg("  ${r.id}", TerminalView.SpanRole.CMD, true),
                    seg(" [${r.tier}]", tierRole, false),
                    seg(" — ${r.desc.ifBlank { r.target }}", TerminalView.SpanRole.SUMMARY)
                )
                out += TerminalView.RichLine(parts.joinToString("") { it.text }, parts)
            }
        }
        out += rline(seg("tip: man <cmd> for deep card + examples • cmd seed <pack|all> for more recipes", TerminalView.SpanRole.ALIAS))
        return out
    }

    fun buildManCard(query: String): List<TerminalView.RichLine> {
        val q = query.trim().lowercase(Locale.ROOT)
        // 1. Exact command name or alias match
        val exact = ENTRIES.firstOrNull { e ->
            e.name.lowercase(Locale.ROOT) == q ||
                e.aliases.any { it.lowercase(Locale.ROOT) == q }
        }
        if (exact != null) return formatSingleCard(exact)

        // 2. Prefix match on command name or alias (e.g. `man gate games` -> `gate games`)
        val prefix = ENTRIES.firstOrNull { e ->
            e.name.lowercase(Locale.ROOT).startsWith(q) ||
                q.startsWith(e.name.lowercase(Locale.ROOT) + " ") ||
                e.aliases.any { it.lowercase(Locale.ROOT).startsWith(q) }
        }
        if (prefix != null) return formatSingleCard(prefix)

        // 3. Fuzzy keyword search suggestions
        val suggestions = ENTRIES.filter { e ->
            e.name.lowercase(Locale.ROOT).contains(q) ||
                e.summary.lowercase(Locale.ROOT).contains(q) ||
                e.keywords.any { it.contains(q) } ||
                e.aliases.any { it.lowercase(Locale.ROOT).contains(q) }
        }.take(6)

        val out = mutableListOf<TerminalView.RichLine>()
        out += rline(seg("[warn] no exact entry for '$query'", TerminalView.SpanRole.BADGE_WARN))
        if (suggestions.isNotEmpty()) {
            out += rline(seg("did you mean:", TerminalView.SpanRole.HEADER, true))
            for (s in suggestions) {
                out += rline(
                    seg("  ${s.name}", TerminalView.SpanRole.CMD, true),
                    if (s.args.isNotEmpty()) seg(" ${s.args}", TerminalView.SpanRole.ARGS) else seg("", TerminalView.SpanRole.ALIAS),
                    seg(" — ${s.summary}", TerminalView.SpanRole.SUMMARY)
                )
            }
        } else {
            out += rline(seg("run `commands` to browse all 9 categories.", TerminalView.SpanRole.ALIAS))
        }
        return out
    }

    private fun formatSingleCard(e: CommandEntry): List<TerminalView.RichLine> {
        val cat = CATEGORIES.firstOrNull { it.id == e.categoryId }
        val related = ENTRIES.filter { it.categoryId == e.categoryId && it.name != e.name }.take(4)
        val out = mutableListOf<TerminalView.RichLine>()
        out += rline(
            seg("━━ MAN: ", TerminalView.SpanRole.HEADER, true),
            seg(e.name.uppercase(Locale.ROOT), TerminalView.SpanRole.CMD, true),
            seg("  [${e.badge.label}]", e.badge.role, e.badge == Badge.GATED),
            seg(" ━━", TerminalView.SpanRole.HEADER, true)
        )
        out += rline(
            seg("  syntax:  ", TerminalView.SpanRole.ALIAS),
            seg(e.name, TerminalView.SpanRole.CMD, true),
            if (e.args.isNotEmpty()) seg(" ${e.args}", TerminalView.SpanRole.ARGS) else seg("", TerminalView.SpanRole.ALIAS)
        )
        if (e.aliases.isNotEmpty()) {
            out += rline(
                seg("  aliases: ", TerminalView.SpanRole.ALIAS),
                seg(e.aliases.joinToString(", "), TerminalView.SpanRole.SUMMARY)
            )
        }
        if (cat != null) {
            out += rline(
                seg("  group:   ", TerminalView.SpanRole.ALIAS),
                seg("[${cat.id}] ${cat.title}", TerminalView.SpanRole.SUMMARY)
            )
        }
        out += rline(
            seg("  what:    ", TerminalView.SpanRole.ALIAS),
            seg(e.summary, TerminalView.SpanRole.SUMMARY)
        )
        out += rline(
            seg("  ex 1:    ", TerminalView.SpanRole.ALIAS),
            seg(e.example, TerminalView.SpanRole.EXAMPLE)
        )
        if (e.example2.isNotEmpty()) {
            out += rline(
                seg("  ex 2:    ", TerminalView.SpanRole.ALIAS),
                seg(e.example2, TerminalView.SpanRole.EXAMPLE)
            )
        }
        if (related.isNotEmpty()) {
            out += rline(
                seg("  related: ", TerminalView.SpanRole.ALIAS),
                seg(related.joinToString("  •  ") { it.name }, TerminalView.SpanRole.CMD)
            )
        }
        return out
    }

    fun buildCustomRecipeManCard(r: ScarletRecipes.Recipe): List<TerminalView.RichLine> {
        val tierRole = when (r.tier) {
            "HEADLESS" -> TerminalView.SpanRole.BADGE_OK
            "LINK" -> TerminalView.SpanRole.BADGE_WARN
            else -> TerminalView.SpanRole.ALIAS
        }
        return listOf(
            rline(
                seg("━━ MAN: ", TerminalView.SpanRole.HEADER, true),
                seg(r.id, TerminalView.SpanRole.CMD, true),
                seg("  [${r.tier}]", tierRole, true),
                seg("  (${r.type})", TerminalView.SpanRole.ALIAS),
                seg(" ━━", TerminalView.SpanRole.HEADER, true)
            ),
            rline(seg("  what:    ", TerminalView.SpanRole.ALIAS), seg(r.desc.ifBlank { "(no description)" }, TerminalView.SpanRole.SUMMARY)),
            rline(seg("  target:  ", TerminalView.SpanRole.ALIAS), seg(r.target, TerminalView.SpanRole.ARGS)),
            rline(seg("  ex:      ", TerminalView.SpanRole.ALIAS), seg(r.example.ifBlank { r.id }, TerminalView.SpanRole.EXAMPLE)),
            rline(seg("  manage:  ", TerminalView.SpanRole.ALIAS), seg("cmd cat ${r.id}  •  cmd rm ${r.id}", TerminalView.SpanRole.ALIAS))
        )
    }

    fun resolveCategoryId(raw: String): Int? {
        val q = raw.trim().lowercase(Locale.ROOT)
        val num = q.toIntOrNull()
        if (num != null && num in 1..9) return num
        return CATEGORIES.firstOrNull { cat ->
            cat.slug == q || cat.aliases.any { it == q } || cat.title.lowercase(Locale.ROOT).startsWith(q)
        }?.id
    }
}
