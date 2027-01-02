package dev.scarlet.shell

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import java.util.Locale

/**
 * Exact-time, Doze-proof expiry engine for `allow-temp <app> <1..120>m` unlocks (v0.0.45).
 *
 * Defense-in-depth layers against Android 15 BAL & OEM Doze killing:
 * 1. Exact scheduling via `AlarmManager.setAlarmClock(...)` (Doze-exempt, wakes on exact second;
 *    falls back to `setExactAndAllowWhileIdle`, then `setAndAllowWhileIdle` if revoked).
 * 2. Active bounded `ScarletTempWatchdogService` running ONLY while at least one temp unlock is live.
 * 3. `CATEGORY_ALARM` / `IMPORTANCE_HIGH` / `VISIBILITY_PUBLIC` expiry notification with
 *    `fullScreenIntent` so foreground apps (e.g., Chrome) are pulled back to Scarlet.
 * 4. Direct explicit `MainActivity` launch (+ `CATEGORY_HOME` fallback when Scarlet is default Home).
 * 5. Re-arms on `BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, and exact-alarm permission changes.
 */
class ScarletTempReturnReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_TEMP_EXPIRED = "dev.scarlet.shell.ACTION_TEMP_EXPIRED"
        const val ACTION_SCHEDULE_EXACT_CHANGED = "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
        const val EXTRA_PKG = "pkg"
        const val EXTRA_LABEL = "label"
        const val EXTRA_TEMP_EXPIRED_PKG = "extra_temp_expired_pkg"
        const val EXTRA_TEMP_EXPIRED_LABELS = "extra_temp_expired_labels"

        private const val EXPIRY_CHANNEL_ID = "scarlet_temp_unlock_alarm"
        private const val EXPIRY_NOTIF_ID = 7701
        private const val ALARM_REQ_CODE = 7700

        /**
         * Recomputes the earliest active temp unlock and arms ONE exact alarm for it.
         * Cancels any existing alarm when no active temp unlocks remain.
         */
        fun scheduleNext(context: Context) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val prefs = ScarletPrefs(context)
            val now = System.currentTimeMillis()
            val map = prefs.getTempUnlocks()
            val next = map.entries.filter { it.value > now }.minByOrNull { it.value }
            cancelAlarm(context)
            if (next == null) return

            val actions = SystemActions(context)
            val label = actions.appLabelForPackage(next.key).lowercase(Locale.ROOT).ifBlank {
                next.key.substringAfterLast('.')
            }
            val pi = buildAlarmPendingIntent(context, next.key, label)
            val showPi = buildOpenScarletPendingIntent(context, next.key, arrayListOf(label))

            runCatching {
                when {
                    canScheduleExact(context) -> {
                        try {
                            val clockInfo = AlarmManager.AlarmClockInfo(next.value, showPi)
                            am.setAlarmClock(clockInfo, pi)
                        } catch (_: Throwable) {
                            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.value, pi)
                        }
                    }
                    else -> {
                        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.value, pi)
                    }
                }
            }.onFailure {
                runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.value, pi) }
            }
        }

        /** Back-compat helper used when scheduling a single window. */
        fun schedule(context: Context, @Suppress("UNUSED_PARAMETER") pkg: String, @Suppress("UNUSED_PARAMETER") label: String, @Suppress("UNUSED_PARAMETER") expiryMs: Long) {
            scheduleNext(context)
        }

        fun cancel(context: Context, @Suppress("UNUSED_PARAMETER") pkg: String) {
            scheduleNext(context)
        }

        fun cancelAlarm(context: Context) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            runCatching { am.cancel(buildAlarmPendingIntent(context, "", "")) }
        }

        fun cancelNotification(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            runCatching { nm.cancel(EXPIRY_NOTIF_ID) }
        }

        /**
         * Atomically expires every temp unlock with `expiry <= now`, saves prefs,
         * queues expired notices, reschedules the next earliest expiry (if any),
         * and force-returns the user to Scarlet.
         *
         * Returns the list of expired app labels (empty if nothing was due).
         */
        fun expireDueAndReturn(context: Context, pkgHint: String? = null, labelHint: String? = null): List<String> {
            val now = System.currentTimeMillis()
            val prefs = ScarletPrefs(context)
            val actions = SystemActions(context)
            val map = prefs.getTempUnlocks()
            val expiredPkgs = mutableListOf<String>()
            val expiredLabels = mutableListOf<String>()

            val it = map.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                if (entry.value <= now) {
                    val pkg = entry.key
                    val lbl = actions.appLabelForPackage(pkg).lowercase(Locale.ROOT)
                        .ifBlank { if (pkg == pkgHint && !labelHint.isNullOrBlank()) labelHint else pkg.substringAfterLast('.') }
                    expiredPkgs.add(pkg)
                    expiredLabels.add(lbl)
                    it.remove()
                }
            }

            if (expiredPkgs.isEmpty()) {
                scheduleNext(context)
                ScarletTempWatchdogService.sync(context)
                return emptyList()
            }

            prefs.saveTempUnlocks(map)
            for (lbl in expiredLabels.distinct()) {
                prefs.addExpiredTempNotice(lbl)
            }

            // Re-arm next earliest unlock if multiple timers were active
            scheduleNext(context)
            ScarletTempWatchdogService.sync(context)

            forceReturnToScarlet(context, expiredPkgs.first(), ArrayList(expiredLabels.distinct()))
            return expiredLabels.distinct()
        }

        fun forceReturnToScarlet(context: Context, expiredPkg: String, expiredLabels: ArrayList<String>) {
            val labelSummary = expiredLabels.joinToString(", ").ifBlank { "app" }
            val openIntent = buildOpenScarletIntent(context, expiredPkg, expiredLabels)
            val fullScreenPi = PendingIntent.getActivity(
                context,
                EXPIRY_NOTIF_ID,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            // 1. High-priority alarm-class notification with fullScreenIntent
            runCatching {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                if (nm != null) {
                    ensureExpiryChannel(nm)
                    val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        Notification.Builder(context, EXPIRY_CHANNEL_ID)
                    } else {
                        @Suppress("DEPRECATION")
                        Notification.Builder(context)
                    }
                    builder
                        .setSmallIcon(android.R.drawable.ic_lock_lock)
                        .setContentTitle("Scarlet: temp unlock expired")
                        .setContentText("$labelSummary re-gated — returning to Scarlet")
                        .setCategory(Notification.CATEGORY_ALARM)
                        .setVisibility(Notification.VISIBILITY_PUBLIC)
                        .setAutoCancel(true)
                        .setOngoing(false)
                        .setContentIntent(fullScreenPi)
                        .setFullScreenIntent(fullScreenPi, true)
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                        @Suppress("DEPRECATION")
                        builder.setPriority(Notification.PRIORITY_MAX)
                    }
                    nm.notify(EXPIRY_NOTIF_ID, builder.build())
                }
            }

            // 2. Direct launch back into Scarlet (succeeds when FGS/default Home/BAL-eligible)
            val launched = runCatching {
                context.startActivity(openIntent)
                true
            }.getOrDefault(false)

            // 3. Home fallback ONLY when Scarlet is the system default launcher
            if (!launched && isDefaultHome(context)) {
                runCatching {
                    val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                        addCategory(Intent.CATEGORY_HOME)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                    context.startActivity(homeIntent)
                }
            }
        }

        private fun ensureExpiryChannel(nm: NotificationManager) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val existing = nm.getNotificationChannel(EXPIRY_CHANNEL_ID)
            if (existing != null) return
            val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val ch = NotificationChannel(
                EXPIRY_CHANNEL_ID,
                "Temp Unlock Expiry Alarm",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Pulls you back to Scarlet when a temporary unlock expires"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                enableVibration(true)
                vibrationPattern = longArrayOf(0L, 180L, 80L, 220L)
                setSound(soundUri, attrs)
                setBypassDnd(false)
            }
            nm.createNotificationChannel(ch)
        }

        fun buildOpenScarletIntent(
            context: Context,
            expiredPkg: String,
            expiredLabels: ArrayList<String>
        ): Intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            )
            if (expiredPkg.isNotEmpty()) putExtra(EXTRA_TEMP_EXPIRED_PKG, expiredPkg)
            if (expiredLabels.isNotEmpty()) putStringArrayListExtra(EXTRA_TEMP_EXPIRED_LABELS, expiredLabels)
        }

        private fun buildOpenScarletPendingIntent(
            context: Context,
            expiredPkg: String,
            expiredLabels: ArrayList<String>
        ): PendingIntent = PendingIntent.getActivity(
            context,
            ALARM_REQ_CODE + 1,
            buildOpenScarletIntent(context, expiredPkg, expiredLabels),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        private fun buildAlarmPendingIntent(context: Context, pkg: String, label: String): PendingIntent {
            val intent = Intent(context, ScarletTempReturnReceiver::class.java).apply {
                action = ACTION_TEMP_EXPIRED
                putExtra(EXTRA_PKG, pkg)
                putExtra(EXTRA_LABEL, label)
            }
            return PendingIntent.getBroadcast(
                context,
                ALARM_REQ_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        // ── Android 12–15 Readiness Probes ──

        fun canScheduleExact(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
            return runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
        }

        fun canPostNotifications(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
            return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        }

        fun canUseFullScreenIntent(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
            return runCatching { nm.canUseFullScreenIntent() }.getOrDefault(false)
        }

        fun isIgnoringBatteryOptimizations(context: Context): Boolean {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
            return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(true)
        }

        fun isDefaultHome(context: Context): Boolean = runCatching {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val ri = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            ri?.activityInfo?.packageName == context.packageName
        }.getOrDefault(false)

        fun missingWarnings(context: Context): List<String> {
            val out = mutableListOf<String>()
            if (!canPostNotifications(context)) out.add("notifications")
            if (!canScheduleExact(context)) out.add("exact alarms")
            if (!canUseFullScreenIntent(context)) out.add("full-screen intent")
            if (!isIgnoringBatteryOptimizations(context)) out.add("battery unrestricted")
            return out
        }

        fun isWatchdogReady(context: Context): Boolean = missingWarnings(context).isEmpty()

        fun openExactAlarmSettings(context: Context) {
            runCatching {
                val i = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
                } else {
                    Intent(Settings.ACTION_SETTINGS)
                }
                context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }

        fun openFullScreenIntentSettings(context: Context) {
            runCatching {
                val i = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${context.packageName}"))
                } else {
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                }
                context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }

        fun openNotificationSettings(context: Context) {
            runCatching {
                val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        when (action) {
            ACTION_TEMP_EXPIRED -> {
                val pkg = intent.getStringExtra(EXTRA_PKG).orEmpty()
                val label = intent.getStringExtra(EXTRA_LABEL).orEmpty()
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                val wl = runCatching {
                    pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "scarlet:temp_expiry")
                        ?.apply { acquire(5_000L) }
                }.getOrNull()
                try {
                    expireDueAndReturn(context, pkgHint = pkg, labelHint = label)
                } finally {
                    runCatching { if (wl?.isHeld == true) wl.release() }
                }
            }
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            ACTION_SCHEDULE_EXACT_CHANGED -> {
                val prefs = ScarletPrefs(context)
                val now = System.currentTimeMillis()
                val hasDue = prefs.getTempUnlocks().values.any { it <= now }
                if (hasDue) {
                    expireDueAndReturn(context)
                } else {
                    scheduleNext(context)
                    ScarletTempWatchdogService.sync(context)
                }
            }
        }
    }
}
