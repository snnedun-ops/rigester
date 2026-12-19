package com.mybridge.host

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.mybridge.common.Th
import com.mybridge.common.addv
import com.mybridge.common.button
import com.mybridge.common.card
import com.mybridge.common.dp
import com.mybridge.common.ghost
import com.mybridge.common.input
import com.mybridge.common.label
import com.mybridge.common.lp
import com.mybridge.common.muted
import com.mybridge.common.oval
import com.mybridge.common.toast
import com.mybridge.common.vbox

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var peer: TextView
    private lateinit var dot: View
    private lateinit var codeView: TextView
    private lateinit var direct: EditText
    private lateinit var labStatus: TextView
    private val h = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { refresh(); h.postDelayed(this, 1000) }
    }

    private val perms: Array<String> by lazy {
        val l = mutableListOf(
            Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS, Manifest.permission.SEND_SMS,
            Manifest.permission.READ_CONTACTS, Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_PHONE_STATE, Manifest.permission.CALL_PHONE,
            Manifest.permission.ANSWER_PHONE_CALLS
        )
        if (Build.VERSION.SDK_INT >= 31) {
            l += Manifest.permission.BLUETOOTH_CONNECT
            l += Manifest.permission.BLUETOOTH_ADVERTISE
        }
        if (Build.VERSION.SDK_INT >= 33) l += Manifest.permission.POST_NOTIFICATIONS
        l.toTypedArray()
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = Th.primaryDark
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.setBackgroundColor(Th.bg)

        // سربرگ
        val header = LinearLayout(this)
        header.orientation = LinearLayout.VERTICAL
        header.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Th.primary, Th.primaryDark))
        header.setPadding(dp(20), dp(18), dp(20), dp(22))
        header.addView(label("Bridge  ·  میزبان", 22f, true, Color.WHITE))
        header.addView(label("گوشی سیم‌کارت‌دار", 13f, false, Color.parseColor("#D9D9FF")))
        root.addView(header, lp())

        val sv = ScrollView(this)
        val box = vbox(14)
        sv.addView(box)
        root.addView(sv, lp(com.mybridge.common.MATCH, 0, 1f))

        // وضعیت
        val st = card()
        val row = LinearLayout(this)
        row.gravity = Gravity.CENTER_VERTICAL
        dot = View(this)
        dot.background = oval(Th.bad)
        row.addView(dot, lp(dp(12), dp(12)))
        status = label("", 16f, true)
        row.addView(status, lp(0, com.mybridge.common.WRAP, 1f).apply { marginStart = dp(10) })
        st.addView(row, lp())
        peer = muted("")
        st.addView(peer)
        box.addv(st, 0)

        // کد
        val cc = card()
        cc.addView(muted("کد جفت‌سازی (روی گوشی دوم وارد کنید)"))
        codeView = label(HostPrefs.code(this), 34f, true, Th.primary)
        codeView.letterSpacing = 0.15f
        cc.addView(codeView)
        cc.addv(ghost("ساخت کد جدید") { codeView.text = HostPrefs.newCode(this) })
        box.addv(cc)

        // راه‌اندازی
        val c1 = card()
        c1.addView(label("راه‌اندازی", 16f, true))
        c1.addv(button("۱) دادن مجوزها") { requestPermissions(perms, 1) })
        c1.addv(ghost("۲) جفت‌سازی بلوتوث (قابل‌مشاهده شدن)") {
            startActivity(
                Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                    .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
            )
        })
        c1.addv(ghost("تنظیمات بلوتوث") { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) })
        c1.addv(ghost("۳) معافیت از بهینه‌سازی باتری") {
            val pm = getSystemService(PowerManager::class.java)
            if (!pm.isIgnoringBatteryOptimizations(packageName))
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            else toast("قبلاً معاف شده")
        })
        box.addv(c1)

        // سرویس
        val c2 = card()
        c2.addView(label("سرویس", 16f, true))
        val r2 = LinearLayout(this)
        r2.addView(button("شروع") { startForegroundService(Intent(this, BridgeService::class.java)) }, lp(0, com.mybridge.common.WRAP, 1f).apply { marginEnd = dp(6) })
        r2.addView(button("توقف", Th.bad) { stopService(Intent(this, BridgeService::class.java)) }, lp(0, com.mybridge.common.WRAP, 1f).apply { marginStart = dp(6) })
        c2.addv(r2)
        box.addv(c2)

        // آزمایش صدای مکالمه
        val c4 = card()
        c4.addView(label("صدای مکالمه (آزمایشی)", 16f, true))
        c4.addView(muted("برای انتقال صدای تماس به گوشی دوم، اول باید ببینیم این گوشی چه چیزهایی را اجازه می‌دهد. به Shizuku نیاز دارد."))
        labStatus = label("", 14f, true, Th.primary)
        c4.addView(labStatus)
        c4.addv(ghost("۱) نصب / باز کردن Shizuku") {
            val i = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/RikkaApps/Shizuku/releases"))
            startActivity(i)
        })
        c4.addv(ghost("۲) درخواست مجوز از Shizuku") { AudioLab.requestPermission() })
        val report = label("", 12f, false, Th.text)
        report.setTextIsSelectable(true)
        c4.addv(button("۳) اجرای آزمایش (وسط یک تماس جواب‌داده‌شده)") {
            report.text = "در حال آزمایش… حدود ۱۵ ثانیه صبر کنید و تماس را قطع نکنید."
            AudioLab.runProbe(applicationContext) { txt -> runOnUiThread { report.text = txt } }
        })
        c4.addv(report)
        c4.addv(ghost("کپی گزارش") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("report", report.text))
            toast("کپی شد")
        })
        box.addv(c4)

        // مسیر مستقیم
        val c3 = card()
        c3.addView(label("مسیر مستقیم (اختیاری)", 16f, true))
        c3.addView(muted("اگر روی این گوشی VPN روشن است، سایت‌های .ir و دامنه‌های فهرست زیر بدون VPN باز می‌شوند."))
        val sw = Switch(this)
        sw.text = "فعال"
        sw.isChecked = HostPrefs.directEnabled(this)
        sw.setOnCheckedChangeListener { _, v -> HostPrefs.setDirectEnabled(this, v) }
        c3.addv(sw)
        direct = input("هر خط یک دامنه، مثل digikala.com")
        direct.setText(HostPrefs.directList(this))
        direct.minLines = 4
        direct.gravity = Gravity.TOP
        direct.textSize = 13f
        c3.addv(direct)
        c3.addv(ghost("ذخیره فهرست") {
            HostPrefs.setDirectList(this, direct.text.toString())
            toast("ذخیره شد")
        })
        box.addv(c3)

        setContentView(root)
    }

    override fun onStart() { super.onStart(); h.post(tick) }
    override fun onStop() { super.onStop(); h.removeCallbacks(tick) }

    private fun refresh() {
        val s = BridgeService.session
        val missing = perms.count { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        val connected = s != null && s.authed
        dot.background = oval(if (connected) Th.ok else if (BridgeService.running) Th.primary else Th.bad)
        status.text = if (connected) "گوشی دوم متصل است" else if (BridgeService.running) "منتظر اتصال…" else "سرویس خاموش است"
        peer.text = buildString {
            if (connected) append("${s!!.peerName} — جریان‌های باز: ${s.activeStreams}")
            if (missing > 0) { if (isNotEmpty()) append("\n"); append("⚠ $missing مجوز هنوز داده نشده") }
        }
        peer.visibility = if (peer.text.isEmpty()) View.GONE else View.VISIBLE
        codeView.text = HostPrefs.code(this)
        labStatus.text = "وضعیت: " + AudioLab.status()
    }
}
