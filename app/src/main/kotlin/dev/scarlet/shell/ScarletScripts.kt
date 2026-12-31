package dev.scarlet.shell

import android.content.Context
import java.io.File

/**
 * Feature #14: On-Device Safe Script Runner (`.scar` files in `filesDir/scripts/`).
 * Zero dependencies. Supports:
 *   # comments
 *   set key=value
 *   echo <text with $key interpolation>
 *   repeat N { cmd1; cmd2 }  (or single command: repeat 3 echo hi)
 *   if $key == value cmd
 *   any Scarlet command
 *
 * v0.0.7 fixes:
 * - Tracks global script recursion depth (`activeScriptDepth <= MAX_SCRIPT_DEPTH`) so
 *   self-calling scripts CANNOT stack-overflow!
 * - Regex variable interpolation (`\$([A-Za-z_][A-Za-z0-9_]*)`) fixes `$ab` prefix collision
 *   when both `set a=1` and `set ab=2` exist!
 */
class ScarletScripts(context: Context) {
    private val scriptsDir = File(context.filesDir, "scripts").apply { if (!exists()) mkdirs() }

    companion object {
        private const val MAX_STEPS = 64
        private const val MAX_DEPTH = 4
        private const val MAX_SCRIPT_DEPTH = 4
        private const val MAX_REPEAT = 10
        private val VAR_REGEX = Regex("\\$([A-Za-z_][A-Za-z0-9_]*)")
    }

    private var activeScriptDepth = 0

    fun sanitizeName(raw: String): String {
        val cleaned = raw.trim()
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_')
            .take(40)
        return when {
            cleaned.isEmpty() || cleaned == "." || cleaned == ".." -> "hello.scar"
            cleaned.endsWith(".scar", true) -> cleaned
            else -> "$cleaned.scar"
        }
    }

    private fun resolveFile(name: String): File {
        val f = File(scriptsDir, sanitizeName(name))
        if (!f.canonicalPath.startsWith("${scriptsDir.canonicalPath}${File.separator}")) {
            throw SecurityException("blocked script path")
        }
        return f
    }

    fun listScripts(): List<String> = try {
        scriptsDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".scar", true) }
            ?.sortedBy { it.name.lowercase() }
            ?.map { it.name }
            ?: emptyList()
    } catch (_: Throwable) {
        emptyList()
    }

    fun read(name: String): String = try {
        val f = resolveFile(name)
        if (f.exists()) f.readText(Charsets.UTF_8) else ""
    } catch (_: Throwable) {
        ""
    }

    fun save(name: String, content: String): Boolean = try {
        resolveFile(name).writeText(content, Charsets.UTF_8)
        true
    } catch (_: Throwable) {
        false
    }

    fun remove(name: String): Boolean = try {
        val f = resolveFile(name)
        if (f.exists()) f.delete() else false
    } catch (_: Throwable) {
        false
    }

    fun createTemplate(name: String): String {
        val safe = sanitizeName(name)
        val f = resolveFile(safe)
        if (!f.exists()) {
            f.writeText(
                "# Scarlet script: $safe\n" +
                    "set msg=focus mode active\n" +
                    "echo \$msg\n" +
                    "sysinfo\n",
                Charsets.UTF_8
            )
        }
        return safe
    }

    fun exportAll(): Map<String, String> =
        listScripts().associateWith { read(it) }

    fun run(
        name: String,
        onEcho: (String) -> Unit,
        onCommand: (String, Int) -> Unit,
        callerDepth: Int = 0
    ): String {
        if (activeScriptDepth >= MAX_SCRIPT_DEPTH || callerDepth >= 8) {
            return "[err] max script recursion depth ($MAX_SCRIPT_DEPTH) reached"
        }
        val f = resolveFile(name)
        if (!f.exists()) return "[err] script not found: ${sanitizeName(name)}"
        val vars = mutableMapOf<String, String>()
        var steps = 0

        fun interpolate(text: String): String =
            VAR_REGEX.replace(text) { m ->
                val key = m.groupValues[1]
                vars[key] ?: m.value
            }

        fun execLine(rawLine: String, depth: Int) {
            if (depth > MAX_DEPTH || steps >= MAX_STEPS) return
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return
            steps++

            val lower = line.lowercase()
            when {
                lower.startsWith("set ") -> {
                    val rest = line.substring(4)
                    val eq = rest.indexOf('=')
                    if (eq > 0) {
                        val k = rest.substring(0, eq).trim()
                        val v = interpolate(rest.substring(eq + 1).trim())
                        if (k.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) vars[k] = v
                    }
                }
                lower.startsWith("echo ") -> onEcho(interpolate(line.substring(5)))
                lower.startsWith("repeat ") -> {
                    val parts = line.split(Regex("\\s+"), limit = 3)
                    val count = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(1, MAX_REPEAT) ?: return
                    val body = parts.getOrNull(2)?.trim()?.trim('{', '}') ?: return
                    val subCmds = body.split(';').map { it.trim() }.filter { it.isNotEmpty() }
                    repeat(count) {
                        for (sub in subCmds) {
                            if (steps >= MAX_STEPS) return
                            execLine(sub, depth + 1)
                        }
                    }
                }
                lower.startsWith("if ") -> {
                    val rest = line.substring(3).trim()
                    val eqIdx = rest.indexOf("==")
                    if (eqIdx > 0) {
                        val left = interpolate(rest.substring(0, eqIdx).trim())
                        val afterEq = rest.substring(eqIdx + 2).trim()
                        val parts = afterEq.split(Regex("\\s+"), limit = 2)
                        val right = interpolate(parts.getOrNull(0) ?: "")
                        val cmd = parts.getOrNull(1) ?: return
                        if (left == right) execLine(cmd, depth + 1)
                    }
                }
                else -> onCommand(interpolate(line), callerDepth + 1)
            }
        }

        activeScriptDepth++
        try {
            for (line in f.readText(Charsets.UTF_8).lineSequence()) {
                if (steps >= MAX_STEPS) {
                    onEcho("[warn] script hit $MAX_STEPS-step safety cap")
                    break
                }
                execLine(line, 0)
            }
        } finally {
            activeScriptDepth = (activeScriptDepth - 1).coerceAtLeast(0)
        }
        return "[ok] ran ${f.name} ($steps steps)"
    }
}
