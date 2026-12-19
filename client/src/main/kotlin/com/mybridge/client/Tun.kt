package com.mybridge.client

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import com.mybridge.common.P
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.random.Random

/** یک جریان TCP که از طریق بلوتوث به میزبان وصل است. */
interface Tunnel {
    fun deliver(b: ByteArray)
    fun remoteClosed()
    fun abort()
}

private const val FIN = 0x01
private const val SYN = 0x02
private const val RST = 0x04
private const val PSH = 0x08
private const val ACK = 0x10
private const val MSS = 1360
private const val M32 = 0xFFFFFFFFL
private const val VPN_DNS = 0x0A4D0001 // 10.77.0.1

private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
private fun u16(b: ByteArray, i: Int) = (u8(b, i) shl 8) or u8(b, i + 1)
private fun i32(b: ByteArray, i: Int) = (u8(b, i) shl 24) or (u8(b, i + 1) shl 16) or (u8(b, i + 2) shl 8) or u8(b, i + 3)
private fun u32(b: ByteArray, i: Int): Long = i32(b, i).toLong() and M32
private fun p16(b: ByteArray, i: Int, v: Int) { b[i] = (v ushr 8).toByte(); b[i + 1] = v.toByte() }
private fun p32(b: ByteArray, i: Int, v: Long) {
    b[i] = (v ushr 24).toByte(); b[i + 1] = (v ushr 16).toByte(); b[i + 2] = (v ushr 8).toByte(); b[i + 3] = v.toByte()
}
private fun pi32(b: ByteArray, i: Int, v: Int) = p32(b, i, v.toLong() and M32)
private fun ipStr(ip: Int) = "${ip ushr 24}.${(ip ushr 16) and 255}.${(ip ushr 8) and 255}.${ip and 255}"
private fun add(a: Long, n: Int): Long = (a + n) and M32

private fun checksum(b: ByteArray, off: Int, len: Int, init: Long): Int {
    var s = init
    var i = off
    val end = off + len
    while (i + 1 < end) { s += (u8(b, i) shl 8) or u8(b, i + 1); i += 2 }
    if (i < end) s += u8(b, i) shl 8
    while ((s ushr 16) != 0L) s = (s and 0xFFFF) + (s ushr 16)
    return (s.inv() and 0xFFFF).toInt()
}

private fun newIp(proto: Int, src: Int, dst: Int, payloadLen: Int): ByteArray {
    val p = ByteArray(20 + payloadLen)
    p[0] = 0x45.toByte()
    p16(p, 2, p.size)
    p16(p, 6, 0x4000)
    p[8] = 64
    p[9] = proto.toByte()
    pi32(p, 12, src)
    pi32(p, 16, dst)
    p16(p, 10, checksum(p, 0, 20, 0))
    return p
}

private fun udpPacket(src: Int, sp: Int, dst: Int, dp: Int, pl: ByteArray): ByteArray {
    val p = newIp(17, src, dst, 8 + pl.size)
    p16(p, 20, sp); p16(p, 22, dp); p16(p, 24, 8 + pl.size)
    System.arraycopy(pl, 0, p, 28, pl.size)
    return p
}

private fun tcpPacket(
    src: Int, sp: Int, dst: Int, dp: Int, seq: Long, ack: Long, flags: Int,
    data: ByteArray?, off: Int, len: Int, mss: Boolean
): ByteArray {
    val hl = if (mss) 24 else 20
    val p = newIp(6, src, dst, hl + len)
    p16(p, 20, sp); p16(p, 22, dp); p32(p, 24, seq); p32(p, 28, ack)
    p[32] = ((hl / 4) shl 4).toByte()
    p[33] = flags.toByte()
    p16(p, 34, 65535)
    if (mss) { p[40] = 2; p[41] = 4; p16(p, 42, MSS) }
    if (data != null && len > 0) System.arraycopy(data, off, p, 20 + hl, len)
    val tl = hl + len
    val init = (src ushr 16).toLong() + (src and 0xFFFF) + (dst ushr 16) + (dst and 0xFFFF) + 6 + tl
    p16(p, 36, checksum(p, 20, tl, init))
    return p
}

/**
 * موتور VPN: بسته‌های IP برنامه‌ها را از tun می‌خواند و
 *  • اتصال‌های TCP را به صورت جریان روی بلوتوث به میزبان می‌فرستد،
 *  • پرس‌وجوهای DNS را از طریق میزبان جواب می‌دهد.
 * (UDP غیر از DNS و IPv6 پشتیبانی نمی‌شود؛ برنامه‌ها خودشان به TCP/IPv4 برمی‌گردند.)
 */
class TunEngine(private val out: FileOutputStream) {
    companion object {
        @Volatile var current: TunEngine? = null
    }

    private class DnsReq(val app: Int, val port: Int, val srv: Int, val name: String, val ts: Long)
    private class Q(val name: String, val type: Int, val end: Int)

    private val flows = ConcurrentHashMap<String, Flow>()
    private val ipNames = ConcurrentHashMap<Int, String>()
    private val dnsWait = ConcurrentHashMap<Int, DnsReq>()
    private val dnsIds = AtomicInteger(1)
    private val outLock = Any()
    @Volatile private var alive = true

    val activeFlows: Int get() = flows.size

    fun start(input: FileInputStream) {
        current = this
        thread(name = "tun-read", isDaemon = true) {
            val buf = ByteArray(32 * 1024)
            try {
                while (alive) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n > 0) onPacket(buf, n)
                }
            } catch (e: Exception) {
            }
        }
        thread(name = "tun-sweep", isDaemon = true) {
            while (alive) {
                try { Thread.sleep(10_000) } catch (e: InterruptedException) { break }
                val now = System.currentTimeMillis()
                for (f in flows.values) if (f.stale(now)) f.abort()
                for ((k, v) in dnsWait) if (now - v.ts > 15_000) dnsWait.remove(k)
                if (ipNames.size > 5000) ipNames.clear()
            }
        }
    }

    fun stop() {
        alive = false
        if (current === this) current = null
        abortAll()
    }

    fun abortAll() { for (f in flows.values) f.abort() }

    private fun write(p: ByteArray) {
        synchronized(outLock) { try { out.write(p) } catch (e: Exception) {} }
    }

    // ───────────── ورودی از tun ─────────────

    private fun onPacket(b: ByteArray, len: Int) {
        if (len < 20 || (u8(b, 0) ushr 4) != 4) return // فقط IPv4
        val ihl = (u8(b, 0) and 0xF) * 4
        val total = u16(b, 2)
        if (ihl < 20 || total > len || total < ihl) return
        if ((u16(b, 6) and 0x3FFF) != 0) return // قطعه‌قطعه (fragment) پشتیبانی نمی‌شود
        val proto = u8(b, 9)
        val src = i32(b, 12)
        val dst = i32(b, 16)
        when (proto) {
            6 -> tcp(b, ihl, total, src, dst)
            17 -> udp(b, ihl, total, src, dst)
        }
    }

    private fun reset(src: Int, sp: Int, dst: Int, dp: Int, flags: Int, seq: Long, ack: Long, plen: Int) {
        if ((flags and ACK) != 0) {
            write(tcpPacket(dst, dp, src, sp, ack, 0, RST, null, 0, 0, false))
        } else {
            val n = plen + (if ((flags and SYN) != 0) 1 else 0) + (if ((flags and FIN) != 0) 1 else 0)
            write(tcpPacket(dst, dp, src, sp, 0, add(seq, n), RST or ACK, null, 0, 0, false))
        }
    }

    private fun tcp(b: ByteArray, ihl: Int, total: Int, src: Int, dst: Int) {
        if (total - ihl < 20) return
        val sp = u16(b, ihl)
        val dp = u16(b, ihl + 2)
        val seq = u32(b, ihl + 4)
        val ack = u32(b, ihl + 8)
        val doff = (u8(b, ihl + 12) ushr 4) * 4
        val flags = u8(b, ihl + 13)
        val win = u16(b, ihl + 14)
        val po = ihl + doff
        val pl = total - po
        if (pl < 0) return
        val key = "$sp>$dst:$dp"
        val f = flows[key]
        if ((flags and SYN) != 0 && (flags and ACK) == 0) {
            if (f == null) newFlow(key, src, sp, dst, dp, seq, flags, ack)
            return
        }
        if (f == null) {
            if ((flags and RST) == 0) reset(src, sp, dst, dp, flags, seq, ack, pl)
            return
        }
        f.onSegment(seq, ack, flags, win, b, po, pl)
    }

    private fun newFlow(key: String, src: Int, sp: Int, dst: Int, dp: Int, seq: Long, flags: Int, ack: Long) {
        val conn = ClientService.conn
        if (conn == null || dst == VPN_DNS) { // مثلاً DNS روی TLS؛ سریع رد کن تا برنامه به DNS معمولی برگردد
            reset(src, sp, dst, dp, flags, seq, ack, 0)
            return
        }
        val id = conn.nextId()
        val f = Flow(key, src, sp, dst, dp, id, add(seq, 1), Random.nextLong() and M32)
        flows[key] = f
        conn.tunnels[id] = f
        conn.pending[id] = { ok -> f.onOpened(ok) }
        val name = ipNames[dst] ?: ipStr(dst)
        Hub.io.execute {
            try { conn.ch.send(P.OPEN, id, "$name:$dp".toByteArray(Charsets.UTF_8)) } catch (e: Exception) { f.abort() }
        }
    }

    // ───────────── DNS ─────────────

    private fun udp(b: ByteArray, ihl: Int, total: Int, src: Int, dst: Int) {
        if (total - ihl < 8) return
        val sp = u16(b, ihl)
        val dp = u16(b, ihl + 2)
        if (dp != 53) return // بقیه‌ی UDP (مثل QUIC) دور ریخته می‌شود
        val plen = minOf(u16(b, ihl + 4), total - ihl) - 8
        if (plen <= 12) return
        val q = b.copyOfRange(ihl + 8, ihl + 8 + plen)
        val pq = parseQuestion(q) ?: return
        if (pq.type == 28) { // AAAA: جواب خالی تا برنامه‌ها IPv4 را امتحان کنند
            val r = q.copyOf(pq.end)
            p16(r, 2, 0x8180); p16(r, 4, 1); p16(r, 6, 0); p16(r, 8, 0); p16(r, 10, 0)
            write(udpPacket(dst, 53, src, sp, r))
            return
        }
        val conn = ClientService.conn ?: return
        val id = dnsIds.getAndIncrement()
        dnsWait[id] = DnsReq(src, sp, dst, pq.name, System.currentTimeMillis())
        Hub.io.execute { try { conn.ch.send(P.DNS, id, q) } catch (e: Exception) {} }
    }

    /** پاسخ DNS از میزبان رسید. */
    fun onDnsReply(id: Int, r: ByteArray) {
        val req = dnsWait.remove(id) ?: return
        learn(r, req.name)
        write(udpPacket(req.srv, 53, req.app, req.port, r))
    }

    private fun skipName(b: ByteArray, start: Int): Int {
        var o = start
        while (true) {
            val l = u8(b, o)
            if (l == 0) return o + 1
            if ((l and 0xC0) == 0xC0) return o + 2
            o += l + 1
        }
    }

    private fun parseQuestion(q: ByteArray): Q? {
        try {
            if (u16(q, 4) < 1) return null
            var o = 12
            val sb = StringBuilder()
            while (true) {
                val l = u8(q, o)
                if (l == 0) { o++; break }
                if ((l and 0xC0) != 0) return null
                if (sb.isNotEmpty()) sb.append('.')
                sb.append(String(q, o + 1, l, Charsets.ISO_8859_1))
                o += l + 1
            }
            return Q(sb.toString().lowercase(), u16(q, o), o + 4)
        } catch (e: Exception) {
            return null
        }
    }

    /** آدرس‌های A را با نام دامنه به خاطر می‌سپارد تا میزبان با نام وصل شود (برای مسیر مستقیم و CDN). */
    private fun learn(r: ByteArray, name: String) {
        try {
            val qd = u16(r, 4)
            val an = u16(r, 6)
            var o = 12
            repeat(qd) { o = skipName(r, o) + 4 }
            repeat(an) {
                o = skipName(r, o)
                val t = u16(r, o)
                val rl = u16(r, o + 8)
                if (t == 1 && rl == 4) ipNames[i32(r, o + 10)] = name
                o += 10 + rl
            }
        } catch (e: Exception) {
        }
    }

    // ───────────── یک اتصال TCP ─────────────

    private inner class Flow(
        val key: String, val app: Int, val ap: Int, val dst: Int, val dp: Int, val id: Int,
        var rcvNxt: Long, isn: Long
    ) : Tunnel {
        private var sndNxt = isn
        private var sndUna = isn
        private var wnd = 65535
        private var state = 0 // 0: در حال باز شدن، 1: برقرار
        private val outq = java.util.ArrayDeque<ByteArray>()
        private var curOff = 0
        private var hostClosed = false
        private var finSent = false
        private var appFin = false
        private var done = false
        private var last = System.currentTimeMillis()
        private val born = last

        private fun seg(seq: Long, ack: Long, flags: Int, data: ByteArray?, off: Int, len: Int, mss: Boolean = false) {
            write(tcpPacket(dst, dp, app, ap, seq, ack, flags, data, off, len, mss))
        }

        fun stale(now: Long): Boolean = (state == 0 && now - born > 25_000) || now - last > 180_000

        fun onOpened(ok: Boolean) {
            synchronized(this) {
                if (done) return
                if (!ok) {
                    seg(0, rcvNxt, RST or ACK, null, 0, 0)
                    teardown(false)
                    return
                }
                state = 1
                seg(sndNxt, rcvNxt, SYN or ACK, null, 0, 0, true)
                sndNxt = add(sndNxt, 1)
                last = System.currentTimeMillis()
            }
        }

        fun onSegment(seq: Long, ack: Long, flags: Int, win: Int, b: ByteArray, off: Int, len: Int) {
            synchronized(this) {
                if (done) return
                last = System.currentTimeMillis()
                if ((flags and RST) != 0) { teardown(true); return }
                if (state == 0) return
                if ((flags and ACK) != 0) {
                    val adv = (ack - sndUna) and M32
                    val inflight = (sndNxt - sndUna) and M32
                    if (adv in 1..inflight) sndUna = ack
                    wnd = win
                }
                var needAck = false
                var dOff = off
                var dLen = len
                if (len > 0) {
                    val rel = (seq - rcvNxt) and M32
                    if (rel == 0L) {
                        // به ترتیب
                    } else {
                        val behind = (rcvNxt - seq) and M32
                        if (behind in 1 until len.toLong()) { // هم‌پوشانی جزئی
                            dOff += behind.toInt(); dLen -= behind.toInt()
                        } else {
                            dLen = 0 // تکراری یا جلوتر از انتظار: فقط ACK
                            needAck = true
                        }
                    }
                    if (dLen > 0) {
                        if (!forward(b, dOff, dLen)) return
                        rcvNxt = add(rcvNxt, dLen)
                        needAck = true
                    }
                }
                if ((flags and FIN) != 0 && !appFin && add(seq, len) == rcvNxt) {
                    appFin = true
                    rcvNxt = add(rcvNxt, 1)
                    needAck = true
                    sendClose()
                    hostClosed = true // دیگر داده‌ی جدیدی نمی‌فرستیم؛ بعد از خالی شدن صف FIN می‌دهیم
                }
                if (needAck) seg(sndNxt, rcvNxt, ACK, null, 0, 0)
                pump()
                if (finSent && appFin && sndUna == sndNxt) teardown(false)
            }
        }

        private fun forward(b: ByteArray, off: Int, len: Int): Boolean {
            val conn = ClientService.conn
            if (conn == null) { abort2(); return false }
            try {
                var o = off
                var left = len
                while (left > 0) {
                    val n = minOf(left, P.CHUNK)
                    conn.ch.send(P.DATA, id, b.copyOfRange(o, o + n))
                    o += n
                    left -= n
                }
            } catch (e: Exception) {
                abort2()
                return false
            }
            return true
        }

        private fun sendClose() {
            val conn = ClientService.conn ?: return
            try { conn.ch.send(P.CLOSE, id) } catch (e: Exception) {}
        }

        /** داده‌ی رسیده از میزبان را در صف می‌گذارد و می‌فرستد. */
        private fun pump() {
            if (state != 1 || done) return
            while (true) {
                val head = outq.peekFirst() ?: break
                val inflight = ((sndNxt - sndUna) and M32).toInt()
                val room = wnd - inflight
                if (room <= 0) break
                val n = minOf(head.size - curOff, room, MSS)
                seg(sndNxt, rcvNxt, PSH or ACK, head, curOff, n)
                sndNxt = add(sndNxt, n)
                curOff += n
                if (curOff >= head.size) { outq.pollFirst(); curOff = 0 }
            }
            if (outq.isEmpty() && hostClosed && !finSent) {
                seg(sndNxt, rcvNxt, FIN or ACK, null, 0, 0)
                sndNxt = add(sndNxt, 1)
                finSent = true
            }
        }

        override fun deliver(b: ByteArray) {
            synchronized(this) {
                if (done) return
                outq.addLast(b)
                pump()
            }
        }

        override fun remoteClosed() {
            synchronized(this) {
                if (done) return
                hostClosed = true
                pump()
            }
        }

        override fun abort() {
            synchronized(this) {
                if (done) return
                seg(sndNxt, rcvNxt, RST or ACK, null, 0, 0)
                teardown(true)
            }
        }

        private fun abort2() {
            seg(sndNxt, rcvNxt, RST or ACK, null, 0, 0)
            teardown(true)
        }

        private fun teardown(notifyHost: Boolean) {
            if (done) return
            done = true
            flows.remove(key)
            val conn = ClientService.conn
            conn?.tunnels?.remove(id)
            conn?.pending?.remove(id)
            if (notifyHost && !appFin) {
                try { conn?.ch?.send(P.CLOSE, id) } catch (e: Exception) {}
            }
        }
    }
}

/**
 * VPN محلی: تمام ترافیک IPv4 برنامه‌ها را می‌گیرد و به TunEngine می‌دهد.
 * اینترنت واقعی از گوشی میزبان (از طریق بلوتوث) می‌آید.
 */
class BridgeVpn : VpnService() {
    private var pfd: ParcelFileDescriptor? = null
    private var engine: TunEngine? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") {
            stopVpn()
            stopSelf()
            return START_NOT_STICKY
        }
        startVpn()
        return START_STICKY
    }

    private fun startVpn() {
        if (pfd != null) return
        try {
            val p = Builder()
                .setSession("Bridge")
                .setMtu(1400)
                .addAddress("10.77.0.2", 32)
                .addRoute("0.0.0.0", 0)
                .addAddress("fd00:77::2", 128)
                .addRoute("::", 0) // IPv6 دور ریخته می‌شود تا برنامه‌ها IPv4 را امتحان کنند
                .addDnsServer("10.77.0.1")
                .establish()
            if (p == null) { Hub.fire("error:VPN ساخته نشد"); return }
            pfd = p
            val e = TunEngine(FileOutputStream(p.fileDescriptor))
            engine = e
            e.start(FileInputStream(p.fileDescriptor))
            Hub.vpnOn = true
            Hub.fire("vpn")
        } catch (e: Exception) {
            Hub.fire("error:VPN: ${e.message}")
        }
    }

    private fun stopVpn() {
        engine?.stop()
        engine = null
        try { pfd?.close() } catch (e: Exception) {}
        pfd = null
        Hub.vpnOn = false
        Hub.fire("vpn")
    }

    override fun onRevoke() { stopVpn(); super.onRevoke() }
    override fun onDestroy() { stopVpn(); super.onDestroy() }
}
