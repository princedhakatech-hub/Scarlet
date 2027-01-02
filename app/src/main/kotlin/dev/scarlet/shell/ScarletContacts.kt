package dev.scarlet.shell

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import java.util.Locale

data class ContactEntry(val name: String, val phone: String, val isExactMatch: Boolean = false)

/**
 * Feature #4 + v0.0.20 safety overhaul: Contacts lookup, calling, SMS & WhatsApp helper.
 *
 * v0.0.20 fixes (real vivo V2240 bug: `call mom` calling wrong person):
 * - Scans up to 250 matching rows BEFORE ranking (never truncates alphabetically at 12 rows!).
 * - Ranks: exact name -> word-boundary (`\bmom\b`) -> prefix -> substring, then `.take(6)`.
 * - Marks `isExactMatch` so callers NEVER silently dial/SMS/WA a non-exact substring hit!
 * - Zero new permissions: falls back cleanly to ACTION_DIAL / ACTION_SENDTO if needed.
 */
object ScarletContacts {

    private const val MAX_CURSOR_SCAN = 250

    fun hasReadContacts(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun hasCallPhone(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED

    fun hasSendSms(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED

    fun looksLikePhoneNumber(raw: String): Boolean {
        val cleaned = raw.trim().replace(Regex("[\\s\\-()]"), "")
        if (cleaned.isEmpty()) return false
        val digits = cleaned.removePrefix("+")
        return digits.length >= 3 && digits.all { it.isDigit() }
    }

    fun normalizeNumber(raw: String): String =
        raw.trim().replace(Regex("[^0-9+]"), "")

    fun searchContacts(context: Context, query: String): List<ContactEntry> {
        if (!hasReadContacts(context)) return emptyList()
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return emptyList()
        val results = mutableListOf<ContactEntry>()
        val seen = mutableSetOf<String>()
        val wordRegex = Regex("\\b${Regex.escape(q)}\\b")
        val proj = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                proj,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
                arrayOf("%$q%"),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                var scanned = 0
                while (cursor.moveToNext() && scanned < MAX_CURSOR_SCAN) {
                    scanned++
                    val name = cursor.getString(0)?.trim().orEmpty()
                    val num = normalizeNumber(cursor.getString(1).orEmpty())
                    if (name.isNotEmpty() && num.isNotEmpty() && seen.add("${name.lowercase(Locale.ROOT)}|$num")) {
                        results.add(ContactEntry(name, num, isExactMatch = name.equals(q, ignoreCase = true)))
                    }
                }
            }
        }
        return results
            .sortedWith(
                compareBy<ContactEntry>(
                    { entry ->
                        val n = entry.name.lowercase(Locale.ROOT)
                        when {
                            n == q -> 0
                            wordRegex.containsMatchIn(n) -> 1
                            n.startsWith(q) -> 2
                            else -> 3
                        }
                    },
                    { it.name.length },
                    { it.name.lowercase(Locale.ROOT) }
                )
            )
            .take(6)
    }

    fun dialOrCall(context: Context, number: String): Boolean {
        val clean = normalizeNumber(number)
        if (clean.isEmpty()) return false
        val action = if (hasCallPhone(context)) Intent.ACTION_CALL else Intent.ACTION_DIAL
        return runCatching {
            val intent = Intent(action, Uri.parse("tel:$clean")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrElse {
            runCatching {
                val dial = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$clean")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(dial)
                true
            }.getOrDefault(false)
        }
    }

    fun openSmsCompose(context: Context, number: String, body: String): Boolean {
        val clean = normalizeNumber(number)
        if (clean.isEmpty()) return false
        return runCatching {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$clean")).apply {
                putExtra("sms_body", body)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun openWhatsApp(context: Context, number: String, body: String): Boolean {
        val digits = normalizeNumber(number).removePrefix("+")
        if (digits.isEmpty()) return false
        val encoded = Uri.encode(body)
        val url = if (encoded.isNullOrEmpty()) "https://wa.me/$digits"
        else "https://wa.me/$digits?text=$encoded"
        return runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        }.getOrDefault(false)
    }
}
