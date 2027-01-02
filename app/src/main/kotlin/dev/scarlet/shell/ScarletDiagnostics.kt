package dev.scarlet.shell

import java.util.Locale

/**
 * Universal PowerShell/Rust-style Diagnostic & Error Engine for Scarlet.
 * Formats mobile-width (38-42 cols) semantic OLED error cards with exact
 * `~~~~` caret underlines aligned directly under the offending token.
 *
 * v0.0.36 counter-audit upgrades:
 * - Multi-label subdomains, multi-part TLDs, ports & query strings in BARE_URL_REGEX
 *   (mail.google.com, example.co.in, api.example.com:8443, example.com?q=1 -> E105 BareUrl).
 * - Case-insensitive `indexOf(..., ignoreCase = true)` across ALL 6 span helpers (COMM.MESH / CMD ADD BAD).
 * - Escaped quote (`\"`) handling in both quote-parity and unquoted-semicolon scanner.
 * - Parentheses support in BARE_PHONE_REGEX (`(555) 123-4567`).
 * - Removed unused `startCol`; uses true leading-whitespace offset on `rawLine`.
 * - Strictly zero third-party deps, zero logging of sensitive values.
 */
object ScarletDiagnostics {

    data class Diagnostic(
        val code: String,
        val category: String,
        val inputLine: String,
        val spanStart: Int,
        val spanLen: Int,
        val why: String,
        val hint: String,
        val related: String = ""
    )

    private val UNSEEDED_STARTER_PACKS = setOf("fin", "nav", "dev", "edu", "work", "util")
    private val LINUX_CMDS = setOf(
        "ls", "ll", "la", "pwd", "cd", "cat", "sudo", "apt", "apt-get",
        "pkg", "python", "python3", "pip", "node", "npm", "git", "curl",
        "wget", "grep", "find", "chmod", "chown", "rm", "cp", "mv",
        "mkdir", "touch", "nano", "vim", "whoami", "uname", "top", "htop"
    )
    // Strict TLD allowlist — deliberately excludes recipe categories/names (.go, .tg, .pay, .mesh, .sh, .docs, .incog)
    val BARE_URL_REGEX = Regex(
        "^(https?://\\S+|www\\.\\S+|localhost(:[0-9]{1,5})?([/?]\\S*)?|(?:[a-z0-9-]+\\.)+(com|org|net|io|dev|in|app|co|ai|me|edu|gov|xyz|uk|gg|tv|info|biz|online|site)(\\.[a-z]{2})?(:[0-9]{1,5})?([/?]\\S*)?)$",
        RegexOption.IGNORE_CASE
    )
    private val BARE_MATH_REGEX = Regex("^[0-9]+(\\.[0-9]+)?\\s*[+\\-*/%^]\\s*[0-9]+(\\.[0-9]+)?([+\\-*/%^().\\s0-9]*)$")
    private val BARE_PHONE_REGEX = Regex("^\\+?[0-9(][0-9()\\s-]{7,18}$")

    private fun seg(text: String, role: TerminalView.SpanRole, bold: Boolean = false) =
        TerminalView.RichSpan(text, role, bold)

    private fun rline(vararg parts: TerminalView.RichSpan): TerminalView.RichLine {
        val list = parts.toList()
        return TerminalView.RichLine(text = list.joinToString("") { it.text }, spans = list)
    }

    /** Formats a single Diagnostic into compact mobile-friendly semantic RichLines with sliding window. */
    fun format(d: Diagnostic): List<TerminalView.RichLine> {
        val out = mutableListOf<TerminalView.RichLine>()
        val fullLine = d.inputLine.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')
        val trueStart = d.spanStart.coerceIn(0, fullLine.length)
        val trueLen = d.spanLen.coerceAtLeast(1).coerceAtMost((fullLine.length - trueStart).coerceAtLeast(1))
        val colDisplay = trueStart + 1

        // Sliding 36-col viewport window so carets ALWAYS align even on long commands
        val maxCols = 36
        val (displayLine, visStart, visLen) = if (fullLine.length <= maxCols) {
            Triple(fullLine, trueStart, trueLen)
        } else {
            val winStart = (trueStart - 8).coerceIn(0, (fullLine.length - maxCols).coerceAtLeast(0))
            val winEnd = (winStart + maxCols).coerceAtMost(fullLine.length)
            val prefix = if (winStart > 0) "…" else ""
            val suffix = if (winEnd < fullLine.length) "…" else ""
            val slice = prefix + fullLine.substring(winStart, winEnd) + suffix
            val vStart = (trueStart - winStart + prefix.length).coerceIn(0, (slice.length - 1).coerceAtLeast(0))
            val vLen = trueLen.coerceAtMost((slice.length - vStart).coerceAtLeast(1))
            Triple(slice, vStart, vLen)
        }

        out += rline(
            seg("[${d.category}] ${d.code}", TerminalView.SpanRole.BADGE_GATED, true),
            seg(" · col $colDisplay", TerminalView.SpanRole.ALIAS)
        )
        if (displayLine.isNotEmpty()) {
            out += rline(seg("  $displayLine", TerminalView.SpanRole.CMD))
            val pad = " ".repeat(2 + visStart)
            val caret = "~".repeat(visLen)
            out += rline(seg(pad + caret, TerminalView.SpanRole.HEADER, true))
        }
        out += rline(
            seg("  why:  ", TerminalView.SpanRole.BADGE_WARN, true),
            seg(d.why, TerminalView.SpanRole.SUMMARY)
        )
        out += rline(
            seg("  try:  ", TerminalView.SpanRole.BADGE_OK, true),
            seg(d.hint, TerminalView.SpanRole.SUMMARY)
        )
        if (d.related.isNotBlank()) {
            out += rline(seg("  see:  ${d.related}", TerminalView.SpanRole.EXAMPLE))
        }
        return out
    }

    /** Classifies any unknown bare command into E101 / E105 / E106 / E107 / E108 / E109. */
    fun diagnoseUnknownCommand(
        rawLine: String,
        candidates: List<String>,
        fuzzyScorer: (String, String) -> Int = { q, c -> kotlinFuzzyScore(q, c) }
    ): Diagnostic {
        val trimmed = rawLine.trim()
        val firstTok = trimmed.substringBefore(' ').trim()
        val firstLower = firstTok.lowercase(Locale.ROOT)
        val rawStartCol = rawLine.indexOf(firstTok).coerceAtLeast(0)

        // E109 SyntaxError: unclosed double quote (ignoring escaped \")
        val unclosedIdx = findUnclosedQuoteIndex(trimmed)
        if (unclosedIdx >= 0) {
            return Diagnostic(
                code = "E109", category = "SyntaxError",
                inputLine = trimmed, spanStart = unclosedIdx, spanLen = 1,
                why = "unclosed double quote '\"' in command.",
                hint = "close the quote with '\"' or remove it."
            )
        }

        // E109 SyntaxError: semicolon separator used instead of && (respecting escaped \")
        val semiIdx = findUnquotedSemicolon(trimmed)
        if (semiIdx >= 0) {
            return Diagnostic(
                code = "E109", category = "SyntaxError",
                inputLine = trimmed, spanStart = semiIdx, spanLen = 1,
                why = "Scarlet does not split commands on ';'.",
                hint = "use '&&' to chain (ex: torch off && lock)."
            )
        }

        // E105 BareUrl
        if (BARE_URL_REGEX.matches(trimmed)) {
            return Diagnostic(
                code = "E105", category = "BareUrl",
                inputLine = trimmed, spanStart = 0, spanLen = trimmed.length,
                why = "looks like a web link, not a command.",
                hint = "url $trimmed",
                related = "man url"
            )
        }

        // E106 BareMath
        if (BARE_MATH_REGEX.matches(trimmed)) {
            return Diagnostic(
                code = "E106", category = "BareMath",
                inputLine = trimmed, spanStart = 0, spanLen = trimmed.length,
                why = "looks like math — needs '=' prefix.",
                hint = "= $trimmed",
                related = "commands 7"
            )
        }

        // E107 BarePhone
        if (BARE_PHONE_REGEX.matches(trimmed) && trimmed.count { it.isDigit() } >= 8) {
            val compact = trimmed.replace(" ", "").replace("-", "").replace("(", "").replace(")", "")
            return Diagnostic(
                code = "E107", category = "BarePhone",
                inputLine = trimmed, spanStart = 0, spanLen = trimmed.length,
                why = "looks like a phone number, not a command.",
                hint = "call $compact  (or: wa $compact hi)",
                related = "man call | man wa"
            )
        }

        // E108 LinuxCommand
        if (firstLower in LINUX_CMDS) {
            val scarletAlt = when (firstLower) {
                "ls", "ll", "la" -> "apps, files, or notes"
                "cat" -> "note <name> or files open <n>"
                "nano", "vim" -> "note <name>"
                "whoami" -> "sysinfo"
                "uname" -> "sysinfo or diag"
                "rm" -> "history rm <n> or script rm <name>"
                else -> "tx $trimmed (runs real Linux in Termux)"
            }
            return Diagnostic(
                code = "E108", category = "LinuxCommand",
                inputLine = trimmed, spanStart = 0, spanLen = firstTok.length,
                why = "'$firstTok' is a desktop Linux command, not built into Scarlet.",
                hint = scarletAlt,
                related = "tx setup | commands"
            )
        }

        // E101 CommandNotFound with Levenshtein + Blood fuzzy score suggestions
        val suggestions = suggestCommands(firstLower, candidates, fuzzyScorer)
        val hint = if (suggestions.isNotEmpty()) {
            "did you mean: ${suggestions.joinToString(" | ")} ?"
        } else {
            "run 'commands' to browse all 9 categories."
        }
        val related = if (suggestions.isNotEmpty()) "man ${suggestions.first()} | commands" else "commands | help"
        return Diagnostic(
            code = "E101", category = "CommandNotFound",
            inputLine = if (rawStartCol > 0) rawLine else trimmed,
            spanStart = rawStartCol,
            spanLen = firstTok.length.coerceAtLeast(1),
            why = "'$firstTok' is not a built-in command, alias, macro, or recipe.",
            hint = hint,
            related = related
        )
    }

    /** E105 BareUrl / E201 UnseededPack / E202 RecipeNotFound for `<cat>.<name>` commands. */
    fun diagnoseMissingRecipe(rawLine: String, recipeId: String): Diagnostic {
        val trimmed = rawLine.trim()
        val id = recipeId.trim().lowercase(Locale.ROOT)
        if (BARE_URL_REGEX.matches(trimmed) || BARE_URL_REGEX.matches(id)) {
            return Diagnostic(
                code = "E105", category = "BareUrl",
                inputLine = trimmed, spanStart = 0, spanLen = trimmed.length.coerceAtLeast(1),
                why = "looks like a web link, not a recipe.",
                hint = "url $trimmed",
                related = "man url"
            )
        }
        val pack = id.substringBefore('.')
        val col = trimmed.indexOf(id, ignoreCase = true).coerceAtLeast(0)
        return if (pack in UNSEEDED_STARTER_PACKS) {
            Diagnostic(
                code = "E201", category = "UnseededPack",
                inputLine = trimmed, spanStart = col, spanLen = id.length.coerceAtLeast(1),
                why = "pack '$pack' is not loaded yet (only 'comm' auto-loads on day one).",
                hint = "cmd seed $pack  (or: cmd seed all), then re-run $id",
                related = "cmd cats | cmd ls"
            )
        } else {
            Diagnostic(
                code = "E202", category = "RecipeNotFound",
                inputLine = trimmed, spanStart = col, spanLen = id.length.coerceAtLeast(1),
                why = "'$id' is not in your recipes.json notebook.",
                hint = "cmd add $id <type> \"<target>\"",
                related = "cmd ls | cmd --help"
            )
        }
    }

    /** E102 UnknownSubcommand — typo-aware hints for `cmd`, `kb`, `tab`, `script`, `clip`, etc. */
    fun diagnoseUnknownSubcommand(
        rawLine: String,
        verb: String,
        badSub: String,
        validSubs: List<String>
    ): Diagnostic {
        val trimmed = rawLine.trim()
        val col = trimmed.indexOf(badSub, ignoreCase = true).coerceAtLeast(0)
        val suggestions = suggestCommands(badSub.lowercase(Locale.ROOT), validSubs) { q, c -> kotlinFuzzyScore(q, c) }
        val hint = if (suggestions.isNotEmpty()) {
            "did you mean: $verb ${suggestions.joinToString(" | ")} ?"
        } else {
            "valid: ${validSubs.joinToString(" | ")}"
        }
        return Diagnostic(
            code = "E102", category = "UnknownSubcommand",
            inputLine = trimmed, spanStart = col, spanLen = badSub.length.coerceAtLeast(1),
            why = "'$badSub' is not a valid subcommand for '$verb'.",
            hint = hint,
            related = "man $verb"
        )
    }

    /** E203 InvalidRecipeId */
    fun diagnoseInvalidRecipeId(rawLine: String, badId: String): Diagnostic {
        val trimmed = rawLine.trim()
        val col = trimmed.indexOf(badId, ignoreCase = true).coerceAtLeast(0)
        return Diagnostic(
            code = "E203", category = "InvalidRecipeId",
            inputLine = trimmed, spanStart = col, spanLen = badId.length.coerceAtLeast(1),
            why = "'$badId' is not a valid recipe ID (expected lowercase cat.name).",
            hint = "use letters/digits/dash + one dot (ex: work.mail)",
            related = "cmd --help"
        )
    }

    /** E204 InvalidRecipeType */
    fun diagnoseInvalidRecipeType(rawLine: String, badType: String): Diagnostic {
        val trimmed = rawLine.trim()
        val col = trimmed.indexOf(badType, ignoreCase = true).coerceAtLeast(0)
        return Diagnostic(
            code = "E204", category = "InvalidRecipeType",
            inputLine = trimmed, spanStart = col, spanLen = badType.length.coerceAtLeast(1),
            why = "'$badType' is not a supported recipe type.",
            hint = "use: uri | share | shortcut | app | macro | sh",
            related = "cmd --help"
        )
    }

    /** E401 AppNotInstalled — ALWAYS prints full real package name (never 'android'!). */
    fun diagnoseAppNotInstalled(
        rawLine: String,
        pkgOrQuery: String,
        recipeId: String? = null,
        desc: String? = null
    ): Diagnostic {
        val trimmed = rawLine.trim()
        val targetName = if (!desc.isNullOrBlank()) {
            val shortTitle = desc.substringBefore("—").trim()
            if (shortTitle.isNotEmpty()) "$shortTitle ($pkgOrQuery)" else pkgOrQuery
        } else {
            pkgOrQuery
        }
        val token = recipeId ?: pkgOrQuery
        val col = trimmed.indexOf(token, ignoreCase = true).coerceAtLeast(0)
        val hint = if (recipeId != null) {
            "install it, or rebind: cmd add $recipeId app <pkg>"
        } else {
            "check spelling with: apps ${pkgOrQuery.take(8)}"
        }
        return Diagnostic(
            code = "E401", category = "AppNotInstalled",
            inputLine = trimmed, spanStart = col, spanLen = token.length.coerceAtLeast(1),
            why = "$targetName is not installed on this device.",
            hint = hint,
            related = if (recipeId != null) "cmd cat $recipeId | apps" else "apps"
        )
    }

    /** E301 MissingArgument */
    fun diagnoseMissingArg(rawLine: String, usageText: String): Diagnostic {
        val trimmed = rawLine.trim()
        val clean = usageText.removePrefix("usage:").trim()
        val verb = trimmed.substringBefore(' ')
        val catalogEntry = ScarletCommandCatalog.ENTRIES.firstOrNull {
            it.name.equals(verb, true) || it.aliases.any { a -> a.equals(verb, true) }
        }
        val ex = catalogEntry?.example?.takeIf { it.isNotBlank() }?.let { "ex: $it" } ?: clean
        return Diagnostic(
            code = "E301", category = "MissingArgument",
            inputLine = trimmed, spanStart = 0, spanLen = verb.length.coerceAtLeast(1),
            why = "missing required argument: $clean",
            hint = ex,
            related = if (catalogEntry != null) "man ${catalogEntry.name}" else "commands"
        )
    }

    /** E302 InvalidArgument */
    fun diagnoseInvalidArg(rawLine: String, badTok: String, why: String, hint: String): Diagnostic {
        val trimmed = rawLine.trim()
        val col = trimmed.indexOf(badTok, ignoreCase = true).coerceAtLeast(0)
        return Diagnostic(
            code = "E302", category = "InvalidArgument",
            inputLine = trimmed, spanStart = col, spanLen = badTok.length.coerceAtLeast(1),
            why = why,
            hint = hint
        )
    }

    /** E402 PermissionRequired */
    fun diagnosePermission(rawLine: String, permName: String, setupCmd: String): Diagnostic {
        val trimmed = rawLine.trim()
        return Diagnostic(
            code = "E402", category = "PermissionRequired",
            inputLine = trimmed, spanStart = 0, spanLen = trimmed.substringBefore(' ').length.coerceAtLeast(1),
            why = "$permName permission/access is not enabled.",
            hint = "run '$setupCmd' to enable it."
        )
    }

    /** E403 StaleIndex */
    fun diagnoseStaleIndex(rawLine: String, badId: String, refreshCmd: String): Diagnostic {
        val trimmed = rawLine.trim()
        val col = trimmed.indexOf(badId, ignoreCase = true).coerceAtLeast(0)
        return Diagnostic(
            code = "E403", category = "StaleIndex",
            inputLine = trimmed, spanStart = col, spanLen = badId.length.coerceAtLeast(1),
            why = "item #$badId is missing or expired.",
            hint = "refresh list with '$refreshCmd' first."
        )
    }

    /** E501 BlockedByGate */
    fun diagnoseBlockedByGate(rawLine: String, why: String, hint: String = "complete the unlock string or cancel."): Diagnostic {
        val trimmed = rawLine.trim()
        return Diagnostic(
            code = "E501", category = "BlockedByGate",
            inputLine = trimmed, spanStart = 0, spanLen = trimmed.length.coerceAtLeast(1),
            why = why,
            hint = hint
        )
    }

    private fun findUnclosedQuoteIndex(s: String): Int {
        var inQ = false
        var lastOpen = -1
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length && s[i + 1] == '"') {
                i += 2
                continue
            }
            if (c == '"') {
                if (!inQ) { inQ = true; lastOpen = i } else { inQ = false; lastOpen = -1 }
            }
            i++
        }
        return if (inQ) lastOpen else -1
    }

    private fun findUnquotedSemicolon(s: String): Int {
        var inQ = false
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length && s[i + 1] == '"') {
                i += 2
                continue
            }
            if (c == '"') inQ = !inQ
            else if (c == ';' && !inQ) return i
            i++
        }
        return -1
    }

    private fun suggestCommands(
        query: String,
        candidates: List<String>,
        fuzzyScorer: (String, String) -> Int
    ): List<String> {
        if (query.isEmpty()) return emptyList()
        val scored = HashMap<String, Int>()
        for (rawCand in candidates) {
            val c = rawCand.trim().substringBefore(' ').lowercase(Locale.ROOT)
            if (c.isEmpty() || c == query) continue
            val dist = levenshtein(query, c)
            val fuzzy = fuzzyScorer(query, c)
            val score = when {
                dist == 1 -> 1200 - c.length
                dist == 2 && query.length >= 3 -> 950 - c.length
                fuzzy >= 250 -> fuzzy
                else -> 0
            }
            if (score > 0) {
                val prev = scored[c] ?: 0
                if (score > prev) scored[c] = score
            }
        }
        return scored.entries
            .sortedByDescending { it.value }
            .take(3)
            .map { it.key }
    }

    private fun kotlinFuzzyScore(query: String, cand: String): Int = when {
        cand == query -> 1000
        cand.startsWith(query) -> 500 + (query.length * 10) / cand.length.coerceAtLeast(1)
        cand.contains(query) -> 250 + (query.length * 10) / cand.length.coerceAtLeast(1)
        else -> 0
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (kotlin.math.abs(a.length - b.length) > 2) return 3
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            val ca = a[i - 1]
            for (j in 1..b.length) {
                val cost = if (ca == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            val tmp = prev; prev = cur; cur = tmp
        }
        return prev[b.length]
    }
}
