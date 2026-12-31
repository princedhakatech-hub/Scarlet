package dev.scarlet.shell

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import java.util.Locale

data class InstalledApp(val label: String, val packageName: String)

class SystemActions(private val context: Context) {
    private val pm = context.packageManager
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private var torchCameraId: String? = null
    private var appsCache: List<InstalledApp> = emptyList()

    init {
        refreshApps()
        torchCameraId = findTorchCameraId()
    }

    private fun findTorchCameraId(): String? = try {
        cameraManager.cameraIdList.firstOrNull { id ->
            val chars = cameraManager.getCameraCharacteristics(id)
            val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            val facing = chars.get(CameraCharacteristics.LENS_FACING)
            hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK
        }
    } catch (_: Throwable) {
        null
    }

    fun refreshApps(): List<InstalledApp> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = try {
            pm.queryIntentActivities(intent, 0)
        } catch (_: Throwable) {
            emptyList()
        }
        appsCache = resolved
            .map { info ->
                InstalledApp(
                    label = info.loadLabel(pm).toString(),
                    packageName = info.activityInfo.packageName
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase(Locale.ROOT) }
        return appsCache
    }

    fun indexedAppCount(): Int = appsCache.size

    fun listApps(filter: String? = null): List<InstalledApp> {
        if (appsCache.isEmpty()) refreshApps()
        val f = filter?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return if (f.isEmpty()) appsCache
        else appsCache.filter {
            it.label.lowercase(Locale.ROOT).contains(f) ||
                it.packageName.lowercase(Locale.ROOT).contains(f)
        }
    }

    fun launchCamera(): Boolean = tryStart(
        Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
        Intent(MediaStore.ACTION_IMAGE_CAPTURE)
    )

    fun launchDialer(): Boolean = tryStart(
        Intent(Intent.ACTION_DIAL)
    )

    fun openSettings(): Boolean = tryStart(
        Intent(Settings.ACTION_SETTINGS)
    )

    fun openHomeSettings(): Boolean = tryStart(
        Intent(Settings.ACTION_HOME_SETTINGS),
        Intent(Settings.ACTION_SETTINGS)
    )

    fun openImeSettings(): Boolean = tryStart(
        Intent(Settings.ACTION_INPUT_METHOD_SETTINGS),
        Intent(Settings.ACTION_SETTINGS)
    )

    fun openSettingsPanel(panel: String): Boolean = when (panel) {
        "wifi" -> tryStart(Intent(Settings.ACTION_WIFI_SETTINGS))
        "bt", "bluetooth" -> tryStart(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        "data" -> tryStart(Intent(Settings.ACTION_DATA_ROAMING_SETTINGS), Intent(Settings.ACTION_WIRELESS_SETTINGS))
        "dnd" -> tryStart(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS), Intent(Settings.ACTION_SOUND_SETTINGS))
        "display" -> tryStart(Intent(Settings.ACTION_DISPLAY_SETTINGS))
        "sound" -> tryStart(Intent(Settings.ACTION_SOUND_SETTINGS))
        else -> tryStart(Intent(Settings.ACTION_SETTINGS))
    }

    fun setTorch(on: Boolean): String {
        val id = torchCameraId ?: findTorchCameraId()?.also { torchCameraId = it }
            ?: return "[err] no rear flash hardware found"
        return try {
            cameraManager.setTorchMode(id, on)
            if (on) "[ok] hardware flash = ON" else "[ok] hardware flash = OFF"
        } catch (t: Throwable) {
            "[err] torch: ${t.message ?: "unavailable"}"
        }
    }

    fun openApp(query: String): String {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return "usage: open <app>"
        if (q == "camera" || q == "cam") {
            return if (launchCamera()) "launching camera..." else "[err] camera unavailable"
        }
        if (q == "dialer" || q == "phone") {
            return if (launchDialer()) "opening dialer..." else "[err] dialer unavailable"
        }
        if (appsCache.isEmpty()) refreshApps()
        val exact = appsCache.firstOrNull { it.label.lowercase(Locale.ROOT) == q }
        val matches = if (exact != null) listOf(exact) else listApps(q)
        if (matches.isEmpty()) {
            refreshApps()
            val retry = listApps(q)
            if (retry.isEmpty()) return "[err] app not found: $query"
            return launchFromMatches(retry)
        }
        return launchFromMatches(matches)
    }

    private fun launchFromMatches(matches: List<InstalledApp>): String {
        if (matches.size == 1) {
            val app = matches[0]
            val launch = pm.getLaunchIntentForPackage(app.packageName)
                ?: return "[err] cannot launch ${app.label}"
            return try {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
                "launching ${app.label.lowercase(Locale.ROOT)}..."
            } catch (t: Throwable) {
                "[err] failed: ${t.message}"
            }
        }
        val sb = StringBuilder("multiple matches:\n")
        matches.take(6).forEachIndexed { idx, app ->
            sb.append("  [${idx + 1}] ${app.label}\n")
        }
        return sb.toString().trimEnd()
    }

    private fun tryStart(vararg intents: Intent): Boolean {
        for (i in intents) {
            try {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(i)
                return true
            } catch (_: Throwable) {
                // try next
            }
        }
        return false
    }

    fun batteryPercent(): Int {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
    }

    fun networkLabel(): String {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork ?: return "OFF"
            val caps = cm.getNetworkCapabilities(net) ?: return "OFF"
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELL"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETH"
                else -> "NET"
            }
        } catch (_: Throwable) {
            "OFF"
        }
    }

    fun freeRamGb(): String {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            String.format(Locale.US, "%.1fG", mi.availMem / (1024.0 * 1024.0 * 1024.0))
        } catch (_: Throwable) {
            "?G"
        }
    }

    fun uptimeLabel(): String {
        val totalMin = SystemClock.elapsedRealtime() / 60_000L
        val h = totalMin / 60L
        val m = totalMin % 60L
        return "${h}h ${m}m"
    }

    fun sysInfoLines(): String {
        val coreLabel = if (ScarletNative.isNativeReady) "blood 0.0.28 (native)" else "kotlin fallback"
        return buildString {
            appendLine("  os     android ${Build.VERSION.RELEASE}  /  core  $coreLabel")
            appendLine("  apps   ${appsCache.size} indexed  /  ram  ${freeRamGb()} free")
            append("  up     ${uptimeLabel()}  /  bat  ${batteryPercent()}% (${networkLabel()})")
        }
    }
}
