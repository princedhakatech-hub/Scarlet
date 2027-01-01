package dev.scarlet.shell

import android.app.ActivityManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import java.io.File
import java.util.Locale

/**
 * Structured detailed storage & RAM reporter (`df` / `storage` / `storage clean`).
 * Zero MANAGE_EXTERNAL_STORAGE required! Uses StorageStatsManager only when Usage Access is granted.
 */
object ScarletStorage {

    fun report(context: Context, actions: SystemActions): String {
        val sb = StringBuilder()

        // [1] INTERNAL STORAGE
        val internalStat = runCatching { StatFs(context.filesDir.absolutePath) }.getOrNull()
        val intTotal = internalStat?.totalBytes ?: 0L
        val intFree = internalStat?.availableBytes ?: 0L
        val intUsed = (intTotal - intFree).coerceAtLeast(0L)
        val intPct = if (intTotal > 0L) ((intUsed * 100L) / intTotal).toInt().coerceIn(0, 100) else 0
        val freePct = 100 - intPct
        val health = when {
            freePct < 5 -> "CRIT"
            freePct < 15 -> "LOW"
            else -> "OK"
        }
        sb.appendLine("━━ [1] INTERNAL STORAGE ($health) ━━")
        sb.appendLine("  ${bar(intPct)} ${intPct}% used")
        sb.appendLine("  total ${fmt(intTotal)}  •  used ${fmt(intUsed)}  •  free ${fmt(intFree)}")

        // [2] EXTERNAL / SD (only if removable secondary distinct from internal)
        runCatching {
            val extDirs = context.getExternalFilesDirs(null).orEmpty().filterNotNull()
            val ext = extDirs.firstOrNull { d ->
                Environment.isExternalStorageRemovable(d) && d.absolutePath != context.filesDir.absolutePath
            }
            if (ext != null) {
                val es = StatFs(ext.absolutePath)
                val eTot = es.totalBytes
                val eFree = es.availableBytes
                if (eTot > 0L && eTot != intTotal) {
                    val eUsed = (eTot - eFree).coerceAtLeast(0L)
                    val ePct = ((eUsed * 100L) / eTot).toInt().coerceIn(0, 100)
                    sb.appendLine("━━ [2] EXTERNAL / SD ━━")
                    sb.appendLine("  ${bar(ePct)} ${ePct}% used")
                    sb.appendLine("  total ${fmt(eTot)}  •  used ${fmt(eUsed)}  •  free ${fmt(eFree)}")
                }
            }
        }

        // [3] MEMORY (RAM)
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        if (am != null) {
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            val rTot = mi.totalMem
            val rAvail = mi.availMem
            val rUsed = (rTot - rAvail).coerceAtLeast(0L)
            val rPct = if (rTot > 0L) ((rUsed * 100L) / rTot).toInt().coerceIn(0, 100) else 0
            val lm = if (mi.lowMemory) " [LOW]" else ""
            sb.appendLine("━━ [3] MEMORY (RAM)$lm ━━")
            sb.appendLine("  ${bar(rPct)} ${rPct}% used")
            sb.appendLine("  total ${fmt(rTot)}  •  used ${fmt(rUsed)}  •  avail ${fmt(rAvail)}")
        }

        // [4] SCARLET FOOTPRINT (exact recursive bytes)
        val notesDir = File(context.filesDir, "notes")
        val scriptsDir = File(context.filesDir, "scripts")
        val recipesFile = File(context.filesDir, "recipes.json")
        val scrollFile = File(context.filesDir, "scrollback.json")
        val notesBytes = dirSize(notesDir)
        val notesCount = notesDir.listFiles()?.count { it.isFile } ?: 0
        val scriptsBytes = dirSize(scriptsDir)
        val scriptsCount = scriptsDir.listFiles()?.count { it.isFile } ?: 0
        val recipesBytes = if (recipesFile.exists()) recipesFile.length() else 0L
        val scrollBytes = if (scrollFile.exists()) scrollFile.length() else 0L

        val cacheFiles = context.cacheDir.listFiles().orEmpty()
        var sndCacheBytes = 0L
        var otherCacheBytes = 0L
        for (f in cacheFiles) {
            val sz = if (f.isDirectory) dirSize(f) else f.length()
            if (f.name.startsWith("kb_snd_") && f.name.endsWith(".wav")) sndCacheBytes += sz
            else otherCacheBytes += sz
        }
        val cacheTotal = sndCacheBytes + otherCacheBytes
        val dataTotal = dirSize(context.filesDir)
        sb.appendLine("━━ [4] SCARLET FOOTPRINT ━━")
        sb.appendLine("  notes/          $notesCount files  •  ${fmt(notesBytes)}")
        sb.appendLine("  scripts/        $scriptsCount files  •  ${fmt(scriptsBytes)}")
        sb.appendLine("  recipes.json    ${fmt(recipesBytes)}")
        sb.appendLine("  scrollback.json ${fmt(scrollBytes)}")
        sb.appendLine("  cacheDir/       ${fmt(cacheTotal)}  (audio ${fmt(sndCacheBytes)} / temp ${fmt(otherCacheBytes)})")
        sb.appendLine("  total           ${fmt(dataTotal + cacheTotal)}")

        // [5] DEVICE CATEGORIES (opt-in via Usage Access)
        sb.appendLine("━━ [5] DEVICE CATEGORIES ━━")
        if (!actions.hasUsageAccess()) {
            sb.append("  enable Usage Access via `usage setup` for per-category app totals")
        } else {
            val ssm = context.getSystemService(Context.STORAGE_STATS_SERVICE) as? StorageStatsManager
            if (ssm == null) {
                sb.append("  storage stats service unavailable")
            } else {
                var appsCode = 0L
                var appsData = 0L
                var appsCache = 0L
                val pm = context.packageManager
                val pkgs = runCatching { pm.getInstalledApplications(0) }.getOrDefault(emptyList())
                val uuid = StorageManager.UUID_DEFAULT
                val user = android.os.Process.myUserHandle()
                for (ai in pkgs) {
                    runCatching {
                        val st = ssm.queryStatsForPackage(uuid, ai.packageName, user)
                        appsCode += st.appBytes
                        appsData += st.dataBytes
                        appsCache += st.cacheBytes
                    }
                }
                val tracked = appsCode + appsData + appsCache
                val mediaOther = (intUsed - tracked).coerceAtLeast(0L)
                sb.appendLine("  apps (APK/code)  ${fmt(appsCode)}")
                sb.appendLine("  app data/files   ${fmt(appsData)}")
                sb.appendLine("  app cache        ${fmt(appsCache)}  (reclaimable)")
                sb.append("  media/dl/other   ~${fmt(mediaOther)}  (~approx)")
            }
        }
        return sb.toString()
    }

    /** Safely removes stale APK/temp files from cacheDir only (never touches notes, scripts, recipes, or prefs). */
    fun cleanCache(context: Context): String {
        var freed = 0L
        var removed = 0
        val cutoffMs = System.currentTimeMillis() - 10_000L
        val files = context.cacheDir.listFiles().orEmpty()
        for (f in files) {
            if (f.name.startsWith("kb_snd_") && f.name.endsWith(".wav")) continue
            if (f.lastModified() > cutoffMs && f.name == "scarlet-update.apk") continue
            val sz = if (f.isDirectory) dirSize(f) else f.length()
            val deleted = if (f.isDirectory) f.deleteRecursively() else f.delete()
            if (deleted) {
                freed += sz
                removed++
            }
        }
        return "[ok] cleaned $removed temp cache item(s) — freed ${fmt(freed)}"
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        var total = 0L
        dir.listFiles()?.forEach { f ->
            total += if (f.isDirectory) dirSize(f) else f.length()
        }
        return total
    }

    private fun bar(pct: Int): String {
        val filled = (pct * 12 / 100).coerceIn(0, 12)
        return "[" + "█".repeat(filled) + "░".repeat(12 - filled) + "]"
    }

    fun fmt(bytes: Long): String = when {
        bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
