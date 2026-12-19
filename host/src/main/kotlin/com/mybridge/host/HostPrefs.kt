package com.mybridge.host

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.mybridge.common.Auth
import java.net.InetSocketAddress
import java.net.Socket

object HostPrefs {
    private fun sp(c: Context) = c.getSharedPreferences("host", Context.MODE_PRIVATE)

    fun code(c: Context): String {
        var v = sp(c).getString("code", null)
        if (v == null) v = newCode(c)
        return v
    }

    fun newCode(c: Context): String {
        val v = Auth.newCode()
        sp(c).edit().putString("code", v).apply()
        return v
    }

    fun directEnabled(c: Context) = sp(c).getBoolean("direct", false)
    fun setDirectEnabled(c: Context, v: Boolean) = sp(c).edit().putBoolean("direct", v).apply()

    fun directList(c: Context): String = sp(c).getString("direct_list", "") ?: ""
    fun setDirectList(c: Context, v: String) = sp(c).edit().putString("direct_list", v).apply()
}

/**
 * اتصال خروجی میزبان به اینترنت.
 * اگر «مسیر مستقیم» روشن باشد، دامنه‌های فهرست (و همه‌ی دامنه‌های .ir) از شبکه‌ای بدون VPN وصل می‌شوند؛
 * یعنی اگر روی گوشی میزبان VPN روشن است، سایت‌های داخلی بدون VPN باز می‌شوند.
 */
object Outbound {
    @Volatile private var cacheRaw: String? = null
    @Volatile private var cacheSet: Set<String> = emptySet()

    private fun domains(raw: String): Set<String> {
        if (raw === cacheRaw || raw == cacheRaw) return cacheSet
        val s = raw.lineSequence().map { it.trim().lowercase() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }.toHashSet()
        cacheSet = s
        cacheRaw = raw
        return s
    }

    private fun isDirect(host: String, set: Set<String>): Boolean {
        val h = host.lowercase()
        if (h.endsWith(".ir")) return true
        if (h in set) return true
        for (i in h.indices) if (h[i] == '.' && h.substring(i + 1) in set) return true
        return false
    }

    @Suppress("DEPRECATION")
    private fun nonVpnNetwork(ctx: Context): Network? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        return cm.allNetworks.firstOrNull { n ->
            val c = cm.getNetworkCapabilities(n)
            c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        }
    }

    fun connect(ctx: Context, target: String): Socket {
        val i = target.lastIndexOf(':')
        if (i <= 0) throw IllegalArgumentException("bad target")
        val host = target.substring(0, i).trim('[', ']')
        val port = target.substring(i + 1).toInt()
        val direct = HostPrefs.directEnabled(ctx) && isDirect(host, domains(HostPrefs.directList(ctx)))
        val net = if (direct) nonVpnNetwork(ctx) else null
        val s: Socket
        if (net != null) {
            val addr = net.getAllByName(host)[0]
            s = net.socketFactory.createSocket()
            s.connect(InetSocketAddress(addr, port), 10_000)
        } else {
            s = Socket()
            s.connect(InetSocketAddress(host, port), 10_000)
        }
        s.tcpNoDelay = true
        return s
    }
}
