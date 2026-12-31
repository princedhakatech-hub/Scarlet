package dev.scarlet.shell

import java.nio.charset.StandardCharsets

/**
 * Direct JNI wrapper into Blood 0.0.28's native android-arm64 `libscarlet_core.so`.
 * Includes a crash-loop guard so the launcher stays usable even if native loading fails.
 */
object ScarletNative {
    const val ACTION_TEXT = 0
    const val ACTION_CAMERA = 1
    const val ACTION_DIALER = 2
    const val ACTION_TORCH_ON = 3
    const val ACTION_TORCH_OFF = 4
    const val ACTION_LOCK = 5
    const val ACTION_CLEAR = 6
    const val ACTION_OPEN_APP = 7
    const val ACTION_UNKNOWN = 8
    const val ACTION_UPDATE = 9

    data class RouteResult(val action: Int, val message: String, val fromBlood: Boolean)
    data class LockProgress(val matchedLen: Int, val hasError: Boolean)

    @Volatile
    var isNativeReady: Boolean = false
        private set

    @Volatile
    var loadError: String? = null
        private set

    init {
        try {
            System.loadLibrary("scarlet_core")
            System.loadLibrary("scarlet_jni")
            nativeThreadEnter()
            isNativeReady = true
        } catch (t: Throwable) {
            isNativeReady = false
            loadError = t.message ?: t.javaClass.simpleName
        }
    }

    @JvmStatic private external fun nativeThreadEnter(): Int
    @JvmStatic private external fun nativeRoute(rawCmd: ByteArray, outBuf: ByteArray): Long
    @JvmStatic private external fun nativeCheckLock(target: ByteArray, typed: ByteArray): Int
    @JvmStatic private external fun nativeLockProgress(target: ByteArray, typed: ByteArray): Int
    @JvmStatic private external fun nativeLastTrapCode(): Int

    fun route(input: String): RouteResult {
        if (isNativeReady) {
            try {
                val raw = input.toByteArray(StandardCharsets.UTF_8)
                val out = ByteArray(512)
                val packed = nativeRoute(raw, out)
                val action = (packed ushr 32).toInt()
                val len = (packed and 0xFFFF_FFFFL).toInt().coerceIn(0, out.size)
                val msg = String(out, 0, len, StandardCharsets.UTF_8)
                return RouteResult(action, msg, fromBlood = true)
            } catch (_: Throwable) {
                // Fall through cleanly to safe Kotlin emergency router
            }
        }
        return fallbackRoute(input)
    }

    fun checkLock(target: String, typed: String): Boolean {
        if (isNativeReady) {
            try {
                val res = nativeCheckLock(
                    target.toByteArray(StandardCharsets.UTF_8),
                    typed.toByteArray(StandardCharsets.UTF_8)
                )
                return res == 1
            } catch (_: Throwable) {
                // Fallback below
            }
        }
        return target == typed
    }

    fun lockProgress(target: String, typed: String): LockProgress {
        if (isNativeReady) {
            try {
                val res = nativeLockProgress(
                    target.toByteArray(StandardCharsets.UTF_8),
                    typed.toByteArray(StandardCharsets.UTF_8)
                )
                val hasErr = (res and Int.MIN_VALUE) != 0
                val matched = res and 0x7FFF_FFFF
                return LockProgress(matched, hasErr)
            } catch (_: Throwable) {
                // Fallback below
            }
        }
        var i = 0
        while (i < typed.length) {
            if (i >= target.length || typed[i] != target[i]) {
                return LockProgress(i, hasError = true)
            }
            i++
        }
        return LockProgress(i, hasError = false)
    }

    private fun fallbackRoute(input: String): RouteResult {
        val cmd = input.trim()
        return when {
            cmd.isEmpty() -> RouteResult(ACTION_TEXT, "", false)
            cmd == "camera" || cmd == "cam" -> RouteResult(ACTION_CAMERA, "launching camera...", false)
            cmd == "dialer" || cmd == "phone" -> RouteResult(ACTION_DIALER, "opening dialer...", false)
            cmd == "torch on" || cmd == "flash on" -> RouteResult(ACTION_TORCH_ON, "[ok] hardware flash = ON", false)
            cmd == "torch off" || cmd == "flash off" -> RouteResult(ACTION_TORCH_OFF, "[ok] hardware flash = OFF", false)
            cmd == "lock" || cmd == "lk" -> RouteResult(ACTION_LOCK, "engaging scarlet lock...", false)
            cmd == "clear" || cmd == "cls" -> RouteResult(ACTION_CLEAR, "", false)
            cmd == "update" || cmd == "update check" -> RouteResult(ACTION_UPDATE, "checking github releases...", false)
            cmd == "help" || cmd == "?" -> RouteResult(
                ACTION_TEXT,
                "cmds: camera, dialer, open <app>, torch on|off, settings, update, lock, sysinfo, clear, help",
                false
            )
            cmd == "sysinfo" || cmd == "si" -> RouteResult(ACTION_TEXT, "SCARLET shell | fallback mode", false)
            cmd.startsWith("open ") -> {
                val arg = cmd.removePrefix("open ").trim()
                if (arg.isNotEmpty()) RouteResult(ACTION_OPEN_APP, arg, false)
                else RouteResult(ACTION_UNKNOWN, "usage: open <app>", false)
            }
            else -> RouteResult(ACTION_UNKNOWN, "unknown command (try: help)", false)
        }
    }
}
