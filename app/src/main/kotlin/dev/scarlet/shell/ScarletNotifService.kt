package dev.scarlet.shell

import android.app.Notification
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.lang.ref.WeakReference
import java.util.Locale

/**
 * Feature #6 + v0.0.9 Direct-Reply + v0.0.31 Anti-Gmail-Flood:
 * Live unread notifications & messaging feed (`notif`, `msgs`, `reply`).
 * Zero dangerous runtime permissions — user opts in once via `notif setup`.
 *
 * Security & privacy guarantees:
 * - Notification content and RemoteInput actions stay strictly in RAM (never written to disk/logs).
 * - Filters out duplicate `FLAG_GROUP_SUMMARY` cards when child notifications exist.
 * - Extracts latest `EXTRA_MESSAGES` (MessagingStyle) text with `EXTRA_BIG_TEXT` -> `EXTRA_TEXT` fallback.
 * - Sorts newest-first (`postTime` desc), prioritizes real-time chat/SMS ahead of Gmail,
 *   and caps Gmail to max 3 newest in `msgs` so 50+ emails can NEVER bury WhatsApp/Telegram/SMS.
 * - Assigns sequential 1..N IDs POST-filter and caches thread-safe `id -> key` snapshot.
 */
class ScarletNotifService : NotificationListenerService() {

    data class NotifEntry(
        val id: Int,
        val key: String,
        val appLabel: String,
        val pkg: String,
        val title: String,
        val text: String,
        val hasReply: Boolean,
        val postTime: Long = 0L
    )

    companion object {
        const val GMAIL_PKG = "com.google.android.gm"
        private const val MAX_NOTIF_DISPLAY = 16
        private const val MAX_GMAIL_IN_MSGS = 3

        val CHAT_SMS_PKGS: Set<String> = setOf(
            "com.whatsapp",
            "com.whatsapp.w4b",
            "org.telegram.messenger",
            "com.google.android.apps.messaging",
            "com.android.mms",
            "org.thoughtcrime.securesms"
        )

        val MESSAGING_PKGS: Set<String> = CHAT_SMS_PKGS + GMAIL_PKG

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

        private fun extractLatestMessageText(extras: Bundle): String {
            // 1. MessagingStyle EXTRA_MESSAGES bundle array (newest WhatsApp / Telegram / Messages)
            val rawMsgs: Array<out Parcelable>? = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    extras.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    extras.getParcelableArray(Notification.EXTRA_MESSAGES)
                }
            }.getOrNull()
            if (!rawMsgs.isNullOrEmpty()) {
                for (i in rawMsgs.lastIndex downTo 0) {
                    val b = rawMsgs[i] as? Bundle ?: continue
                    val txt = b.getCharSequence("text")?.toString()?.trim().orEmpty()
                    if (txt.isNotEmpty()) return txt
                }
            }
            // 2. Fallback: EXTRA_BIG_TEXT -> EXTRA_TEXT
            val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
            if (big.isNotEmpty()) return big
            return extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        }

        fun list(
            context: Context,
            filter: String? = null,
            packagesFilter: Set<String>? = null,
            prioritizeChat: Boolean = false
        ): List<NotifEntry> {
            val svc = instanceRef?.get() ?: return emptyList()
            val pm = context.packageManager
            val f = filter?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return try {
                val active: Array<StatusBarNotification> = svc.activeNotifications ?: return emptyList()

                // Identify group keys that have real non-summary children so we skip blank summary dupes
                val groupsWithChildren = HashSet<String>()
                for (sbn in active) {
                    val flags = sbn.notification?.flags ?: 0
                    val isSummary = (flags and Notification.FLAG_GROUP_SUMMARY) != 0
                    if (!isSummary && !sbn.isOngoing && sbn.packageName != context.packageName) {
                        val gk = sbn.groupKey
                        if (!gk.isNullOrEmpty()) groupsWithChildren.add(gk)
                    }
                }

                val candidates = active
                    .filter { sbn ->
                        val flags = sbn.notification?.flags ?: 0
                        val isSummary = (flags and Notification.FLAG_GROUP_SUMMARY) != 0
                        val skipSummary = isSummary && !sbn.groupKey.isNullOrEmpty() && sbn.groupKey in groupsWithChildren
                        !sbn.isOngoing &&
                            !skipSummary &&
                            sbn.packageName != context.packageName &&
                            (packagesFilter == null || sbn.packageName in packagesFilter)
                    }
                    .sortedByDescending { it.postTime }
                    .mapNotNull { sbn ->
                        val notif = sbn.notification ?: return@mapNotNull null
                        val extras = notif.extras ?: return@mapNotNull null
                        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
                        val text = extractLatestMessageText(extras)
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
                        NotifEntry(
                            id = 0,
                            key = sbn.key,
                            appLabel = label,
                            pkg = sbn.packageName,
                            title = title,
                            text = text,
                            hasReply = findReplyAction(notif) != null,
                            postTime = sbn.postTime
                        )
                    }

                val chosen = if (prioritizeChat) {
                    val chatItems = candidates.filter { it.pkg in CHAT_SMS_PKGS }
                    val mailItems = candidates.filter { it.pkg == GMAIL_PKG }.take(MAX_GMAIL_IN_MSGS)
                    (chatItems + mailItems).take(MAX_NOTIF_DISPLAY)
                } else {
                    candidates.take(MAX_NOTIF_DISPLAY)
                }

                val entries = chosen.mapIndexed { idx, item -> item.copy(id = idx + 1) }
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
                ?: return "[err] message #$indexOneBased not in current list — run `msgs` or `notif` first"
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
