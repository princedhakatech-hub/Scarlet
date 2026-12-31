package dev.scarlet.shell

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import java.util.Locale

data class ContactEntry(val name: String, val phone: String)

/**
 * Feature #4: Contacts fuzzy lookup, calling, SMS & WhatsApp helper.
 * Permissions are strictly on-demand: falls back cleanly to ACTION_DIAL / ACTION_SENDTO
 * when CALL_PHONE / SEND_SMS are not granted.
 */
object ScarletContacts {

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
        return digits.isNotEmpty() && digits.all { it.isDigit() }
    }

    fun normalizeNumber(raw: String): String =
        raw.trim().replace(Regex("[^0-9+]"), "")

    fun searchContacts(context: Context, query: String): List<ContactEntry> {
        if (!hasReadContacts(context)) return emptyList()
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return emptyList()
        val results = mutableListOf<ContactEntry>()
        val seen = mutableSetOf<String>()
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
                while (cursor.moveToNext() && results.size < 12) {
                    val name = cursor.getString(0)?.trim().orEmpty()
                    val num = normalizeNumber(cursor.getString(1).orEmpty())
                    if (name.isNotEmpty() && num.isNotEmpty() && seen.add("$name|$num")) {
                        results.add(ContactEntry(name, num))
                    }
                }
            }
        }
        return results
            .sortedBy {
                val n = it.name.lowercase(Locale.ROOT)
                when {
                    n == q -> 0
                    n.startsWith(q) -> 1
                    else -> 2
                }
            }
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
