package dev.scarlet.shell

import android.content.Context
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Feature #16 + v0.0.34 Upgrade: Zero-dependency Shizuku / `rish` bridge (`sh <cmd>`).
 * Strictly opt-in: never crashes if Shizuku isn't installed or Android 14/15 SELinux W^X blocks exec.
 * When direct `rish` exec hits EACCES under targetSdk 35 and Termux is available, cleanly bridges
 * `rish -c "<cmd>"` through Scarlet's two-way Termux output bridge!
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

    fun findRish(context: Context): File? = listOf(
        File(context.filesDir, "rish"),
        File("/data/local/tmp/rish")
    ).firstOrNull { it.exists() && it.canExecute() }

    fun status(context: Context, termuxInstalled: Boolean): String {
        val installed = isInstalled(context)
        val rish = findRish(context)
        return buildString {
            appendLine("shizuku / rish status:")
            appendLine("  shizuku app: ${if (installed) "INSTALLED" else "not installed"}")
            appendLine("  rish binary: ${rish?.absolutePath ?: "not in filesDir/rish"}")
            append("  termux relay: ${if (termuxInstalled) "READY (Android 14/15 W^X fallback)" else "not installed"}")
        }
    }

    fun setupGuide(): String = buildString {
        appendLine("shizuku / rish setup:")
        appendLine("  1. Install Shizuku & start via Wireless Debugging")
        appendLine("  2. Export `rish` + `rish_shizuku.dex` from Shizuku app")
        appendLine("  3. Put `rish` in Termux ~/bin (chmod +x) for Android 14/15 W^X compatibility")
        append("  4. Run `sh status` or `sh id` inside Scarlet")
    }

    private fun shellSingleQuote(s: String): String =
        "'" + s.replace("'", "'\"'\"'") + "'"

    fun run(context: Context, cmd: String, actions: SystemActions? = null): String {
        val trimmed = cmd.trim()
        if (trimmed.isEmpty()) return "[err] usage: sh <command|status|setup>"

        if (trimmed.equals("status", true)) {
            return status(context, actions?.isTermuxInstalled() == true)
        }
        if (trimmed.equals("setup", true)) {
            return setupGuide()
        }

        if (!isInstalled(context)) {
            return "[warn] Shizuku not installed ($SHIZUKU_PKG)\n" +
                "  run `sh setup` for steps (shortcut panels like `wifi`/`bt`/`data` still work directly)"
        }

        val rishPath = findRish(context)
        if (rishPath == null) {
            if (actions?.isTermuxInstalled() == true) {
                val (ok, msg) = actions.runTermuxCommand("rish -c ${shellSingleQuote(trimmed)}", background = true)
                if (ok) return "[ok] relayed `rish` via Termux (waiting for output...)"
                return msg
            }
            return "[warn] Shizuku installed, but `rish` not found in filesDir/rish\n" +
                "  run `sh setup` (or install Termux for W^X-safe `rish` relay)"
        }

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
            if (out.isEmpty()) "[ok] exit=${proc.exitValue()}" else out.take(1200)
        } catch (io: IOException) {
            val msg = io.message.orEmpty()
            if ((msg.contains("Permission denied", true) || msg.contains("EACCES", true)) &&
                actions?.isTermuxInstalled() == true
            ) {
                val (ok, relayMsg) = actions.runTermuxCommand("rish -c ${shellSingleQuote(trimmed)}", background = true)
                if (ok) "[ok] W^X fallback — relayed `rish` via Termux (waiting for output...)" else relayMsg
            } else if (msg.contains("Permission denied", true) || msg.contains("EACCES", true)) {
                "[warn] Android 14/15 SELinux W^X blocked direct `rish` exec under targetSdk 35\n" +
                    "  install Termux or run `rish -c \"$trimmed\"` via ADB/Termux"
            } else {
                "[err] sh io error: $msg"
            }
        } catch (t: Throwable) {
            "[err] sh failed: ${t.message ?: t.javaClass.simpleName}"
        }
    }
}
