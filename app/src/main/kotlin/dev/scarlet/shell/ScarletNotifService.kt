package dev.scarlet.shell

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.lang.ref.WeakReference
import java.util.Locale

/**
 * Feature #6: Live unread notifications feed inside Scarlet (`notif`).
 * Zero dangerous runtime permissions — user opts in once via `notif setup`.
 */
class ScarletNotifService : NotificationListenerService() {

    data class NotifEntry(
        val id: Int,
        val key: String,
        val appLabel: String,
        val pkg: String,
        val title: String,
        val text: String
    )

    companion object {
        @Volatile private var instanceRef: WeakReference<ScarletNotifService>? = null

        fun isEnabled(context: Context): Boolean = try {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
                ?: return false
            val cn = ComponentName(context, ScarletNotifService::class.java).flattenToString()
            flat.contains(cn)
        } catch (_: Throwable) {
            false
        }

        fun list(context: Context, filter: String? = null): List<NotifEntry> {
            val svc = instanceRef?.get() ?: return emptyList()
            val pm = context.packageManager
            val f = filter?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return try {
                val active: Array<StatusBarNotification> = svc.activeNotifications ?: return emptyList()
                active
                    .filter { !it.isOngoing && it.packageName != context.packageName }
                    .mapIndexedNotNull { idx, sbn ->
                        val extras = sbn.notification?.extras ?: return@mapIndexedNotNull null
                        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
                        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
                        if (title.isEmpty() && text.isEmpty()) return@mapIndexedNotNull null
                        val label = runCatching {
                            pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)).toString()
                        }.getOrDefault(sbn.packageName.substringAfterLast('.'))
                        NotifEntry(idx + 1, sbn.key, label, sbn.packageName, title, text)
                    }
                    .filter {
                        f.isEmpty() ||
                            it.appLabel.lowercase(Locale.ROOT).contains(f) ||
                            it.pkg.lowercase(Locale.ROOT).contains(f) ||
                            it.title.lowercase(Locale.ROOT).contains(f)
                    }
                    .take(12)
            } catch (_: Throwable) {
                emptyList()
            }
        }

        fun clearAll(): Boolean {
            val svc = instanceRef?.get() ?: return false
            return runCatching {
                svc.cancelAllNotifications()
                true
            }.getOrDefault(false)
        }

        fun clearIndex(context: Context, indexOneBased: Int): Boolean {
            val svc = instanceRef?.get() ?: return false
            val item = list(context).firstOrNull { it.id == indexOneBased } ?: return false
            return runCatching {
                svc.cancelNotification(item.key)
                true
            }.getOrDefault(false)
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instanceRef = WeakReference(this)
    }

    override fun onListenerDisconnected() {
        instanceRef = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        instanceRef = null
        super.onDestroy()
    }
}
