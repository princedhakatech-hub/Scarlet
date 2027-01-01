package dev.scarlet.shell

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.TelephonyManager
import java.security.MessageDigest
import java.util.Locale

data class InstalledApp(val label: String, val packageName: String)

sealed class OpenResult {
    data class Launched(val label: String) : OpenResult()
    data class Multiple(val matches: List<InstalledApp>) : OpenResult()
    data class NotFound(val query: String) : OpenResult()
    data class Error(val message: String) : OpenResult()
}

class SystemActions(private val context: Context) {
    private val pm = context.packageManager
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    private var torchCameraId: String? = null
    private var appsCache: List<InstalledApp> = emptyList()

    @Volatile
    var isTorchOn: Boolean = false
        private set

    private var callbackRegistered = false
    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (torchCameraId == null || cameraId == torchCameraId) {
                isTorchOn = enabled
            }
        }

        override fun onTorchModeUnavailable(cameraId: String) {
            if (cameraId == torchCameraId) {
                isTorchOn = false
            }
        }
    }

    init {
        refreshApps()
        torchCameraId = findTorchCameraId()
    }

    fun registerCallbacks() {
        if (callbackRegistered) return
        val cm = cameraManager ?: return
        runCatching {
            cm.registerTorchCallback(torchCallback, Handler(Looper.getMainLooper()))
            callbackRegistered = true
        }
    }

    fun unregisterCallbacks() {
        if (!callbackRegistered) return
        val cm = cameraManager ?: return
        runCatching { cm.unregisterTorchCallback(torchCallback) }
        callbackRegistered = false
    }

    private fun findTorchCameraId(): String? {
        val cm = cameraManager ?: return null
        return try {
            cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK
            }
        } catch (_: Throwable) {
            null
        }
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
            .filter { it.packageName != context.packageName } // Avoid recursive self-launch spam
            .sortedBy { it.label.lowercase(Locale.ROOT) }
        return appsCache
    }

    fun indexedAppCount(): Int = appsCache.size

    /** Exact matches first, then prefix matches, then substring matches. */
    fun listApps(filter: String? = null): List<InstalledApp> {
        if (appsCache.isEmpty()) refreshApps()
        val f = filter?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (f.isEmpty()) return appsCache
        return appsCache
            .filter {
                it.label.lowercase(Locale.ROOT).contains(f) ||
                    it.packageName.lowercase(Locale.ROOT).contains(f)
            }
            .sortedWith(
                compareBy<InstalledApp>(
                    { app ->
                        val lbl = app.label.lowercase(Locale.ROOT)
                        when {
                            lbl == f -> 0
                            lbl.startsWith(f) -> 1
                            else -> 2
                        }
                    },
                    { it.label.lowercase(Locale.ROOT) }
                )
            )
    }

    fun isGamePackage(pkg: String): Boolean = try {
        val ai = pm.getApplicationInfo(pkg, 0)
        isGameAppInfo(ai)
    } catch (_: Throwable) {
        false
    }

    private fun isGameAppInfo(ai: ApplicationInfo): Boolean {
        if (ai.category == ApplicationInfo.CATEGORY_GAME) return true
        @Suppress("DEPRECATION")
        return (ai.flags and ApplicationInfo.FLAG_IS_GAME) != 0
    }

    fun isEffectivelyGated(pkg: String, gatedSet: Set<String>, autoGateGames: Boolean): Boolean =
        pkg in gatedSet || (autoGateGames && isGamePackage(pkg))

    fun countGatedInstalled(gatedSet: Set<String>, autoGateGames: Boolean): Int {
        if (appsCache.isEmpty()) refreshApps()
        return appsCache.count { isEffectivelyGated(it.packageName, gatedSet, autoGateGames) }
    }

    fun findAppCompletions(
        prefix: String,
        gatedSet: Set<String> = emptySet(),
        autoGateGames: Boolean = false
    ): List<String> {
        val p = prefix.trim().lowercase(Locale.ROOT)
        if (appsCache.isEmpty()) refreshApps()
        return appsCache
            .filter { !isEffectivelyGated(it.packageName, gatedSet, autoGateGames) }
            .map { it.label }
            .filter { p.isEmpty() || it.lowercase(Locale.ROOT).startsWith(p) }
            .take(10)
    }

    fun formatAppsList(
        filter: String? = null,
        gatedSet: Set<String> = emptySet(),
        autoGateGames: Boolean = false
    ): String {
        val all = listApps(filter)
        val visible = all.filter { !isEffectivelyGated(it.packageName, gatedSet, autoGateGames) }
        val hiddenCount = all.size - visible.size
        val hiddenNote = if (hiddenCount > 0) "  (+$hiddenCount gated apps hidden)" else ""
        if (visible.isEmpty()) {
            return if (filter.isNullOrBlank()) {
                if (hiddenCount > 0) "apps (0 visible)$hiddenNote" else "no apps indexed"
            } else {
                if (hiddenCount > 0) "no visible apps matching '$filter'$hiddenNote" else "no apps matching '$filter'"
            }
        }
        val shown = visible.take(24).joinToString("   ") { it.label.lowercase(Locale.ROOT) }
        val suffix = if (visible.size > 24) "  (+${visible.size - 24} more)" else ""
        val header = if (filter.isNullOrBlank()) {
            "apps (${visible.size}): "
        } else {
            "matches (${visible.size}): "
        }
        return header + shown + suffix + hiddenNote
    }

    companion object {
        // Known Indian UPI apps in default priority order (all ungated essential apps)
        val UPI_APPS: List<Pair<String, String>> = listOf(
            "gpay" to "com.google.android.apps.nbu.paisa.user",
            "phonepe" to "com.phonepe.app",
            "paytm" to "net.one97.paytm",
            "bharatpe" to "com.bharatpe.app",
            "bhim" to "in.org.npci.upiapp"
        )
        private val UPI_ID_REGEX = Regex("^[A-Za-z0-9._-]{2,256}@[A-Za-z]{2,64}$")
        private val UPI_AMOUNT_REGEX = Regex("^\\d+(\\.\\d{1,2})?$")
    }

    private fun isPackageInstalled(pkg: String): Boolean =
        try { pm.getLaunchIntentForPackage(pkg) != null } catch (_: Throwable) { false }

    fun appLabelForPackage(pkg: String): String = try {
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) {
        pkg.substringAfterLast('.')
    }

    fun resolveUpiPackage(aliasOrPkg: String? = null, preferredPkg: String = ""): Pair<String, String>? {
        if (!aliasOrPkg.isNullOrBlank()) {
            val key = aliasOrPkg.trim().lowercase(Locale.ROOT)
            val known = UPI_APPS.firstOrNull { it.first == key }?.second
            if (known != null) {
                return if (isPackageInstalled(known)) known to key else null
            }
            // Fall back to installed app search
            val found = resolveMatches(key).firstOrNull()
            if (found != null) return found.packageName to found.label.lowercase(Locale.ROOT)
            return null
        }
        if (preferredPkg.isNotBlank() && isPackageInstalled(preferredPkg)) {
            val name = UPI_APPS.firstOrNull { it.second == preferredPkg }?.first
                ?: appLabelForPackage(preferredPkg).lowercase(Locale.ROOT)
            return preferredPkg to name
        }
        for ((alias, pkg) in UPI_APPS) {
            if (isPackageInstalled(pkg)) return pkg to alias
        }
        return null
    }

    fun installedUpiApps(): List<Pair<String, String>> =
        UPI_APPS.filter { (_, pkg) -> isPackageInstalled(pkg) }

    fun formatUpiStatus(preferredPkg: String): String {
        val installed = installedUpiApps()
        if (installed.isEmpty()) {
            return "no UPI app installed (gpay, phonepe, paytm, bharatpe, bhim)"
        }
        val names = installed.joinToString(", ") { it.first }
        val defaultName = when {
            preferredPkg.isNotBlank() && isPackageInstalled(preferredPkg) ->
                UPI_APPS.firstOrNull { it.second == preferredPkg }?.first ?: appLabelForPackage(preferredPkg).lowercase(Locale.ROOT)
            else -> "${installed.first().first} (auto)"
        }
        return "UPI apps: $names\n  default: $defaultName  •  set: `pay set <app>`\n  scan: `scan` or `scan <app>`"
    }

    fun launchUpiApp(aliasOrPkg: String? = null, preferredPkg: String = ""): String {
        val resolved = resolveUpiPackage(aliasOrPkg, preferredPkg)
        if (resolved == null) {
            val installed = installedUpiApps().joinToString(", ") { it.first }
            val altHint = if (installed.isNotEmpty()) " (installed: $installed)" else ""
            return if (!aliasOrPkg.isNullOrBlank()) {
                "[err] UPI app not installed: $aliasOrPkg$altHint"
            } else {
                "[err] no UPI app installed (gpay/phonepe/paytm/bharatpe/bhim)"
            }
        }
        val (pkg, label) = resolved
        val launch = pm.getLaunchIntentForPackage(pkg)
            ?: return "[err] cannot launch $label"
        return try {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launch)
            val tip = if (aliasOrPkg.isNullOrBlank() && preferredPkg.isBlank()) {
                val installed = installedUpiApps()
                if (installed.size > 1) {
                    "\n  installed: ${installed.joinToString(", ") { it.first }} — run `pay set <app>`"
                } else ""
            } else ""
            "launching $label...$tip"
        } catch (t: Throwable) {
            "[err] failed to launch $label: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    /**
     * Fires an official Android `upi://pay` chooser intent.
     * NEVER touches UPI PINs, OTPs, CVVs, or bank passwords — user completes auth in their UPI app!
     */
    fun launchUpiPaymentIntent(upiId: String, amount: String? = null, note: String? = null): Pair<Boolean, String> {
        val pa = upiId.trim()
        if (!UPI_ID_REGEX.matches(pa)) {
            return false to "[err] invalid UPI ID (expected name@handle)"
        }
        val builder = Uri.Builder()
            .scheme("upi")
            .authority("pay")
            .appendQueryParameter("pa", pa)
            .appendQueryParameter("cu", "INR")
        if (!amount.isNullOrBlank()) {
            val am = amount.trim()
            val num = am.toDoubleOrNull()
            if (!UPI_AMOUNT_REGEX.matches(am) || num == null || num <= 0.0) {
                return false to "[err] amount must be a positive number (e.g. 250 or 49.50)"
            }
            builder.appendQueryParameter("am", am)
        }
        if (!note.isNullOrBlank()) {
            builder.appendQueryParameter("tn", note.trim().take(60))
        }
        val uri = builder.build()
        return try {
            val viewIntent = Intent(Intent.ACTION_VIEW, uri)
            val chooser = Intent.createChooser(viewIntent, "Pay via UPI").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            val amtPart = if (!amount.isNullOrBlank()) " ₹${amount.trim()}" else ""
            true to "opening UPI chooser$amtPart (enter PIN in your UPI app)..."
        } catch (_: Throwable) {
            false to "[err] no UPI app can handle upi://pay"
        }
    }

    /**
     * Launches a UPI app's official built-in QR scanner shortcut via LauncherApps.getShortcuts()
     * (works directly because Scarlet is the default Home launcher!).
     * Never silently substitutes a different app when the user specifies `<app>`.
     */
    fun launchPaymentScanner(targetAliasOrPkg: String? = null, preferredPkg: String = ""): String {
        val cleanTarget = targetAliasOrPkg?.trim()?.takeIf { it.isNotEmpty() }
        val resolved = resolveUpiPackage(cleanTarget, preferredPkg)
        if (resolved == null) {
            val installed = installedUpiApps().joinToString(", ") { it.first }
            return if (cleanTarget != null) {
                val altHint = if (installed.isNotEmpty()) " (installed: $installed)" else ""
                "[err] UPI app not installed: $cleanTarget$altHint"
            } else if (launchCamera()) {
                "[warn] no UPI app found — opened camera"
            } else {
                "[err] no scanner or camera available"
            }
        }
        val (pkg, label) = resolved
        val unconfiguredHint = if (cleanTarget == null && preferredPkg.isBlank()) {
            val installed = installedUpiApps()
            if (installed.size > 1) {
                "\n  installed: ${installed.joinToString(", ") { it.first }} — run `pay set <app>`"
            } else ""
        } else ""

        // 1. Official LauncherApps shortcut probe (manifest + dynamic QR scanner shortcuts)
        val shortcutLaunched = try {
            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
            if (launcherApps != null) {
                val query = LauncherApps.ShortcutQuery().apply {
                    setPackage(pkg)
                    setQueryFlags(
                        LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                            LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC
                    )
                }
                val shortcuts = launcherApps.getShortcuts(query, Process.myUserHandle()).orEmpty()
                val excluded = listOf("my qr", "my_qr", "myqr", "receive", "show qr", "collect")
                val scannerShortcut = shortcuts
                    .filter { sc ->
                        val hay = listOfNotNull(
                            sc.id,
                            sc.shortLabel?.toString(),
                            sc.longLabel?.toString()
                        ).joinToString(" ").lowercase(Locale.ROOT)
                        val isQrOrScan = hay.contains("scan") || hay.contains("qr")
                        isQrOrScan && excluded.none { hay.contains(it) }
                    }
                    .minByOrNull { sc ->
                        val hay = listOfNotNull(
                            sc.id,
                            sc.shortLabel?.toString(),
                            sc.longLabel?.toString()
                        ).joinToString(" ").lowercase(Locale.ROOT)
                        if (hay.contains("scan")) 0 else 1
                    }
                if (scannerShortcut != null) {
                    launcherApps.startShortcut(scannerShortcut, null, null)
                    true
                } else false
            } else false
        } catch (_: Throwable) {
            false
        }
        if (shortcutLaunched) {
            return "opening $label QR scanner...$unconfiguredHint"
        }

        // 2. Clean fallback to that exact UPI app's home screen with honest diagnostic
        val launch = pm.getLaunchIntentForPackage(pkg)
        if (launch != null) {
            return try {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
                "[warn] opened $label (no direct QR shortcut exposed)$unconfiguredHint"
            } catch (_: Throwable) {
                "[err] failed to open $label"
            }
        }
        return "[err] cannot launch $label"
    }

    fun resolveAppForCommand(query: String): OpenResult {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return OpenResult.Error("usage: open <app>")
        val matches = resolveMatches(q)
        return when {
            matches.isEmpty() -> OpenResult.NotFound(query)
            matches.size == 1 -> OpenResult.Launched(matches[0].packageName)
            else -> OpenResult.Multiple(matches.take(6))
        }
    }

    fun resolveInstalledApp(query: String): Pair<InstalledApp?, List<InstalledApp>> {
        val matches = resolveMatches(query)
        return when {
            matches.isEmpty() -> null to emptyList()
            matches.size == 1 -> matches[0] to emptyList()
            else -> null to matches.take(6)
        }
    }

    /**
     * Launches the real system default Camera app directly (zero Android ResolverActivity chooser
     * when multiple camera apps like `com.android.camera` + `com.vivo.alphacamera` exist!).
     */
    fun launchCamera(): Boolean {
        val stillIntent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        val systemPkgs = runCatching {
            pm.queryIntentActivities(stillIntent, 0)
                .filter { info ->
                    val flags = info.activityInfo?.applicationInfo?.flags ?: 0
                    (flags and ApplicationInfo.FLAG_SYSTEM) != 0
                }
                .mapNotNull { it.activityInfo?.packageName }
                .distinct()
        }.getOrDefault(emptyList())

        val preferredOrder = listOf(
            "com.android.camera",
            "com.google.android.GoogleCamera",
            "com.sec.android.app.camera",
            "com.oneplus.camera",
            "com.oplus.camera",
            "com.vivo.camera"
        )
        val targetPkg = preferredOrder.firstOrNull { it in systemPkgs } ?: systemPkgs.firstOrNull()
        if (targetPkg != null) {
            val targetedStill = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).setPackage(targetPkg)
            val targetedLaunch = pm.getLaunchIntentForPackage(targetPkg)
            val started = if (targetedLaunch != null) {
                tryStart(targetedStill, targetedLaunch)
            } else {
                tryStart(targetedStill)
            }
            if (started) return true
        }
        return tryStart(
            Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
            Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        )
    }

    fun launchDialer(): Boolean = tryStart(Intent(Intent.ACTION_DIAL))

    /** Safe primitive runner for `cmd` recipes: supports tel:, mailto:, sms:, https:, http:, geo:, google.navigation:. */
    fun launchRecipeUri(rawUri: String): Pair<Boolean, String> {
        val uriStr = rawUri.trim()
        val lower = uriStr.lowercase(Locale.ROOT)
        val allowed = listOf("https://", "http://", "tel:", "mailto:", "sms:", "geo:", "google.navigation:")
        if (allowed.none { lower.startsWith(it) }) {
            return false to "[err] blocked URI scheme (allowed: https, http, tel, mailto, sms, geo)"
        }
        val action = when {
            lower.startsWith("tel:") -> Intent.ACTION_DIAL
            lower.startsWith("sms:") || lower.startsWith("mailto:") -> Intent.ACTION_SENDTO
            else -> Intent.ACTION_VIEW
        }
        val ok = tryStart(Intent(action, Uri.parse(uriStr)))
        return if (ok) true to "running: $uriStr" else false to "[err] no app handles $uriStr"
    }

    /** Safe primitive runner for `cmd` share recipes (`ACTION_SEND` text/plain). */
    fun launchRecipeShare(pkg: String, text: String): Pair<Boolean, String> {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            if (pkg.isNotBlank()) setPackage(pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            val chosen = if (pkg.isBlank()) Intent.createChooser(intent, "Share via").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } else intent
            context.startActivity(chosen)
            true to "sharing to ${pkg.ifBlank { "chooser" }}..."
        } catch (_: Throwable) {
            false to "[err] no app accepts share (${pkg.ifBlank { "text/plain" }})"
        }
    }

    /** Safe primitive runner for `cmd` shortcut recipes via LauncherApps. */
    fun launchRecipeShortcut(pkg: String, query: String): Pair<Boolean, String> {
        val q = query.trim().lowercase(Locale.ROOT)
        val launched = try {
            val la = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
            if (la != null) {
                val sq = LauncherApps.ShortcutQuery().apply {
                    setPackage(pkg)
                    setQueryFlags(
                        LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                            LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC
                    )
                }
                val sc = la.getShortcuts(sq, Process.myUserHandle()).orEmpty().firstOrNull { s ->
                    val hay = listOfNotNull(s.id, s.shortLabel?.toString(), s.longLabel?.toString())
                        .joinToString(" ").lowercase(Locale.ROOT)
                    q.isEmpty() || hay.contains(q)
                }
                if (sc != null) {
                    la.startShortcut(sc, null, null)
                    true
                } else false
            } else false
        } catch (_: Throwable) {
            false
        }
        return if (launched) true to "launching shortcut '$query' ($pkg)..."
        else false to "[err] shortcut '$query' not found on $pkg"
    }

    fun launchPackageApp(pkg: String): OpenResult {
        val label = appLabelForPackage(pkg)
        return launchApp(InstalledApp(label, pkg))
    }

    fun openUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        val lower = withScheme.lowercase(Locale.ROOT)
        // Strict scheme allowlist — block file://, content://, javascript:, intent:
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) return false
        return tryStart(Intent(Intent.ACTION_VIEW, Uri.parse(withScheme)))
    }

    fun openWebSearch(engine: String, query: String): Boolean {
        val q = Uri.encode(query.trim())
        val url = when (engine) {
            "g" -> "https://www.google.com/search?q=$q"
            // Direct YouTube search URL skips the addictive Home/Shorts feed!
            "yt" -> "https://m.youtube.com/results?search_query=$q"
            "map" -> "https://www.google.com/maps/search/?api=1&query=$q"
            else -> return openUrl(query)
        }
        return tryStart(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }

    fun copyToClipboard(text: String, label: String = "Scarlet"): Boolean = try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            ?: return false
        cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
        true
    } catch (_: Throwable) {
        false
    }

    fun openSettings(): Boolean = tryStart(Intent(Settings.ACTION_SETTINGS))

    fun openHomeSettings(): Boolean = tryStart(
        Intent(Settings.ACTION_HOME_SETTINGS),
        Intent(Settings.ACTION_SETTINGS)
    )

    fun openImeSettings(): Boolean = tryStart(
        Intent(Settings.ACTION_INPUT_METHOD_SETTINGS),
        Intent(Settings.ACTION_SETTINGS)
    )

    fun openNotificationSettings(): Boolean = tryStart(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
        Intent(Settings.ACTION_SETTINGS)
    )

    fun openBatterySettings(): Boolean = tryStart(
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        Intent(Settings.ACTION_SETTINGS)
    )

    /** Uses API 29+ Settings.Panel bottom sheets for wifi/sound with clean classic fallbacks. */
    fun openSettingsPanel(panel: String): Boolean = when (panel) {
        "wifi" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tryStart(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY), Intent(Settings.ACTION_WIFI_SETTINGS))
        } else {
            tryStart(Intent(Settings.ACTION_WIFI_SETTINGS))
        }
        "bt", "bluetooth" -> tryStart(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        "data" -> tryStart(Intent(Settings.ACTION_DATA_ROAMING_SETTINGS), Intent(Settings.ACTION_WIRELESS_SETTINGS))
        "dnd" -> tryStart(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS), Intent(Settings.ACTION_SOUND_SETTINGS))
        "display" -> tryStart(Intent(Settings.ACTION_DISPLAY_SETTINGS))
        "sound" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tryStart(Intent(Settings.Panel.ACTION_VOLUME), Intent(Settings.ACTION_SOUND_SETTINGS))
        } else {
            tryStart(Intent(Settings.ACTION_SOUND_SETTINGS))
        }
        else -> tryStart(Intent(Settings.ACTION_SETTINGS))
    }

    fun openAppInfo(query: String): OpenResult {
        val matches = resolveMatches(query)
        return when {
            matches.isEmpty() -> OpenResult.NotFound(query)
            matches.size == 1 -> {
                val app = matches[0]
                val ok = tryStart(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${app.packageName}")
                    )
                )
                if (ok) OpenResult.Launched("info: ${app.label.lowercase(Locale.ROOT)}")
                else OpenResult.Error("cannot open info for ${app.label}")
            }
            else -> OpenResult.Multiple(matches.take(6))
        }
    }

    fun uninstallApp(query: String): OpenResult {
        val matches = resolveMatches(query)
        return when {
            matches.isEmpty() -> OpenResult.NotFound(query)
            matches.size == 1 -> {
                val app = matches[0]
                val ok = tryStart(
                    Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}"))
                )
                if (ok) OpenResult.Launched("uninstall dialog: ${app.label.lowercase(Locale.ROOT)}")
                else OpenResult.Error("cannot uninstall ${app.label}")
            }
            else -> OpenResult.Multiple(matches.take(6))
        }
    }

    fun setTorch(on: Boolean): String {
        val cm = cameraManager ?: return "[err] camera service unavailable"
        val id = torchCameraId ?: findTorchCameraId()?.also { torchCameraId = it }
            ?: return "[err] no rear flash hardware found"
        return try {
            cm.setTorchMode(id, on)
            isTorchOn = on
            if (on) "[ok] hardware flash = ON" else "[ok] hardware flash = OFF"
        } catch (t: Throwable) {
            "[err] torch unavailable: ${t.message ?: "busy"}"
        }
    }

    fun toggleTorch(): String = setTorch(!isTorchOn)

    private fun resolveMatches(query: String): List<InstalledApp> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return emptyList()
        if (appsCache.isEmpty()) refreshApps()
        val exact = appsCache.firstOrNull { it.label.lowercase(Locale.ROOT) == q }
        if (exact != null) return listOf(exact)
        val first = listApps(q)
        if (first.isNotEmpty()) return first
        refreshApps()
        return listApps(q)
    }

    fun openApp(query: String): OpenResult {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return OpenResult.Error("usage: open <app>")
        if (q == "camera" || q == "cam") {
            return if (launchCamera()) OpenResult.Launched("camera")
            else OpenResult.Error("camera unavailable")
        }
        if (q == "dialer" || q == "phone") {
            return if (launchDialer()) OpenResult.Launched("dialer")
            else OpenResult.Error("dialer unavailable")
        }
        val matches = resolveMatches(q)
        return when {
            matches.isEmpty() -> OpenResult.NotFound(query)
            matches.size == 1 -> launchApp(matches[0])
            else -> OpenResult.Multiple(matches.take(6))
        }
    }

    fun launchApp(app: InstalledApp): OpenResult {
        val launch = pm.getLaunchIntentForPackage(app.packageName)
            ?: return OpenResult.Error("cannot launch ${app.label}")
        return try {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launch)
            OpenResult.Launched(app.label.lowercase(Locale.ROOT))
        } catch (t: Throwable) {
            OpenResult.Error("failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun tryStart(vararg intents: Intent): Boolean {
        for (i in intents) {
            try {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (i.resolveActivity(pm) != null) {
                    context.startActivity(i)
                    return true
                }
            } catch (_: Throwable) {
                // try next candidate
            }
        }
        // Final attempt without resolveActivity in case of strict visibility filter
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

    private var lastRxBytes: Long = -1L
    private var lastTxBytes: Long = -1L
    private var lastNetSampleMs: Long = 0L

    fun resetNetSpeedBaseline() {
        lastRxBytes = -1L
        lastTxBytes = -1L
        lastNetSampleMs = 0L
    }

    /** Returns (rxBytesPerSec, txBytesPerSec) since previous sample; (0,0) on first tick or unsupported. */
    fun sampleNetSpeed(): Pair<Long, Long> {
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        val now = SystemClock.elapsedRealtime()
        if (rx == TrafficStats.UNSUPPORTED.toLong() || tx == TrafficStats.UNSUPPORTED.toLong()) {
            return 0L to 0L
        }
        if (lastNetSampleMs == 0L || lastRxBytes < 0L || lastTxBytes < 0L || now <= lastNetSampleMs) {
            lastRxBytes = rx
            lastTxBytes = tx
            lastNetSampleMs = now
            return 0L to 0L
        }
        val dtMs = (now - lastNetSampleMs).coerceAtLeast(100L)
        val rxRate = ((rx - lastRxBytes).coerceAtLeast(0L) * 1000L) / dtMs
        val txRate = ((tx - lastTxBytes).coerceAtLeast(0L) * 1000L) / dtMs
        lastRxBytes = rx
        lastTxBytes = tx
        lastNetSampleMs = now
        return rxRate to txRate
    }

    fun formatCompactSpeed(rxBps: Long, txBps: Long): String {
        val peak = maxOf(rxBps, txBps)
        if (peak < 512L) return ""
        val isDown = rxBps >= txBps
        val arrow = if (isDown) "↓" else "↑"
        val bps = if (isDown) rxBps else txBps
        return when {
            bps >= 1024L * 1024L -> String.format(Locale.US, "%s%.1fM/s", arrow, bps / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%s%dK/s", arrow, (bps / 1024L).coerceAtLeast(1L))
        }
    }

    fun isCharging(): Boolean = try {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    } catch (_: Throwable) {
        false
    }

    /** Zero-permission check for wired/USB headset (`HP`) or Bluetooth audio (`BT`). */
    fun audioOutputBadge(): String = try {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return ""
        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        var hasBt = false
        var hasWired = false
        for (d in outputs) {
            when (d.type) {
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_USB_HEADSET -> hasWired = true
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> hasBt = true
                else -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        (d.type == AudioDeviceInfo.TYPE_BLE_HEADSET || d.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
                    ) hasBt = true
                }
            }
        }
        when {
            hasBt -> "BT"
            hasWired -> "HP"
            else -> ""
        }
    } catch (_: Throwable) {
        ""
    }

    fun ringerBadge(): String = try {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return ""
        when (am.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "SIL"
            AudioManager.RINGER_MODE_VIBRATE -> "VIB"
            else -> ""
        }
    } catch (_: Throwable) {
        ""
    }

    fun batteryPercent(): Int = try {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.coerceIn(0, 100) ?: 0
    } catch (_: Throwable) {
        0
    }

    fun networkLabel(): String = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val net = cm?.activeNetwork ?: return "OFF"
        val caps = cm.getNetworkCapabilities(net) ?: return "OFF"
        when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> cellularGenerationLabel()
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETH"
            else -> "NET"
        }
    } catch (_: Throwable) {
        "OFF"
    }

    private fun cellularGenerationLabel(): String = try {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return "CELL"
        @Suppress("DEPRECATION", "MissingPermission")
        when (tm.dataNetworkType) {
            TelephonyManager.NETWORK_TYPE_NR -> "5G"
            TelephonyManager.NETWORK_TYPE_LTE -> "4G"
            TelephonyManager.NETWORK_TYPE_HSDPA,
            TelephonyManager.NETWORK_TYPE_HSUPA,
            TelephonyManager.NETWORK_TYPE_HSPA,
            TelephonyManager.NETWORK_TYPE_HSPAP,
            TelephonyManager.NETWORK_TYPE_UMTS,
            TelephonyManager.NETWORK_TYPE_EVDO_0,
            TelephonyManager.NETWORK_TYPE_EVDO_A,
            TelephonyManager.NETWORK_TYPE_EVDO_B -> "3G"
            TelephonyManager.NETWORK_TYPE_EDGE,
            TelephonyManager.NETWORK_TYPE_GPRS -> "2G"
            else -> "CELL"
        }
    } catch (_: Throwable) {
        "CELL"
    }

    fun freeRamGb(): String = try {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        if (am == null) {
            "?G"
        } else {
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            String.format(Locale.US, "%.1fG", mi.availMem / (1024.0 * 1024.0 * 1024.0))
        }
    } catch (_: Throwable) {
        "?G"
    }

    fun uptimeLabel(): String {
        val totalMin = SystemClock.elapsedRealtime() / 60_000L
        val h = totalMin / 60L
        val m = totalMin % 60L
        return "${h}h ${m}m"
    }

    fun appCertSha256(): String = try {
        val pkg = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val cert = pkg.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray() ?: return "none"
        MessageDigest.getInstance("SHA-256").digest(cert)
            .joinToString("") { String.format(Locale.US, "%02X", it) }
    } catch (_: Throwable) {
        "unavailable"
    }

    fun sysInfoLines(prefs: ScarletPrefs): String {
        val torch = if (isTorchOn) "ON" else "OFF"
        return buildString {
            appendLine("  os     android ${Build.VERSION.RELEASE}  /  core  ${ScarletNative.coreVersion}")
            appendLine("  apps   ${appsCache.size} indexed  /  ram  ${freeRamGb()} free")
            appendLine("  up     ${uptimeLabel()}  /  bat  ${batteryPercent()}% (${networkLabel()})")
            append("  lock   ${prefs.challengeLength} chars (${prefs.relockPolicy})  /  torch  $torch")
        }
    }
}
