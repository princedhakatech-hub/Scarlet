package dev.scarlet.shell

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.log2

/**
 * Offline Dev & Security Toolkit (`pass`, `hash`, `b64`, `epoch`, `tz`).
 * Zero dependencies, 100% offline.
 * Generated passwords are marked EXTRA_IS_SENSITIVE on API 33+ and NEVER persisted to scrollback!
 */
object ScarletDevTools {
    private val rng = SecureRandom()
    private const val ALPHA_NO_SYM = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
    private const val ALPHA_WITH_SYM = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789!@#%^&*()-_=+?"

    private val TZ_OFFSETS_MIN: Map<String, Int> = mapOf(
        "utc" to 0, "gmt" to 0,
        "ist" to 330,
        "est" to -300, "edt" to -240,
        "cst" to -360, "cdt" to -300,
        "mst" to -420,
        "pst" to -480, "pdt" to -420,
        "bst" to 60,
        "cet" to 60, "cest" to 120,
        "gst" to 240,
        "pkt" to 300,
        "sgt" to 480,
        "jst" to 540,
        "aest" to 600
    )

    data class DevResult(val text: String, val sensitive: Boolean = false)

    fun run(context: Context, rawArg: String): DevResult {
        val parts = rawArg.trim().split(Regex("\\s+"), limit = 2)
        val cmd = parts.getOrNull(0)?.lowercase(Locale.ROOT).orEmpty()
        val rest = parts.getOrNull(1).orEmpty().trim()
        return when (cmd) {
            "pass" -> generatePassword(context, rest)
            "hash" -> computeHash(rest)
            "b64" -> computeBase64(rest)
            "epoch" -> convertEpoch(rest)
            "tz" -> convertTimezone(rest)
            else -> DevResult("[err] usage: pass [len] [--no-sym] | hash <algo> <text> | b64 <enc|dec> <text> | epoch [now|<ts>] | tz <HH:MM> <from> to <to>")
        }
    }

    private fun generatePassword(context: Context, arg: String): DevResult {
        val tokens = arg.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val noSym = tokens.any { it.equals("--no-sym", true) || it.equals("nosym", true) }
        val len = tokens.firstOrNull { it.toIntOrNull() != null }?.toIntOrNull()?.coerceIn(12, 64) ?: 20
        val alphabet = if (noSym) ALPHA_NO_SYM else ALPHA_WITH_SYM
        val sb = StringBuilder(len)
        for (i in 0 until len) {
            sb.append(alphabet[rng.nextInt(alphabet.length)])
        }
        val pw = sb.toString()
        val bits = (len * log2(alphabet.length.toDouble())).toInt()
        val copied = copySensitive(context, "Scarlet password", pw)
        val copyNote = if (copied) "copied (marked sensitive)" else "clipboard unavailable"
        return DevResult(
            text = "pass ($len chars, ~${bits}b entropy — not saved to scrollback):\n  $pw\n  [$copyNote]",
            sensitive = true
        )
    }

    private fun copySensitive(context: Context, label: String, secret: String): Boolean = try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        val clip = ClipData.newPlainText(label, secret)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        cm.setPrimaryClip(clip)
        true
    } catch (_: Throwable) {
        false
    }

    private fun computeHash(arg: String): DevResult {
        val p = arg.split(Regex("\\s+"), limit = 2)
        val algoRaw = p.getOrNull(0)?.lowercase(Locale.ROOT).orEmpty()
        val text = p.getOrNull(1).orEmpty()
        if (text.isEmpty()) return DevResult("[err] usage: hash <md5|sha1|sha256|sha512> <text>")
        val algo = when (algoRaw) {
            "md5" -> "MD5"
            "sha1", "sha-1" -> "SHA-1"
            "sha256", "sha-256" -> "SHA-256"
            "sha512", "sha-512" -> "SHA-512"
            else -> return DevResult("[err] unsupported algo '$algoRaw' (use: md5|sha1|sha256|sha512)")
        }
        return try {
            val hex = MessageDigest.getInstance(algo)
                .digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { String.format(Locale.US, "%02x", it) }
            DevResult("$algoRaw:\n  $hex")
        } catch (t: Throwable) {
            DevResult("[err] hash failed: ${t.message}")
        }
    }

    private fun computeBase64(arg: String): DevResult {
        val p = arg.split(Regex("\\s+"), limit = 2)
        val mode = p.getOrNull(0)?.lowercase(Locale.ROOT).orEmpty()
        val text = p.getOrNull(1).orEmpty()
        if (text.isEmpty() || mode !in setOf("enc", "dec")) {
            return DevResult("[err] usage: b64 <enc|dec> <text>")
        }
        return try {
            if (mode == "enc") {
                val enc = Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                DevResult("b64 enc:\n  $enc")
            } else {
                val dec = String(Base64.decode(text, Base64.DEFAULT), Charsets.UTF_8)
                DevResult("b64 dec:\n  $dec")
            }
        } catch (_: Throwable) {
            DevResult("[err] invalid Base64 input")
        }
    }

    private fun convertEpoch(arg: String): DevResult {
        val q = arg.trim().lowercase(Locale.ROOT)
        val nowMs = System.currentTimeMillis()
        val tsMs = if (q.isEmpty() || q == "now") {
            nowMs
        } else {
            val n = q.toLongOrNull() ?: return DevResult("[err] usage: epoch [now|<seconds|millis>]")
            if (q.length >= 12) n else n * 1000L
        }
        val utcFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val locFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US)
        val d = Date(tsMs)
        return DevResult(
            "epoch: ${tsMs / 1000L} s  (${tsMs} ms)\n" +
                "  utc    ${utcFmt.format(d)}\n" +
                "  local  ${locFmt.format(d)}"
        )
    }

    private fun parseTzOffsetMinutes(raw: String): Int? {
        val s = raw.trim().lowercase(Locale.ROOT)
        TZ_OFFSETS_MIN[s]?.let { return it }
        val m = Regex("^([+-])(\\d{1,2})(?::(\\d{2}))?$").matchEntire(s) ?: return null
        val sign = if (m.groupValues[1] == "-") -1 else 1
        val h = m.groupValues[2].toIntOrNull() ?: return null
        val min = m.groupValues[3].toIntOrNull() ?: 0
        if (h > 14 || min > 59) return null
        return sign * (h * 60 + min)
    }

    private fun convertTimezone(arg: String): DevResult {
        val m = Regex("^(\\d{1,2}):(\\d{2})\\s+(\\S+)\\s+to\\s+(\\S+)$", RegexOption.IGNORE_CASE).matchEntire(arg.trim())
            ?: return DevResult("[err] usage: tz <HH:MM> <from> to <to>  (e.g. tz 14:30 ist to utc)")
        val hour = m.groupValues[1].toIntOrNull() ?: return DevResult("[err] invalid hour")
        val min = m.groupValues[2].toIntOrNull() ?: return DevResult("[err] invalid minute")
        if (hour !in 0..23 || min !in 0..59) return DevResult("[err] time must be 00:00..23:59")
        val fromTok = m.groupValues[3]
        val toTok = m.groupValues[4]
        val fromOff = parseTzOffsetMinutes(fromTok) ?: return DevResult("[err] unknown timezone: $fromTok")
        val toOff = parseTzOffsetMinutes(toTok) ?: return DevResult("[err] unknown timezone: $toTok")

        val total = hour * 60 + min - fromOff + toOff
        val dayShift = when {
            total < 0 -> " (-1d)"
            total >= 1440 -> " (+1d)"
            else -> ""
        }
        val norm = ((total % 1440) + 1440) % 1440
        val outH = norm / 60
        val outM = norm % 60
        val inStr = String.format(Locale.US, "%02d:%02d", hour, min)
        val outStr = String.format(Locale.US, "%02d:%02d", outH, outM)
        return DevResult("$inStr ${fromTok.uppercase(Locale.ROOT)}  ->  $outStr ${toTok.uppercase(Locale.ROOT)}$dayShift")
    }
}
