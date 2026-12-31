package dev.scarlet.shell

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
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
 * - ETag / If-None-Match caching to avoid GitHub unauthenticated rate limits
 * - Live HTTPS streaming download with terminal progress bar ([######----] 60%)
 * - Fail-closed verification: 64-hex APK SHA-256 + packageName + non-downgrade versionCode
 *   + exact signing cert SHA-256 match against the installed Scarlet app
 * - Direct Android PackageInstaller handoff via ScarletApkProvider (zero Chrome!)
 */
object ScarletUpdater {

    const val RELEASES_API_URL = "https://api.github.com/repos/princedhakatech-hub/Scarlet/releases/latest"
    private const val MAX_REDIRECTS = 6
    private val SHA256_REGEX = Regex("\\b[A-Fa-f0-9]{64}\\b")
    private val MD_LINK_REGEX = Regex("\\[([^\\]]+)]\\([^)]+\\)")

    data class ReleaseInfo(
        val tagName: String,
        val apkName: String,
        val apkUrl: String,
        val apkSizeBytes: Long,
        val sha256: String,
        val bullets: List<String>
    ) {
        val displayVersion: String get() = normalizeTag(tagName)
        val formattedSize: String get() = formatSizeMb(apkSizeBytes)
    }

    sealed class Result {
        data object UpToDate : Result()
        data class InstalledLaunched(val version: String) : Result()
        data class NeedsInstallPermission(val version: String) : Result()
        data class Failed(val reason: String) : Result()
    }

    fun cleanupUpdateCache(context: Context) {
        runCatching {
            val dir = File(context.cacheDir, ScarletApkProvider.UPDATE_DIR_NAME)
            if (dir.exists()) {
                dir.listFiles()?.forEach { it.delete() }
            }
        }
    }

    fun normalizeTag(raw: String): String {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
        return if (cleaned.isBlank()) "v0.0.0" else "v$cleaned"
    }

    fun formatSizeMb(bytes: Long): String {
        if (bytes <= 0L) return ""
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    fun extractSha256(body: String): String {
        val line = body.lineSequence().firstOrNull {
            it.contains("APK", ignoreCase = true) && it.contains("SHA", ignoreCase = true)
        } ?: body.lineSequence().firstOrNull { it.contains("SHA-256", ignoreCase = true) }
        return line?.let { SHA256_REGEX.find(it)?.value?.uppercase(Locale.US) } ?: ""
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
        return ReleaseInfo(
            tagName = tagName,
            apkName = apkName,
            apkUrl = apkUrl,
            apkSizeBytes = apkSize,
            sha256 = extractSha256(body),
            bullets = parseBullets(body)
        )
    }

    /**
     * Checks latest GitHub release, downloads APK in-app with live progress bar,
     * verifies SHA-256 + package name + versionCode + signing cert fingerprint,
     * and launches Android PackageInstaller directly.
     */
    fun checkAndUpdate(
        context: Context,
        prefs: ScarletPrefs,
        checkOnly: Boolean = false,
        onLog: (String) -> Unit
    ): Result {
        val pm = context.packageManager
        val pkgInfo = try {
            pm.getPackageInfo(context.packageName, 0)
        } catch (t: Throwable) {
            return Result.Failed("cannot read local package info")
        }
        val localVersionName = pkgInfo.versionName ?: "0.0.1"
        val localVersionCode = pkgInfo.longVersionCode

        val jsonText = try {
            fetchLatestReleaseJson(prefs, localVersionName)
        } catch (t: Throwable) {
            return Result.Failed("network: ${t.message ?: t.javaClass.simpleName}")
        }

        val info = try {
            parseReleaseJson(jsonText)
        } catch (t: Throwable) {
            return Result.Failed("invalid release metadata")
        } ?: return Result.Failed("no signed .apk asset found in latest release")

        if (!isRemoteNewer(info.tagName, localVersionName)) {
            onLog("[ok] up to date (v$localVersionName)")
            return Result.UpToDate
        }

        val sizePart = info.formattedSize.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""
        onLog("found ${info.displayVersion}$sizePart — current v$localVersionName")
        info.bullets.forEach { b -> onLog("  • $b") }

        if (info.sha256.length != 64) {
            return Result.Failed("release missing valid 64-hex APK File SHA-256 (aborted)")
        }

        if (checkOnly) {
            onLog("run `update` to download & install")
            return Result.UpToDate
        }

        // Stream APK into cacheDir/updates/scarlet-update.apk
        val updatesDir = File(context.cacheDir, ScarletApkProvider.UPDATE_DIR_NAME)
        if (!updatesDir.exists()) updatesDir.mkdirs()
        val apkFile = File(updatesDir, ScarletApkProvider.UPDATE_FILE_NAME)
        if (apkFile.exists()) apkFile.delete()

        val downloadErr = downloadWithProgress(
            startUrl = info.apkUrl,
            expectedBytes = info.apkSizeBytes,
            dest = apkFile,
            userAgent = "Scarlet/$localVersionName",
            onLog = onLog
        )
        if (downloadErr != null) {
            apkFile.delete()
            return Result.Failed(downloadErr)
        }

        // Fail-closed Gate 1: SHA-256 checksum
        onLog("verifying sha-256...")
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

        // Fail-closed Gate 2: Package name, non-downgrade versionCode, exact signing cert match
        onLog("verifying package & signature...")
        val verifyErr = verifyArchiveMatchesInstalled(context, apkFile, localVersionCode)
        if (verifyErr != null) {
            apkFile.delete()
            return Result.Failed(verifyErr)
        }

        onLog("[ok] verified ${info.displayVersion}")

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

        // Direct PackageInstaller handoff via ScarletApkProvider (zero Chrome!)
        return try {
            val contentUri = Uri.parse(
                "content://${context.packageName}.apkprovider/${ScarletApkProvider.UPDATE_FILE_NAME}"
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, ScarletApkProvider.APK_MIME)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            onLog("launching installer for ${info.displayVersion}...")
            Result.InstalledLaunched(info.displayVersion)
        } catch (t: Throwable) {
            apkFile.delete()
            Result.Failed("installer launch failed: ${t.message}")
        }
    }

    private fun fetchLatestReleaseJson(prefs: ScarletPrefs, versionName: String): String {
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
                val etag = prefs.updateETag
                if (etag.isNotBlank() && prefs.cachedUpdateJson.isNotBlank()) {
                    setRequestProperty("If-None-Match", etag)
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
                403 -> throw IllegalStateException("github rate limit (HTTP 403) — try again shortly")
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
        onLog: (String) -> Unit
    ): String? {
        var currentUrl = startUrl
        var conn: HttpURLConnection? = null
        try {
            for (hop in 0..MAX_REDIRECTS) {
                if (!currentUrl.startsWith("https://")) {
                    return "refusing non-HTTPS redirect"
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
                val buf = ByteArray(16 * 1024)
                var downloaded = 0L
                var lastBucket = -1

                conn.inputStream.use { input ->
                    FileOutputStream(dest).use { output ->
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            downloaded += n
                            if (total > 0L) {
                                val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                                val bucket = pct / 20
                                if (bucket > lastBucket && pct in 1..100) {
                                    lastBucket = bucket
                                    val filled = (pct / 10).coerceIn(0, 10)
                                    val bar = "#".repeat(filled) + "-".repeat(10 - filled)
                                    onLog("downloading [$bar] $pct%")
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
    ): String? {
        val pm = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val archive = pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            ?: return "invalid APK archive"
        if (archive.packageName != context.packageName) {
            return "package mismatch (${archive.packageName})"
        }
        if (archive.longVersionCode < installedVersionCode) {
            return "refusing downgrade (${archive.longVersionCode} < $installedVersionCode)"
        }

        val installed = pm.getPackageInfo(context.packageName, flags)
        val installedSigners = installed.signingInfo?.apkContentsSigners
        val archiveSigners = archive.signingInfo?.apkContentsSigners
        if (installedSigners.isNullOrEmpty() || archiveSigners.isNullOrEmpty()) {
            return "missing signing certificate info"
        }
        val installedHashes = installedSigners.map { sha256Hex(it.toByteArray()) }.toSet()
        val archiveHashes = archiveSigners.map { sha256Hex(it.toByteArray()) }.toSet()
        if (installedHashes.intersect(archiveHashes).isEmpty()) {
            return "signing cert mismatch — refusing untrusted APK"
        }
        return null
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { String.format(Locale.US, "%02X", it) }
}
