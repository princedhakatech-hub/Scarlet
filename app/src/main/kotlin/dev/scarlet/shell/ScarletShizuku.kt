package dev.scarlet.shell

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Feature #16: Zero-dependency Shizuku / `rish` bridge (`sh <cmd>`).
 * Strictly opt-in: never crashes if Shizuku isn't installed — prints concise setup instructions.
 */
object ScarletShizuku {
    private const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
    private const val TIMEOUT_SEC = 6L

    fun isInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(SHIZUKU_PKG, 0)
        true
    } catch (_: Throwable) {
        false
    }

    fun run(context: Context, cmd: String): String {
        val trimmed = cmd.trim()
        if (trimmed.isEmpty()) return "[err] usage: sh <command>"

        if (!isInstalled(context)) {
            return "[warn] Shizuku not installed (moe.shizuku.privileged.api)\n" +
                "  1. Install Shizuku & start via Wireless Debugging\n" +
                "  2. Export `rish` into Scarlet files dir or run commands via Termux\n" +
                "  (shortcut toggles like `wifi`/`bt`/`data` still work via `settings` panels)"
        }

        val rishPath = listOf(
            File(context.filesDir, "rish"),
            File("/data/local/tmp/rish")
        ).firstOrNull { it.exists() && it.canExecute() }
            ?: return "[warn] Shizuku installed, but `rish` launcher not found in filesDir/rish\n" +
                "  export `rish` + `rish_shizuku.dex` from Shizuku app settings once"

        return try {
            val pb = ProcessBuilder("sh", rishPath.absolutePath, "-c", trimmed)
                .redirectErrorStream(true)
            pb.environment()["RISH_APPLICATION_ID"] = context.packageName
            val proc = pb.start()
            val finished = proc.waitFor(TIMEOUT_SEC, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return "[err] sh command timed out (${TIMEOUT_SEC}s)"
            }
            val out = proc.inputStream.bufferedReader().use { it.readText() }.trim()
            if (out.isEmpty()) "[ok] exit=${proc.exitValue()}" else out.take(1000)
        } catch (t: Throwable) {
            "[err] sh failed: ${t.message ?: t.javaClass.simpleName}"
        }
    }
}
