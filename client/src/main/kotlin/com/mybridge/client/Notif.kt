package com.mybridge.client

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager

object Notif {
    private var smsId = 100

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("svc", "وضعیت اتصال", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel("sms", "پیامک", NotificationManager.IMPORTANCE_HIGH))
        val call = NotificationChannel("call", "تماس ورودی", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build()
            )
            enableVibration(true)
        }
        nm.createNotificationChannel(call)
    }

    private fun open(ctx: Context) =
        PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun act(ctx: Context, action: String, code: Int) =
        PendingIntent.getService(ctx, code, Intent(ctx, ClientService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)

    fun sms(ctx: Context, who: String, body: String) {
        channels(ctx)
        val n = Notification.Builder(ctx, "sms")
            .setSmallIcon(android.R.drawable.sym_action_email)
            .setContentTitle(who)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(open(ctx))
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(smsId++, n)
    }

    fun call(ctx: Context, state: String, name: String, number: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (state == "idle") { nm.cancel(2); return }
        channels(ctx)
        val who = name.ifBlank { number.ifBlank { "ناشناس" } }
        val b = Notification.Builder(ctx, "call")
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentIntent(open(ctx))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_CALL)
        if (state == "ringing") {
            b.setContentTitle("تماس ورودی").setContentText(who)
            b.addAction(android.R.drawable.sym_action_call, "پاسخ", act(ctx, "answer", 1))
            b.addAction(android.R.drawable.ic_menu_close_clear_cancel, "رد", act(ctx, "end", 2))
        } else {
            b.setContentTitle("در حال مکالمه").setContentText(who)
            b.addAction(android.R.drawable.ic_menu_close_clear_cancel, "پایان", act(ctx, "end", 2))
        }
        nm.notify(2, b.build())
    }
}
