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
 *
 * v0.0.7 fix: assigns sequential 1..N IDs POST-filter and caches a thread-safe
 * snapshot (`id -> key`) so `notif clear <id>` always dismisses the exact displayed item!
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
        private val snapshotLock = Any()
        private var lastShownKeys: Map<Int, String> = emptyMap()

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
                val filtered = active
                    .filter { !it.isOngoing && it.packageName != context.packageName }
                    .mapNotNull { sbn ->
                        val extras = sbn.notification?.extras ?: return@mapNotNull null
                        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
                        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
                        if (title.isEmpty() && text.isEmpty()) return@mapNotNull null
                        val label = runCatching {
                            pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)).toString()
                        }.getOrDefault(sbn.packageName.substringAfterLast('.'))
                        if (f.isNotEmpty() &&
                            !label.lowercase(Locale.ROOT).contains(f) &&
                            !sbn.packageName.lowercase(Locale.ROOT).contains(f) &&
                            !title.lowercase(Locale.ROOT).contains(f)
                        ) {
                            return@mapNotNull null
                        }
                        Triple(sbn.key, label, sbn.packageName) to Pair(title, text)
                    }
                    .take(12)

                val entries = filtered.mapIndexed { idx, (meta, content) ->
                    NotifEntry(
                        id = idx + 1,
                        key = meta.first,
                        appLabel = meta.second,
                        pkg = meta.third,
                        title = content.first,
                        text = content.second
                    )
                }
                synchronized(snapshotLock) {
                    lastShownKeys = entries.associate { it.id to it.key }
                }
                entries
            } catch (_: Throwable) {
                emptyList()
            }
        }

        fun clearAll(): Boolean {
            val svc = instanceRef?.get() ?: return false
            return runCatching {
                svc.cancelAllNotifications()
                synchronized(snapshotLock) { lastShownKeys = emptyMap() }
                true
            }.getOrDefault(false)
        }

        fun clearIndex(context: Context, indexOneBased: Int): Boolean {
            val svc = instanceRef?.get() ?: return false
            val key = synchronized(snapshotLock) { lastShownKeys[indexOneBased] }
                ?: list(context).firstOrNull { it.id == indexOneBased }?.key
                ?: return false
            return runCatching {
                svc.cancelNotification(key)
                synchronized(snapshotLock) {
                    lastShownKeys = lastShownKeys.filterKeys { it != indexOneBased }
                }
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
        synchronized(snapshotLock) { lastShownKeys = emptyMap() }
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        instanceRef = null
        super.onDestroy()
    }
}
