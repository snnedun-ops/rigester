package com.mybridge.client

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

object ClientPrefs {
    private fun sp(c: Context) = c.getSharedPreferences("client", Context.MODE_PRIVATE)
    fun addr(c: Context) = sp(c).getString("addr", "") ?: ""
    fun name(c: Context) = sp(c).getString("name", "") ?: ""
    fun code(c: Context) = sp(c).getString("code", "") ?: ""
    /** سیم‌کارت انتخاب‌شده برای ارسال پیامک (subId)؛ -1 یعنی پیش‌فرض گوشی. */
    fun smsSim(c: Context) = sp(c).getInt("sms_sim", -1)
    fun setSmsSim(c: Context, v: Int) = sp(c).edit().putInt("sms_sim", v).apply()
    fun save(c: Context, addr: String, name: String, code: String) =
        sp(c).edit().putString("addr", addr).putString("name", name).putString("code", code).apply()
}

/** وضعیت و داده‌های مشترک بین سرویس و رابط کاربری. رویدادها روی thread اصلی پخش می‌شوند. */
object Hub {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()
    val io = Executors.newCachedThreadPool()

    @Volatile var state = "قطع"
    @Volatile var connected = false
    @Volatile var contacts = JSONArray()
    @Volatile var calllog = JSONArray()
    @Volatile var threads = JSONArray()
    @Volatile var status = JSONObject()
    @Volatile var callState = "idle"
    @Volatile var callNumber = ""
    @Volatile var callName = ""
    @Volatile var vpnOn = false
    @Volatile var sims = JSONArray()
    val messages = ConcurrentHashMap<String, JSONArray>()
    /** پیام‌های ارسالیِ همین اپ (اندروید پیامکِ ارسالی اپ‌های غیرپیش‌فرض را در دیتابیس نمی‌نویسد). */
    val sentLocal = ConcurrentHashMap<String, MutableList<JSONObject>>()

    fun listen(l: (String) -> Unit) { listeners.add(l) }
    fun unlisten(l: (String) -> Unit) { listeners.remove(l) }
    fun fire(kind: String) { main.post { listeners.forEach { it(kind) } } }

    fun setState(s: String, conn: Boolean) {
        state = s
        connected = conn
        fire("state")
    }

    fun send(o: JSONObject): Boolean {
        val c = ClientService.conn ?: return false
        io.execute { try { c.ch.sendCtrl(o) } catch (e: Exception) {} }
        return true
    }

    fun request(what: String) { send(JSONObject().put("t", what)) }

    fun requestAll() {
        request("get_sims"); request("get_status"); request("get_threads"); request("get_calllog"); request("get_contacts")
    }

    /** پیام کنترلی رسیده از میزبان. */
    fun onCtrl(ctx: Context, o: JSONObject) {
        when (o.optString("t")) {
            "contacts" -> { contacts = o.getJSONArray("items"); fire("contacts") }
            "calllog" -> { calllog = o.getJSONArray("items"); fire("calllog") }
            "threads" -> { threads = o.getJSONArray("items"); fire("threads") }
            "messages" -> { messages[o.getString("address")] = o.getJSONArray("items"); fire("messages") }
            "status" -> { status = o; fire("status") }
            "sims" -> { sims = o.getJSONArray("items"); fire("sims") }
            "sms_in" -> {
                val from = o.optString("from")
                val who = o.optString("name").ifBlank { from }
                val slot = o.optInt("slot", 0)
                Notif.sms(ctx, who + (if (slot > 0 && sims.length() > 1) "  ·  سیم $slot" else ""), o.optString("body"))
                request("get_threads")
                send(JSONObject().put("t", "get_messages").put("address", from))
                fire("sms")
            }
            "call_state" -> {
                callState = o.optString("state")
                callNumber = o.optString("number")
                callName = o.optString("name")
                Notif.call(ctx, callState, callName, callNumber)
                if (callState == "idle") request("get_calllog")
                fire("call")
            }
            "sms_result" -> fire(if (o.optBoolean("ok")) "sms_ok" else "sms_fail:" + o.optString("err"))
            "error" -> fire("error:" + o.optString("msg"))
        }
    }
}
