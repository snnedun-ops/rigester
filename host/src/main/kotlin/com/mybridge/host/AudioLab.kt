package com.mybridge.host

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Parcel
import rikka.shizuku.Shizuku
import kotlin.concurrent.thread

/** اتصال به Shizuku و اجرای آزمایش صدا داخل پردازش shell. */
object AudioLab {
    private const val REQ = 4242
    @Volatile private var binder: IBinder? = null
    @Volatile private var binding = false

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) { binder = service; binding = false }
        override fun onServiceDisconnected(name: ComponentName) { binder = null; binding = false }
    }

    fun status(): String = try {
        when {
            !Shizuku.pingBinder() -> "Shizuku اجرا نیست"
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> "Shizuku اجرا است، مجوز داده نشده"
            binder == null -> "آماده (هنوز به سرویس وصل نشده)"
            else -> "آماده و وصل"
        }
    } catch (t: Throwable) { "Shizuku در دسترس نیست" }

    fun requestPermission() {
        try { if (Shizuku.pingBinder()) Shizuku.requestPermission(REQ) } catch (t: Throwable) {}
    }

    private fun bind(ctx: Context) {
        if (binder != null || binding) return
        binding = true
        val args = Shizuku.UserServiceArgs(ComponentName(ctx.packageName, ProbeService::class.java.name))
            .processNameSuffix("probe").daemon(false).version(1)
        Shizuku.bindUserService(args, conn)
    }

    /** آزمایش را اجرا می‌کند و گزارش را به cb می‌دهد (روی thread پس‌زمینه). */
    fun runProbe(ctx: Context, cb: (String) -> Unit) {
        thread(isDaemon = true) {
            try {
                if (!Shizuku.pingBinder()) { cb("Shizuku اجرا نیست."); return@thread }
                if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) { cb("اول مجوز Shizuku را بدهید."); return@thread }
                bind(ctx)
                var waited = 0
                while (binder == null && waited < 100) { Thread.sleep(100); waited++ }
                val b = binder
                if (b == null) { cb("اتصال به سرویس shell برقرار نشد."); return@thread }
                val d = Parcel.obtain()
                val r = Parcel.obtain()
                try {
                    b.transact(1, d, r, 0)
                    r.readException()
                    cb(r.readString() ?: "گزارش خالی")
                } finally {
                    d.recycle(); r.recycle()
                }
            } catch (t: Throwable) {
                cb("خطا: ${t.javaClass.simpleName}: ${t.message}")
            }
        }
    }
}
