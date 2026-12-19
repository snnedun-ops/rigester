package com.mybridge.common

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast

// ابزارهای رابط کاربری (بدون هیچ وابستگی خارجی): تم، کارت، دکمه، لیست و حباب پیام

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

object Th {
    val bg = Color.parseColor("#F4F5FA")
    val primary = Color.parseColor("#5B5BD6")
    val primaryDark = Color.parseColor("#3B3BB5")
    val soft = Color.parseColor("#ECECFB")
    val text = Color.parseColor("#14151F")
    val muted = Color.parseColor("#6E7191")
    val line = Color.parseColor("#E3E5F0")
    val ok = Color.parseColor("#1FAB6B")
    val bad = Color.parseColor("#E5484D")
    val avatars = intArrayOf(
        Color.parseColor("#5B5BD6"), Color.parseColor("#1FAB6B"), Color.parseColor("#E5484D"),
        Color.parseColor("#F5A524"), Color.parseColor("#0EA5E9"), Color.parseColor("#9333EA")
    )
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun Context.rounded(color: Int, r: Int = 14, stroke: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(r).toFloat()
        if (stroke != 0) setStroke(dp(1), stroke)
    }

fun Context.oval(color: Int): GradientDrawable =
    GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

fun Context.label(t: String, sp: Float = 15f, bold: Boolean = false, color: Int = Th.text): TextView =
    TextView(this).apply {
        text = t
        textSize = sp
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(3), 0, dp(3))
    }

fun Context.muted(t: String, sp: Float = 13f): TextView = label(t, sp, false, Th.muted)

fun Context.button(t: String, color: Int = Th.primary, onClick: () -> Unit): Button =
    Button(this).apply {
        text = t
        isAllCaps = false
        textSize = 15f
        setTextColor(Color.WHITE)
        setTypeface(typeface, Typeface.BOLD)
        background = rounded(color, 14)
        stateListAnimator = null
        minHeight = 0
        minimumHeight = 0
        setPadding(dp(16), dp(12), dp(16), dp(12))
        setOnClickListener { onClick() }
    }

fun Context.ghost(t: String, onClick: () -> Unit): Button =
    button(t, Th.soft, onClick).apply { setTextColor(Th.primary) }

fun Context.input(hint: String): EditText =
    EditText(this).apply {
        this.hint = hint
        textSize = 15f
        setTextColor(Th.text)
        setHintTextColor(Th.muted)
        background = rounded(Color.WHITE, 12, Th.line)
        setPadding(dp(14), dp(12), dp(14), dp(12))
    }

fun Context.vbox(pad: Int = 16): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
    }

fun Context.card(): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(Color.WHITE, 16)
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }

fun Context.toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

fun lp(w: Int = MATCH, h: Int = WRAP, weight: Float = 0f): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(w, h, weight)

/** افزودن ویوو با فاصله‌ی بالا. */
fun LinearLayout.addv(v: View, top: Int = 10, p: LinearLayout.LayoutParams = lp()) {
    p.topMargin = (top * resources.displayMetrics.density).toInt()
    addView(v, p)
}

fun Context.styleList(lv: ListView) {
    lv.divider = null
    lv.dividerHeight = 0
    lv.selector = ColorDrawable(Color.TRANSPARENT)
    lv.setBackgroundColor(Color.TRANSPARENT)
    lv.setPadding(0, dp(4), 0, dp(8))
    lv.clipToPadding = false
}

// ───────────── ردیف لیست ─────────────

class Row(val title: String, val sub: String = "", val badge: Boolean = false, val avatar: String = "", val color: Int = 0)

fun Context.makeRow(r: Row): View {
    val outer = FrameLayout(this)
    outer.setPadding(dp(12), dp(4), dp(12), dp(4))
    val inner = LinearLayout(this)
    inner.orientation = LinearLayout.HORIZONTAL
    inner.gravity = Gravity.CENTER_VERTICAL
    inner.background = rounded(Color.WHITE, 14)
    inner.setPadding(dp(12), dp(10), dp(12), dp(10))

    val ch = if (r.avatar.isNotBlank()) r.avatar
    else (r.title.firstOrNull { it.isLetter() }?.uppercaseChar()?.toString() ?: "#")
    val col = if (r.color != 0) r.color else Th.avatars[(r.title.hashCode() and 0x7fffffff) % Th.avatars.size]
    val av = TextView(this)
    av.text = ch
    av.gravity = Gravity.CENTER
    av.textSize = 17f
    av.setTextColor(Color.WHITE)
    av.setTypeface(av.typeface, Typeface.BOLD)
    av.background = oval(col)
    inner.addView(av, LinearLayout.LayoutParams(dp(44), dp(44)))

    val col2 = LinearLayout(this)
    col2.orientation = LinearLayout.VERTICAL
    val t = label(r.title, 15f, true)
    t.maxLines = 1
    t.ellipsize = TextUtils.TruncateAt.END
    col2.addView(t)
    if (r.sub.isNotBlank()) {
        val s = muted(r.sub, 13f)
        s.maxLines = 1
        s.ellipsize = TextUtils.TruncateAt.END
        col2.addView(s)
    }
    val p = LinearLayout.LayoutParams(0, WRAP, 1f)
    p.marginStart = dp(12)
    p.marginEnd = dp(8)
    inner.addView(col2, p)

    if (r.badge) {
        val d = View(this)
        d.background = oval(Th.primary)
        inner.addView(d, LinearLayout.LayoutParams(dp(10), dp(10)))
    }
    outer.addView(inner, FrameLayout.LayoutParams(MATCH, WRAP))
    return outer
}

class RowAdapter(private val ctx: Context) : BaseAdapter() {
    private var rows: List<Row> = emptyList()
    fun submit(l: List<Row>) { rows = l; notifyDataSetChanged() }
    override fun getCount() = rows.size
    override fun getItem(position: Int): Any = rows[position]
    override fun getItemId(position: Int) = position.toLong()
    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View = ctx.makeRow(rows[position])
}

// ───────────── حباب پیام ─────────────

class Bubble(val text: String, val time: String, val out: Boolean)

class BubbleAdapter(private val ctx: Context) : BaseAdapter() {
    private var items: List<Bubble> = emptyList()
    fun submit(l: List<Bubble>) { items = l; notifyDataSetChanged() }
    override fun getCount() = items.size
    override fun getItem(position: Int): Any = items[position]
    override fun getItemId(position: Int) = position.toLong()
    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val b = items[position]
        val wrap = LinearLayout(ctx)
        wrap.orientation = LinearLayout.VERTICAL
        wrap.setPadding(ctx.dp(12), ctx.dp(3), ctx.dp(12), ctx.dp(3))
        val g = if (b.out) Gravity.RIGHT else Gravity.LEFT

        val bubble = TextView(ctx)
        bubble.text = b.text
        bubble.textSize = 15f
        bubble.setTextColor(if (b.out) Color.WHITE else Th.text)
        bubble.background = ctx.rounded(if (b.out) Th.primary else Color.WHITE, 16)
        bubble.setPadding(ctx.dp(12), ctx.dp(8), ctx.dp(12), ctx.dp(8))
        bubble.maxWidth = (ctx.resources.displayMetrics.widthPixels * 0.75).toInt()
        val p1 = LinearLayout.LayoutParams(WRAP, WRAP)
        p1.gravity = g
        wrap.addView(bubble, p1)

        val time = TextView(ctx)
        time.text = b.time
        time.textSize = 10f
        time.setTextColor(Th.muted)
        time.setPadding(ctx.dp(4), ctx.dp(2), ctx.dp(4), 0)
        val p2 = LinearLayout.LayoutParams(WRAP, WRAP)
        p2.gravity = g
        wrap.addView(time, p2)
        return wrap
    }
}
