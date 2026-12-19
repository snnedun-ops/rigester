package com.mybridge.host

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.mybridge.common.P
import org.json.JSONObject
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/** سرویس پیش‌زمینه‌ی میزبان: روی بلوتوث منتظر اتصال گوشی مشتری می‌ماند. */
@SuppressLint("MissingPermission")
class BridgeService : Service() {

    companion object {
        val io: ExecutorService = Executors.newCachedThreadPool()
        @Volatile var session: Session? = null
        @Volatile var running = false
        private val pending = ArrayDeque<JSONObject>()
        private var failures = 0

        /** پیام را به مشتری می‌فرستد؛ اگر وصل نیست تا ۵۰ پیام در صف می‌ماند. */
        fun push(ctx: Context, o: JSONObject) {
            val s = session
            if (s != null && s.authed) {
                io.execute { try { s.ch.sendCtrl(o) } catch (ignored: Exception) {} }
            } else {
                synchronized(pending) {
                    if (pending.size >= 50) pending.removeFirst()
                    pending.addLast(o)
                }
                if (!running) {
                    try { ctx.startForegroundService(Intent(ctx, BridgeService::class.java)) } catch (ignored: Exception) {}
                }
            }
        }

        fun onAuthed(s: Session) {
            failures = 0
            synchronized(pending) {
                while (pending.isNotEmpty()) {
                    try { s.ch.sendCtrl(pending.removeFirst()) } catch (ignored: Exception) { break }
                }
            }
        }

        /** بعد از ۵ بار کد اشتباه، کد جفت‌سازی عوض می‌شود تا حدس زدن ممکن نباشد. */
        fun authFailed(ctx: Context) {
            failures++
            if (failures >= 5) { HostPrefs.newCode(ctx); failures = 0 }
        }

        fun onClosed(s: Session) { if (session === s) session = null }
    }

    private var server: BluetoothServerSocket? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("svc", "وضعیت اتصال", NotificationManager.IMPORTANCE_LOW))
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "svc")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Bridge میزبان فعال است")
            .setContentText("منتظر اتصال گوشی دوم از طریق بلوتوث")
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        if (!running) {
            running = true
            thread(name = "accept", isDaemon = true) { acceptLoop() }
        }
        return START_STICKY
    }

    private fun acceptLoop() {
        while (running) {
            try {
                val adapter = getSystemService(BluetoothManager::class.java).adapter
                if (adapter == null || !adapter.isEnabled) { Thread.sleep(3000); continue }
                val srv = adapter.listenUsingRfcommWithServiceRecord("MyBridge", P.SERVICE_UUID)
                server = srv
                try {
                    while (running) {
                        val s = srv.accept()
                        // فقط دستگاه‌هایی که قبلاً در تنظیمات بلوتوث جفت شده‌اند
                        if (s.remoteDevice.bondState != BluetoothDevice.BOND_BONDED) { s.close(); continue }
                        session?.close()
                        val sess = Session(applicationContext, s)
                        session = sess
                        io.execute { sess.run() }
                    }
                } finally {
                    try { srv.close() } catch (ignored: Exception) {}
                }
            } catch (ignored: Exception) {
                try { Thread.sleep(2000) } catch (ignored: InterruptedException) {}
            }
        }
    }

    override fun onDestroy() {
        running = false
        try { server?.close() } catch (ignored: Exception) {}
        session?.close()
        session = null
        super.onDestroy()
    }
}
