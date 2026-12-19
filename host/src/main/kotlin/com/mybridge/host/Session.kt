package com.mybridge.host

import android.annotation.SuppressLint
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.net.DnsResolver
import android.os.Handler
import android.os.Looper
import com.mybridge.common.Auth
import com.mybridge.common.FrameChannel
import com.mybridge.common.P
import com.mybridge.common.SocketStream
import com.mybridge.common.b64
import com.mybridge.common.json
import com.mybridge.common.unb64
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** یک نشست فعال با گوشی مشتری. */
@SuppressLint("MissingPermission")
class Session(private val ctx: Context, private val sock: BluetoothSocket) {
    val ch = FrameChannel(sock.inputStream, sock.outputStream)
    @Volatile var authed = false
    @Volatile var peerName = ""
    private val streams = ConcurrentHashMap<Int, SocketStream>()
    @Volatile private var closed = false

    fun run() {
        peerName = try { sock.remoteDevice.name ?: sock.remoteDevice.address } catch (ignored: Exception) { "" }
        val wd = Handler(Looper.getMainLooper())
        val kill = Runnable { if (!authed) close() }
        wd.postDelayed(kill, 10_000)
        try {
            val code = HostPrefs.code(ctx)
            val nH = Auth.nonce()
            ch.sendCtrl(JSONObject().put("t", "challenge").put("n", b64(nH)))

            val f = ch.read()
            val o = f.json()
            if (f.type != P.CTRL || o.optString("t") != "auth") throw IOException("bad hello")
            val nC = unb64(o.getString("n"))
            val m = unb64(o.getString("m"))
            if (!Auth.eq(m, Auth.mac(code, "C".toByteArray(), nH, nC))) {
                BridgeService.authFailed(ctx)
                throw IOException("auth failed")
            }
            ch.sendCtrl(JSONObject().put("t", "auth_ok").put("m", b64(Auth.mac(code, "H".toByteArray(), nC, nH))))
            authed = true
            wd.removeCallbacks(kill)
            BridgeService.onAuthed(this)

            while (true) {
                val fr = ch.read()
                when (fr.type) {
                    P.CTRL -> {
                        val msg = fr.json()
                        BridgeService.io.execute { Commands.handle(ctx, this, msg) }
                    }
                    P.OPEN -> openStream(fr.id, String(fr.payload, Charsets.UTF_8))
                    P.DATA -> streams[fr.id]?.deliver(fr.payload)
                    P.CLOSE -> streams[fr.id]?.remoteClosed()
                    P.DNS -> dns(fr.id, fr.payload)
                }
            }
        } catch (ignored: Exception) {
        } finally {
            wd.removeCallbacks(kill)
            close()
            BridgeService.onClosed(this)
        }
    }

    private fun openStream(id: Int, target: String) {
        BridgeService.io.execute {
            try {
                val s = Outbound.connect(ctx, target)
                val st = SocketStream(id, s, ch) { streams.remove(it) }
                streams[id] = st
                ch.send(P.OPENED, id, byteArrayOf(1))
                st.start()
            } catch (ignored: Exception) {
                try { ch.send(P.OPENED, id, byteArrayOf(0)) } catch (ignored: Exception) {}
            }
        }
    }

    /** پرس‌وجوی DNS مشتری را با تنظیم DNS خود گوشی میزبان جواب می‌دهد. */
    private fun dns(id: Int, query: ByteArray) {
        try {
            DnsResolver.getInstance().rawQuery(
                null, query, DnsResolver.FLAG_EMPTY, BridgeService.io, null,
                object : DnsResolver.Callback<ByteArray> {
                    override fun onAnswer(answer: ByteArray, rcode: Int) {
                        try { ch.send(P.DNS, id, answer) } catch (ignored: Exception) {}
                    }

                    override fun onError(error: DnsResolver.DnsException) {}
                }
            )
        } catch (ignored: Exception) {
        }
    }

    val activeStreams: Int get() = streams.size

    fun close() {
        if (closed) return
        closed = true
        streams.values.forEach { it.finish(false) }
        try { sock.close() } catch (ignored: Exception) {}
    }
}
