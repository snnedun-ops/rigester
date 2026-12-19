package com.mybridge.host

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.Telephony
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import org.json.JSONArray
import org.json.JSONObject

private class Thr(val address: String, val snippet: String, val ts: Long) {
    var unread = 0
}

/** دستورهایی که مشتری می‌فرستد و میزبان روی گوشی اجرا می‌کند. */
@SuppressLint("MissingPermission")
object Commands {

    fun handle(ctx: Context, s: Session, m: JSONObject) {
        val t = m.optString("t")
        try {
            when (t) {
                "sms_send" -> smsSend(ctx, s, m)
                "call_dial" -> {
                    val tm = ctx.getSystemService(TelecomManager::class.java)
                    val extras = Bundle()
                    val sub = m.optInt("sub", -1)
                    if (sub >= 0) {
                        val h = phoneAccountFor(ctx, sub)
                        if (h != null) extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, h)
                    }
                    tm.placeCall(Uri.fromParts("tel", m.getString("number"), null), extras)
                }
                "get_sims" -> s.ch.sendCtrl(JSONObject().put("t", "sims").put("items", sims(ctx)))
                "call_answer" -> ctx.getSystemService(TelecomManager::class.java).acceptRingingCall()
                "call_end" -> ctx.getSystemService(TelecomManager::class.java).endCall()
                "get_contacts" -> s.ch.sendCtrl(JSONObject().put("t", "contacts").put("items", contacts(ctx)))
                "get_calllog" -> s.ch.sendCtrl(JSONObject().put("t", "calllog").put("items", callLog(ctx)))
                "get_threads" -> s.ch.sendCtrl(JSONObject().put("t", "threads").put("items", threads(ctx)))
                "get_messages" -> {
                    val a = m.getString("address")
                    s.ch.sendCtrl(JSONObject().put("t", "messages").put("address", a).put("items", messages(ctx, a)))
                }
                "get_status" -> s.ch.sendCtrl(status(ctx))
            }
        } catch (e: SecurityException) {
            err(s, t, "مجوز لازم داده نشده: ${e.message}")
        } catch (e: Exception) {
            err(s, t, e.message ?: e.javaClass.simpleName)
        }
    }

    private fun err(s: Session, what: String, msg: String) {
        try { s.ch.sendCtrl(JSONObject().put("t", "error").put("what", what).put("msg", msg)) } catch (ignored: Exception) {}
    }

    private fun smsSend(ctx: Context, s: Session, m: JSONObject) {
        val id = m.optInt("id")
        var ok = true
        var e = ""
        try {
            val sub = m.optInt("sub", -1)
            @Suppress("DEPRECATION")
            val sm = if (sub >= 0) SmsManager.getSmsManagerForSubscriptionId(sub)
            else ctx.getSystemService(SmsManager::class.java)
            val parts = sm.divideMessage(m.getString("body"))
            sm.sendMultipartTextMessage(m.getString("to"), null, parts, null, null)
        } catch (ex: Exception) {
            ok = false
            e = ex.message ?: "error"
        }
        s.ch.sendCtrl(JSONObject().put("t", "sms_result").put("id", id).put("ok", ok).put("err", e))
    }

    fun nameFor(ctx: Context, number: String): String {
        if (number.isBlank()) return ""
        return try {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            ctx.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) ?: "" else "" } ?: ""
        } catch (ignored: Exception) { "" }
    }

    /** کلید یکسان‌سازی شماره‌ها (۹ رقم آخر) تا 0912… و +98912… یکی حساب شوند. */
    private fun key(addr: String): String {
        val d = addr.filter { it.isDigit() }
        return if (d.length >= 7) d.takeLast(9) else addr
    }

    private fun contacts(ctx: Context): JSONArray {
        val a = JSONArray()
        val c = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        ctx.contentResolver.query(
            c,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE LOCALIZED ASC"
        )?.use {
            while (it.moveToNext() && a.length() < 2500)
                a.put(JSONObject().put("name", it.getString(0) ?: "").put("number", it.getString(1) ?: ""))
        }
        return a
    }

    private fun callLog(ctx: Context): JSONArray {
        val a = JSONArray()
        ctx.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION),
            null, null, CallLog.Calls.DATE + " DESC"
        )?.use {
            while (it.moveToNext() && a.length() < 100)
                a.put(
                    JSONObject().put("number", it.getString(0) ?: "").put("name", it.getString(1) ?: "")
                        .put("type", it.getInt(2)).put("ts", it.getLong(3)).put("dur", it.getLong(4))
                )
        }
        return a
    }

    private fun threads(ctx: Context): JSONArray {
        val map = LinkedHashMap<String, Thr>()
        ctx.contentResolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.READ, Telephony.Sms.TYPE),
            null, null, Telephony.Sms.DATE + " DESC"
        )?.use {
            var n = 0
            while (it.moveToNext() && n < 3000) {
                n += 1
                val addr = it.getString(0) ?: continue
                val k = key(addr)
                var t = map[k]
                if (t == null) {
                    t = Thr(addr, it.getString(1) ?: "", it.getLong(2))
                    map[k] = t
                }
                if (it.getInt(3) == 0 && it.getInt(4) == Telephony.Sms.MESSAGE_TYPE_INBOX) t.unread += 1
            }
        }
        val a = JSONArray()
        for (t in map.values.take(300)) {
            a.put(
                JSONObject().put("address", t.address).put("name", nameFor(ctx, t.address))
                    .put("snippet", t.snippet).put("ts", t.ts).put("unread", t.unread)
            )
        }
        return a
    }

    private fun messages(ctx: Context, address: String): JSONArray {
        val rows = ArrayList<JSONObject>()
        val k = key(address)
        val sel = if (k == address) Telephony.Sms.ADDRESS + " = ?" else Telephony.Sms.ADDRESS + " LIKE ?"
        val arg = if (k == address) address else "%$k"
        ctx.contentResolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE),
            sel, arrayOf(arg), Telephony.Sms.DATE + " DESC"
        )?.use {
            while (it.moveToNext() && rows.size < 200)
                rows.add(
                    JSONObject().put("body", it.getString(0) ?: "").put("ts", it.getLong(1))
                        .put("out", it.getInt(2) != Telephony.Sms.MESSAGE_TYPE_INBOX)
                )
        }
        rows.reverse()
        return JSONArray(rows)
    }

    /** فهرست سیم‌کارت‌های فعال. */
    fun sims(ctx: Context): JSONArray {
        val a = JSONArray()
        val list = ctx.getSystemService(SubscriptionManager::class.java).activeSubscriptionInfoList ?: return a
        for (i in list.sortedBy { it.simSlotIndex }) {
            a.put(
                JSONObject().put("subId", i.subscriptionId).put("slot", i.simSlotIndex + 1)
                    .put("name", i.displayName?.toString() ?: "")
            )
        }
        return a
    }

    /** حساب تماس (PhoneAccount) مربوط به یک سیم‌کارت. */
    private fun phoneAccountFor(ctx: Context, subId: Int): PhoneAccountHandle? {
        val tm = ctx.getSystemService(TelecomManager::class.java)
        val accounts = tm.callCapablePhoneAccounts
        if (Build.VERSION.SDK_INT >= 30) {
            val tel = ctx.getSystemService(TelephonyManager::class.java)
            val h = accounts.firstOrNull { tel.getSubscriptionId(it) == subId }
            if (h != null) return h
        }
        // روش جایگزین: ترتیب حساب‌ها همان ترتیب اسلات‌هاست
        val subs = ctx.getSystemService(SubscriptionManager::class.java).activeSubscriptionInfoList ?: return null
        val idx = subs.sortedBy { it.simSlotIndex }.indexOfFirst { it.subscriptionId == subId }
        return if (idx >= 0) accounts.getOrNull(idx) else null
    }

    fun status(ctx: Context): JSONObject {
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val tm = ctx.getSystemService(TelephonyManager::class.java)
        return JSONObject().put("t", "status")
            .put("battery", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
            .put("operator", tm.networkOperatorName ?: "")
    }
}
