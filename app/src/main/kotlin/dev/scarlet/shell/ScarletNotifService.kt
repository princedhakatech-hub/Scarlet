package dev.scarlet.shell

import android.app.Notification
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.lang.ref.WeakReference
import java.util.Locale

/**
 * Feature #6 + v0.0.9 Direct-Reply: Live unread notifications & messaging feed (`notif`, `msgs`, `reply`).
 * Zero dangerous runtime permissions — user opts in once via `notif setup`.
 *
 * Security & privacy guarantees:
 * - Notification content and RemoteInput actions stay strictly in RAM (never written to disk/logs).
 * - Assigns sequential 1..N IDs POST-filter and caches a thread-safe `id -> key` snapshot
 *   so `notif clear <id>` and `reply <id> <text>` always target the exact displayed item.
 */
class ScarletNotifService : NotificationListenerService() {

    data class NotifEntry(
        val id: Int,
        val key: String,
        val appLabel: String,
        val pkg: String,
        val title: String,
        val text: String,
        val hasReply: Boolean
    )

    companion object {
        val MESSAGING_PKGS: Set<String> = setOf(
            "com.whatsapp",
            "com.whatsapp.w4b",
            "org.telegram.messenger",
            "com.google.android.apps.messaging",
            "com.android.mms",
            "org.thoughtcrime.securesms",
            "com.google.android.gm"
        )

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

        private fun findReplyAction(notification: Notification?): Notification.Action? {
            val actions = notification?.actions ?: return null
            return actions.firstOrNull { act ->
                act != null && act.actionIntent != null && !act.remoteInputs.isNullOrEmpty()
            }
        }

        fun list(
            context: Context,
            filter: String? = null,
            packagesFilter: Set<String>? = null
        ): List<NotifEntry> {
            val svc = instanceRef?.get() ?: return emptyList()
            val pm = context.packageManager
            val f = filter?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return try {
                val active: Array<StatusBarNotification> = svc.activeNotifications ?: return emptyList()
                val filtered = active
                    .filter { sbn ->
                        !sbn.isOngoing &&
                            sbn.packageName != context.packageName &&
                            (packagesFilter == null || sbn.packageName in packagesFilter)
                    }
                    .mapNotNull { sbn ->
                        val notif = sbn.notification ?: return@mapNotNull null
                        val extras = notif.extras ?: return@mapNotNull null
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
                        val canReply = findReplyAction(notif) != null
                        NotifEntry(
                            id = 0,
                            key = sbn.key,
                            appLabel = label,
                            pkg = sbn.packageName,
                            title = title,
                            text = text,
                            hasReply = canReply
                        )
                    }
                    .take(12)

                val entries = filtered.mapIndexed { idx, item -> item.copy(id = idx + 1) }
                synchronized(snapshotLock) {
                    lastShownKeys = entries.associate { it.id to it.key }
                }
                entries
            } catch (_: Throwable) {
                emptyList()
            }
        }

        /**
         * Official Android RemoteInput direct-reply (RAM-only lookup on live activeNotifications).
         * Returns a crisp status message safe to display in console (never logs reply body to disk).
         */
        fun replyToIndex(context: Context, indexOneBased: Int, replyText: String): String {
            val text = replyText.trim()
            if (text.isEmpty()) return "[err] usage: reply <id> <text>"
            val svc = instanceRef?.get()
                ?: return "[warn] notification listener disconnected — reopen `notif setup`"
            val key = synchronized(snapshotLock) { lastShownKeys[indexOneBased] }
                ?: list(context, packagesFilter = MESSAGING_PKGS).firstOrNull { it.id == indexOneBased }?.key
                ?: return "[err] message #$indexOneBased not found (run `msgs` or `notif` first)"
            return try {
                val sbn = svc.activeNotifications?.firstOrNull { it.key == key }
                    ?: return "[err] notification #$indexOneBased is no longer active"
                val action = findReplyAction(sbn.notification)
                    ?: return "[warn] notification #$indexOneBased has no direct reply"
                val remoteInputs = action.remoteInputs
                if (remoteInputs.isNullOrEmpty() || action.actionIntent == null) {
                    return "[warn] notification #$indexOneBased has no direct reply"
                }
                val bundle = Bundle()
                for (ri in remoteInputs) {
                    bundle.putCharSequence(ri.resultKey, text)
                }
                val fillIntent = Intent()
                RemoteInput.addResultsToIntent(remoteInputs, fillIntent, bundle)
                action.actionIntent.send(svc, 0, fillIntent)
                "[ok] replied to #$indexOneBased"
            } catch (t: Throwable) {
                "[err] reply failed: ${t.message ?: t.javaClass.simpleName}"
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
