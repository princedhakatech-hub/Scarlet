package dev.scarlet.shell

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Pure Linux-style Dynamic Recipe Engine (`cmd` + `filesDir/recipes.json`).
 * Lets users add, inspect, remove, and run namespaced commands (`comm.tg @alice`, `comm.meet`)
 * with ZERO APK rebuilds using 6 safe execution primitives: uri, share, shortcut, app, macro, sh.
 */
class ScarletRecipes(private val context: Context) {

    data class Recipe(
        val id: String,       // e.g. "comm.tg"
        val cat: String,      // e.g. "comm"
        val name: String,     // e.g. "tg"
        val type: String,     // "uri" | "share" | "shortcut" | "app" | "macro" | "sh"
        val target: String,   // template supporting {1}, {2}, {3}, {rest}
        val tier: String,     // "HEADLESS" | "LINK" | "APP"
        val desc: String,
        val example: String,
        val confirm: Boolean = false,
        val builtin: Boolean = false
    )

    companion object {
        val VALID_TYPES = setOf("uri", "share", "shortcut", "app", "macro", "sh")
        val VALID_TIERS = setOf("HEADLESS", "LINK", "APP")
        val ID_REGEX = Regex("^[a-z][a-z0-9_-]*\\.[a-z0-9_-]+$")
        private const val MAX_RECIPES = 200

        fun starterCommPack(): List<Recipe> = listOf(
            Recipe("comm.call", "comm", "call", "macro", "call {rest}", "HEADLESS",
                "dial contact or phone number", "comm.call mom", builtin = true),
            Recipe("comm.sms", "comm", "sms", "macro", "sms {rest}", "LINK",
                "open prefilled SMS composer (safe, no silent send)", "comm.sms mom reached", builtin = true),
            Recipe("comm.msgs", "comm", "msgs", "macro", "msgs {rest}", "HEADLESS",
                "read live unread WhatsApp/SMS/Telegram messages", "comm.msgs", builtin = true),
            Recipe("comm.reply", "comm", "reply", "macro", "reply {rest}", "HEADLESS",
                "direct-reply via RemoteInput without opening app", "comm.reply 1 ok", builtin = true),
            Recipe("comm.wa", "comm", "wa", "macro", "wa {rest}", "LINK",
                "open WhatsApp compose link (skips Status/Channels)", "comm.wa mom call me", builtin = true),
            Recipe("comm.tg", "comm", "tg", "uri", "https://t.me/{1}", "LINK",
                "open Telegram chat or channel by handle", "comm.tg @username", builtin = true),
            Recipe("comm.email", "comm", "email", "uri", "mailto:{1}?subject={2}&body={3}", "LINK",
                "open email composer with recipient, subject & body", "comm.email dev@example.com hello", builtin = true),
            Recipe("comm.meet", "comm", "meet", "uri", "https://meet.google.com/new", "LINK",
                "start a new Google Meet instant call", "comm.meet", builtin = true),
            Recipe("comm.zoom", "comm", "zoom", "uri", "https://zoom.us/j/{1}", "LINK",
                "join a Zoom meeting directly by meeting ID", "comm.zoom 1234567890", builtin = true),
            Recipe("comm.ptt", "comm", "ptt", "app", "com.loudtalks", "APP",
                "walkie-talkie PTT (Zello) — rebind with cmd add", "comm.ptt", builtin = true),
            Recipe("comm.voip", "comm", "voip", "uri", "tel:{1}", "LINK",
                "VoIP call dialer — rebind to Google Voice/OpenPhone", "comm.voip +919876543210", builtin = true),
            Recipe("comm.mesh", "comm", "mesh", "app", "org.briarproject.briar.android", "APP",
                "offline mesh chat (Briar) — rebind with cmd add", "comm.mesh", builtin = true)
        )

        fun starterFinPack(): List<Recipe> = listOf(
            Recipe("fin.pay", "fin", "pay", "macro", "pay {rest}", "HEADLESS",
                "launch UPI chooser or default UPI app", "fin.pay chai@okaxis 20", builtin = true),
            Recipe("fin.scan", "fin", "scan", "macro", "scan {rest}", "HEADLESS",
                "open UPI QR scanner shortcut", "fin.scan phonepe", builtin = true),
            Recipe("fin.gpay", "fin", "gpay", "macro", "gpay", "APP",
                "launch Google Pay directly", "fin.gpay", builtin = true),
            Recipe("fin.phonepe", "fin", "phonepe", "macro", "phonepe", "APP",
                "launch PhonePe directly", "fin.phonepe", builtin = true),
            Recipe("fin.gst", "fin", "gst", "macro", "= {1} + 18%", "HEADLESS",
                "add 18% GST inline", "fin.gst 1000", builtin = true),
            Recipe("fin.split", "fin", "split", "macro", "= {1} / {2}", "HEADLESS",
                "split a bill evenly across people", "fin.split 1200 4", builtin = true)
        )

        fun starterNavPack(): List<Recipe> = listOf(
            Recipe("nav.map", "nav", "map", "macro", "map {rest}", "LINK",
                "search a place in Google Maps", "nav.map jaipur junction", builtin = true),
            Recipe("nav.go", "nav", "go", "uri", "google.navigation:q={rest}", "LINK",
                "start turn-by-turn navigation directly", "nav.go airport", builtin = true),
            Recipe("nav.geo", "nav", "geo", "uri", "geo:0,0?q={rest}", "LINK",
                "open generic geo map pin query", "nav.geo pharmacy", builtin = true),
            Recipe("nav.cab", "nav", "cab", "app", "com.ubercab", "APP",
                "launch Uber ride booking", "nav.cab", builtin = true)
        )

        fun starterDevPack(): List<Recipe> = listOf(
            Recipe("dev.tx", "dev", "tx", "macro", "tx {rest}", "HEADLESS",
                "run command inside Termux bridge", "dev.tx ls -la", builtin = true),
            Recipe("dev.gh", "dev", "gh", "uri", "https://github.com/{1}", "LINK",
                "open GitHub repo or user profile", "dev.gh princedhakatech-hub/Scarlet", builtin = true),
            Recipe("dev.docs", "dev", "docs", "uri", "https://developer.android.com/s?q={rest}", "LINK",
                "search Android developer documentation", "dev.docs AlarmClock", builtin = true),
            Recipe("dev.hex", "dev", "hex", "macro", "= {1} to hex", "HEADLESS",
                "convert decimal integer to hex", "dev.hex 255", builtin = true),
            Recipe("dev.bin", "dev", "bin", "macro", "= {1} to bin", "HEADLESS",
                "convert decimal integer to binary", "dev.bin 42", builtin = true)
        )

        fun starterEduPack(): List<Recipe> = listOf(
            Recipe("edu.wiki", "edu", "wiki", "uri", "https://en.wikipedia.org/wiki/Special:Search?search={rest}", "LINK",
                "search Wikipedia directly (zero distraction)", "edu.wiki recursion", builtin = true),
            Recipe("edu.arxiv", "edu", "arxiv", "uri", "https://arxiv.org/search/?query={rest}&searchtype=all", "LINK",
                "search arXiv research papers", "edu.arxiv transformers", builtin = true),
            Recipe("edu.def", "edu", "def", "macro", "g define {rest}", "LINK",
                "quick dictionary lookup via Google", "edu.def entropy", builtin = true),
            Recipe("edu.pomo", "edu", "pomo", "macro", "timer 25 && hud FOCUS", "HEADLESS",
                "start 25-minute Pomodoro timer + HUD", "edu.pomo", builtin = true)
        )

        fun starterWorkPack(): List<Recipe> = listOf(
            Recipe("work.cal", "work", "cal", "app", "com.google.android.calendar", "APP",
                "open Google Calendar", "work.cal", builtin = true),
            Recipe("work.mail", "work", "mail", "app", "com.google.android.gm", "APP",
                "open Gmail inbox", "work.mail", builtin = true),
            Recipe("work.drive", "work", "drive", "app", "com.google.android.apps.docs", "APP",
                "open Google Drive", "work.drive", builtin = true),
            Recipe("work.standup", "work", "standup", "macro", "note standup.txt", "HEADLESS",
                "open daily standup note buffer", "work.standup", builtin = true)
        )

        fun starterUtilPack(): List<Recipe> = listOf(
            Recipe("util.usage", "util", "usage", "macro", "usage", "HEADLESS",
                "show today's screen-time summary", "util.usage", builtin = true),
            Recipe("util.clip", "util", "clip", "macro", "clip", "HEADLESS",
                "view in-RAM clipboard history", "util.clip", builtin = true),
            Recipe("util.files", "util", "files", "macro", "files", "HEADLESS",
                "browse internal notes, scripts & recipes", "util.files", builtin = true),
            Recipe("util.torch", "util", "torch", "macro", "torch", "HEADLESS",
                "toggle rear flashlight hardware", "util.torch", builtin = true),
            Recipe("util.stats", "util", "stats", "macro", "stats", "HEADLESS",
                "open Scarlet metrics dashboard", "util.stats", builtin = true)
        )

        val PACK_NAMES = listOf("comm", "fin", "nav", "dev", "edu", "work", "util")

        fun packRecipes(pack: String): List<Recipe> = when (pack.lowercase(Locale.ROOT)) {
            "comm" -> starterCommPack()
            "fin" -> starterFinPack()
            "nav" -> starterNavPack()
            "dev" -> starterDevPack()
            "edu" -> starterEduPack()
            "work" -> starterWorkPack()
            "util" -> starterUtilPack()
            "all" -> starterCommPack() + starterFinPack() + starterNavPack() +
                starterDevPack() + starterEduPack() + starterWorkPack() + starterUtilPack()
            else -> emptyList()
        }

        fun isValidId(raw: String): Boolean {
            val clean = raw.trim().lowercase(Locale.ROOT)
            return ScarletNative.validateRecipeId(clean) ?: ID_REGEX.matches(clean)
        }

        private val PLACEHOLDER_REGEX = Regex("\\{(1|2|3|rest)\\}")

        fun substituteTemplate(template: String, args: List<String>, uriEncode: Boolean): String {
            val rest = args.joinToString(" ")
            val enc: (String) -> String = { s -> if (uriEncode) Uri.encode(s) else s }
            return PLACEHOLDER_REGEX.replace(template) { m ->
                when (m.groupValues[1]) {
                    "rest" -> enc(rest)
                    "1" -> enc(args.getOrElse(0) { "" })
                    "2" -> enc(args.getOrElse(1) { "" })
                    "3" -> enc(args.drop(2).joinToString(" "))
                    else -> m.value
                }
            }
        }

        fun tokenizeArgs(raw: String): List<String> {
            val out = mutableListOf<String>()
            val cur = StringBuilder()
            var inQuotes = false
            var i = 0
            while (i < raw.length) {
                val c = raw[i]
                when {
                    c == '"' -> inQuotes = !inQuotes
                    c.isWhitespace() && !inQuotes -> {
                        if (cur.isNotEmpty()) {
                            out.add(cur.toString())
                            cur.clear()
                        }
                    }
                    else -> cur.append(c)
                }
                i++
            }
            if (cur.isNotEmpty()) out.add(cur.toString())
            return out
        }
    }

    private fun storeFile(): File = File(context.filesDir, "recipes.json")
    private var cache: MutableMap<String, Recipe> = linkedMapOf()

    init {
        load()
    }

    fun load() {
        cache.clear()
        val f = storeFile()
        if (!f.exists() || f.length() <= 0L) return
        runCatching {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            for (i in 0 until minOf(arr.length(), MAX_RECIPES)) {
                val obj = arr.optJSONObject(i) ?: continue
                parseRecipeJson(obj)?.let { r -> cache[r.id] = r }
            }
        }
    }

    private fun persist() {
        runCatching {
            val arr = JSONArray()
            for (r in cache.values.sortedBy { it.id }) {
                arr.put(toJson(r))
            }
            val tmp = File(context.filesDir, "recipes.json.tmp")
            tmp.writeText(arr.toString(2), Charsets.UTF_8)
            val dst = storeFile()
            if (!tmp.renameTo(dst)) {
                dst.writeText(arr.toString(2), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    private fun toJson(r: Recipe): JSONObject = JSONObject().apply {
        put("id", r.id)
        put("cat", r.cat)
        put("name", r.name)
        put("type", r.type)
        put("target", r.target)
        put("tier", r.tier)
        put("desc", r.desc)
        put("example", r.example)
        put("confirm", r.confirm)
        put("builtin", r.builtin)
    }

    private fun parseRecipeJson(obj: JSONObject): Recipe? {
        val id = obj.optString("id", "").trim().lowercase(Locale.ROOT)
        if (!isValidId(id)) return null
        val type = obj.optString("type", "").trim().lowercase(Locale.ROOT)
        if (type !in VALID_TYPES) return null
        val target = obj.optString("target", "").trim()
        if (target.isEmpty() || target.length > 500) return null
        val tierRaw = obj.optString("tier", "LINK").trim().uppercase(Locale.ROOT)
        val tier = if (tierRaw in VALID_TIERS) tierRaw else "LINK"
        val (cat, name) = id.split('.', limit = 2)
        return Recipe(
            id = id,
            cat = cat,
            name = name,
            type = type,
            target = target,
            tier = tier,
            desc = obj.optString("desc", "").take(160),
            example = obj.optString("example", id).take(120),
            confirm = obj.optBoolean("confirm", false),
            builtin = obj.optBoolean("builtin", false)
        )
    }

    fun seedCommPackIfNeeded(prefs: ScarletPrefs) {
        if (prefs.recipesSeededV1) return
        seedCommPack()
        prefs.recipesSeededV1 = true
    }

    fun seedCommPack(): Int = seedPack("comm")

    fun seedPack(pack: String): Int {
        val items = packRecipes(pack)
        if (items.isEmpty()) return -1
        var added = 0
        for (r in items) {
            if (r.id !in cache && cache.size < MAX_RECIPES) {
                cache[r.id] = r
                added++
            }
        }
        if (added > 0) persist()
        return added
    }

    fun list(categoryFilter: String? = null): List<Recipe> {
        val f = categoryFilter?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return cache.values
            .filter { f.isEmpty() || it.cat == f }
            .sortedBy { it.id }
    }

    fun allIds(): List<String> = cache.keys.sorted()

    fun categories(): Map<String, Int> =
        cache.values.groupingBy { it.cat }.eachCount().toSortedMap()

    fun get(id: String): Recipe? = cache[id.trim().lowercase(Locale.ROOT)]

    fun put(recipe: Recipe): Boolean {
        if (!isValidId(recipe.id) || recipe.type !in VALID_TYPES || recipe.target.isBlank()) return false
        if (cache.size >= MAX_RECIPES && recipe.id !in cache) return false
        cache[recipe.id] = recipe
        persist()
        return true
    }

    fun remove(id: String): Boolean {
        val removed = cache.remove(id.trim().lowercase(Locale.ROOT)) != null
        if (removed) persist()
        return removed
    }

    fun exportJsonArray(): JSONArray {
        val arr = JSONArray()
        for (r in cache.values.sortedBy { it.id }) arr.put(toJson(r))
        return arr
    }

    fun importJsonArray(arr: JSONArray): Int = importJsonArrayWithSkipped(arr).first

    fun importJsonArrayWithSkipped(arr: JSONArray): Pair<Int, Int> {
        var restored = 0
        var skipped = 0
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i)
            val r = obj?.let { parseRecipeJson(it) }
            if (r == null) {
                skipped++
                continue
            }
            if (cache.size >= MAX_RECIPES && r.id !in cache) {
                skipped++
                continue
            }
            cache[r.id] = r
            restored++
        }
        if (restored > 0) persist()
        return restored to skipped
    }

    fun formatRecipeJson(r: Recipe): String = toJson(r).toString(2)
}
