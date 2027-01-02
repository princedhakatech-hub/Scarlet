package dev.scarlet.shell

import android.content.Context
import org.json.JSONArray
import java.security.SecureRandom

/**
 * Persistent preferences for Scarlet.
 *
 * Security & durability rules (Plan 2):
 * - NEVER writes typed lock strings to command history or logs.
 * - History stored as JSONArray (auto-migrates legacy '\n'-delimited history once).
 * - Deduplicates consecutive identical commands and caps entry length (200 chars).
 * - Typed getters guard against corrupt ClassCastException across upgrades.
 * - Validates stored challenge strictly against ALPHABET (regenerates if corrupt).
 */
class ScarletPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("scarlet_shell", Context.MODE_PRIVATE)
    private val rng = SecureRandom()

    companion object {
        // Excludes visually ambiguous characters (0/O, 1/l/I)
        const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
        private const val KEY_CONFIG_VERSION = "config_version"
        private const val CURRENT_CONFIG_VERSION = 4

        val DEFAULT_GATED_PACKAGES: Set<String> = setOf(
            "com.instagram.android",
            "com.google.android.youtube",
            "com.twitter.android",
            "com.facebook.katana",
            "com.reddit.frontpage",
            "com.snapchat.android"
        )

        private const val KEY_LOCKED = "locked"
        private const val KEY_CHALLENGE = "challenge"
        private const val KEY_CHALLENGE_LEN = "challenge_len"
        private const val KEY_HISTORY = "history"
        private const val KEY_HISTORY_JSON = "history_json"
        private const val KEY_KB_MODE = "kb_mode"
        private const val KEY_RELOCK_POLICY = "relock_policy"
        private const val KEY_LAST_UNLOCK_MS = "last_unlock_epoch_ms"
        private const val KEY_UNLOCK_COUNT = "unlock_count"
        private const val KEY_THEME_ID = "theme_id"
        private const val KEY_FONT_SCALE = "font_scale"
        private const val KEY_PREVIEW_BAR = "preview_bar_enabled"
        private const val KEY_ZEN_MODE = "zen_mode"
        private const val KEY_HAPTICS = "haptics_enabled"
        private const val KEY_VOL_CTRL = "vol_ctrl_enabled"
        private const val KEY_ONBOARDING_DONE = "onboarding_done"
        private const val KEY_PINNED_HUD = "pinned_hud_text"
        private const val KEY_TIMER_END_MS = "timer_end_ms"
        private const val KEY_ALIASES_JSON = "aliases_json"
        private const val KEY_MACROS_JSON = "macros_json"
        private const val KEY_SOS_NUMBER = "sos_number"
        private const val KEY_GATED_PACKAGES_JSON = "gated_packages_json"
        private const val KEY_AUTO_GATE_GAMES = "auto_gate_games"
        private const val KEY_DEFAULT_PAY_PKG = "default_pay_pkg"
        private const val KEY_PROMPT_SYMBOL = "prompt_symbol"
        private const val KEY_KB_SOUND = "kb_sound"
        private const val KEY_KB_POPUP = "kb_popup"
        private const val KEY_RECIPES_SEEDED_V1 = "recipes_seeded_v1"
        private const val KEY_IMMERSIVE_STATUS_BAR = "immersive_status_bar"
        private const val KEY_TEMP_UNLOCKS_JSON = "temp_unlocks_json"
        private const val KEY_EXPIRED_TEMP_NOTICES_JSON = "expired_temp_notices_json"
        private const val KEY_CONTACT_ALIASES_JSON = "contact_aliases_json"
        private const val KEY_CMD_TIMESTAMPS = "cmd_timestamps"
        private const val KEY_PRISM_BG = "prism_bg"
        private const val KEY_LAST_PRESET = "last_preset"
        private const val KEY_PINNED_DRAWER_CMDS_JSON = "pinned_drawer_cmds_json"

        val VALID_PRESETS: Set<String> = setOf("normal", "comm", "dev", "night", "minimal", "")
        const val MAX_PINNED_DRAWER_CMDS = 6
        const val MAX_PINNED_CMD_LEN = 48
        val DEFAULT_PINNED_DRAWER_CMDS: List<String> = listOf(
            "msgs", "df", "copy last", "contact list", "allow-temp list", "cmd ls"
        )

        val PROMPT_PRESETS: List<String> = listOf(">", "$", "₹", "#", "λ", "»", "→", "€", "⚡", "🩸")

        /** Strips control chars/newlines and caps length cleanly to 8 code points / 16 UTF-16 chars. */
        fun sanitizePromptSymbol(raw: String): String {
            val cleaned = buildString {
                var codePoints = 0
                var i = 0
                while (i < raw.length && codePoints < 8 && length < 16) {
                    val cp = raw.codePointAt(i)
                    val charCount = Character.charCount(cp)
                    if (cp >= 0x20 && cp != 0x7F && !(length + charCount > 16)) {
                        appendCodePoint(cp)
                        codePoints++
                    }
                    i += charCount
                }
            }.trim()
            return cleaned.ifEmpty { ">" }
        }

        private const val KEY_UPDATE_ETAG = "update_etag"
        private const val KEY_UPDATE_JSON = "update_json"
        private const val KEY_UPDATE_LAST_CHECK = "update_last_check_ms"
        private const val KEY_UPDATE_SHA256 = "update_sha256"
        private const val KEY_UPDATE_TAG = "update_last_tag"
        private const val KEY_LAST_ATTEMPTED_CODE = "update_last_attempted_code"
        private const val KEY_LAST_INSTALLED_VERSION = "last_installed_version"

        private const val MAX_HISTORY = 40
        private const val MAX_HISTORY_ENTRY_LEN = 200
    }

    init {
        val ver = safeInt(KEY_CONFIG_VERSION, 1)
        if (ver < 2) {
            migrateHistoryIfNeeded()
        }
        if (ver < 3) {
            // v0.0.9 inverted app-gate migration: land unlocked in Scarlet shell, gate distracting apps instead!
            prefs.edit().putBoolean(KEY_LOCKED, false).apply()
            if (safeString(KEY_RELOCK_POLICY, "gate") == "screen") {
                prefs.edit().putString(KEY_RELOCK_POLICY, "gate").apply()
            }
            if (!prefs.contains(KEY_GATED_PACKAGES_JSON)) {
                saveGatedPackages(DEFAULT_GATED_PACKAGES)
            }
        }
        if (ver < 4) {
            // v0.0.39 rescue migration: exit blank zenMode / DEEP FOCUS / focus preset / code kb traps
            // (NEVER touches gated_packages, autoGateGames, challengeLength, or relockPolicy!)
            val ed = prefs.edit()
            ed.putBoolean(KEY_ZEN_MODE, false)
            ed.putString(KEY_KB_MODE, "shell")
            if (safeString(KEY_PINNED_HUD, "") == "DEEP FOCUS") {
                ed.putString(KEY_PINNED_HUD, "")
            }
            if (safeString(KEY_LAST_PRESET, "").trim().lowercase() == "focus") {
                ed.putString(KEY_LAST_PRESET, "")
            }
            ed.putInt(KEY_CONFIG_VERSION, CURRENT_CONFIG_VERSION)
            ed.apply()
        }
    }

    private fun safeBool(key: String, def: Boolean): Boolean =
        try { prefs.getBoolean(key, def) } catch (_: ClassCastException) { def }

    private fun safeInt(key: String, def: Int): Int =
        try { prefs.getInt(key, def) } catch (_: ClassCastException) { def }

    private fun safeLong(key: String, def: Long): Long =
        try { prefs.getLong(key, def) } catch (_: ClassCastException) { def }

    private fun safeString(key: String, def: String): String =
        try { prefs.getString(key, def) ?: def } catch (_: ClassCastException) { def }

    var isLocked: Boolean
        get() = safeBool(KEY_LOCKED, false)
        set(value) = prefs.edit().putBoolean(KEY_LOCKED, value).apply()

    var challengeLength: Int
        get() = safeInt(KEY_CHALLENGE_LEN, 32).coerceIn(12, 64)
        set(value) = prefs.edit().putInt(KEY_CHALLENGE_LEN, value.coerceIn(12, 64)).apply()

    var keyboardMode: String
        get() = safeString(KEY_KB_MODE, "shell").let { if (it == "code") "code" else "shell" }
        set(value) = prefs.edit().putString(KEY_KB_MODE, if (value == "code") "code" else "shell").apply()

    var relockPolicy: String
        get() = safeString(KEY_RELOCK_POLICY, "gate")
        set(value) = prefs.edit().putString(KEY_RELOCK_POLICY, value).apply()

    var lastUnlockEpochMs: Long
        get() = safeLong(KEY_LAST_UNLOCK_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_UNLOCK_MS, value).apply()

    var unlockCount: Int
        get() = safeInt(KEY_UNLOCK_COUNT, 0)
        set(value) = prefs.edit().putInt(KEY_UNLOCK_COUNT, value.coerceAtLeast(0)).apply()

    var themeId: String
        get() = safeString(KEY_THEME_ID, "blood").let {
            if (it in setOf("blood", "crimson", "ember", "sunlight", "hud")) it else "blood"
        }
        set(value) = prefs.edit().putString(KEY_THEME_ID, value).apply()

    var fontScale: String
        get() = safeString(KEY_FONT_SCALE, "md").let {
            if (it in setOf("sm", "md", "lg")) it else "md"
        }
        set(value) = prefs.edit().putString(KEY_FONT_SCALE, value).apply()

    var previewBarEnabled: Boolean
        get() = safeBool(KEY_PREVIEW_BAR, true)
        set(value) = prefs.edit().putBoolean(KEY_PREVIEW_BAR, value).apply()

    var zenMode: Boolean
        get() = safeBool(KEY_ZEN_MODE, false)
        set(value) = prefs.edit().putBoolean(KEY_ZEN_MODE, value).apply()

    var hapticsEnabled: Boolean
        get() = safeBool(KEY_HAPTICS, true)
        set(value) = prefs.edit().putBoolean(KEY_HAPTICS, value).apply()

    var volCtrlEnabled: Boolean
        get() = safeBool(KEY_VOL_CTRL, true)
        set(value) = prefs.edit().putBoolean(KEY_VOL_CTRL, value).apply()

    var onboardingDone: Boolean
        get() = safeBool(KEY_ONBOARDING_DONE, false)
        set(value) = prefs.edit().putBoolean(KEY_ONBOARDING_DONE, value).apply()

    var pinnedHudText: String
        get() = safeString(KEY_PINNED_HUD, "")
        set(value) = prefs.edit().putString(KEY_PINNED_HUD, value.take(80)).apply()

    var timerEndEpochMs: Long
        get() = safeLong(KEY_TIMER_END_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_TIMER_END_MS, value).apply()

    var sosNumber: String
        get() = safeString(KEY_SOS_NUMBER, "")
        set(value) = prefs.edit().putString(KEY_SOS_NUMBER, value.take(24)).apply()

    var defaultPayPkg: String
        get() = safeString(KEY_DEFAULT_PAY_PKG, "")
        set(value) = prefs.edit().putString(KEY_DEFAULT_PAY_PKG, value.trim().take(120)).apply()

    var autoGateGames: Boolean
        get() = safeBool(KEY_AUTO_GATE_GAMES, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_GATE_GAMES, value).apply()

    var promptSymbol: String
        get() = sanitizePromptSymbol(safeString(KEY_PROMPT_SYMBOL, ">"))
        set(value) = prefs.edit().putString(KEY_PROMPT_SYMBOL, sanitizePromptSymbol(value)).apply()

    var kbSound: String
        get() = safeString(KEY_KB_SOUND, "blood").let {
            if (it in ScarletSoundEngine.PRESETS) it else "blood"
        }
        set(value) {
            val clean = if (value.lowercase() in ScarletSoundEngine.PRESETS) value.lowercase() else "blood"
            prefs.edit().putString(KEY_KB_SOUND, clean).apply()
        }

    var kbPopup: Boolean
        get() = safeBool(KEY_KB_POPUP, true)
        set(value) = prefs.edit().putBoolean(KEY_KB_POPUP, value).apply()

    var recipesSeededV1: Boolean
        get() = safeBool(KEY_RECIPES_SEEDED_V1, false)
        set(value) = prefs.edit().putBoolean(KEY_RECIPES_SEEDED_V1, value).apply()

    var immersiveStatusBar: Boolean
        get() = safeBool(KEY_IMMERSIVE_STATUS_BAR, true)
        set(value) = prefs.edit().putBoolean(KEY_IMMERSIVE_STATUS_BAR, value).apply()

    var cmdTimestamps: Boolean
        get() = safeBool(KEY_CMD_TIMESTAMPS, true)
        set(value) = prefs.edit().putBoolean(KEY_CMD_TIMESTAMPS, value).apply()

    var prismBgEnabled: Boolean
        get() = safeBool(KEY_PRISM_BG, true)
        set(value) = prefs.edit().putBoolean(KEY_PRISM_BG, value).apply()

    var lastPresetId: String
        get() {
            val v = safeString(KEY_LAST_PRESET, "").trim().lowercase()
            return if (v in VALID_PRESETS) v else ""
        }
        set(value) {
            val clean = value.trim().lowercase()
            prefs.edit().putString(KEY_LAST_PRESET, if (clean in VALID_PRESETS) clean else "").apply()
        }

    fun getPinnedDrawerCommands(): MutableList<String> {
        val raw = safeString(KEY_PINNED_DRAWER_CMDS_JSON, "")
        if (raw.isBlank()) return mutableListOf()
        return runCatching {
            val arr = JSONArray(raw)
            val out = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val cmd = arr.optString(i, "").trim().replace(Regex("[\\r\\n]+"), " ")
                if (cmd.isNotEmpty() && cmd.length <= MAX_PINNED_CMD_LEN && cmd !in out) {
                    out.add(cmd)
                    if (out.size >= MAX_PINNED_DRAWER_CMDS) break
                }
            }
            out
        }.getOrElse { mutableListOf() }
    }

    fun savePinnedDrawerCommands(items: List<String>) {
        val arr = JSONArray()
        val seen = mutableSetOf<String>()
        for (raw in items) {
            val cmd = raw.trim().replace(Regex("[\\r\\n]+"), " ")
            if (cmd.isNotEmpty() && cmd.length <= MAX_PINNED_CMD_LEN && seen.add(cmd)) {
                arr.put(cmd)
                if (seen.size >= MAX_PINNED_DRAWER_CMDS) break
            }
        }
        prefs.edit().putString(KEY_PINNED_DRAWER_CMDS_JSON, arr.toString()).apply()
    }

    fun getGatedPackages(): MutableSet<String> {
        if (!prefs.contains(KEY_GATED_PACKAGES_JSON)) {
            return DEFAULT_GATED_PACKAGES.toMutableSet()
        }
        val raw = safeString(KEY_GATED_PACKAGES_JSON, "[]")
        return runCatching {
            val arr = JSONArray(raw)
            val out = mutableSetOf<String>()
            for (i in 0 until arr.length()) {
                val p = arr.optString(i, "").trim()
                if (p.isNotEmpty() && p.contains('.') && !p.contains(' ')) out.add(p)
            }
            out
        }.getOrElse { DEFAULT_GATED_PACKAGES.toMutableSet() }
    }

    fun saveGatedPackages(pkgs: Set<String>) {
        val arr = JSONArray()
        for (p in pkgs.sorted().take(100)) {
            val clean = p.trim()
            if (clean.isNotEmpty() && clean.contains('.') && !clean.contains(' ')) {
                arr.put(clean)
            }
        }
        prefs.edit().putString(KEY_GATED_PACKAGES_JSON, arr.toString()).apply()
    }

    fun getAliases(): MutableMap<String, String> = loadJsonMap(KEY_ALIASES_JSON)
    fun saveAliases(map: Map<String, String>) = saveJsonMap(KEY_ALIASES_JSON, map)

    /** Persisted contact nicknames (alias lowercase -> "phone|label"). */
    fun getContactAliases(): MutableMap<String, String> = loadJsonMap(KEY_CONTACT_ALIASES_JSON)
    fun saveContactAliases(map: Map<String, String>) = saveJsonMap(KEY_CONTACT_ALIASES_JSON, map)

    fun getMacros(): MutableMap<String, String> = loadJsonMap(KEY_MACROS_JSON)
    fun saveMacros(map: Map<String, String>) = saveJsonMap(KEY_MACROS_JSON, map)

    private fun loadJsonMap(key: String): MutableMap<String, String> {
        val raw = safeString(key, "")
        if (raw.isEmpty()) return mutableMapOf()
        return runCatching {
            val obj = org.json.JSONObject(raw)
            val out = mutableMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k, "")
                if (k.isNotBlank() && v.isNotBlank()) out[k] = v
            }
            out
        }.getOrElse { mutableMapOf() }
    }

    private fun saveJsonMap(key: String, map: Map<String, String>) {
        val obj = org.json.JSONObject()
        for ((k, v) in map) obj.put(k, v)
        prefs.edit().putString(key, obj.toString()).apply()
    }

    fun exportConfigJson(): String {
        val obj = org.json.JSONObject()
        obj.put("theme", themeId)
        obj.put("font_scale", fontScale)
        obj.put("kb_mode", keyboardMode)
        obj.put("locklen", challengeLength)
        obj.put("relock", relockPolicy)
        obj.put("preview_bar", previewBarEnabled)
        obj.put("zen", zenMode)
        obj.put("haptics", hapticsEnabled)
        obj.put("vol_ctrl", volCtrlEnabled)
        obj.put("unlock_count", unlockCount)
        return obj.toString(2)
    }

    var updateETag: String
        get() = safeString(KEY_UPDATE_ETAG, "")
        set(value) = prefs.edit().putString(KEY_UPDATE_ETAG, value).apply()

    var cachedUpdateJson: String
        get() = safeString(KEY_UPDATE_JSON, "")
        set(value) = prefs.edit().putString(KEY_UPDATE_JSON, value).apply()

    var lastUpdateCheckMs: Long
        get() = safeLong(KEY_UPDATE_LAST_CHECK, 0L)
        set(value) = prefs.edit().putLong(KEY_UPDATE_LAST_CHECK, value).apply()

    var updateSha256: String
        get() = safeString(KEY_UPDATE_SHA256, "")
        set(value) = prefs.edit().putString(KEY_UPDATE_SHA256, value).apply()

    var lastUpdateTag: String
        get() = safeString(KEY_UPDATE_TAG, "")
        set(value) = prefs.edit().putString(KEY_UPDATE_TAG, value).apply()

    var lastAttemptedUpdateCode: Long
        get() = safeLong(KEY_LAST_ATTEMPTED_CODE, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_ATTEMPTED_CODE, value).apply()

    var lastInstalledVersion: String
        get() = safeString(KEY_LAST_INSTALLED_VERSION, "")
        set(value) = prefs.edit().putString(KEY_LAST_INSTALLED_VERSION, value).apply()

    fun clearUpdateCachePrefs() {
        prefs.edit()
            .remove(KEY_UPDATE_ETAG)
            .remove(KEY_UPDATE_JSON)
            .remove(KEY_UPDATE_SHA256)
            .remove(KEY_UPDATE_TAG)
            .apply()
    }

    private fun isValidChallenge(s: String): Boolean {
        if (s.length != challengeLength) return false
        for (ch in s) {
            if (ALPHABET.indexOf(ch) < 0) return false
        }
        return true
    }

    fun getOrCreateChallenge(): String {
        val existing = safeString(KEY_CHALLENGE, "")
        if (isValidChallenge(existing)) return existing
        return regenerateChallenge()
    }

    fun regenerateChallenge(): String {
        val len = challengeLength
        val sb = StringBuilder(len)
        for (i in 0 until len) {
            sb.append(ALPHABET[rng.nextInt(ALPHABET.length)])
        }
        val fresh = sb.toString()
        prefs.edit().putString(KEY_CHALLENGE, fresh).apply()
        return fresh
    }

    private fun migrateHistoryIfNeeded() {
        val jsonRaw = safeString(KEY_HISTORY_JSON, "")
        if (jsonRaw.isNotEmpty()) return
        val legacy = safeString(KEY_HISTORY, "")
        if (legacy.isEmpty()) return
        val items = legacy.split('\n').filter { it.isNotBlank() }
        saveHistory(items)
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    fun loadHistory(): MutableList<String> {
        val jsonRaw = safeString(KEY_HISTORY_JSON, "")
        if (jsonRaw.isNotEmpty()) {
            return runCatching {
                val arr = JSONArray(jsonRaw)
                val out = mutableListOf<String>()
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "")
                    if (s.isNotBlank()) out.add(s.take(MAX_HISTORY_ENTRY_LEN))
                }
                out
            }.getOrElse { mutableListOf() }
        }
        // Fallback if legacy key still present before migration
        val legacy = safeString(KEY_HISTORY, "")
        if (legacy.isEmpty()) return mutableListOf()
        return legacy.split('\n')
            .filter { it.isNotBlank() }
            .map { it.take(MAX_HISTORY_ENTRY_LEN) }
            .toMutableList()
    }

    fun saveHistory(items: List<String>) {
        val deduped = ArrayList<String>(items.size.coerceAtMost(MAX_HISTORY))
        for (raw in items) {
            val entry = raw.trim()
            if (entry.isEmpty()) continue
            val clipped = entry.take(MAX_HISTORY_ENTRY_LEN)
            if (deduped.isNotEmpty() && deduped.last() == clipped) continue
            deduped.add(clipped)
        }
        val trimmed = deduped.takeLast(MAX_HISTORY)
        val arr = JSONArray()
        for (s in trimmed) arr.put(s)
        prefs.edit().putString(KEY_HISTORY_JSON, arr.toString()).apply()
    }

    fun removeHistoryAt(index: Int): String? {
        val current = loadHistory()
        if (index !in current.indices) return null
        val removed = current.removeAt(index)
        saveHistory(current)
        return removed
    }

    fun clearHistory() {
        prefs.edit().remove(KEY_HISTORY_JSON).remove(KEY_HISTORY).apply()
    }

    /** Temp unlock window map (pkg -> expiryEpochMs). Intentionally EXCLUDED from backup JSON! */
    fun getTempUnlocks(): MutableMap<String, Long> {
        val raw = safeString(KEY_TEMP_UNLOCKS_JSON, "")
        if (raw.isEmpty()) return mutableMapOf()
        return runCatching {
            val obj = org.json.JSONObject(raw)
            val out = mutableMapOf<String, Long>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optLong(k, 0L)
                if (k.isNotBlank() && v > 0L) out[k] = v
            }
            out
        }.getOrElse { mutableMapOf() }
    }

    fun saveTempUnlocks(map: Map<String, Long>) {
        val obj = org.json.JSONObject()
        for ((k, v) in map) {
            if (k.isNotBlank() && v > 0L) obj.put(k, v)
        }
        prefs.edit().putString(KEY_TEMP_UNLOCKS_JSON, obj.toString()).apply()
    }

    fun addExpiredTempNotice(label: String) {
        val clean = label.trim().take(48)
        if (clean.isEmpty()) return
        val existing = drainExpiredTempNotices().toMutableList()
        if (clean !in existing) existing.add(clean)
        val arr = JSONArray()
        existing.takeLast(8).forEach { arr.put(it) }
        prefs.edit().putString(KEY_EXPIRED_TEMP_NOTICES_JSON, arr.toString()).apply()
    }

    fun drainExpiredTempNotices(): List<String> {
        val raw = safeString(KEY_EXPIRED_TEMP_NOTICES_JSON, "")
        if (raw.isEmpty()) return emptyList()
        prefs.edit().remove(KEY_EXPIRED_TEMP_NOTICES_JSON).apply()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i -> arr.optString(i, "").takeIf { it.isNotBlank() } }
        }.getOrDefault(emptyList())
    }
}
