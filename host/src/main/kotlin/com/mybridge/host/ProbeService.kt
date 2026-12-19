package com.mybridge.host

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.os.Binder
import android.os.Build
import android.os.Parcel
import android.os.Process
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * این کلاس توسط Shizuku داخل یک پردازش با دسترسی shell (uid 2000) اجرا می‌شود.
 * هدف: معلوم کردن این‌که روی این گوشی گرفتن و تزریق صدای مکالمه ممکن است یا نه.
 * کد 1 = اجرای آزمایش و برگرداندن گزارش متنی.
 */
class ProbeService : Binder() {

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code == 1) {
            val txt = try { probe() } catch (t: Throwable) { "probe crashed: $t" }
            reply?.writeNoException()
            reply?.writeString(txt)
            return true
        }
        return super.onTransact(code, data, reply, flags)
    }

    private fun prop(k: String): String = try {
        val c = Class.forName("android.os.SystemProperties")
        c.getMethod("get", String::class.java, String::class.java).invoke(null, k, "") as String
    } catch (t: Throwable) { "?" }

    private fun probe(): String {
        val sb = StringBuilder()
        sb.appendLine("uid=${Process.myUid()}  android=${Build.VERSION.RELEASE} (sdk ${Build.VERSION.SDK_INT})")
        sb.appendLine("device=${Build.MANUFACTURER} ${Build.MODEL}  board=${prop("ro.board.platform")}  hw=${prop("ro.hardware")}")
        sb.appendLine("rom=${Build.DISPLAY}")
        val am = AudioManager::class.java.methods.map { it.name }
        sb.appendLine(
            "API34 methods: injectionTrack=${"getCallUplinkInjectionAudioTrack" in am} " +
                "extractionRecord=${"getCallDownlinkExtractionAudioRecord" in am}"
        )
        sb.appendLine()
        sb.appendLine("— ضبط (باید در حین تماس فعال و جواب‌داده‌شده اجرا شود) —")
        record("VOICE_DOWNLINK(3)", 3, 16000, sb)
        record("VOICE_UPLINK(2)", 2, 16000, sb)
        record("VOICE_CALL(4)", 4, 16000, sb)
        record("VOICE_RECOGNITION(6)", 6, 16000, sb)
        sb.appendLine()
        sb.appendLine("— تزریق صدا به خط (یک بوق ۱ ثانیه‌ای؛ طرف مقابل باید بشنود) —")
        inject("USAGE_CALL_ASSISTANT", AudioAttributes.USAGE_CALL_ASSISTANT, sb)
        inject("USAGE_VOICE_COMMUNICATION", AudioAttributes.USAGE_VOICE_COMMUNICATION, sb)
        return sb.toString()
    }

    private fun record(name: String, src: Int, rate: Int, sb: StringBuilder) {
        var rec: AudioRecord? = null
        try {
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            rec = AudioRecord(src, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate / 2) * 2)
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                sb.appendLine("$name: ساخته نشد (state=${rec.state})")
                return
            }
            rec.startRecording()
            val buf = ShortArray(rate / 10)
            var sum = 0.0
            var cnt = 0L
            var peak = 0
            val end = System.currentTimeMillis() + 2500
            while (System.currentTimeMillis() < end) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) { sb.appendLine("$name: read=$n"); break }
                for (i in 0 until n) { val v = buf[i].toInt(); sum += v.toDouble() * v; cnt++; if (Math.abs(v) > peak) peak = Math.abs(v) }
            }
            rec.stop()
            val rms = if (cnt > 0) sqrt(sum / cnt) else 0.0
            sb.appendLine("$name: ساخته شد، نمونه‌ها=$cnt  rms=${"%.1f".format(rms)}  peak=$peak" + if (peak == 0) "   ← سکوت" else "   ← صدا دارد")
        } catch (t: Throwable) {
            sb.appendLine("$name: خطا ${t.javaClass.simpleName}: ${t.message}")
        } finally {
            try { rec?.release() } catch (t: Throwable) {}
        }
    }

    private fun inject(name: String, usage: Int, sb: StringBuilder) {
        var tr: AudioTrack? = null
        try {
            val rate = 16000
            val attrs = AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            val fmt = AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            val size = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            tr = AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt)
                .setBufferSizeInBytes(maxOf(size, rate)).build()
            if (tr.state != AudioTrack.STATE_INITIALIZED) {
                sb.appendLine("$name: ساخته نشد (state=${tr.state})")
                return
            }
            val tone = ShortArray(rate) { (sin(2 * PI * 440.0 * it / rate) * 12000).toInt().toShort() }
            tr.play()
            tr.write(tone, 0, tone.size)
            Thread.sleep(1300)
            tr.stop()
            sb.appendLine("$name: ساخته و پخش شد (از طرف مقابل بپرسید بوق شنیده یا نه)")
        } catch (t: Throwable) {
            sb.appendLine("$name: خطا ${t.javaClass.simpleName}: ${t.message}")
        } finally {
            try { tr?.release() } catch (t: Throwable) {}
        }
    }
}
