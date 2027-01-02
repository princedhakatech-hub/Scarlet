package dev.scarlet.shell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.lang.ref.WeakReference

/**
 * Receives background stdout/stderr/exit results from Termux's
 * `com.termux.RUN_COMMAND` PendingIntent (`tx <cmd>`) and streams them back
 * into Scarlet's active scrollback cleanly (truncated safely, RAM-only).
 */
class ScarletTermuxResultReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_TERMUX_RESULT = "dev.scarlet.shell.ACTION_TERMUX_RESULT"
        private const val MAX_OUTPUT_CHARS = 1400
        private const val MAX_OUTPUT_LINES = 24

        @Volatile private var callbackRef: WeakReference<(String) -> Unit>? = null

        fun setResultListener(listener: ((String) -> Unit)?) {
            callbackRef = if (listener != null) WeakReference(listener) else null
        }

        private fun clipOutput(raw: String): String {
            val trimmed = raw.trimEnd()
            if (trimmed.isEmpty()) return ""
            val lines = trimmed.split('\n')
            val clippedLines = if (lines.size > MAX_OUTPUT_LINES) {
                lines.take(MAX_OUTPUT_LINES).joinToString("\n") + "\n… (+${lines.size - MAX_OUTPUT_LINES} lines)"
            } else {
                trimmed
            }
            return if (clippedLines.length > MAX_OUTPUT_CHARS) {
                clippedLines.take(MAX_OUTPUT_CHARS) + "\n… (truncated)"
            } else {
                clippedLines
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_TERMUX_RESULT) return
        val resultBundle = intent.getBundleExtra("result") ?: return
        val stdout = resultBundle.getString("stdout").orEmpty()
        val stderr = resultBundle.getString("stderr").orEmpty()
        val exitCode = resultBundle.getInt("exitCode", -1)
        val errCode = resultBundle.getInt("err", 0)
        val errMsg = resultBundle.getString("errmsg").orEmpty()

        val msg = buildString {
            if (errCode != 0 || errMsg.isNotBlank()) {
                append("[err] termux: ")
                append(errMsg.ifBlank { "error code $errCode" })
            } else {
                val tag = if (exitCode == 0) "[ok]" else "[err]"
                append("$tag tx exit=$exitCode")
                val outClip = clipOutput(stdout)
                val errClip = clipOutput(stderr)
                if (outClip.isNotEmpty()) append('\n').append(outClip)
                if (errClip.isNotEmpty()) append('\n').append("stderr:\n").append(errClip)
            }
        }
        callbackRef?.get()?.invoke(msg)
    }
}
