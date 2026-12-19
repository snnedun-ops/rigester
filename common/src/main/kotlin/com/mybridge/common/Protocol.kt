package com.mybridge.common

import android.util.Base64
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/** ثابت‌های پروتکل. تمام ارتباط روی یک اتصال RFCOMM بلوتوث انجام می‌شود. */
object P {
    /** UUID سرویس؛ اگر می‌خواهید اپ شما با اپ‌های دیگر تداخل نکند آن را عوض کنید. */
    val SERVICE_UUID: UUID = UUID.fromString("7c1f6e50-3b0e-4f4e-9a5a-6b1d2a8e4c11")

    const val CTRL = 1    // پیام کنترلی JSON
    const val OPEN = 2    // درخواست باز کردن اتصال اینترنتی  (payload = "host:port")
    const val DATA = 3    // داده‌ی یک جریان
    const val CLOSE = 4   // بستن یک جریان
    const val OPENED = 5  // پاسخ OPEN (payload = 1 بایت: 1 موفق، 0 ناموفق)
    const val DNS = 6     // پرس‌وجوی DNS خام (id = شناسه‌ی درخواست؛ پاسخ با همان id برمی‌گردد)

    const val MAX_PAYLOAD = 8 * 1024 * 1024
    const val CHUNK = 16 * 1024
}

class Frame(val type: Int, val id: Int, val payload: ByteArray)

/** قاب‌بندی: [type:1][id:4][len:4][payload]. ارسال thread-safe است. */
class FrameChannel(input: InputStream, output: OutputStream) {
    private val din = DataInputStream(BufferedInputStream(input, 32 * 1024))
    private val dout = DataOutputStream(BufferedOutputStream(output, 32 * 1024))
    private val lock = Any()

    fun send(type: Int, id: Int, payload: ByteArray = ByteArray(0)) {
        synchronized(lock) {
            dout.writeByte(type)
            dout.writeInt(id)
            dout.writeInt(payload.size)
            dout.write(payload)
            dout.flush()
        }
    }

    fun sendCtrl(o: JSONObject) = send(P.CTRL, 0, o.toString().toByteArray(Charsets.UTF_8))

    fun read(): Frame {
        val t = din.readUnsignedByte()
        val id = din.readInt()
        val n = din.readInt()
        if (n < 0 || n > P.MAX_PAYLOAD) throw IOException("bad frame size $n")
        val b = ByteArray(n)
        din.readFully(b)
        return Frame(t, id, b)
    }
}

fun Frame.json(): JSONObject = JSONObject(String(payload, Charsets.UTF_8))
fun b64(b: ByteArray): String = Base64.encodeToString(b, Base64.NO_WRAP)
fun unb64(s: String): ByteArray = Base64.decode(s, Base64.NO_WRAP)

/** احراز هویت دوطرفه با کد ۶ رقمی مشترک (HMAC-SHA256). */
object Auth {
    private val rnd = SecureRandom()
    fun nonce(): ByteArray = ByteArray(16).also { rnd.nextBytes(it) }
    fun newCode(): String = "%06d".format(rnd.nextInt(1_000_000))
    fun eq(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)
    fun mac(code: String, vararg parts: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(code.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        parts.forEach { m.update(it) }
        return m.doFinal()
    }
}

/**
 * یک جریان TCP که بین دو گوشی تونل می‌شود. هر دو سمت (میزبان و مشتری) از همین کلاس استفاده می‌کنند.
 * داده‌ی ورودی از بلوتوث در صف می‌رود و یک thread جداگانه روی سوکت می‌نویسد.
 */
class SocketStream(
    val id: Int,
    private val sock: Socket,
    private val ch: FrameChannel,
    private val onDone: (Int) -> Unit
) {
    private val q = LinkedBlockingQueue<ByteArray>(256)
    private val closed = AtomicBoolean(false)
    private val poison = ByteArray(0)

    fun start() {
        thread(name = "ss-r$id", isDaemon = true) {
            val buf = ByteArray(P.CHUNK)
            try {
                val i = sock.getInputStream()
                while (true) {
                    val n = i.read(buf)
                    if (n < 0) break
                    ch.send(P.DATA, id, buf.copyOf(n))
                }
            } catch (ignored: Exception) {
            }
            finish(true)
        }
        thread(name = "ss-w$id", isDaemon = true) {
            var notify = true
            try {
                val o = sock.getOutputStream()
                while (true) {
                    val b = q.take()
                    if (b.isEmpty()) { notify = false; break }
                    o.write(b)
                    o.flush()
                }
            } catch (ignored: Exception) {
            }
            finish(notify)
        }
    }

    /** داده‌ای که از طرف مقابل رسیده. */
    fun deliver(b: ByteArray) {
        if (closed.get()) return
        try {
            if (!q.offer(b, 15, TimeUnit.SECONDS)) finish(true)
        } catch (ignored: InterruptedException) {
            finish(true)
        }
    }

    /** طرف مقابل جریان را بسته؛ اول داده‌های صف‌شده نوشته می‌شود، بعد سوکت بسته می‌شود. */
    fun remoteClosed() {
        try { q.offer(poison, 5, TimeUnit.SECONDS) } catch (ignored: InterruptedException) { finish(false) }
    }

    fun finish(notifyPeer: Boolean) {
        if (!closed.compareAndSet(false, true)) return
        if (notifyPeer) try { ch.send(P.CLOSE, id) } catch (ignored: Exception) {}
        try { sock.close() } catch (ignored: Exception) {}
        q.clear()
        q.offer(poison)
        onDone(id)
    }
}
