package com.mybridge.client

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import com.mybridge.common.MATCH
import com.mybridge.common.WRAP
import com.mybridge.common.Bubble
import com.mybridge.common.BubbleAdapter
import com.mybridge.common.Row
import com.mybridge.common.RowAdapter
import com.mybridge.common.Th
import com.mybridge.common.addv
import com.mybridge.common.button
import com.mybridge.common.card
import com.mybridge.common.dp
import com.mybridge.common.ghost
import com.mybridge.common.input
import com.mybridge.common.label
import com.mybridge.common.lp
import com.mybridge.common.makeRow
import com.mybridge.common.muted
import com.mybridge.common.oval
import com.mybridge.common.rounded
import com.mybridge.common.styleList
import com.mybridge.common.toast
import com.mybridge.common.vbox
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED && ClientPrefs.addr(ctx).isNotEmpty()) {
            try { ctx.startForegroundService(Intent(ctx, ClientService::class.java)) } catch (e: Exception) {}
        }
    }
}

private fun EditText.onChange(f: () -> Unit) {
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) { f() }
    })
}

class MainActivity : Activity() {
    private lateinit var content: FrameLayout
    private lateinit var dot: View
    private lateinit var stateTv: TextView
    private val navItems = ArrayList<LinearLayout>()
    private var refresher: ((String) -> Unit)? = null
    private var inThread = false
    private val hubListener: (String) -> Unit = { k -> onHub(k) }
    private val dateFmt = SimpleDateFormat("HH:mm  MM/dd", Locale.getDefault())

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = Th.primaryDark
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) perms += Manifest.permission.BLUETOOTH_CONNECT
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        val need = perms.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 1)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.setBackgroundColor(Th.bg)

        // سربرگ با وضعیت اتصال
        val header = LinearLayout(this)
        header.gravity = Gravity.CENTER_VERTICAL
        header.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Th.primary, Th.primaryDark))
        header.setPadding(dp(18), dp(14), dp(18), dp(14))
        header.addView(label("Bridge", 22f, true, Color.WHITE), lp(0, WRAP, 1f))
        val chip = LinearLayout(this)
        chip.gravity = Gravity.CENTER_VERTICAL
        chip.background = rounded(Color.parseColor("#33FFFFFF"), 20)
        chip.setPadding(dp(12), dp(6), dp(12), dp(6))
        dot = View(this)
        chip.addView(dot, lp(dp(9), dp(9)))
        stateTv = TextView(this)
        stateTv.textSize = 12f
        stateTv.setTextColor(Color.WHITE)
        stateTv.maxLines = 1
        stateTv.ellipsize = TextUtils.TruncateAt.END
        stateTv.maxWidth = dp(190)
        stateTv.setPadding(dp(8), 0, 0, 0)
        chip.addView(stateTv, lp(WRAP, WRAP))
        header.addView(chip, lp(WRAP, WRAP))
        root.addView(header, lp())

        content = FrameLayout(this)
        root.addView(content, lp(MATCH, 0, 1f))

        // نوار پایین
        val nav = LinearLayout(this)
        nav.setBackgroundColor(Color.WHITE)
        nav.elevation = dp(8).toFloat()
        nav.setPadding(dp(6), dp(6), dp(6), dp(6))
        val tabs = listOf("🔗" to "اتصال", "💬" to "پیامک", "📞" to "تماس", "👤" to "مخاطبین", "🌐" to "اینترنت")
        tabs.forEachIndexed { i, pair ->
            val item = LinearLayout(this)
            item.orientation = LinearLayout.VERTICAL
            item.gravity = Gravity.CENTER
            item.setPadding(0, dp(6), 0, dp(6))
            val ic = TextView(this)
            ic.text = pair.first
            ic.textSize = 19f
            ic.gravity = Gravity.CENTER
            item.addView(ic)
            val tx = TextView(this)
            tx.text = pair.second
            tx.textSize = 11f
            tx.gravity = Gravity.CENTER
            item.addView(tx)
            item.setOnClickListener { show(i) }
            nav.addView(item, lp(0, WRAP, 1f))
            navItems.add(item)
        }
        root.addView(nav, lp())
        setContentView(root)

        updateHeader()
        if (ClientPrefs.addr(this).isNotEmpty()) {
            startForegroundService(Intent(this, ClientService::class.java))
            show(1)
        } else show(0)
    }

    override fun onStart() { super.onStart(); Hub.listen(hubListener); updateHeader() }
    override fun onStop() { super.onStop(); Hub.unlisten(hubListener) }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (inThread) show(1) else super.onBackPressed()
    }

    private fun updateHeader() {
        dot.background = oval(if (Hub.connected) Th.ok else Th.bad)
        stateTv.text = if (Hub.connected) "متصل" else Hub.state
    }

    private fun onHub(k: String) {
        if (k == "state") updateHeader()
        refresher?.invoke(k)
        when {
            k == "sms_ok" -> toast("پیامک ارسال شد")
            k.startsWith("sms_fail:") -> toast("ارسال پیامک ناموفق: " + k.removePrefix("sms_fail:"))
            k.startsWith("error:") -> toast(k.removePrefix("error:"))
        }
    }

    private fun show(i: Int) {
        inThread = false
        refresher = null
        for ((idx, v) in navItems.withIndex()) {
            val sel = idx == i
            (v.getChildAt(1) as TextView).setTextColor(if (sel) Th.primary else Th.muted)
            v.getChildAt(0).alpha = if (sel) 1f else 0.55f
            v.background = if (sel) rounded(Th.soft, 12) else ColorDrawable(Color.TRANSPARENT)
        }
        content.removeAllViews()
        content.addView(
            when (i) {
                0 -> connView()
                1 -> smsView()
                2 -> callsView()
                3 -> contactsView()
                else -> netView()
            }
        )
    }

    // ───────────── سیم‌کارت ─────────────

    private fun simLabel(o: JSONObject): String {
        val n = o.optString("name")
        return "سیم ${o.optInt("slot")}" + (if (n.isNotBlank()) "  ·  $n" else "")
    }

    private fun hasSub(sub: Int): Boolean {
        for (i in 0 until Hub.sims.length()) if (Hub.sims.getJSONObject(i).optInt("subId") == sub) return true
        return false
    }

    /** اگر چند سیم‌کارت باشد می‌پرسد کدام؛ وگرنه مستقیم ادامه می‌دهد. */
    private fun chooseSim(title: String, onPick: (Int) -> Unit) {
        val sims = Hub.sims
        if (sims.length() <= 1) {
            onPick(if (sims.length() == 1) sims.getJSONObject(0).getInt("subId") else -1)
            return
        }
        val labels = Array(sims.length()) { simLabel(sims.getJSONObject(it)) }
        AlertDialog.Builder(this).setTitle(title)
            .setItems(labels) { _, w -> onPick(sims.getJSONObject(w).getInt("subId")) }
            .show()
    }

    private fun smsSimText(): String {
        val sub = ClientPrefs.smsSim(this)
        if (sub < 0 || !hasSub(sub)) return "سیم پیامک: پیش‌فرض"
        for (i in 0 until Hub.sims.length()) {
            val o = Hub.sims.getJSONObject(i)
            if (o.optInt("subId") == sub) return "سیم پیامک: " + simLabel(o)
        }
        return "سیم پیامک: پیش‌فرض"
    }

    /** دکمه‌ای که با هر بار لمس، سیم‌کارت ارسال پیامک را عوض می‌کند. */
    private fun simChip(): android.widget.Button {
        val bt = ghost(smsSimText()) {}
        bt.textSize = 12f
        bt.setOnClickListener {
            val n = Hub.sims.length()
            if (n > 0) {
                val cur = ClientPrefs.smsSim(this)
                var idx = -1
                for (i in 0 until n) if (Hub.sims.getJSONObject(i).optInt("subId") == cur) idx = i
                // پیش‌فرض → سیم ۱ → سیم ۲ → پیش‌فرض
                val next = idx + 1
                ClientPrefs.setSmsSim(this, if (next >= n) -1 else Hub.sims.getJSONObject(next).getInt("subId"))
            }
            bt.text = smsSimText()
        }
        bt.visibility = if (Hub.sims.length() > 1) View.VISIBLE else View.GONE
        return bt
    }

    private fun clean(n: String) = n.replace(Regex("[\\s\\-()]"), "")

    // ───────────── مخاطبین ─────────────

    private fun filterContacts(q: String): List<JSONObject> {
        val s = q.trim().lowercase()
        val out = ArrayList<JSONObject>()
        for (i in 0 until Hub.contacts.length()) {
            val o = Hub.contacts.getJSONObject(i)
            if (s.isEmpty() || o.optString("name").lowercase().contains(s) || o.optString("number").contains(s)) out.add(o)
        }
        return out
    }

    private fun contactRows(l: List<JSONObject>) = l.map { Row(it.optString("name"), it.optString("number")) }

    /** پنجره‌ی انتخاب مخاطب با جستجو. */
    private fun pickContact(onPick: (String, String) -> Unit) {
        if (Hub.contacts.length() == 0) {
            Hub.request("get_contacts")
            toast("مخاطبین هنوز همگام نشده؛ چند ثانیه بعد دوباره امتحان کنید")
            return
        }
        val box = vbox(10)
        val q = input("جستجوی مخاطب…")
        box.addView(q)
        val lv = ListView(this)
        styleList(lv)
        val ad = RowAdapter(this)
        lv.adapter = ad
        box.addv(lv, 8, lp(MATCH, dp(380)))
        var shown = filterContacts("")
        ad.submit(contactRows(shown))
        q.onChange { shown = filterContacts(q.text.toString()); ad.submit(contactRows(shown)) }
        val dlg = AlertDialog.Builder(this).setView(box).setNegativeButton("بستن", null).create()
        lv.setOnItemClickListener { _, _, p, _ ->
            val o = shown[p]
            dlg.dismiss()
            onPick(o.optString("name"), o.getString("number"))
        }
        dlg.show()
    }

    // ───────────── اتصال ─────────────

    @Suppress("MissingPermission")
    private fun bondedDevices(): List<BluetoothDevice> = try {
        getSystemService(BluetoothManager::class.java).adapter?.bondedDevices?.toList() ?: emptyList()
    } catch (e: SecurityException) { emptyList() }

    private fun connView(): View {
        val sv = ScrollView(this)
        val box = vbox(14)
        sv.addView(box)

        val c0 = card()
        val st = label(Hub.state, 17f, true)
        c0.addView(st)
        c0.addView(muted("برای شروع: ۱) بلوتوث دو گوشی را در تنظیمات اندروید جفت کنید. ۲) میزبان را انتخاب و کد ۶ رقمی را وارد کنید."))
        c0.addv(ghost("باز کردن تنظیمات بلوتوث") { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) })
        box.addv(c0, 0)

        val c1 = card()
        c1.addView(label("گوشی میزبان", 16f, true))
        var selAddr = ClientPrefs.addr(this)
        var selName = ClientPrefs.name(this)
        val devs = bondedDevices()
        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        fun draw() {
            list.removeAllViews()
            if (devs.isEmpty()) list.addView(muted("دستگاه جفت‌شده‌ای پیدا نشد. اول در تنظیمات بلوتوث جفت کنید و مجوز «دستگاه‌های نزدیک» را بدهید."))
            devs.forEach { d ->
                val v = makeRow(Row(d.name ?: "؟", d.address, d.address == selAddr))
                v.setOnClickListener {
                    selAddr = d.address
                    selName = d.name ?: d.address
                    draw()
                }
                list.addView(v)
            }
        }
        draw()
        c1.addv(list, 4)
        box.addv(c1)

        val c2 = card()
        val code = input("کد ۶ رقمی میزبان")
        code.inputType = InputType.TYPE_CLASS_NUMBER
        code.setText(ClientPrefs.code(this))
        c2.addView(code)
        c2.addv(button("ذخیره و اتصال") {
            val c = code.text.toString().trim()
            if (selAddr.isEmpty() || c.length != 6) { toast("دستگاه و کد ۶ رقمی را وارد کنید"); return@button }
            ClientPrefs.save(this, selAddr, selName, c)
            startForegroundService(Intent(this, ClientService::class.java))
            ClientService.reconnect()
        })
        val r = LinearLayout(this)
        r.addView(ghost("توقف") {
            stopService(Intent(this, ClientService::class.java))
            Hub.setState("متوقف", false)
        }, lp(0, WRAP, 1f).apply { marginEnd = dp(6) })
        r.addView(ghost("باتری") {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }, lp(0, WRAP, 1f).apply { marginStart = dp(6) })
        c2.addv(r)
        box.addv(c2)

        refresher = { k -> if (k == "state") st.text = Hub.state }
        return sv
    }

    // ───────────── پیامک ─────────────

    private fun smsView(): View {
        val box = vbox(0)
        val top = LinearLayout(this)
        top.gravity = Gravity.CENTER_VERTICAL
        top.setPadding(dp(12), dp(12), dp(12), dp(4))
        top.addView(button("✏️  پیام جدید") { newMessage() }, lp(0, WRAP, 1f).apply { marginEnd = dp(8) })
        val sim = simChip()
        top.addView(sim, lp(WRAP, WRAP))
        box.addView(top, lp())

        val lv = ListView(this)
        styleList(lv)
        val ad = RowAdapter(this)
        lv.adapter = ad
        box.addView(lv, lp(MATCH, 0, 1f))
        lv.setOnItemClickListener { _, _, p, _ ->
            val o = Hub.threads.getJSONObject(p)
            openThread(o.getString("address"), o.optString("name").ifBlank { o.getString("address") })
        }
        fun fill() {
            val rows = ArrayList<Row>()
            for (i in 0 until Hub.threads.length()) {
                val o = Hub.threads.getJSONObject(i)
                rows.add(Row(o.optString("name").ifBlank { o.optString("address") }, o.optString("snippet").replace("\n", " "), o.optInt("unread") > 0))
            }
            ad.submit(rows)
        }
        refresher = { k ->
            if (k == "threads") fill()
            if (k == "sims") { sim.text = smsSimText(); sim.visibility = if (Hub.sims.length() > 1) View.VISIBLE else View.GONE }
        }
        fill()
        if (Hub.connected) Hub.request("get_threads")
        return box
    }

    private fun sendSms(to0: String, body: String) {
        val to = clean(to0)
        if (to.isBlank() || body.isBlank()) return
        var sub = ClientPrefs.smsSim(this)
        if (!hasSub(sub)) sub = -1
        val sent = Hub.send(JSONObject().put("t", "sms_send").put("to", to).put("body", body).put("sub", sub))
        if (!sent) { toast("به میزبان وصل نیستید"); return }
        Hub.sentLocal.getOrPut(to) { mutableListOf() }.add(JSONObject().put("body", body).put("ts", System.currentTimeMillis()))
    }

    private fun newMessage(prefill: String = "") {
        val b = vbox(12)
        val row = LinearLayout(this)
        val num = input("شماره")
        num.inputType = InputType.TYPE_CLASS_PHONE
        num.setText(prefill)
        row.addView(num, lp(0, WRAP, 1f))
        row.addView(ghost("📇") {
            pickContact { _, number -> num.setText(number) }
        }, lp(WRAP, WRAP).apply { marginStart = dp(8) })
        b.addView(row)
        val body = input("متن پیام")
        body.minLines = 3
        body.gravity = Gravity.TOP
        b.addv(body)
        val sim = simChip()
        b.addv(sim)
        AlertDialog.Builder(this).setTitle("پیام جدید").setView(b)
            .setPositiveButton("ارسال") { _, _ ->
                val to = clean(num.text.toString())
                sendSms(to, body.text.toString())
                if (to.isNotEmpty()) openThread(to, to)
            }
            .setNegativeButton("لغو", null).show()
    }

    private fun openThread(addr: String, title: String) {
        inThread = true
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        val head = LinearLayout(this)
        head.gravity = Gravity.CENTER_VERTICAL
        head.setPadding(dp(8), dp(8), dp(8), dp(4))
        head.addView(ghost("›") { show(1) }, lp(dp(48), WRAP))
        val tt = label(title, 17f, true)
        tt.maxLines = 1
        tt.ellipsize = TextUtils.TruncateAt.END
        head.addView(tt, lp(0, WRAP, 1f).apply { marginStart = dp(10) })
        val sim = simChip()
        head.addView(sim, lp(WRAP, WRAP))
        root.addView(head, lp())

        val lv = ListView(this)
        styleList(lv)
        val ad = BubbleAdapter(this)
        lv.adapter = ad
        lv.transcriptMode = ListView.TRANSCRIPT_MODE_ALWAYS_SCROLL
        root.addView(lv, lp(MATCH, 0, 1f))

        val bar = LinearLayout(this)
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(dp(10), dp(8), dp(10), dp(10))
        bar.setBackgroundColor(Color.WHITE)
        val et = input("پیام…")
        bar.addView(et, lp(0, WRAP, 1f))

        fun fill() {
            class M(val ts: Long, val out: Boolean, val body: String)
            val all = ArrayList<M>()
            val host = Hub.messages[addr]
            if (host != null) for (i in 0 until host.length()) {
                val o = host.getJSONObject(i)
                all.add(M(o.getLong("ts"), o.getBoolean("out"), o.getString("body")))
            }
            Hub.sentLocal[addr]?.forEach { o ->
                val ts = o.getLong("ts")
                val body = o.getString("body")
                val dup = all.any { it.out && it.body == body && Math.abs(it.ts - ts) < 120_000 }
                if (!dup) all.add(M(ts, true, body))
            }
            all.sortBy { it.ts }
            ad.submit(all.map { Bubble(it.body, dateFmt.format(Date(it.ts)), it.out) })
            lv.setSelection(all.size - 1)
        }
        val send = button("➤") {
            val t = et.text.toString()
            if (t.isNotBlank()) { sendSms(addr, t); et.setText(""); fill() }
        }
        bar.addView(send, lp(dp(52), WRAP).apply { marginStart = dp(8) })
        root.addView(bar, lp())

        refresher = { k ->
            if (k == "messages") fill()
            if (k == "sims") { sim.text = smsSimText(); sim.visibility = if (Hub.sims.length() > 1) View.VISIBLE else View.GONE }
        }
        Hub.send(JSONObject().put("t", "get_messages").put("address", addr))
        fill()
        content.removeAllViews()
        content.addView(root)
    }

    // ───────────── تماس ─────────────

    private fun callsView(): View {
        val box = vbox(0)

        val cc = card()
        val callTv = label("", 18f, true)
        val callSub = muted("")
        cc.addView(callTv)
        cc.addView(callSub)
        val crow = LinearLayout(this)
        val ans = button("پاسخ", Th.ok) { Hub.send(JSONObject().put("t", "call_answer")) }
        val end = button("رد / پایان", Th.bad) { Hub.send(JSONObject().put("t", "call_end")) }
        crow.addView(ans, lp(0, WRAP, 1f).apply { marginEnd = dp(6) })
        crow.addView(end, lp(0, WRAP, 1f).apply { marginStart = dp(6) })
        cc.addv(crow)
        val pad = LinearLayout(this)
        pad.orientation = LinearLayout.VERTICAL
        pad.setPadding(dp(12), dp(12), dp(12), 0)
        pad.addView(cc, lp())
        box.addView(pad, lp())

        val dialCard = card()
        val drow = LinearLayout(this)
        drow.gravity = Gravity.CENTER_VERTICAL
        val num = input("شماره برای تماس")
        num.inputType = InputType.TYPE_CLASS_PHONE
        drow.addView(num, lp(0, WRAP, 1f))
        drow.addView(ghost("📇") { pickContact { _, n -> num.setText(n) } }, lp(WRAP, WRAP).apply { marginStart = dp(8) })
        drow.addView(button("📞", Th.ok) {
            val n = clean(num.text.toString())
            if (n.isNotEmpty()) dial(n)
        }, lp(WRAP, WRAP).apply { marginStart = dp(8) })
        dialCard.addView(drow)
        dialCard.addView(muted("صدای مکالمه روی گوشی میزبان است؛ این صفحه تماس را کنترل می‌کند.", 12f))
        val pad2 = LinearLayout(this)
        pad2.setPadding(dp(12), dp(10), dp(12), dp(0))
        pad2.addView(dialCard, lp())
        box.addView(pad2, lp())

        val lv = ListView(this)
        styleList(lv)
        val ad = RowAdapter(this)
        lv.adapter = ad
        lv.setOnItemClickListener { _, _, p, _ -> dial(Hub.calllog.getJSONObject(p).getString("number")) }
        box.addv(lv, 8, lp(MATCH, 0, 1f))

        fun upd() {
            val s = Hub.callState
            val who = Hub.callName.ifBlank { Hub.callNumber.ifBlank { "ناشناس" } }
            cc.visibility = if (s == "idle") View.GONE else View.VISIBLE
            callTv.text = who
            callSub.text = if (s == "ringing") "تماس ورودی…" else "در حال مکالمه"
            ans.visibility = if (s == "ringing") View.VISIBLE else View.GONE
        }
        fun fill() {
            val rows = ArrayList<Row>()
            for (i in 0 until Hub.calllog.length()) {
                val o = Hub.calllog.getJSONObject(i)
                val kind = when (o.optInt("type")) { 1 -> "ورودی"; 2 -> "خروجی"; 3 -> "از دست رفته"; else -> "تماس" }
                val icon = when (o.optInt("type")) { 1 -> "↙"; 2 -> "↗"; 3 -> "✕"; else -> "•" }
                val color = when (o.optInt("type")) { 3 -> Th.bad; 2 -> Th.primary; else -> Th.ok }
                val who = o.optString("name").ifBlank { o.optString("number") }
                rows.add(Row(who, "$kind  ·  ${dateFmt.format(Date(o.optLong("ts")))}", false, icon, color))
            }
            ad.submit(rows)
        }
        refresher = { k ->
            if (k == "call") upd()
            if (k == "calllog") fill()
        }
        upd()
        fill()
        if (Hub.connected) Hub.request("get_calllog")
        return box
    }

    private fun dial(number: String) {
        chooseSim("تماس با $number — از کدام سیم؟") { sub ->
            if (!Hub.send(JSONObject().put("t", "call_dial").put("number", clean(number)).put("sub", sub)))
                toast("به میزبان وصل نیستید")
        }
    }

    // ───────────── مخاطبین ─────────────

    private fun contactsView(): View {
        val box = vbox(12)
        val filter = input("جستجو در مخاطبین…")
        box.addView(filter)
        val lv = ListView(this)
        styleList(lv)
        val ad = RowAdapter(this)
        lv.adapter = ad
        box.addv(lv, 6, lp(MATCH, 0, 1f))
        var shown = filterContacts("")
        fun fill() {
            shown = filterContacts(filter.text.toString())
            ad.submit(contactRows(shown))
        }
        lv.setOnItemClickListener { _, _, p, _ ->
            val o = shown[p]
            AlertDialog.Builder(this).setTitle(o.optString("name"))
                .setItems(arrayOf("📞  تماس", "💬  پیامک")) { _, which ->
                    if (which == 0) dial(o.getString("number")) else newMessage(o.getString("number"))
                }.show()
        }
        filter.onChange { fill() }
        refresher = { k -> if (k == "contacts") fill() }
        fill()
        if (Hub.connected && Hub.contacts.length() == 0) Hub.request("get_contacts")
        return box
    }

    // ───────────── اینترنت ─────────────

    private fun netView(): View {
        val sv = ScrollView(this)
        val box = vbox(14)
        sv.addView(box)
        val c = card()
        val st = label("", 18f, true)
        val sub = muted("")
        c.addView(st)
        c.addView(sub)
        val tg = button("") {
            if (Hub.vpnOn) startService(Intent(this, BridgeVpn::class.java).setAction("stop")) else startVpn()
        }
        c.addv(tg, 14)
        box.addv(c, 0)
        val info = card()
        info.addView(label("چطور کار می‌کند؟", 15f, true))
        info.addView(
            muted(
                "با روشن کردن، یک VPN محلی ساخته می‌شود. ترافیک شبکه‌ی همه‌ی برنامه‌ها از طریق بلوتوث به گوشی میزبان می‌رود و از اینترنت آن بیرون می‌آید.\n\n" +
                    "• سرعت در حد بلوتوث است (چند صد کیلوبیت تا حدود یک مگابیت).\n" +
                    "• فقط TCP و DNS پشتیبانی می‌شود؛ تماس تصویری یا بازی‌هایی که UDP می‌خواهند کار نمی‌کنند.\n" +
                    "• اگر Wi‑Fi یا دیتای خود این گوشی روشن باشد، VPN روی آن‌ها اولویت دارد.", 13f
            )
        )
        box.addv(info)
        fun upd() {
            st.text = if (Hub.vpnOn) "اشتراک اینترنت روشن است" else "اشتراک اینترنت خاموش است"
            sub.text = if (Hub.vpnOn) "اتصال‌های باز: ${TunEngine.current?.activeFlows ?: 0}" else (if (Hub.connected) "آماده" else "اول به میزبان وصل شوید")
            tg.text = if (Hub.vpnOn) "خاموش کردن" else "روشن کردن"
        }
        refresher = { k -> if (k == "vpn" || k == "state") upd() }
        upd()
        return sv
    }

    private fun startVpn() {
        if (!Hub.connected) { toast("اول به میزبان وصل شوید"); return }
        val i = VpnService.prepare(this)
        if (i != null) startActivityForResult(i, 77)
        else startService(Intent(this, BridgeVpn::class.java))
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        if (req == 77 && res == RESULT_OK) startService(Intent(this, BridgeVpn::class.java))
    }
}
