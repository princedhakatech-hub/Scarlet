package dev.scarlet.shell

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.SystemClock
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.Locale

/**
 * Pure zero-dependency offline/online Linux network utilities (`ip`, `net`, `dns`, `ping`).
 * Always invoke on a background thread (never UI thread!).
 */
object ScarletNetTools {
    private const val CONNECT_TIMEOUT_MS = 2500
    private val HOST_REGEX = Regex("^[A-Za-z0-9.:\\-_\\[\\]]{1,253}$")

    fun run(context: Context, actions: SystemActions, rawArg: String): String {
        val parts = rawArg.trim().split(Regex("\\s+"))
        val cmd = parts.getOrNull(0)?.lowercase(Locale.ROOT).orEmpty()
        return when (cmd) {
            "ip" -> formatIp(context)
            "net" -> formatNet(context, actions)
            "dns" -> {
                val host = parts.getOrNull(1).orEmpty()
                formatDns(host)
            }
            "ping" -> {
                val host = parts.getOrNull(1).orEmpty()
                val count = (parts.getOrNull(2)?.toIntOrNull() ?: 4).coerceIn(1, 6)
                formatPing(host, count)
            }
            else -> "[err] usage: net | ip | dns <host> | ping <host> [1..6]"
        }
    }

    private fun formatIp(context: Context): String {
        val sb = StringBuilder("local addresses:\n")
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val lp = runCatching { cm?.activeNetwork?.let { cm.getLinkProperties(it) } }.getOrNull()
        val ifaceName = lp?.interfaceName
        var found = 0
        if (lp != null) {
            for (la in lp.linkAddresses) {
                val addr = la.address ?: continue
                if (addr.isLoopbackAddress) continue
                val kind = if (addr is Inet4Address) "ipv4" else if (addr is Inet6Address) "ipv6" else "ip"
                val clean = addr.hostAddress?.substringBefore('%').orEmpty()
                sb.append("  ${ifaceName ?: "net"}  $kind  $clean/${la.prefixLength}\n")
                found++
            }
        }
        if (found == 0) {
            runCatching {
                val ifaces = NetworkInterface.getNetworkInterfaces()
                while (ifaces != null && ifaces.hasMoreElements()) {
                    val nif = ifaces.nextElement()
                    if (!nif.isUp || nif.isLoopback) continue
                    val addrs = nif.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val a = addrs.nextElement()
                        if (a.isLoopbackAddress) continue
                        val kind = if (a is Inet4Address) "ipv4" else "ipv6"
                        sb.append("  ${nif.name}  $kind  ${a.hostAddress?.substringBefore('%')}\n")
                        found++
                    }
                }
            }
        }
        if (found == 0) sb.append("  (offline — no active non-loopback IP)")
        return sb.toString().trimEnd()
    }

    private fun formatNet(context: Context, actions: SystemActions): String {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return "[err] connectivity service unavailable"
        val net = cm.activeNetwork ?: return "net: OFF (no active network)"
        val caps = cm.getNetworkCapabilities(net)
        val lp = runCatching { cm.getLinkProperties(net) }.getOrNull()
        val transport = actions.networkLabel()
        val validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        val metered = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) != true
        val dns = lp?.dnsServers?.mapNotNull { it.hostAddress?.substringBefore('%') }.orEmpty()
        val gateway = lp?.routes?.firstOrNull { it.isDefaultRoute && it.gateway != null }
            ?.gateway?.hostAddress?.substringBefore('%') ?: "n/a"
        val mtu = lp?.mtu ?: 0
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        val rxMb = if (rx >= 0L) String.format(Locale.US, "%.1f MB", rx / (1024.0 * 1024.0)) else "n/a"
        val txMb = if (tx >= 0L) String.format(Locale.US, "%.1f MB", tx / (1024.0 * 1024.0)) else "n/a"

        return buildString {
            appendLine("network status:")
            appendLine("  link       $transport  (${if (validated) "validated" else "unvalidated"}, ${if (metered) "metered" else "unmetered"})")
            appendLine("  iface      ${lp?.interfaceName ?: "n/a"}  •  mtu ${if (mtu > 0) mtu else "default"}")
            appendLine("  gateway    $gateway")
            appendLine("  dns        ${if (dns.isEmpty()) "n/a" else dns.take(3).joinToString(", ")}")
            append("  traffic    rx $rxMb  /  tx $txMb (since boot)")
        }
    }

    private fun formatDns(rawHost: String): String {
        val host = rawHost.trim().removePrefix("https://").removePrefix("http://").substringBefore('/')
        if (host.isEmpty() || !HOST_REGEX.matches(host)) {
            return "[err] usage: dns <host>"
        }
        return try {
            val t0 = SystemClock.elapsedRealtime()
            val addrs = InetAddress.getAllByName(host)
            val ms = SystemClock.elapsedRealtime() - t0
            if (addrs.isEmpty()) return "[err] no records for $host"
            val lines = addrs.take(8).joinToString("\n") { a ->
                val kind = if (a is Inet4Address) "A   " else "AAAA"
                "  $kind  ${a.hostAddress?.substringBefore('%')}"
            }
            "dns $host (${ms}ms):\n$lines"
        } catch (t: Throwable) {
            "[err] dns failed for $host: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    private fun formatPing(rawHost: String, count: Int): String {
        val host = rawHost.trim().removePrefix("https://").removePrefix("http://").substringBefore('/')
        if (host.isEmpty() || !HOST_REGEX.matches(host)) {
            return "[err] usage: ping <host> [1..6]"
        }
        val ip = try {
            InetAddress.getByName(host).hostAddress ?: host
        } catch (_: Throwable) {
            return "[err] cannot resolve host: $host"
        }

        val rtts = mutableListOf<Long>()
        val sb = StringBuilder("tcp-ping $host ($ip) x$count:\n")
        for (seq in 1..count) {
            val (ok, port, ms) = tcpProbe(ip)
            if (ok) {
                rtts.add(ms)
                sb.append("  seq=$seq port=$port time=${ms}ms\n")
            } else {
                sb.append("  seq=$seq timeout\n")
            }
            if (seq < count) runCatching { Thread.sleep(200L) }
        }
        val loss = ((count - rtts.size) * 100) / count
        if (rtts.isEmpty()) {
            sb.append("stats: $count sent, 0 ok, $loss% loss")
        } else {
            val min = rtts.minOrNull() ?: 0L
            val max = rtts.maxOrNull() ?: 0L
            val avg = rtts.sum() / rtts.size
            sb.append("stats: $count sent, ${rtts.size} ok, $loss% loss  •  min/avg/max = ${min}/${avg}/${max}ms")
        }
        return sb.toString()
    }

    private fun tcpProbe(ip: String): Triple<Boolean, Int, Long> {
        for (port in intArrayOf(443, 80)) {
            val t0 = SystemClock.elapsedRealtime()
            val ok = try {
                Socket().use { s ->
                    s.connect(InetSocketAddress(ip, port), CONNECT_TIMEOUT_MS)
                }
                true
            } catch (_: Throwable) {
                false
            }
            val dt = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
            if (ok) return Triple(true, port, dt)
        }
        return Triple(false, 443, 0L)
    }
}
