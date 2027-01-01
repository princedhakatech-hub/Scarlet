package dev.scarlet.shell

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Handles expiry of `allow-temp <app> <1..120>m` unlocks.
 * Removes expired packages, attempts immediate return to Scarlet, AND posts a
 * high-priority notification so Android 15 background-activity limits can never
 * silently swallow the return prompt.
 */
class ScarletTempReturnReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_TEMP_EXPIRED = "dev.scarlet.shell.ACTION_TEMP_EXPIRED"
        const val EXTRA_PKG = "pkg"
        const val EXTRA_LABEL = "label"
        private const val CHANNEL_ID = "scarlet_temp_unlock"
        private const val NOTIF_ID = 7701

        fun schedule(context: Context, pkg: String, label: String, expiryMs: Long) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = buildPendingIntent(context, pkg, label)
            runCatching {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, expiryMs, pi)
            }
        }

        fun cancel(context: Context, pkg: String) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = buildPendingIntent(context, pkg, "")
            runCatching { am.cancel(pi) }
        }

        fun cancelNotification(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            runCatching { nm.cancel(NOTIF_ID) }
        }

        private fun buildPendingIntent(context: Context, pkg: String, label: String): PendingIntent {
            val intent = Intent(context, ScarletTempReturnReceiver::class.java).apply {
                action = ACTION_TEMP_EXPIRED
                putExtra(EXTRA_PKG, pkg)
                putExtra(EXTRA_LABEL, label)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            return PendingIntent.getBroadcast(context, pkg.hashCode(), intent, flags)
        }
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_TEMP_EXPIRED) return
        val pkg = intent.getStringExtra(EXTRA_PKG).orEmpty()
        val label = intent.getStringExtra(EXTRA_LABEL).orEmpty().ifBlank { pkg.substringAfterLast('.') }
        if (pkg.isEmpty()) return

        val prefs = ScarletPrefs(context)
        val map = prefs.getTempUnlocks()
        if (map.remove(pkg) != null) {
            prefs.saveTempUnlocks(map)
        }
        prefs.addExpiredTempNotice(label)

        // Post high-priority notification (guaranteed visible even under Android 15 BAL restrictions)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pi = PendingIntent.getActivity(
            context,
            NOTIF_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (nm != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val ch = NotificationChannel(
                        CHANNEL_ID,
                        "Temp Unlock Expiry",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply { description = "Notifies when a temporary app unlock expires" }
                    nm.createNotificationChannel(ch)
                }
                val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    Notification.Builder(context, CHANNEL_ID)
                } else {
                    @Suppress("DEPRECATION")
                    Notification.Builder(context)
                }
                val notif = builder
                    .setSmallIcon(android.R.drawable.ic_lock_lock)
                    .setContentTitle("Scarlet: temp unlock expired")
                    .setContentText("$label re-gated — tap to return to Scarlet")
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .build()
                nm.notify(NOTIF_ID, notif)
            }
        }

        // Best-effort direct return to Scarlet (succeeds when default Home / BAL-eligible)
        runCatching { context.startActivity(openIntent) }
    }
}
