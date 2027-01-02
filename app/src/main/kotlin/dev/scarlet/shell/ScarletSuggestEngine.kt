package dev.scarlet.shell

import java.util.Locale

/**
 * High-speed, pre-indexed merged autosuggestion engine for Scarlet (v0.0.43).
 *
 * Design guarantees:
 * - Zero regex & minimal allocation on keypress (< 1ms cached lookup)
 * - NEVER short-circuits visible apps behind command matches (`wa` -> `wa` + `open whatsapp`!)
 * - Exact base multi-op commands (`tab`, `kb`, `cmd`, etc.) surface ALL subcommands first
 * - Context-aware args: contacts (`call`/`sms`/`wa`/`contact`), notes (`note`), scripts (`script run|edit|rm`),
 *   visible apps (`open`/`info`/`gate`/`allow`/`allow-temp`), help/man (catalog + recipes + slugs)
 * - Strict security: NEVER leaks gated/hidden app or game names, and NEVER suggests for `pass`/`pay`/`reply`
 */
class ScarletSuggestEngine(
    private val builtins: List<String>,
    private val onExtraCommands: () -> List<String>,
    private val onVisibleApps: () -> List<String>,
    private val onContactAliases: () -> List<String>,
    private val onNoteNames: () -> List<String>,
    private val onScriptNames: () -> List<String>
) {
    enum class Kind { SUB, CMD, APP, ARG, CALC, HELP }

    data class Chip(
        val display: String,
        val acceptText: String,
        val kind: Kind
    )

    data class SuggestResult(
        val ghostText: String,
        val ghostAccept: String?,
        val chips: List<Chip>,
        val totalMatches: Int
    ) {
        companion object {
            val EMPTY = SuggestResult("", null, emptyList(), 0)
        }
    }

    companion object {
        private const val MAX_CHIPS = 28

        val SUBCOMMANDS: Map<String, List<String>> = mapOf(
            "tab" to listOf("new", "next", "prev", "close", "clear", "list", "1", "2", "3", "4", "5"),
            "kb" to listOf("shell", "code", "sound off", "sound soft", "sound mech", "sound blood", "popup on", "popup off", "status"),
            "cmd" to listOf("ls", "cats", "cat ", "add ", "rm ", "run ", "seed comm", "seed fin", "seed nav", "seed dev", "seed edu", "seed work", "seed util", "seed all", "--help"),
            "gate" to listOf("games on", "games off", "cat social on", "cat social off", "cat entertainment on", "cat entertainment off", "cat games on", "cat games off", "cat all on", "cat all off"),
            "allow-temp" to listOf("list", "cancel "),
            "update" to listOf("check", "check --fresh", "now", "-y", "log", "notes", "changelog"),
            "preset" to listOf("list", "normal", "reset", "comm", "dev", "night", "minimal"),
            "contact" to listOf("list", "set ", "rm "),
            "script" to listOf("list", "new ", "edit ", "run ", "rm "),
            "clip" to listOf("list", "use ", "qr ", "note ", "clear"),
            "files" to listOf("ls", "open ", "pick", "dl", "docs"),
            "history" to listOf("list", "rm ", "clear"),
            "hist" to listOf("list", "rm ", "clear"),
            "notif" to listOf("setup", "clear"),
            "pay" to listOf("list", "status", "set gpay", "set phonepe", "set paytm", "set bharatpe", "set bhim"),
            "scan" to listOf("gpay", "phonepe", "paytm", "bhim", "bharatpe"),
            "net" to listOf("ip", "dns ", "ping "),
            "storage" to listOf("clean"),
            "prompt" to listOf(">", "$", "₹", "λ", "&", "#", "reset", "status"),
            "relock" to listOf("gate", "screen-strict", "screen", "5m", "15m", "30m", "off"),
            "theme" to listOf("blood", "crimson", "ember", "sunlight", "hud"),
            "help" to listOf("all", "apps", "gate", "pay", "comms", "hw", "web", "shell", "ui", "sys"),
            "commands" to listOf("all", "apps", "gate", "pay", "comms", "hw", "web", "shell", "ui", "sys"),
            "cmds" to listOf("all", "apps", "gate", "pay", "comms", "hw", "web", "shell", "ui", "sys"),
            "msgs" to listOf("wa", "tg", "sms", "mail"),
            "msg" to listOf("wa", "tg", "sms", "mail"),
            "tx" to listOf("-i ", "status", "setup"),
            "sh" to listOf("status", "setup"),
            "usage" to listOf("list", "setup"),
            "vol" to listOf("up", "down", "0", "25", "50", "75", "100"),
            "sos" to listOf("set ", "status"),
            "torch" to listOf("on", "off"),
            "wifi" to listOf("on", "off"),
            "bt" to listOf("on", "off"),
            "data" to listOf("on", "off"),
            "hotspot" to listOf("on", "off"),
            "alias" to listOf("list"),
            "macro" to listOf("list")
        )

        private val APP_VERBS = listOf("open ", "info ", "gate ", "allow ", "allow-temp ")
        private val CONTACT_VERBS = listOf("call ", "sms ", "wa ", "contact ")
        private val HELP_VERBS = listOf("help ", "commands ", "cmds ", "man ")
        private val SCRIPT_ARG_VERBS = listOf("script run ", "script edit ", "script rm ")
        private val HELP_SLUGS = listOf("all", "apps", "gate", "pay", "comms", "hw", "web", "shell", "ui", "sys")

        fun isSensitiveInput(lowerTrimmed: String): Boolean =
            lowerTrimmed.startsWith("pass ") || lowerTrimmed.startsWith("pay ") || lowerTrimmed.startsWith("reply ") ||
                lowerTrimmed == "pass" || lowerTrimmed == "pay" || lowerTrimmed == "reply"

        /** Fast allocation-free subsequence matcher (`phnp` -> `phonepe`, `whs` -> `whatsapp`). */
        fun isSubsequence(query: String, target: String): Boolean {
            if (query.isEmpty()) return false
            var qi = 0
            val qLen = query.length
            var ti = 0
            val tLen = target.length
            while (ti < tLen && qi < qLen) {
                if (target[ti] == query[qi]) qi++
                ti++
            }
            return qi == qLen
        }

        private fun matchesWordStart(query: String, target: String): Boolean {
            var i = 0
            val n = target.length
            while (i < n) {
                val atStart = (i == 0) || target[i - 1] == ' ' || target[i - 1] == '.' || target[i - 1] == '-' || target[i - 1] == '_'
                if (atStart && target.startsWith(query, i)) return true
                i++
            }
            return false
        }
    }

    private data class IndexedItem(val raw: String, val lower: String)

    private var ready = false
    private var indexedCmds: List<IndexedItem> = emptyList()
    private var indexedApps: List<IndexedItem> = emptyList()
    private var indexedHelpPool: List<IndexedItem> = emptyList()
    private var indexedContacts: List<IndexedItem> = emptyList()
    private var indexedNotes: List<IndexedItem> = emptyList()
    private var indexedScripts: List<IndexedItem> = emptyList()

    fun invalidate() {
        ready = false
    }

    private fun ensureIndex() {
        if (ready) return
        val seenCmd = LinkedHashSet<String>(192)
        val cmdOut = ArrayList<IndexedItem>(192)
        fun addCmd(s: String) {
            val trimmed = s.trimEnd()
            if (trimmed.isEmpty()) return
            val low = trimmed.lowercase(Locale.ROOT)
            if (seenCmd.add(low)) {
                cmdOut.add(IndexedItem(if (s.endsWith(" ")) s else trimmed, low))
            }
        }
        // Catalog tokens + extras (recipes, aliases, macros) + builtins
        for (c in ScarletCommandCatalog.allCommandTokens()) addCmd(c)
        for (c in onExtraCommands()) addCmd(c)
        for (c in builtins) addCmd(c)
        indexedCmds = cmdOut

        val seenApps = HashSet<String>(128)
        val appOut = ArrayList<IndexedItem>(128)
        for (label in onVisibleApps()) {
            val clean = label.trim()
            if (clean.isEmpty()) continue
            val low = clean.lowercase(Locale.ROOT)
            if (seenApps.add(low)) appOut.add(IndexedItem(clean, low))
        }
        indexedApps = appOut

        val seenHelp = LinkedHashSet<String>(160)
        val helpOut = ArrayList<IndexedItem>(160)
        fun addHelp(s: String) {
            val low = s.trim().lowercase(Locale.ROOT)
            if (low.isNotEmpty() && seenHelp.add(low)) helpOut.add(IndexedItem(low, low))
        }
        for (s in HELP_SLUGS) addHelp(s)
        for (s in ScarletCommandCatalog.allCommandTokens()) addHelp(s)
        for (s in onExtraCommands()) addHelp(s)
        indexedHelpPool = helpOut

        indexedContacts = onContactAliases().mapNotNull {
            val c = it.trim()
            if (c.isEmpty()) null else IndexedItem(c, c.lowercase(Locale.ROOT))
        }
        indexedNotes = onNoteNames().mapNotNull {
            val c = it.trim()
            if (c.isEmpty()) null else IndexedItem(c, c.lowercase(Locale.ROOT))
        }
        indexedScripts = onScriptNames().mapNotNull {
            val c = it.trim()
            if (c.isEmpty()) null else IndexedItem(c, c.lowercase(Locale.ROOT))
        }
        ready = true
    }

    fun suggest(rawInput: String, cursorAtEnd: Boolean): SuggestResult {
        if (rawInput.isEmpty()) return SuggestResult.EMPTY
        val rawTrim = rawInput.trim()
        if (rawTrim.isEmpty()) return SuggestResult.EMPTY
        val lowerTrim = rawTrim.lowercase(Locale.ROOT)
        if (isSensitiveInput(lowerTrim)) return SuggestResult.EMPTY

        // 0. Inline math calculator
        if (rawTrim.startsWith("=")) {
            val res = ScarletCalc.evaluate(rawTrim.substring(1)) ?: return SuggestResult.EMPTY
            return SuggestResult(
                ghostText = if (cursorAtEnd) "  → $res" else "",
                ghostAccept = null,
                chips = listOf(Chip("= $res", rawTrim, Kind.CALC)),
                totalMatches = 1
            )
        }

        ensureIndex()
        val rawLower = rawInput.lowercase(Locale.ROOT)

        // 1. Exact help / commands / cmds / ?
        if (lowerTrim in setOf("help", "commands", "cmds", "?")) {
            val base = if (lowerTrim == "?") "help " else "$lowerTrim "
            val chips = HELP_SLUGS.map { Chip(it, "$base$it", Kind.HELP) }
            return SuggestResult(
                ghostText = if (cursorAtEnd) "  → [1-9 | all | <cmd>]" else "",
                ghostAccept = null,
                chips = chips,
                totalMatches = chips.size
            )
        }

        // 2. Context argument: help / commands / cmds / man <q>
        HELP_VERBS.firstOrNull { rawLower.startsWith(it) }?.let { verb ->
            val q = rawInput.substring(verb.length).trim().lowercase(Locale.ROOT)
            val hits = rankItems(q, indexedHelpPool, allowSubseq = (q.length >= 2))
            if (hits.isEmpty()) return SuggestResult.EMPTY
            val chips = hits.take(MAX_CHIPS).map { Chip(it.raw, "$verb${it.raw}", Kind.HELP) }
            val best = hits[0].raw
            val ghost = if (!cursorAtEnd) "" else suffixOrArrow(q, best)
            return SuggestResult(ghost, "$verb$best", chips, hits.size)
        }

        // 3. Context argument: script run|edit|rm <q>
        SCRIPT_ARG_VERBS.firstOrNull { rawLower.startsWith(it) }?.let { verb ->
            val q = rawInput.substring(verb.length).trim().lowercase(Locale.ROOT)
            val hits = rankItems(q, indexedScripts, allowSubseq = (q.length >= 2))
            if (hits.isEmpty()) return SuggestResult.EMPTY
            val chips = hits.take(MAX_CHIPS).map { Chip(it.raw, "$verb${it.raw}", Kind.ARG) }
            val best = hits[0].raw
            val ghost = if (!cursorAtEnd) "" else suffixOrArrow(q, best)
            return SuggestResult(ghost, "$verb$best", chips, hits.size)
        }

        // 4. Context argument: note <q>
        if (rawLower.startsWith("note ")) {
            val q = rawInput.substring(5).trim().lowercase(Locale.ROOT)
            val hits = rankItems(q, indexedNotes, allowSubseq = (q.length >= 2))
            if (hits.isEmpty()) return SuggestResult.EMPTY
            val chips = hits.take(MAX_CHIPS).map { Chip(it.raw, "note ${it.raw}", Kind.ARG) }
            val best = hits[0].raw
            val ghost = if (!cursorAtEnd) "" else suffixOrArrow(q, best)
            return SuggestResult(ghost, "note $best", chips, hits.size)
        }

        // 5. Context argument: open|info|gate|allow|allow-temp <q> (STRICTLY visible/ungated apps only!)
        APP_VERBS.firstOrNull { rawLower.startsWith(it) }?.let { verb ->
            val q = rawInput.substring(verb.length).trim().lowercase(Locale.ROOT)
            // Also include subcommands for `gate ` / `allow-temp ` before apps
            val baseKey = verb.trim()
            val subChips = ArrayList<Chip>()
            if (baseKey == "gate" || baseKey == "allow-temp") {
                val subs = SUBCOMMANDS[baseKey].orEmpty()
                for (s in subs) {
                    if (q.isEmpty() || s.lowercase(Locale.ROOT).startsWith(q)) {
                        subChips.add(Chip("$baseKey ${s.trim()}", "$baseKey $s", Kind.SUB))
                    }
                }
            }
            val appHits = rankItems(q, indexedApps, allowSubseq = (q.length >= 2))
            val chips = ArrayList<Chip>(minOf(MAX_CHIPS, subChips.size + appHits.size))
            chips.addAll(subChips)
            for (h in appHits) {
                if (chips.size >= MAX_CHIPS) break
                chips.add(Chip(h.raw, "$verb${h.raw}", Kind.APP))
            }
            val total = subChips.size + appHits.size
            if (total == 0) return SuggestResult.EMPTY
            val ghost = if (!cursorAtEnd) "" else {
                if (appHits.isNotEmpty() && q.isNotEmpty()) suffixOrArrow(q, appHits[0].raw)
                else if (subChips.isNotEmpty()) "  → ${chips[0].display.removePrefix("$baseKey ")}"
                else appHits[0].raw
            }
            val accept = chips[0].acceptText
            return SuggestResult(ghost, accept, chips, total)
        }

        // 6. Context argument: call|sms|wa|contact <q>
        CONTACT_VERBS.firstOrNull { rawLower.startsWith(it) }?.let { verb ->
            val q = rawInput.substring(verb.length).trim().lowercase(Locale.ROOT)
            val baseKey = verb.trim()
            val out = ArrayList<Chip>()
            if (baseKey == "contact") {
                for (s in SUBCOMMANDS["contact"].orEmpty()) {
                    if (q.isEmpty() || s.startsWith(q)) out.add(Chip("contact ${s.trim()}", "contact $s", Kind.SUB))
                }
            }
            val cHits = rankItems(q, indexedContacts, allowSubseq = (q.length >= 2))
            for (h in cHits) {
                if (out.size >= MAX_CHIPS) break
                out.add(Chip(h.raw, "$verb${h.raw}", Kind.ARG))
            }
            val total = cHits.size + (if (baseKey == "contact") out.count { it.kind == Kind.SUB } else 0)
            if (out.isEmpty()) return SuggestResult.EMPTY
            val best = if (cHits.isNotEmpty()) cHits[0].raw else out[0].display
            val ghost = if (!cursorAtEnd) "" else {
                if (cHits.isNotEmpty()) suffixOrArrow(q, best) else "  → $best"
            }
            return SuggestResult(ghost, out[0].acceptText, out, total)
        }

        // 7. Subcommand continuation (`tab p`, `kb s`, `cmd se`, etc.)
        val spaceIdx = rawInput.indexOf(' ')
        if (spaceIdx > 0) {
            val base = rawInput.substring(0, spaceIdx).trim().lowercase(Locale.ROOT)
            val rest = rawInput.substring(spaceIdx + 1).trimStart().lowercase(Locale.ROOT)
            val subs = SUBCOMMANDS[base]
            if (subs != null) {
                val matched = subs.filter { rest.isEmpty() || it.lowercase(Locale.ROOT).startsWith(rest) || it.lowercase(Locale.ROOT).contains(rest) }
                if (matched.isNotEmpty()) {
                    val chips = matched.take(MAX_CHIPS).map { Chip("$base ${it.trim()}", "$base $it", Kind.SUB) }
                    val best = matched[0]
                    val ghost = if (!cursorAtEnd) "" else suffixOrArrow(rest, best)
                    return SuggestResult(ghost, "$base $best", chips, matched.size)
                }
            }
        }

        // 8. GENERAL MERGED RANKING (NEVER short-circuits apps behind commands!)
        val seenAccept = HashSet<String>(64)
        val merged = ArrayList<Chip>(48)
        var totalCount = 0

        fun push(display: String, accept: String, kind: Kind) {
            val key = accept.trim().lowercase(Locale.ROOT)
            if (seenAccept.add(key)) {
                totalCount++
                if (merged.size < MAX_CHIPS) merged.add(Chip(display, accept, kind))
            }
        }

        // Rank 1: Exact subcommands of the typed base command (`tab` -> ALL tab subcommands!)
        val exactSubs = SUBCOMMANDS[lowerTrim]
        if (exactSubs != null) {
            for (s in exactSubs) {
                push("$lowerTrim ${s.trim()}", "$lowerTrim $s", Kind.SUB)
            }
        }

        // Rank 2: Exact prefix command / alias / recipe matches
        for (item in indexedCmds) {
            if (item.lower.startsWith(lowerTrim) && item.lower != lowerTrim) {
                push(item.raw.trimEnd(), item.raw, Kind.CMD)
            }
        }

        // Rank 3: Visible app prefix matches (`wa` -> `open whatsapp`, `wha` -> `open whatsapp`, `phone` -> `open phonepe`!)
        val isBare = !lowerTrim.contains(' ')
        if (isBare && lowerTrim.length >= 2) {
            for (app in indexedApps) {
                if (app.lower.startsWith(lowerTrim)) {
                    push("open ${app.raw}", "open ${app.raw}", Kind.APP)
                }
            }
        }

        // Rank 4: Word-boundary / fuzzy subsequence matches (apps + commands, e.g. `phnp` -> `open phonepe`, `whs` -> `open whatsapp`)
        if (isBare && lowerTrim.length >= 2) {
            for (app in indexedApps) {
                if (!app.lower.startsWith(lowerTrim) && (matchesWordStart(lowerTrim, app.lower) || (lowerTrim.length >= 3 && isSubsequence(lowerTrim, app.lower)))) {
                    push("open ${app.raw}", "open ${app.raw}", Kind.APP)
                }
            }
            for (item in indexedCmds) {
                if (!item.lower.startsWith(lowerTrim) && matchesWordStart(lowerTrim, item.lower)) {
                    push(item.raw.trimEnd(), item.raw, Kind.CMD)
                }
            }
        }

        // Rank 5: Substring matches (commands + visible apps)
        if (isBare && lowerTrim.length >= 2) {
            for (item in indexedCmds) {
                if (!item.lower.startsWith(lowerTrim) && item.lower.contains(lowerTrim)) {
                    push(item.raw.trimEnd(), item.raw, Kind.CMD)
                }
            }
            for (app in indexedApps) {
                if (!app.lower.startsWith(lowerTrim) && app.lower.contains(lowerTrim)) {
                    push("open ${app.raw}", "open ${app.raw}", Kind.APP)
                }
            }
        }

        if (merged.isEmpty()) return SuggestResult.EMPTY

        // Compute best inline ghost text right after big red █ cursor
        val ghost = if (!cursorAtEnd) "" else {
            val firstSub = exactSubs?.firstOrNull()
            when {
                exactSubs != null -> {
                    val previewList = exactSubs.take(4).joinToString("|") { it.trim() }
                    val more = if (exactSubs.size > 4) "|…" else ""
                    "  → [$previewList$more]"
                }
                merged[0].kind == Kind.CMD && merged[0].display.startsWith(rawInput, ignoreCase = true) && merged[0].display.length > rawInput.length ->
                    merged[0].display.substring(rawInput.length)
                else -> "  → ${merged[0].display}"
            }
        }
        val ghostAccept = when {
            exactSubs != null -> "$lowerTrim ${exactSubs[0]}"
            else -> merged[0].acceptText
        }

        return SuggestResult(ghost, ghostAccept, merged, totalCount)
    }

    private fun rankItems(q: String, pool: List<IndexedItem>, allowSubseq: Boolean): List<IndexedItem> {
        if (q.isEmpty()) return pool
        val pfx = ArrayList<IndexedItem>()
        val wb = ArrayList<IndexedItem>()
        val sub = ArrayList<IndexedItem>()
        val sq = ArrayList<IndexedItem>()
        for (item in pool) {
            when {
                item.lower.startsWith(q) -> pfx.add(item)
                matchesWordStart(q, item.lower) -> wb.add(item)
                item.lower.contains(q) -> sub.add(item)
                allowSubseq && isSubsequence(q, item.lower) -> sq.add(item)
            }
        }
        if (wb.isEmpty() && sub.isEmpty() && sq.isEmpty()) return pfx
        val out = ArrayList<IndexedItem>(pfx.size + wb.size + sub.size + sq.size)
        out.addAll(pfx)
        out.addAll(wb)
        out.addAll(sub)
        out.addAll(sq)
        return out
    }

    private fun suffixOrArrow(queryLower: String, best: String): String {
        val clean = best.trimEnd()
        return if (queryLower.isNotEmpty() && clean.startsWith(queryLower, ignoreCase = true) && clean.length > queryLower.length) {
            clean.substring(queryLower.length)
        } else if (queryLower.isEmpty()) {
            clean
        } else {
            "  → $clean"
        }
    }
}
