package dev.scarlet.shell

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import java.util.Locale

/**
 * Bounded foreground watchdog service for `allow-temp <app> <1..120>m` (v0.0.45).
 *
 * Lifecycle invariant:
 * - Starts ONLY when at least one unexpired `tempUnlocks` window exists.
 * - Ticks once per second while active so Doze / OEM background throttling cannot delay expiry.
 * - Immediately re-gates expired apps, fires `ScarletTempReturnReceiver.expireDueAndReturn(...)`,
 *   and calls `stopSelf()` the moment no active temp unlocks remain (zero idle battery drain!).
 */
class ScarletTempWatchdogService : Service() {

    companion object {
        private const val CHANNEL_ID = "scarlet_temp_watchdog"
        private const val NOTIF_ID = 7702
        private const val TICK_MS = 1_000L
        private const val NOTIF_REFRESH_EVERY_TICKS = 5

        fun sync(context: Context) {
            val prefs = ScarletPrefs(context)
            val now = System.currentTimeMillis()
            val hasActive = prefs.getTempUnlocks().values.any { it > now }
            val intent = Intent(context, ScarletTempWatchdogService::class.java)
            if (hasActive) {
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(intent)
                    } else {
                        context.startService(intent)
                    }
                }
            } else {
                runCatching { context.stopService(intent) }
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var tickCount = 0
    private var foregroundStarted = false

    private val tickRunnable = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            val prefs = ScarletPrefs(this@ScarletTempWatchdogService)
            val map = prefs.getTempUnlocks()

            if (map.isEmpty()) {
                stopSelf()
                return
            }

            if (map.values.any { it <= now }) {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                val wl = runCatching {
                    pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "scarlet:temp_watchdog")
                        ?.apply { acquire(5_000L) }
                }.getOrNull()
                try {
                    ScarletTempReturnReceiver.expireDueAndReturn(this@ScarletTempWatchdogService)
                } finally {
                    runCatching { if (wl?.isHeld == true) wl.release() }
                }
            }

            val remaining = prefs.getTempUnlocks().entries.filter { it.value > System.currentTimeMillis() }
            if (remaining.isEmpty()) {
                stopSelf()
                return
            }

            tickCount++
            if (tickCount % NOTIF_REFRESH_EVERY_TICKS == 0) {
                val earliest = remaining.minByOrNull { it.value }
                if (earliest != null) updateCountdownNotif(earliest.key, earliest.value, remaining.size)
            }
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = ScarletPrefs(this)
        val now = System.currentTimeMillis()
        val earliest = prefs.getTempUnlocks().entries.filter { it.value > now }.minByOrNull { it.value }
        val activeCount = prefs.getTempUnlocks().values.count { it > now }

        val notif = buildNotification(
            pkg = earliest?.key.orEmpty(),
            expiryMs = earliest?.value ?: now,
            activeCount = activeCount
        )
        if (!foregroundStarted) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                } else {
                    startForeground(NOTIF_ID, notif)
                }
                foregroundStarted = true
            }.onFailure {
                stopSelf()
                return START_NOT_STICKY
            }
        } else if (earliest != null) {
            updateCountdownNotif(earliest.key, earliest.value, activeCount)
        }

        if (earliest == null) {
            if (prefs.getTempUnlocks().isNotEmpty()) {
                ScarletTempReturnReceiver.expireDueAndReturn(this)
            }
            stopSelf()
            return START_NOT_STICKY
        }

        handler.removeCallbacks(tickRunnable)
        tickCount = 0
        handler.postDelayed(tickRunnable, TICK_MS)
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tickRunnable)
        foregroundStarted = false
        super.onDestroy()
    }

    private fun updateCountdownNotif(pkg: String, expiryMs: Long, activeCount: Int) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.notify(NOTIF_ID, buildNotification(pkg, expiryMs, activeCount)) }
    }

    private fun buildNotification(pkg: String, expiryMs: Long, activeCount: Int): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "Temp Unlock Timer",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Keeps temporary unlock countdown exact until auto-relock"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
        }
        val remSec = ((expiryMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
        val lbl = if (pkg.isNotBlank()) {
            SystemActions(this).appLabelForPackage(pkg).lowercase(Locale.ROOT)
        } else {
            "app"
        }
        val extraSuffix = if (activeCount > 1) " (+${activeCount - 1} more)" else ""
        val openPi = PendingIntent.getActivity(
            this,
            NOTIF_ID,
            ScarletTempReturnReceiver.buildOpenScarletIntent(this, "", ArrayList()),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("Scarlet temp unlock: $lbl$extraSuffix")
            .setContentText(String.format(Locale.US, "Auto-relock in %02d:%02d", remSec / 60L, remSec % 60L))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPi)
            .build()
    }
}
