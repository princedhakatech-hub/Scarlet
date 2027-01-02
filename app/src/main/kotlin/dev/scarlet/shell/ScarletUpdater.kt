package dev.scarlet.shell

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

/**
 * Zero-dependency, fail-closed GitHub Releases in-app updater for Scarlet.
 *
 * Plan 2 hardening:
 * - ETag / If-None-Match caching + `--fresh` bypass + corrupt-cache auto-clear
 * - Strict `APK File SHA-256` extraction (never accidentally grabs Signing Cert SHA-256)
 * - HTTPS host allowlist on redirects (`github.com`, `api.github.com`, `*.githubusercontent.com`)
 * - Free-space check + 50 MB hard APK cap
 * - Cooperative `isCancelled` callback for clean Activity destruction
 * - Smooth throttled progress updates (every 5% or >=200ms) for single-line progress bar
 * - Signing cert verification supporting rotated cert history on API 28+
 * - Safe age/version-aware `cleanupUpdateCache()` (never wipes active installer APK mid-install)
 * - Records `lastAttemptedUpdateCode` before launching PackageInstaller
 */
object ScarletUpdater {

    const val RELEASES_API_URL = "https://api.github.com/repos/princedhakatech-hub/Scarlet/releases/latest"
    const val RELEASES_BASE_URL = "https://github.com/princedhakatech-hub/Scarlet/releases/"
    const val RELEASES_TAG_BASE_URL = "https://github.com/princedhakatech-hub/Scarlet/releases/tag/"
    private const val MAX_REDIRECTS = 6
    private const val MAX_APK_BYTES = 50L * 1024L * 1024L // 50 MB hard safety cap
    private const val MIN_FREE_BYTES = 10L * 1024L * 1024L
    private const val CACHE_MAX_AGE_MS = 15L * 60_000L
    private const val PROGRESS_MIN_INTERVAL_MS = 200L

    private val SHA256_REGEX = Regex("\\b[A-Fa-f0-9]{64}\\b")
    private val MD_LINK_REGEX = Regex("\\[([^\\]]+)]\\([^)]+\\)")

    @Volatile var statusListener: ((String) -> Unit)? = null

    fun notifyInstallStatus(msg: String) {
        statusListener?.invoke(msg)
    }

    data class ReleaseInfo(
        val tagName: String,
        val apkName: String,
        val apkUrl: String,
        val apkSizeBytes: Long,
        val sha256: String,
        val bullets: List<String>,
        val htmlUrl: String = ""
    ) {
        val displayVersion: String get() = normalizeTag(tagName)
        val formattedSize: String get() = formatSizeMb(apkSizeBytes)
    }

    sealed class Result {
        data object UpToDate : Result()
        data class UpdateAvailable(
            val version: String,
            val sizeLabel: String = "",
            val htmlUrl: String = ""
        ) : Result()
        data object Cancelled : Result()
        data class InstalledLaunched(val version: String) : Result()
        data class NeedsInstallPermission(val version: String) : Result()
        data class Failed(val reason: String) : Result()
    }

    /**
     * Deletes stale cached APKs only when older than 15 minutes OR already installed
     * (prevents wiping `scarlet-update.apk` out from under an active PackageInstaller).
     */
    fun cleanupUpdateCache(context: Context, prefs: ScarletPrefs) {
        runCatching {
            val dir = File(context.cacheDir, ScarletApkProvider.UPDATE_DIR_NAME)
            if (!dir.exists()) return@runCatching
            val currentCode = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
            }.getOrDefault(0L)
            val alreadyInstalled = prefs.lastAttemptedUpdateCode > 0L &&
                currentCode >= prefs.lastAttemptedUpdateCode
            val now = System.currentTimeMillis()
            dir.listFiles()?.forEach { f ->
                val isStale = (now - f.lastModified()) > CACHE_MAX_AGE_MS
                if (alreadyInstalled || isStale) {
                    f.delete()
                }
            }
            if (alreadyInstalled) {
                prefs.lastAttemptedUpdateCode = 0L
            }
        }
    }

    fun isAllowedHost(host: String): Boolean {
        val h = host.lowercase(Locale.ROOT)
        return h == "github.com" ||
            h == "api.github.com" ||
            h.endsWith(".githubusercontent.com")
    }

    fun normalizeTag(raw: String): String {
        val cleaned = raw.trim().trimEnd('/').removePrefix("v").removePrefix("V")
        return if (cleaned.isBlank()) "v0.0.0" else "v$cleaned"
    }

    /**
     * Fail-closed GitHub release URL validator: only permits official Scarlet
     * releases URLs (`https://github.com/princedhakatech-hub/Scarlet/releases/...`).
     */
    fun validateReleaseUrl(rawUrl: String?, fallbackTag: String? = null): String? {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isNotEmpty() &&
            trimmed.startsWith(RELEASES_BASE_URL, ignoreCase = false) &&
            !trimmed.any { it.isWhitespace() || it == '@' || it == '\\' }
        ) {
            return trimmed
        }
        val tag = fallbackTag?.trim().orEmpty()
        if (tag.isNotEmpty()) {
            val safeTag = normalizeTag(tag).filter { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' }
            if (safeTag.length >= 2) {
                return "$RELEASES_TAG_BASE_URL$safeTag"
            }
        }
        return null
    }

    /** Returns cached `(tag, bullets, validatedHtmlUrl)` when available offline. */
    fun cachedReleaseSummary(prefs: ScarletPrefs): Triple<String, List<String>, String>? {
        val raw = prefs.cachedUpdateJson
        if (raw.isBlank()) return null
        return runCatching {
            val obj = JSONObject(raw)
            val tag = obj.optString("tag_name", "").trim()
            if (tag.isBlank()) return@runCatching null
            val body = obj.optString("body", "")
            val url = validateReleaseUrl(obj.optString("html_url", ""), tag) ?: return@runCatching null
            Triple(normalizeTag(tag), parseBullets(body, maxItems = 8), url)
        }.getOrNull()
    }

    fun formatSizeMb(bytes: Long): String {
        if (bytes <= 0L) return ""
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    /** Strictly extracts `APK File SHA-256` (never accidentally grabs `Signing Cert SHA-256`). */
    fun extractSha256(body: String): String {
        val apkLine = body.lineSequence().firstOrNull { line ->
            line.contains("APK", ignoreCase = true) &&
                line.contains("SHA-256", ignoreCase = true) &&
                !line.contains("Cert", ignoreCase = true)
        } ?: body.lineSequence().firstOrNull { line ->
            line.contains("APK", ignoreCase = true) &&
                line.contains("SHA", ignoreCase = true) &&
                !line.contains("Cert", ignoreCase = true)
        }
        return apkLine?.let { SHA256_REGEX.find(it)?.value?.uppercase(Locale.US) } ?: ""
    }

    fun parseBullets(body: String, maxItems: Int = 4): List<String> {
        val out = mutableListOf<String>()
        for (rawLine in body.lineSequence()) {
            val t = rawLine.trim()
            if (t.isBlank()) continue
            if (t.startsWith("### Checksum", ignoreCase = true) ||
                t.startsWith("## Checksum", ignoreCase = true) ||
                t == "---"
            ) break
            if (t.startsWith("#")) continue
            if (t.startsWith("**APK", ignoreCase = true) || t.startsWith("**Signing", ignoreCase = true)) continue
            val cleaned = t
                .removePrefix("-")
                .removePrefix("*")
                .removePrefix("•")
                .trim()
                .replace(MD_LINK_REGEX, "$1")
                .replace("**", "")
                .replace("__", "")
                .replace("`", "")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (cleaned.length >= 4) {
                out.add(cleaned)
                if (out.size >= maxItems) break
            }
        }
        return out
    }

    private fun parseSemver(raw: String): List<Int> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore('-')
        return cleaned.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
    }

    fun isRemoteNewer(remoteTag: String, localVersionName: String): Boolean {
        val r = parseSemver(remoteTag)
        val l = parseSemver(localVersionName)
        val maxLen = maxOf(r.size, l.size)
        for (i in 0 until maxLen) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv > lv
        }
        return false
    }

    private fun parseReleaseJson(jsonText: String): ReleaseInfo? {
        val obj = JSONObject(jsonText)
        val tagName = obj.optString("tag_name", "").trim()
        val body = obj.optString("body", "")
        val assets = obj.optJSONArray("assets") ?: return null
        var apkUrl = ""
        var apkName = ""
        var apkSize = 0L
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name", "")
            if (name.endsWith(".apk", ignoreCase = true)) {
                apkUrl = a.optString("browser_download_url", "")
                apkName = name
                apkSize = a.optLong("size", 0L).coerceAtLeast(0L)
                break
            }
        }
        if (tagName.isBlank() || apkUrl.isBlank() || !apkUrl.startsWith("https://")) {
            return null
        }
        val host = runCatching { URL(apkUrl).host }.getOrDefault("")
        if (!isAllowedHost(host)) return null

        val rawHtmlUrl = obj.optString("html_url", "").trim()
        return ReleaseInfo(
            tagName = tagName,
            apkName = apkName,
            apkUrl = apkUrl,
            apkSizeBytes = apkSize,
            sha256 = extractSha256(body),
            bullets = parseBullets(body),
            htmlUrl = validateReleaseUrl(rawHtmlUrl, tagName).orEmpty()
        )
    }

    fun checkAndUpdate(
        context: Context,
        prefs: ScarletPrefs,
        checkOnly: Boolean = false,
        bypassCache: Boolean = false,
        promptMode: Boolean = false,
        isCancelled: () -> Boolean = { false },
        onBeforeInstall: () -> Unit = {},
        onLog: (String) -> Unit
    ): Result {
        val pm = context.packageManager
        val pkgInfo = try {
            pm.getPackageInfo(context.packageName, 0)
        } catch (_: Throwable) {
            return Result.Failed("cannot read local package info")
        }
        val localVersionName = pkgInfo.versionName ?: "0.0.42"
        val localVersionCode = pkgInfo.longVersionCode

        if (isCancelled()) return Result.Cancelled

        val jsonText = try {
            fetchLatestReleaseJson(prefs, localVersionName, bypassCache)
        } catch (t: Throwable) {
            return Result.Failed("network: ${t.message ?: t.javaClass.simpleName}")
        }

        if (isCancelled()) return Result.Cancelled

        val info = try {
            parseReleaseJson(jsonText)
        } catch (_: Throwable) {
            // Auto-clear corrupt cached JSON/ETag so next attempt recovers cleanly!
            prefs.clearUpdateCachePrefs()
            return Result.Failed("invalid release metadata (cache cleared — retry)")
        } ?: run {
            prefs.clearUpdateCachePrefs()
            return Result.Failed("no trusted signed .apk asset found in latest release")
        }

        if (!isRemoteNewer(info.tagName, localVersionName)) {
            onLog("[ok] already on latest (v$localVersionName)")
            return Result.UpToDate
        }

        val sizePart = info.formattedSize.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""
        onLog("found ${info.displayVersion}$sizePart — current v$localVersionName")
        info.bullets.forEach { b -> onLog("  • $b") }

        if (info.sha256.length != 64) {
            return Result.Failed("release missing valid 64-hex APK File SHA-256 (aborted)")
        }

        prefs.updateSha256 = info.sha256
        prefs.lastUpdateTag = info.displayVersion

        if (checkOnly) {
            if (!promptMode) onLog("run `update` to download & install")
            return Result.UpdateAvailable(info.displayVersion, info.formattedSize, info.htmlUrl)
        }

        if (info.apkSizeBytes > MAX_APK_BYTES) {
            return Result.Failed("APK exceeds 50 MB safety cap (${info.formattedSize})")
        }

        val requiredSpace = maxOf(info.apkSizeBytes * 2L, MIN_FREE_BYTES)
        if (context.cacheDir.usableSpace < requiredSpace) {
            return Result.Failed("low storage — free up at least ${formatSizeMb(requiredSpace)}")
        }

        // Stream APK into cacheDir/updates/scarlet-update.apk
        val updatesDir = File(context.cacheDir, ScarletApkProvider.UPDATE_DIR_NAME)
        if (!updatesDir.exists() && !updatesDir.mkdirs()) {
            return Result.Failed("cannot create update cache directory")
        }
        val apkFile = File(updatesDir, ScarletApkProvider.UPDATE_FILE_NAME)
        if (apkFile.exists()) apkFile.delete()

        val downloadErr = downloadWithProgress(
            startUrl = info.apkUrl,
            expectedBytes = info.apkSizeBytes,
            dest = apkFile,
            userAgent = "Scarlet/$localVersionName",
            isCancelled = isCancelled,
            onLog = onLog
        )
        if (downloadErr == "__CANCELLED__") {
            apkFile.delete()
            return Result.Cancelled
        }
        if (downloadErr != null) {
            apkFile.delete()
            return Result.Failed(downloadErr)
        }

        // Fail-closed Gate 1: SHA-256 checksum
        val actualSha = try {
            computeFileSha256(apkFile)
        } catch (t: Throwable) {
            apkFile.delete()
            return Result.Failed("sha-256 read error: ${t.message}")
        }
        if (!actualSha.equals(info.sha256, ignoreCase = true)) {
            apkFile.delete()
            return Result.Failed("sha-256 mismatch (deleted corrupted APK)")
        }

        // Fail-closed Gate 2: Package name, non-downgrade versionCode, exact/rotated signing cert match
        val (verifyErr, archiveCode) = verifyArchiveMatchesInstalled(context, apkFile, localVersionCode)
        if (verifyErr != null) {
            apkFile.delete()
            return Result.Failed(verifyErr)
        }

        onLog("[3/4] verifying sha-256... OK  ·  cert... OK")

        // One-time "Install unknown apps" permission check
        if (!pm.canRequestPackageInstalls()) {
            onLog("allow 'Install unknown apps' once, then run: update")
            runCatching {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(permIntent)
            }
            return Result.NeedsInstallPermission(info.displayVersion)
        }

        if (isCancelled()) {
            apkFile.delete()
            return Result.Cancelled
        }

        // Record attempted versionCode so startup cleanup won't wipe APK mid-install
        prefs.lastAttemptedUpdateCode = archiveCode
        runCatching { onBeforeInstall() }

        return launchPackageInstaller(context, prefs, apkFile, info.displayVersion, onLog)
    }

    /**
     * Re-verifies and launches a cached verified update APK (used when auto-resuming
     * right after the user grants 'Install unknown apps' permission).
     */
    fun launchCachedApkIfVerified(
        context: Context,
        prefs: ScarletPrefs,
        onLog: (String) -> Unit = {}
    ): Result? {
        val pm = context.packageManager
        if (!pm.canRequestPackageInstalls()) return null
        val apkFile = File(File(context.cacheDir, ScarletApkProvider.UPDATE_DIR_NAME), ScarletApkProvider.UPDATE_FILE_NAME)
        if (!apkFile.exists() || apkFile.length() <= 0L) return null
        val expectedSha = prefs.updateSha256
        if (expectedSha.length != 64) return null
        val actualSha = runCatching { computeFileSha256(apkFile) }.getOrNull() ?: return null
        if (!actualSha.equals(expectedSha, ignoreCase = true)) {
            apkFile.delete()
            return null
        }
        val localCode = runCatching {
            pm.getPackageInfo(context.packageName, 0).longVersionCode
        }.getOrDefault(0L)
        val (verifyErr, archiveCode) = verifyArchiveMatchesInstalled(context, apkFile, localCode)
        if (verifyErr != null) {
            apkFile.delete()
            return Result.Failed(verifyErr)
        }
        val version = prefs.lastUpdateTag.ifBlank { "latest" }
        prefs.lastAttemptedUpdateCode = archiveCode
        return launchPackageInstaller(context, prefs, apkFile, version, onLog)
    }

    private fun formatProgressBar(label: String, pct: Int): String {
        val clamped = pct.coerceIn(0, 100)
        val filled = (clamped / 10).coerceIn(0, 10)
        return "$label [" + "#".repeat(filled) + "-".repeat(10 - filled) + "] $clamped%"
    }

    /**
     * Android 12+ PackageInstaller.Session self-update with USER_ACTION_NOT_REQUIRED,
     * API 34+ update ownership, and live 0%->100% progress. Falls back automatically
     * to ACTION_VIEW + ScarletApkProvider if session creation or commit fails.
     */
    private fun installViaSession(
        context: Context,
        apkFile: File,
        onLog: (String) -> Unit
    ): Boolean {
        val installer = context.packageManager.packageInstaller
        val totalBytes = apkFile.length()
        if (totalBytes <= 0L) return false

        var sessionId = -1
        var session: PackageInstaller.Session? = null
        val mainHandler = Handler(Looper.getMainLooper())
        var callback: PackageInstaller.SessionCallback? = null

        return try {
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(totalBytes)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    setRequestUpdateOwnership(true)
                }
            }
            sessionId = installer.createSession(params)
            val activeSessionId = sessionId

            val cb = object : PackageInstaller.SessionCallback() {
                override fun onCreated(id: Int) = Unit
                override fun onBadgingChanged(id: Int) = Unit
                override fun onActiveChanged(id: Int, active: Boolean) = Unit
                override fun onProgressChanged(id: Int, progress: Float) {
                    if (id == activeSessionId) {
                        val pct = (progress * 100f).toInt().coerceIn(0, 100)
                        onLog(formatProgressBar("[4/4] updating", pct))
                    }
                }
                override fun onFinished(id: Int, success: Boolean) {
                    if (id == activeSessionId) {
                        runCatching { installer.unregisterSessionCallback(this) }
                    }
                }
            }
            callback = cb
            installer.registerSessionCallback(cb, mainHandler)

            session = installer.openSession(sessionId)
            val buf = ByteArray(32 * 1024)
            var written = 0L
            var lastPct = -5
            var lastEmitMs = 0L
            onLog(formatProgressBar("[4/4] updating", 0))
            session.openWrite("scarlet_update.apk", 0L, totalBytes).use { out ->
                FileInputStream(apkFile).use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        written += n
                        val pct = ((written * 100L) / totalBytes).toInt().coerceIn(0, 100)
                        val nowMs = SystemClock.elapsedRealtime()
                        if (pct == 100 || (pct - lastPct >= 5 && nowMs - lastEmitMs >= PROGRESS_MIN_INTERVAL_MS)) {
                            lastPct = pct
                            lastEmitMs = nowMs
                            onLog(formatProgressBar("[4/4] updating", pct))
                        }
                    }
                }
                session.fsync(out)
            }

            val statusIntent = Intent(context, ScarletInstallReceiver::class.java).apply {
                action = ScarletInstallReceiver.ACTION_INSTALL_STATUS
            }
            val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pendingIntent = PendingIntent.getBroadcast(context, sessionId, statusIntent, piFlags)
            session.commit(pendingIntent.intentSender)
            session.close()
            session = null
            true
        } catch (_: Throwable) {
            runCatching { session?.abandon() }
            runCatching { session?.close() }
            if (sessionId >= 0) runCatching { installer.abandonSession(sessionId) }
            callback?.let { runCatching { installer.unregisterSessionCallback(it) } }
            false
        }
    }

    private fun launchPackageInstaller(
        context: Context,
        prefs: ScarletPrefs,
        apkFile: File,
        version: String,
        onLog: (String) -> Unit
    ): Result {
        // Primary path: Android 12+ PackageInstaller.Session (live progress + USER_ACTION_NOT_REQUIRED)
        if (installViaSession(context, apkFile, onLog)) {
            return Result.InstalledLaunched(version)
        }

        // Automatic fallback: ACTION_VIEW / ACTION_INSTALL_PACKAGE via ScarletApkProvider
        return try {
            val contentUri = Uri.parse(
                "content://${context.packageName}.apkprovider/${ScarletApkProvider.UPDATE_FILE_NAME}"
            )
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, ScarletApkProvider.APK_MIME)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(viewIntent)
            } catch (_: Throwable) {
                @Suppress("DEPRECATION")
                val fallbackIntent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                    data = contentUri
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallbackIntent)
            }
            Result.InstalledLaunched(version)
        } catch (t: Throwable) {
            prefs.lastAttemptedUpdateCode = 0L
            apkFile.delete()
            Result.Failed("installer launch failed: ${t.message}")
        }
    }

    private fun fetchLatestReleaseJson(
        prefs: ScarletPrefs,
        versionName: String,
        bypassCache: Boolean
    ): String {
        val now = System.currentTimeMillis()
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(RELEASES_API_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 8_000
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Scarlet/$versionName")
                if (!bypassCache) {
                    val etag = prefs.updateETag
                    if (etag.isNotBlank() && prefs.cachedUpdateJson.isNotBlank()) {
                        setRequestProperty("If-None-Match", etag)
                    }
                }
            }
            val code = conn.responseCode
            return when (code) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> {
                    prefs.lastUpdateCheckMs = now
                    val cached = prefs.cachedUpdateJson
                    if (cached.isBlank()) {
                        prefs.updateETag = ""
                        throw IllegalStateException("empty cache on 304 — retry update")
                    }
                    cached
                }
                in 200..299 -> {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    prefs.updateETag = conn.getHeaderField("ETag") ?: ""
                    prefs.cachedUpdateJson = body
                    prefs.lastUpdateCheckMs = now
                    body
                }
                403 -> {
                    val resetEpochSec = conn.getHeaderField("X-RateLimit-Reset")?.toLongOrNull()
                    if (resetEpochSec != null) {
                        val waitMin = (((resetEpochSec * 1000L) - now) / 60_000L).coerceAtLeast(1L)
                        throw IllegalStateException("github rate limit (HTTP 403) — retry in ~${waitMin}m")
                    }
                    throw IllegalStateException("github rate limit (HTTP 403) — try again shortly")
                }
                404 -> throw IllegalStateException("no published release yet (HTTP 404)")
                else -> throw IllegalStateException("HTTP $code")
            }
        } finally {
            conn?.disconnect()
        }
    }

    private fun downloadWithProgress(
        startUrl: String,
        expectedBytes: Long,
        dest: File,
        userAgent: String,
        isCancelled: () -> Boolean,
        onLog: (String) -> Unit
    ): String? {
        var currentUrl = startUrl
        var conn: HttpURLConnection? = null
        try {
            for (hop in 0..MAX_REDIRECTS) {
                if (isCancelled()) return "__CANCELLED__"
                if (!currentUrl.startsWith("https://")) {
                    return "refusing non-HTTPS redirect"
                }
                val host = runCatching { URL(currentUrl).host }.getOrDefault("")
                if (!isAllowedHost(host)) {
                    return "refusing redirect to untrusted host ($host)"
                }
                conn?.disconnect()
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 20_000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", userAgent)
                }
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val location = conn.getHeaderField("Location")
                        ?: return "redirect missing Location header"
                    currentUrl = location
                    continue
                }
                if (code !in 200..299) {
                    return "download failed (HTTP $code)"
                }

                val total = conn.contentLengthLong.takeIf { it > 0L } ?: expectedBytes
                if (total > MAX_APK_BYTES) {
                    return "APK exceeds 50 MB safety cap"
                }

                val buf = ByteArray(16 * 1024)
                var downloaded = 0L
                var lastPct = -5
                var lastEmitMs = 0L

                onLog("[2/4] downloading [----------] 0%")
                conn.inputStream.use { input ->
                    FileOutputStream(dest).use { output ->
                        while (true) {
                            if (isCancelled()) return "__CANCELLED__"
                            val n = input.read(buf)
                            if (n <= 0) break
                            downloaded += n
                            if (downloaded > MAX_APK_BYTES) {
                                return "APK stream exceeded 50 MB safety cap"
                            }
                            output.write(buf, 0, n)
                            if (total > 0L) {
                                val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                                val nowMs = SystemClock.elapsedRealtime()
                                if (pct == 100 || (pct - lastPct >= 5 && nowMs - lastEmitMs >= PROGRESS_MIN_INTERVAL_MS)) {
                                    lastPct = pct
                                    lastEmitMs = nowMs
                                    val filled = (pct / 10).coerceIn(0, 10)
                                    val bar = "#".repeat(filled) + "-".repeat(10 - filled)
                                    onLog("[2/4] downloading [$bar] $pct%")
                                }
                            }
                        }
                        output.flush()
                    }
                }
                if (downloaded <= 0L) return "downloaded file is empty"
                if (total > 0L && downloaded != total) {
                    return "incomplete download ($downloaded / $total bytes)"
                }
                return null
            }
            return "too many redirects"
        } catch (t: Throwable) {
            return "download error: ${t.message ?: t.javaClass.simpleName}"
        } finally {
            conn?.disconnect()
        }
    }

    private fun computeFileSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(16 * 1024)
        FileInputStream(file).use { fis ->
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { String.format(Locale.US, "%02X", it) }
    }

    private fun verifyArchiveMatchesInstalled(
        context: Context,
        apkFile: File,
        installedVersionCode: Long
    ): Pair<String?, Long> {
        val pm = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val archive = pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            ?: return ("invalid APK archive" to 0L)
        if (archive.packageName != context.packageName) {
            return ("package mismatch (${archive.packageName})" to 0L)
        }
        val archiveCode = archive.longVersionCode
        if (archiveCode < installedVersionCode) {
            return ("refusing downgrade ($archiveCode < $installedVersionCode)" to 0L)
        }

        val installed = pm.getPackageInfo(context.packageName, flags)
        val installedInfo = installed.signingInfo
        val archiveInfo = archive.signingInfo
        if (installedInfo == null || archiveInfo == null) {
            return ("missing signing certificate info" to 0L)
        }

        val installedSigners = buildSet {
            installedInfo.apkContentsSigners?.forEach { add(sha256Hex(it.toByteArray())) }
            if (!installedInfo.hasMultipleSigners()) {
                installedInfo.signingCertificateHistory?.forEach { add(sha256Hex(it.toByteArray())) }
            }
        }
        val archiveSigners = buildSet {
            archiveInfo.apkContentsSigners?.forEach { add(sha256Hex(it.toByteArray())) }
            if (!archiveInfo.hasMultipleSigners()) {
                archiveInfo.signingCertificateHistory?.forEach { add(sha256Hex(it.toByteArray())) }
            }
        }
        if (installedSigners.isEmpty() || archiveSigners.isEmpty()) {
            return ("missing signing certificate bytes" to 0L)
        }
        if (installedSigners.intersect(archiveSigners).isEmpty()) {
            return ("signing cert mismatch — refusing untrusted APK" to 0L)
        }
        return (null to archiveCode)
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { String.format(Locale.US, "%02X", it) }
}
