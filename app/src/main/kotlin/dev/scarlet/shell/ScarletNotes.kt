package dev.scarlet.shell

import android.content.Context
import java.io.File

/**
 * Tiny internal note/code buffer store (`filesDir/notes/`).
 * Strict filename sanitization prevents path traversal; zero external permissions needed.
 */
class ScarletNotes(context: Context) {
    private val notesDir = File(context.filesDir, "notes").apply { if (!exists()) mkdirs() }

    fun sanitizeName(raw: String): String {
        val cleaned = raw.trim()
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_')
            .take(48)
        return when {
            cleaned.isEmpty() -> "scratch.txt"
            cleaned == "." || cleaned == ".." -> "scratch.txt"
            !cleaned.contains('.') -> "$cleaned.txt"
            else -> cleaned
        }
    }

    private fun resolveFile(name: String): File {
        val safe = sanitizeName(name)
        val f = File(notesDir, safe)
        if (!f.canonicalPath.startsWith("${notesDir.canonicalPath}${File.separator}")) {
            throw SecurityException("blocked invalid note path")
        }
        return f
    }

    fun listNotes(): List<String> = try {
        notesDir.listFiles()
            ?.filter { it.isFile }
            ?.sortedByDescending { it.lastModified() }
            ?.map { it.name }
            ?: emptyList()
    } catch (_: Throwable) {
        emptyList()
    }

    fun count(): Int = listNotes().size

    fun read(name: String): String = try {
        val f = resolveFile(name)
        if (f.exists()) f.readText(Charsets.UTF_8) else ""
    } catch (_: Throwable) {
        ""
    }

    fun save(name: String, content: String): Boolean = try {
        val f = resolveFile(name)
        f.writeText(content, Charsets.UTF_8)
        true
    } catch (_: Throwable) {
        false
    }

    fun delete(name: String): Boolean = try {
        val f = resolveFile(name)
        if (f.exists()) f.delete() else false
    } catch (_: Throwable) {
        false
    }
}
