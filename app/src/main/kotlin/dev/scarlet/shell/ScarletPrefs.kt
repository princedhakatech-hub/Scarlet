package dev.scarlet.shell

import android.content.Context
import java.security.SecureRandom

/**
 * Persistent preferences for Scarlet.
 * Security rule: NEVER writes typed lock strings to command history or logs.
 */
class ScarletPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("scarlet_shell", Context.MODE_PRIVATE)
    private val rng = SecureRandom()

    companion object {
        // Excludes visually ambiguous characters (0/O, 1/l/I) so the string stays painful
        // to type without causing unfair misreads.
        private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
        private const val KEY_LOCKED = "locked"
        private const val KEY_CHALLENGE = "challenge"
        private const val KEY_CHALLENGE_LEN = "challenge_len"
        private const val KEY_HISTORY = "history"
        private const val KEY_KB_MODE = "kb_mode"
        private const val KEY_UPDATE_ETAG = "update_etag"
        private const val KEY_UPDATE_JSON = "update_json"
        private const val KEY_UPDATE_LAST_CHECK = "update_last_check_ms"
        private const val MAX_HISTORY = 40
    }

    var isLocked: Boolean
        get() = prefs.getBoolean(KEY_LOCKED, true)
        set(value) = prefs.edit().putBoolean(KEY_LOCKED, value).apply()

    var challengeLength: Int
        get() = prefs.getInt(KEY_CHALLENGE_LEN, 32).coerceIn(12, 64)
        set(value) = prefs.edit().putInt(KEY_CHALLENGE_LEN, value.coerceIn(12, 64)).apply()

    var keyboardMode: String
        get() = prefs.getString(KEY_KB_MODE, "shell") ?: "shell"
        set(value) = prefs.edit().putString(KEY_KB_MODE, value).apply()

    var updateETag: String
        get() = prefs.getString(KEY_UPDATE_ETAG, "") ?: ""
        set(value) = prefs.edit().putString(KEY_UPDATE_ETAG, value).apply()

    var cachedUpdateJson: String
        get() = prefs.getString(KEY_UPDATE_JSON, "") ?: ""
        set(value) = prefs.edit().putString(KEY_UPDATE_JSON, value).apply()

    var lastUpdateCheckMs: Long
        get() = prefs.getLong(KEY_UPDATE_LAST_CHECK, 0L)
        set(value) = prefs.edit().putLong(KEY_UPDATE_LAST_CHECK, value).apply()

    fun getOrCreateChallenge(): String {
        val existing = prefs.getString(KEY_CHALLENGE, null)
        if (!existing.isNullOrEmpty() && existing.length == challengeLength) return existing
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

    fun loadHistory(): MutableList<String> {
        val raw = prefs.getString(KEY_HISTORY, "") ?: ""
        if (raw.isEmpty()) return mutableListOf()
        return raw.split('\n').filter { it.isNotEmpty() }.toMutableList()
    }

    fun saveHistory(items: List<String>) {
        val trimmed = items.takeLast(MAX_HISTORY)
        prefs.edit().putString(KEY_HISTORY, trimmed.joinToString("\n")).apply()
    }
}
