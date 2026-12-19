package com.mybridge.client

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.mybridge.common.Auth
import com.mybridge.common.Frame
import com.mybridge.common.FrameChannel
import com.mybridge.common.P
import com.mybridge.common.b64
import com.mybridge.common.json
import com.mybridge.common.unb64
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** یک اتصال فعال به میزبان. */
class Conn(val ch: FrameChannel, private val sock: BluetoothSocket) {
    val tunnels = ConcurrentHashMap<Int, Tunnel>()
    val pending = ConcurrentHashMap<Int, (Boolean) -> Unit>()
    private val ids = AtomicInteger(1)
    fun nextId(): Int = ids.getAndIncrement()

    fun close() {
        TunEngine.current?.abortAll()
        tunnels.clear()
        pending.values.forEach { it(false) }
        pending.clear()
        try { sock.close() } catch (e: Exception) {}
    }
}

/** سرویس پیش‌زمینه‌ی مشتری: اتصال بلوتوث را زنده نگه می‌دارد و دوباره وصل می‌شود. */
@SuppressLint("MissingPermission")
class ClientService : Service() {

    companion object {
        @Volatile var conn: Conn? = null
        @Volatile var running = false

        fun reconnect() { conn?.close() }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Notif.channels(this)
        when (intent?.action) {
            "answer" -> Hub.send(JSONObject().put("t", "call_answer"))
            "end" -> Hub.send(JSONObject().put("t", "call_end"))
        }
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "svc")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Bridge مشتری")
            .setContentText(Hub.state)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        if (!running) {
            running = true
            thread(name = "client-loop", isDaemon = true) { loop() }
        }
        return START_STICKY
    }

    private fun loop() {
        var backoff = 2000L
        while (running) {
            val addr = ClientPrefs.addr(this)
            val code = ClientPrefs.code(this)
            if (addr.isBlank() || code.isBlank()) {
                Hub.setState("هنوز جفت نشده", false)
                sleep(2000)
                continue
            }
            var c: Conn? = null
            try {
                val adapter = getSystemService(BluetoothManager::class.java).adapter
                if (adapter == null || !adapter.isEnabled) throw IOException("بلوتوث خاموش است")
                Hub.setState("در حال اتصال به ${ClientPrefs.name(this)}…", false)
                val sock = adapter.getRemoteDevice(addr).createRfcommSocketToServiceRecord(P.SERVICE_UUID)
                sock.connect()
                val ch = FrameChannel(sock.inputStream, sock.outputStream)
                val wd = Handler(Looper.getMainLooper())
                val kill = Runnable { try { sock.close() } catch (e: Exception) {} }
                wd.postDelayed(kill, 10_000)
                try {
                    handshake(ch, code)
                } finally {
                    wd.removeCallbacks(kill)
                }
                c = Conn(ch, sock)
                conn = c
                backoff = 2000
                Hub.setState("متصل به ${ClientPrefs.name(this)}", true)
                Hub.requestAll()
                val mine = c
                thread(isDaemon = true, name = "status-poll") {
                    while (conn === mine) { sleep(30_000); if (conn === mine) Hub.request("get_status") }
                }
                readLoop(c)
            } catch (e: Exception) {
                Hub.setState("قطع: ${e.message ?: e.javaClass.simpleName}", false)
            } finally {
                c?.close()
                if (conn === c) conn = null
            }
            sleep(backoff)
            backoff = minOf(backoff * 2, 15_000)
        }
    }

    private fun handshake(ch: FrameChannel, code: String) {
        val f = ch.read()
        val o = f.json()
        if (f.type != P.CTRL || o.optString("t") != "challenge") throw IOException("پاسخ نامعتبر از میزبان")
        val nH = unb64(o.getString("n"))
        val nC = Auth.nonce()
        ch.sendCtrl(
            JSONObject().put("t", "auth").put("n", b64(nC))
                .put("m", b64(Auth.mac(code, "C".toByteArray(), nH, nC)))
        )
        val r = try { ch.read().json() } catch (e: IOException) { throw IOException("کد اشتباه است یا میزبان اتصال را بست") }
        if (r.optString("t") != "auth_ok" ||
            !Auth.eq(unb64(r.getString("m")), Auth.mac(code, "H".toByteArray(), nC, nH))
        ) throw IOException("میزبان تأیید نشد")
    }

    private fun readLoop(c: Conn) {
        while (true) {
            val f: Frame = c.ch.read()
            when (f.type) {
                P.CTRL -> Hub.onCtrl(applicationContext, f.json())
                P.OPENED -> c.pending.remove(f.id)?.invoke(f.payload.isNotEmpty() && f.payload[0] == 1.toByte())
                P.DATA -> c.tunnels[f.id]?.deliver(f.payload)
                P.CLOSE -> c.tunnels[f.id]?.remoteClosed()
                P.DNS -> TunEngine.current?.onDnsReply(f.id, f.payload)
            }
        }
    }

    private fun sleep(ms: Long) { try { Thread.sleep(ms) } catch (e: InterruptedException) {} }

    override fun onDestroy() {
        running = false
        conn?.close()
        conn = null
        super.onDestroy()
    }
}
