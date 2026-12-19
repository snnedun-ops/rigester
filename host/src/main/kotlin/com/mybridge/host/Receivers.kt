package com.mybridge.host

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.TelephonyManager
import org.json.JSONObject
import kotlin.concurrent.thread

/** پیامک دریافتی را به گوشی مشتری می‌فرستد. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (msgs.isEmpty()) return
        val from = msgs[0].originatingAddress ?: ""
        val body = msgs.joinToString("") { it.messageBody ?: "" }
        val ts = msgs[0].timestampMillis
        val slot = intent.getIntExtra("slot", intent.getIntExtra("android.telephony.extra.SLOT_INDEX", -1))
        val pr = goAsync()
        thread {
            try {
                BridgeService.push(
                    ctx.applicationContext,
                    JSONObject().put("t", "sms_in").put("from", from)
                        .put("name", Commands.nameFor(ctx, from)).put("body", body).put("ts", ts).put("slot", slot + 1)
                )
            } finally {
                pr.finish()
            }
        }
    }
}

/** وضعیت تماس (زنگ خوردن، پاسخ داده شد، تمام شد) را به مشتری می‌فرستد. */
class PhoneStateReceiver : BroadcastReceiver() {
    companion object {
        private var lastKey = ""
    }

    @Suppress("DEPRECATION")
    @SuppressLint("UnsafeProtectedBroadcastReceiver")
    override fun onReceive(ctx: Context, intent: Intent) {
        val st = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER) ?: ""
        val state = when (st) {
            TelephonyManager.EXTRA_STATE_RINGING -> "ringing"
            TelephonyManager.EXTRA_STATE_OFFHOOK -> "offhook"
            else -> "idle"
        }
        // بعضی گوشی‌ها یک رویداد بدون شماره و یک رویداد با شماره می‌فرستند
        val key = "$state|$number"
        if (key == lastKey) return
        lastKey = key
        val pr = goAsync()
        thread {
            try {
                BridgeService.push(
                    ctx.applicationContext,
                    JSONObject().put("t", "call_state").put("state", state)
                        .put("number", number).put("name", Commands.nameFor(ctx, number))
                )
            } finally {
                pr.finish()
            }
        }
    }
}

/** بعد از روشن شدن گوشی سرویس را دوباره شروع می‌کند. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            try { ctx.startForegroundService(Intent(ctx, BridgeService::class.java)) } catch (e: Exception) {}
        }
    }
}
