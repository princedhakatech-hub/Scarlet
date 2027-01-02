package dev.scarlet.shell

import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Direct JNI wrapper into Blood 0.0.28's native android-arm64 `libscarlet_core.so`.
 *
 * Single-source-of-truth ABI action codes (mirrored verbatim from core/lib.blood):
 *   0..18 — see constants below.
 * Includes trap detection, consecutive-trap circuit breaker, empty-target lock protection,
 * full fallback parity, and `selfTest()`.
 */
object ScarletNative {
    const val ACTION_TEXT = 0
    const val ACTION_CAMERA = 1
    const val ACTION_DIALER = 2
    const val ACTION_TORCH_ON = 3
    const val ACTION_TORCH_OFF = 4
    const val ACTION_LOCK = 5
    const val ACTION_CLEAR = 6
    const val ACTION_OPEN_APP = 7
    const val ACTION_UNKNOWN = 8
    const val ACTION_UPDATE = 9
    const val ACTION_APPS = 10
    const val ACTION_SETTINGS = 11
    const val ACTION_SETTINGS_PANEL = 12
    const val ACTION_HOME_SETTINGS = 13
    const val ACTION_IME_SETTINGS = 14
    const val ACTION_KB_MODE = 15
    const val ACTION_LOCKLEN = 16
    const val ACTION_RELOCK = 17
    const val ACTION_PICK_INDEX = 18
    const val ACTION_APP_INFO = 19
    const val ACTION_DIAG = 20
    const val ACTION_TORCH_TOGGLE = 21
    const val ACTION_CONFIG = 22
    const val ACTION_TAB = 23
    const val ACTION_THEME = 24
    const val ACTION_NOTE = 25
    const val ACTION_CALC = 26
    const val ACTION_HUD = 27
    const val ACTION_SETUP = 28
    const val ACTION_STATS = 29
    const val ACTION_DRAWER = 30
    const val ACTION_ALIAS = 31
    const val ACTION_MACRO = 32
    const val ACTION_WEB = 33
    const val ACTION_QR = 34
    const val ACTION_BACKUP = 35
    const val ACTION_SCRIPT = 36
    const val ACTION_CALL = 37
    const val ACTION_CONTACT = 38
    const val ACTION_SMS = 39
    const val ACTION_WA = 40
    const val ACTION_NOTIF = 41
    const val ACTION_VOICE = 42
    const val ACTION_SHIZUKU = 43
    const val ACTION_SOS = 44
    const val ACTION_PAY = 45
    const val ACTION_SCAN = 46
    const val ACTION_REPLY = 47
    const val ACTION_NORMAL = 48
    const val ACTION_GATE = 49
    const val ACTION_PROMPT = 50
    const val ACTION_COMMANDS = 51
    const val ACTION_CMD = 52
    const val ACTION_TERMUX = 53
    const val ACTION_MEDIA = 54
    const val ACTION_ALARM = 55
    const val ACTION_USAGE = 56
    const val ACTION_CLIP = 57
    const val ACTION_FILES = 58
    const val ACTION_HISTORY = 59
    const val ACTION_TEMP_ALLOW = 60
    const val ACTION_NET = 61
    const val ACTION_DEV = 62
    const val ACTION_STORAGE = 63

    private const val TRAP_SENTINEL = -1L
    private const val MAX_CONSECUTIVE_TRAPS = 3
    private const val MAX_INPUT_BYTES = 256
    private const val OUT_BUF_BYTES = 512

    data class RouteResult(val action: Int, val message: String, val fromBlood: Boolean)
    data class LockProgress(val matchedLen: Int, val hasError: Boolean)

    @Volatile var isNativeReady: Boolean = false
        private set

    @Volatile var loadError: String? = null
        private set

    @Volatile var lastTrapSummary: String? = null
        private set

    @Volatile var coreVersion: String = "kotlin fallback"
        private set

    @Volatile private var consecutiveTraps = 0

    init {
        try {
            System.loadLibrary("scarlet_core")
            System.loadLibrary("scarlet_jni")
            val verBuf = ByteArray(128)
            val verLen = nativeCoreVersion(verBuf)
            coreVersion = if (verLen > 0) {
                String(verBuf, 0, verLen.coerceAtMost(verBuf.size), StandardCharsets.UTF_8)
            } else {
                "blood native"
            }
            isNativeReady = true
        } catch (t: Throwable) {
            isNativeReady = false
            loadError = t.message ?: t.javaClass.simpleName
            coreVersion = "kotlin fallback"
        }
    }

    @JvmStatic private external fun nativeRoute(rawCmd: ByteArray, outBuf: ByteArray): Long
    @JvmStatic private external fun nativeCheckLock(target: ByteArray, typed: ByteArray): Int
    @JvmStatic private external fun nativeLockProgress(target: ByteArray, typed: ByteArray): Int
    @JvmStatic private external fun nativeCoreVersion(outBuf: ByteArray): Int
    @JvmStatic private external fun nativeLastTrapCode(): Int
    @JvmStatic private external fun nativeLastTrapMsg(): String
    @JvmStatic private external fun nativeSynthClick(preset: Int, sampleRate: Int, keyKind: Int, outBuf: ByteArray): Int
    @JvmStatic private external fun nativeValidateRecipeId(idBytes: ByteArray): Long
    @JvmStatic private external fun nativeFuzzyScore(queryBytes: ByteArray, candBytes: ByteArray): Long

    /** Validates a lowercase recipe ID (`cat.name`) directly in Blood native core. */
    fun validateRecipeId(id: String): Boolean? {
        if (!isNativeReady) return null
        return try {
            nativeValidateRecipeId(id.toByteArray(StandardCharsets.UTF_8)) == 1L
        } catch (t: Throwable) {
            lastTrapSummary = "validateRecipeId exc: ${t.message ?: t.javaClass.simpleName}"
            null
        }
    }

    /** Scores fuzzy match quality directly in Blood native core (exact=1000, prefix=500+, sub=250+, seq=100+, none=0). */
    fun fuzzyScore(query: String, candidate: String): Int? {
        if (!isNativeReady) return null
        return try {
            nativeFuzzyScore(
                query.toByteArray(StandardCharsets.UTF_8),
                candidate.toByteArray(StandardCharsets.UTF_8)
            ).toInt()
        } catch (t: Throwable) {
            lastTrapSummary = "fuzzyScore exc: ${t.message ?: t.javaClass.simpleName}"
            null
        }
    }

    /** Synthesizes a 16-bit LE mono PCM click waveform directly via Blood's native DSP. */
    fun synthClick(preset: Int, sampleRate: Int, keyKind: Int, outBuf: ByteArray): Int {
        if (!isNativeReady || preset <= 0 || outBuf.size < 4) return 0
        return try {
            nativeSynthClick(preset, sampleRate, keyKind, outBuf)
        } catch (t: Throwable) {
            lastTrapSummary = "synthClick exc: ${t.message ?: t.javaClass.simpleName}"
            0
        }
    }

    private fun isRecipeDotCmd(tok: String): Boolean =
        RECIPE_DOT_REGEX.matches(tok)

    private val RECIPE_DOT_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_-]*\\.[a-zA-Z0-9_-]+$")

    private fun recordTrap(context: String) {
        val code = runCatching { nativeLastTrapCode() }.getOrDefault(-1)
        val msg = runCatching { nativeLastTrapMsg() }.getOrDefault("")
        lastTrapSummary = "$context trap=$code ${msg.trim()}".trim()
        consecutiveTraps++
        if (consecutiveTraps >= MAX_CONSECUTIVE_TRAPS) {
            isNativeReady = false
            loadError = lastTrapSummary
        }
    }

    fun route(input: String): RouteResult {
        if (isNativeReady) {
            try {
                val raw = input.toByteArray(StandardCharsets.UTF_8)
                val out = ByteArray(OUT_BUF_BYTES)
                val packed = nativeRoute(raw, out)
                if (packed == TRAP_SENTINEL) {
                    recordTrap("route")
                } else {
                    if (packed == 0L && input.isNotBlank()) {
                        val trapCode = nativeLastTrapCode()
                        if (trapCode != 0) {
                            recordTrap("route")
                            return fallbackRoute(input)
                        }
                    }
                    consecutiveTraps = 0
                    val action = (packed ushr 32).toInt()
                    val len = (packed and 0xFFFF_FFFFL).toInt().coerceIn(0, out.size)
                    val msg = String(out, 0, len, StandardCharsets.UTF_8)
                    return RouteResult(action, msg, fromBlood = true)
                }
            } catch (t: Throwable) {
                lastTrapSummary = "route exc: ${t.message ?: t.javaClass.simpleName}"
            }
        }
        return fallbackRoute(input)
    }

    /** Strictly case-sensitive; NEVER unlocks on empty target! */
    fun checkLock(target: String, typed: String): Boolean {
        if (target.isEmpty()) return false
        if (isNativeReady) {
            try {
                val res = nativeCheckLock(
                    target.toByteArray(StandardCharsets.UTF_8),
                    typed.toByteArray(StandardCharsets.UTF_8)
                )
                return res == 1
            } catch (t: Throwable) {
                lastTrapSummary = "checkLock exc: ${t.message ?: t.javaClass.simpleName}"
            }
        }
        return target == typed
    }

    /** Strictly case-sensitive prefix progress; rejects empty target safely! */
    fun lockProgress(target: String, typed: String): LockProgress {
        if (target.isEmpty()) {
            return LockProgress(0, hasError = typed.isNotEmpty())
        }
        if (isNativeReady) {
            try {
                val res = nativeLockProgress(
                    target.toByteArray(StandardCharsets.UTF_8),
                    typed.toByteArray(StandardCharsets.UTF_8)
                )
                val hasErr = (res and Int.MIN_VALUE) != 0
                val matched = res and 0x7FFF_FFFF
                return LockProgress(matched, hasErr)
            } catch (t: Throwable) {
                lastTrapSummary = "lockProgress exc: ${t.message ?: t.javaClass.simpleName}"
            }
        }
        var i = 0
        while (i < typed.length) {
            if (i >= target.length || typed[i] != target[i]) {
                return LockProgress(i, hasError = true)
            }
            i++
        }
        return LockProgress(i, hasError = false)
    }

    /** Quick diagnostic self-test verifying JNI round-trip cleanly. */
    fun selfTest(): String {
        if (!isNativeReady) return "[warn] native inactive: ${loadError ?: "unavailable"}"
        val rHelp = route("HELP")
        val lockOk = checkLock("AbCd", "AbCd") && !checkLock("AbCd", "abcd") && !checkLock("", "")
        val progOk = lockProgress("AbCd", "Ab").let { it.matchedLen == 2 && !it.hasError }
        return if (rHelp.fromBlood && rHelp.action == ACTION_TEXT && lockOk && progOk) {
            "[ok] blood self-test passed ($coreVersion)"
        } else {
            "[err] blood self-test failed (route=${rHelp.action}, lock=$lockOk, prog=$progOk)"
        }
    }

    /** 100% parity fallback router matching core/lib.blood ASCII rules. */
    private fun fallbackRoute(input: String): RouteResult {
        if (input.toByteArray(StandardCharsets.UTF_8).size > MAX_INPUT_BYTES) {
            return RouteResult(ACTION_UNKNOWN, "input too long (max 256 bytes)", false)
        }
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return RouteResult(ACTION_TEXT, "", false)

        val parts = trimmed.split(Regex("\\s+"))
        val t1 = parts[0].lowercase(Locale.ROOT)
        val rest1 = if (parts.size > 1) trimmed.substring(parts[0].length).trim() else ""
        val t2 = parts.getOrNull(1)?.lowercase(Locale.ROOT) ?: ""
        val rest2 = if (parts.size > 2) parts.drop(2).joinToString(" ") else ""

        if (parts.size == 1 && t1.length == 1 && t1[0] in '1'..'6') {
            return RouteResult(ACTION_PICK_INDEX, t1, false)
        }

        if (trimmed.startsWith("=")) {
            val expr = trimmed.substring(1).trim()
            return if (expr.isNotEmpty()) RouteResult(ACTION_CALC, expr, false)
            else RouteResult(ACTION_UNKNOWN, "usage: = <expression>", false)
        }

        if (parts.size == 1) {
            return when (t1) {
                "camera", "cam" -> RouteResult(ACTION_CAMERA, "launching camera...", false)
                "dialer", "phone" -> RouteResult(ACTION_DIALER, "opening dialer...", false)
                "lock", "lk" -> RouteResult(ACTION_LOCK, "engaging scarlet lock...", false)
                "clear", "cls" -> RouteResult(ACTION_CLEAR, "", false)
                "help", "?" -> RouteResult(
                    ACTION_TEXT,
                    "cmds: camera, dialer, open <app>, gate/allow/gates, normal, pay/gpay/phonepe/scan, msgs, reply <id> <msg>, prompt <sym>, notif, wa/sms/call, config, tab, theme, note, = <expr>, hud, timer, lock, update, commands",
                    false
                )
                "commands", "cmds", "man" -> RouteResult(ACTION_COMMANDS, "", false)
                "config", "cfg" -> RouteResult(ACTION_CONFIG, "", false)
                "tab", "tabs" -> RouteResult(ACTION_TAB, "list", false)
                "theme" -> RouteResult(ACTION_THEME, "list", false)
                "notes" -> RouteResult(ACTION_NOTE, "list", false)
                "note", "code" -> RouteResult(ACTION_NOTE, "scratch.txt", false)
                "setup", "onboarding" -> RouteResult(ACTION_SETUP, "", false)
                "stats" -> RouteResult(ACTION_STATS, "", false)
                "drawer" -> RouteResult(ACTION_DRAWER, "", false)
                "hud" -> RouteResult(ACTION_HUD, "status", false)
                "aliases", "alias" -> RouteResult(ACTION_ALIAS, "list", false)
                "macros", "macro" -> RouteResult(ACTION_MACRO, "list", false)
                "export" -> RouteResult(ACTION_BACKUP, "export", false)
                "import" -> RouteResult(ACTION_BACKUP, "import", false)
                "script", "scripts" -> RouteResult(ACTION_SCRIPT, "list", false)
                "g", "yt", "map", "url" -> RouteResult(ACTION_UNKNOWN, "usage: g|yt|map|url <query>", false)
                "qr" -> RouteResult(ACTION_UNKNOWN, "usage: qr <text>", false)
                "notif" -> RouteResult(ACTION_NOTIF, "list", false)
                "msgs", "msg" -> RouteResult(ACTION_NOTIF, "__msgs__", false)
                "reply" -> RouteResult(ACTION_UNKNOWN, "usage: reply <id> <text>", false)
                "pay" -> RouteResult(ACTION_PAY, "open", false)
                "gpay", "phonepe", "bharatpe", "paytm", "bhim" -> RouteResult(ACTION_PAY, t1, false)
                "scan" -> RouteResult(ACTION_SCAN, "", false)
                "normal", "home" -> RouteResult(ACTION_NORMAL, "", false)
                "gates", "gate" -> RouteResult(ACTION_GATE, "list", false)
                "allow" -> RouteResult(ACTION_UNKNOWN, "usage: allow <app>", false)
                "prompt" -> RouteResult(ACTION_PROMPT, "status", false)
                "voice", "mic" -> RouteResult(ACTION_VOICE, "", false)
                "sos" -> RouteResult(ACTION_SOS, "trigger", false)
                "call" -> RouteResult(ACTION_UNKNOWN, "usage: call <number|name>", false)
                "contact" -> RouteResult(ACTION_UNKNOWN, "usage: contact <name> | list | set <alias> <num|name> | rm <alias>", false)
                "sms", "wa" -> RouteResult(ACTION_UNKNOWN, "usage: sms|wa <who> <msg>", false)
                "sh" -> RouteResult(ACTION_UNKNOWN, "usage: sh <command>", false)
                "unalias" -> RouteResult(ACTION_UNKNOWN, "usage: unalias <name>", false)
                "unmacro" -> RouteResult(ACTION_UNKNOWN, "usage: unmacro <name>", false)
                "diag" -> RouteResult(ACTION_DIAG, "", false)
                "sysinfo", "si" -> RouteResult(ACTION_TEXT, "SCARLET shell | fallback mode", false)
                "apps" -> RouteResult(ACTION_APPS, "", false)
                "settings" -> RouteResult(ACTION_SETTINGS, "", false)
                "exit-launcher" -> RouteResult(ACTION_HOME_SETTINGS, "", false)
                "wifi" -> RouteResult(ACTION_SETTINGS_PANEL, "wifi", false)
                "bt", "bluetooth" -> RouteResult(ACTION_SETTINGS_PANEL, "bt", false)
                "data" -> RouteResult(ACTION_SETTINGS_PANEL, "data", false)
                "hotspot" -> RouteResult(ACTION_SETTINGS_PANEL, "hotspot", false)
                "airplane", "flight" -> RouteResult(ACTION_SETTINGS_PANEL, "airplane", false)
                "location", "gps" -> RouteResult(ACTION_SETTINGS_PANEL, "location", false)
                "dnd" -> RouteResult(ACTION_SETTINGS_PANEL, "dnd", false)
                "display" -> RouteResult(ACTION_SETTINGS_PANEL, "display", false)
                "sound" -> RouteResult(ACTION_SETTINGS_PANEL, "sound", false)
                "update" -> RouteResult(ACTION_UPDATE, "install", false)
                "changelog" -> RouteResult(ACTION_UPDATE, "log", false)
                "relock" -> RouteResult(ACTION_RELOCK, "status", false)
                "open" -> RouteResult(ACTION_UNKNOWN, "usage: open <app>", false)
                "torch", "flash" -> RouteResult(ACTION_TORCH_TOGGLE, "", false)
                "info" -> RouteResult(ACTION_UNKNOWN, "usage: info <app>", false)
                "kb" -> RouteResult(ACTION_UNKNOWN, "usage: kb shell|code|sound <preset>|popup on|off|status", false)
                "locklen" -> RouteResult(ACTION_UNKNOWN, "usage: locklen <12..64>", false)
                "cmd" -> RouteResult(ACTION_CMD, "--help", false)
                "tx" -> RouteResult(ACTION_TERMUX, "status", false)
                "vol" -> RouteResult(ACTION_MEDIA, "vol status", false)
                "mute", "unmute", "play", "pause", "next", "prev" -> RouteResult(ACTION_MEDIA, t1, false)
                "alarm" -> RouteResult(ACTION_UNKNOWN, "usage: alarm <HH:MM> [label]", false)
                "remind" -> RouteResult(ACTION_UNKNOWN, "usage: remind <Nm|Ns|HH:MM> [label]", false)
                "usage" -> RouteResult(ACTION_USAGE, "list", false)
                "clip" -> RouteResult(ACTION_CLIP, "list", false)
                "files" -> RouteResult(ACTION_FILES, "ls", false)
                "history", "hist" -> RouteResult(ACTION_HISTORY, "list", false)
                "allow-temp" -> RouteResult(ACTION_TEMP_ALLOW, "list", false)
                "net" -> RouteResult(ACTION_NET, "net", false)
                "ip" -> RouteResult(ACTION_NET, "ip", false)
                "dns" -> RouteResult(ACTION_UNKNOWN, "usage: dns <host>", false)
                "ping" -> RouteResult(ACTION_UNKNOWN, "usage: ping <host> [1..6]", false)
                "pass" -> RouteResult(ACTION_DEV, "pass", false)
                "epoch" -> RouteResult(ACTION_DEV, "epoch now", false)
                "hash" -> RouteResult(ACTION_UNKNOWN, "usage: hash <md5|sha1|sha256|sha512> <text>", false)
                "b64" -> RouteResult(ACTION_UNKNOWN, "usage: b64 <enc|dec> <text>", false)
                "tz" -> RouteResult(ACTION_UNKNOWN, "usage: tz <HH:MM> <from> to <to>", false)
                "df", "storage" -> RouteResult(ACTION_STORAGE, "df", false)
                else -> if (isRecipeDotCmd(t1)) RouteResult(ACTION_CMD, "exec:$trimmed", false)
                else RouteResult(ACTION_UNKNOWN, "unknown command (try: help)", false)
            }
        }

        return when (t1) {
            "open" -> RouteResult(ACTION_OPEN_APP, rest1, false)
            "info" -> RouteResult(ACTION_APP_INFO, rest1, false)
            "tab" -> when {
                parts.size == 2 && t2 in setOf("new", "next", "prev", "close", "clear", "list", "1", "2", "3", "4", "5") ->
                    RouteResult(ACTION_TAB, t2, false)
                parts.size == 3 && t2 == "clear" && rest2.toIntOrNull() in 1..5 ->
                    RouteResult(ACTION_TAB, "clear $rest2", false)
                else -> RouteResult(ACTION_UNKNOWN, "usage: tab new|next|prev|close|clear [1..5]|list|<1..5>", false)
            }
            "theme" -> if (parts.size == 2 && t2 in setOf("blood", "crimson", "ember", "sunlight", "hud", "list")) {
                RouteResult(ACTION_THEME, t2, false)
            } else RouteResult(ACTION_UNKNOWN, "usage: theme blood|crimson|ember|sunlight|hud", false)
            "note", "code" -> RouteResult(ACTION_NOTE, rest1, false)
            "hud" -> if (parts.size == 2 && t2 == "clear") RouteResult(ACTION_HUD, "clear", false)
            else RouteResult(ACTION_HUD, rest1, false)
            "timer" -> {
                val mins = if (parts.size == 2) t2.toIntOrNull() else null
                if (mins != null && mins in 1..180) RouteResult(ACTION_HUD, mins.toString(), false)
                else RouteResult(ACTION_UNKNOWN, "usage: timer <1..180>", false)
            }
            "alias", "unalias" -> RouteResult(ACTION_ALIAS, rest1, false)
            "macro", "unmacro" -> RouteResult(ACTION_MACRO, rest1, false)
            "g", "yt", "map", "url" -> RouteResult(ACTION_WEB, trimmed, false)
            "qr" -> if (t2 == "scan") RouteResult(ACTION_SCAN, rest2, false)
            else RouteResult(ACTION_QR, rest1, false)
            "scan" -> RouteResult(ACTION_SCAN, rest1, false)
            "pay" -> RouteResult(ACTION_PAY, rest1, false)
            "reply" -> RouteResult(ACTION_REPLY, rest1, false)
            "gate" -> if (parts.size == 2 && t2 == "list") RouteResult(ACTION_GATE, "list", false)
            else RouteResult(ACTION_GATE, trimmed, false)
            "allow" -> RouteResult(ACTION_GATE, trimmed, false)
            "commands", "cmds", "man", "help" -> RouteResult(ACTION_COMMANDS, rest1, false)
            "cmd" -> RouteResult(ACTION_CMD, rest1, false)
            "tx" -> RouteResult(ACTION_TERMUX, rest1, false)
            "vol" -> RouteResult(ACTION_MEDIA, "vol $rest1", false)
            "alarm" -> RouteResult(ACTION_ALARM, "alarm $rest1", false)
            "remind" -> RouteResult(ACTION_ALARM, "remind $rest1", false)
            "usage" -> RouteResult(ACTION_USAGE, rest1, false)
            "clip" -> RouteResult(ACTION_CLIP, rest1, false)
            "files" -> RouteResult(ACTION_FILES, rest1, false)
            "history", "hist" -> RouteResult(ACTION_HISTORY, rest1, false)
            "allow-temp" -> RouteResult(ACTION_TEMP_ALLOW, rest1, false)
            "net" -> RouteResult(ACTION_NET, "net $rest1", false)
            "ip" -> RouteResult(ACTION_NET, "ip", false)
            "dns" -> RouteResult(ACTION_NET, "dns $rest1", false)
            "ping" -> RouteResult(ACTION_NET, "ping $rest1", false)
            "pass" -> RouteResult(ACTION_DEV, "pass $rest1", false)
            "hash" -> RouteResult(ACTION_DEV, "hash $rest1", false)
            "b64" -> RouteResult(ACTION_DEV, "b64 $rest1", false)
            "epoch" -> RouteResult(ACTION_DEV, "epoch $rest1", false)
            "tz" -> RouteResult(ACTION_DEV, "tz $rest1", false)
            "storage" -> if (parts.size == 2 && t2 == "clean") RouteResult(ACTION_STORAGE, "clean", false)
            else RouteResult(ACTION_STORAGE, rest1, false)
            "wifi", "data", "hotspot", "bt", "bluetooth" -> if (parts.size == 2 && t2 in setOf("on", "off")) {
                val base = if (t1 == "bluetooth") "bt" else t1
                RouteResult(ACTION_SETTINGS_PANEL, "$base $t2", false)
            } else RouteResult(ACTION_UNKNOWN, "usage: wifi|data|hotspot|bt [on|off]", false)
            "prompt" -> if (parts.size == 2 && t2 == "reset") RouteResult(ACTION_PROMPT, "reset", false)
            else RouteResult(ACTION_PROMPT, rest1, false)
            "script" -> RouteResult(ACTION_SCRIPT, rest1, false)
            "call" -> RouteResult(ACTION_CALL, rest1, false)
            "contact" -> RouteResult(ACTION_CONTACT, rest1, false)
            "sms" -> RouteResult(ACTION_SMS, rest1, false)
            "wa" -> RouteResult(ACTION_WA, rest1, false)
            "notif" -> RouteResult(ACTION_NOTIF, rest1, false)
            "sh" -> RouteResult(ACTION_SHIZUKU, rest1, false)
            "sos" -> RouteResult(ACTION_SOS, rest1, false)
            "apps" -> RouteResult(ACTION_APPS, rest1, false)
            "ls" -> if (t2 == "apps") RouteResult(ACTION_APPS, rest2, false)
            else RouteResult(ACTION_UNKNOWN, "unknown command (try: help)", false)
            "torch", "flash" -> when {
                parts.size == 2 && t2 == "on" -> RouteResult(ACTION_TORCH_ON, "[ok] hardware flash = ON", false)
                parts.size == 2 && t2 == "off" -> RouteResult(ACTION_TORCH_OFF, "[ok] hardware flash = OFF", false)
                else -> RouteResult(ACTION_UNKNOWN, "usage: torch on|off", false)
            }
            "settings" -> if (parts.size == 2 && t2 == "home") RouteResult(ACTION_HOME_SETTINGS, "", false)
            else RouteResult(ACTION_UNKNOWN, "usage: settings [home]", false)
            "ime" -> if (parts.size == 2 && t2 == "setup") RouteResult(ACTION_IME_SETTINGS, "", false)
            else RouteResult(ACTION_UNKNOWN, "usage: ime setup", false)
            "kb" -> when {
                parts.size == 2 && t2 == "code" -> RouteResult(ACTION_KB_MODE, "code", false)
                parts.size == 2 && t2 == "shell" -> RouteResult(ACTION_KB_MODE, "shell", false)
                t2 in setOf("sound", "popup", "status") -> RouteResult(ACTION_KB_MODE, rest1, false)
                else -> RouteResult(ACTION_UNKNOWN, "usage: kb shell|code|sound <preset>|popup on|off|status", false)
            }
            "locklen" -> {
                val n = if (parts.size == 2) t2.toIntOrNull() else null
                if (n != null && n in 12..64) RouteResult(ACTION_LOCKLEN, n.toString(), false)
                else RouteResult(ACTION_UNKNOWN, "usage: locklen <12..64>", false)
            }
            "relock" -> if (parts.size == 2 && t2 in setOf("gate", "screen-strict", "screen", "off", "5m", "15m", "30m")) {
                RouteResult(ACTION_RELOCK, t2, false)
            } else {
                RouteResult(ACTION_UNKNOWN, "usage: relock gate|screen-strict|screen|5m|15m|30m|off", false)
            }
            "update" -> when {
                t2 == "check" && parts.size == 2 -> RouteResult(ACTION_UPDATE, "check", false)
                t2 == "check" && parts.size == 3 && rest2.equals("--fresh", true) -> RouteResult(ACTION_UPDATE, "fresh", false)
                t2 == "--fresh" && parts.size == 2 -> RouteResult(ACTION_UPDATE, "fresh", false)
                (t2 == "-y" || t2 == "now") && parts.size == 2 -> RouteResult(ACTION_UPDATE, "yes", false)
                t2 in setOf("log", "notes", "changelog") && parts.size == 2 -> RouteResult(ACTION_UPDATE, "log", false)
                else -> RouteResult(ACTION_UNKNOWN, "usage: update [-y | now | check [--fresh] | log]", false)
            }
            else -> if (isRecipeDotCmd(t1)) RouteResult(ACTION_CMD, "exec:$trimmed", false)
            else RouteResult(ACTION_UNKNOWN, "unknown command (try: help)", false)
        }
    }
}
