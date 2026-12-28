package io.github.orkuntarlaci.klavye

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.inline.InlineContentView
import android.widget.HorizontalScrollView
import android.widget.LinearLayout

/** Tuşların üstündeki şerit: solda araçlar, sağda mikrofon, ortada öneriler. */
@SuppressLint("ViewConstructor")
class Strip(context: Context, private val ime: Ime, private val palette: Palette) : FrameLayout(context) {
    private val menu = IconView(context, Glyphs.GRID_VIEW_FILL, "Araçlar", palette, 25f)
    val mic = IconView(context, Glyphs.MIC_FILL, "Sesle yaz", palette, 23f)
    private val words = WordsView(context, ime, palette)
    private val scroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER }
    private val line = context.row()
    private val pins = context.row()
    private val message = context.label("", 14f, palette.soft).apply { gravity = Gravity.CENTER }
    private var level = 0f
    private var listening = false
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.accent.alpha(.3f) }

    init {
        setWillNotDraw(false)
        val side = px(34.5f)
        fun middle(v: View) = addView(v, fp(FILL, px(38f)).apply { setMargins(px(46f), px(3f), px(46f), 0) })
        middle(words); middle(scroll); middle(pins); middle(message)
        scroll.addView(line, fp(WRAP, FILL))
        addView(menu, fp(side, side).apply { setMargins(px(5.6f), px(4.6f), 0, 0) })
        addView(mic, fp(side, side, Gravity.END).apply { setMargins(0, px(4.6f), px(6.2f), 0) })
        menu.circle(null)
        menu.setOnClickListener { ime.toggleTools() }
        mic.setOnClickListener { ime.toggleVoice() }
        mic.visibility = if (Prefs.voice) VISIBLE else GONE
        voice(false, null)
        scroll.isFillViewport = true
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> clip() }
        pinned()
        show(null)
    }

    fun tools(open: Boolean) {
        menu.change(if (open) Glyphs.CLOSE else Glyphs.GRID_VIEW_FILL, 25f, if (open) palette.funcText else palette.text)
        menu.circle(if (open) palette.func else null)
        menu.contentDescription = if (open) "Kapat" else "Araçlar"
        if (open) only(null)
    }

    private fun only(v: View?) = listOf(words, scroll, pins, message).forEach { it.visibility = if (it === v) VISIBLE else GONE }

    fun show(h: Hints?) {
        if (listening) return
        when {
            // Boş alanda parola önerisi, yazarken kelime önerisi öndedir.
            ime.autofill.isNotEmpty() && !ime.typing.composing -> fill(ime.autofill, true)
            h != null && h.words.isNotEmpty() -> { words.show(h); only(words) }
            else -> {
                val chip = ime.app.clips.chip().takeIf { ime.field != Field.PASSWORD }
                if (chip != null) fill(listOf(chip(chip))) else only(pins)
            }
        }
    }

    private fun chip(text: String): View = context.row {
        touchable(palette, round(palette.key, dp(17f)), dp(17f))
        setPadding(px(12f), 0, px(14f), 0)
        addView(IconView(context, Glyphs.CONTENT_PASTE, "Yapıştır", palette, 18f))
        addView(context.label(text.replace('\n', ' ').take(60), 14f, palette.text).apply { maxWidth = px(190f); setPadding(px(8f), 0, 0, 0) })
        setOnClickListener { ime.paste(text); ime.app.clips.used(); show(null) }
    }

    private fun fill(views: List<View>, center: Boolean = false) {
        line.gravity = if (center) Gravity.CENTER else Gravity.CENTER_VERTICAL or Gravity.START
        if (line.childCount != views.size || views.withIndex().any { (i, v) -> line.getChildAt(i) !== v }) {
            line.removeAllViews()
            views.forEachIndexed { i, v ->
                (v.parent as? android.view.ViewGroup)?.removeView(v)
                // Doldurma önerisi kendini ölçemez; genişliğini sistemin verdiği ölçü belirler.
                val wide = (v as? InlineContentView)?.layoutParams?.width ?: WRAP
                line.addView(v, lp(wide, px(34f)).apply { if (!center || i < views.lastIndex) marginEnd = px(6f) })
            }
            scroll.scrollTo(0, 0)
        }
        only(scroll)
        if (center) scroll.post(::clip)
    }

    /** Doldurma önerileri pencerenin üstüne çizilir; kaydırınca yandaki düğmelere taşmasın. */
    private fun clip() {
        for (i in 0 until line.childCount) (line.getChildAt(i) as? InlineContentView)?.let { v ->
            val from = (scroll.scrollX - v.left).coerceIn(0, v.width)
            val to = (scroll.scrollX + scroll.width - v.left).coerceIn(0, v.width)
            v.clipBounds = android.graphics.Rect(from, 0, to, v.height)
        }
    }

    fun options(list: List<Option>) {
        if (listening) return
        if (list.isEmpty()) return show(null)
        fill(list.take(60).map { o ->
            context.label(o.text, 19f, palette.text).apply {
                gravity = Gravity.CENTER
                minWidth = px(44f)
                setPadding(px(11f), 0, px(11f), 0)
                touchable(palette)
                setOnClickListener { ime.typing.choose(o) }
            }
        })
    }

    fun pinned() {
        pins.removeAllViews()
        Prefs.pinned.split(' ').mapNotNull { id -> Tool.entries.find { it.name == id } }.forEach { t ->
            pins.addView(IconView(context, t.icon, t.title, palette, 23f).apply { circle(null); setOnClickListener { ime.tool(t) } }, lp(0, px(38f), 1f))
        }
    }

    fun voice(on: Boolean, text: String?) {
        listening = on
        level = 0f
        mic.change(Glyphs.MIC_FILL, 23f, if (on) palette.onAccent else palette.text)
        mic.circle(if (on) palette.accent else palette.key)
        mic.contentDescription = if (on) "Dinlemeyi durdur" else "Sesle yaz"
        if (on || text != null) { message.text = text ?: "Dinliyorum"; only(message) }
        invalidate()
    }
    fun level(v: Float) { level += (v - level) * .5f; invalidate() }

    override fun onDraw(canvas: Canvas) {
        if (!listening) return
        canvas.drawCircle(mic.x + mic.width / 2, mic.y + mic.height / 2, mic.width / 2 + dp(9f) * level, ring)
    }
}

/** Üç öneri; ortadaki en güçlü olandır. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class WordsView(context: Context, private val ime: Ime, private val palette: Palette) : View(context) {
    private var cells: List<String?> = listOf(null, null, null)
    private var strong = false
    private var down = -1
    private var held = false
    private val ink = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hold = Runnable { held = true; cells.getOrNull(down)?.let { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); ime.forget(it) } }

    fun show(h: Hints) {
        val w = h.words
        // Düzeltme varsa solda yazılan, ortada düzeltilmişi durur.
        val list = if (h.fix != null) listOf(w[0], h.fix, w.drop(1).firstOrNull { it != h.fix }) else listOf(w.getOrNull(1), w[0], w.getOrNull(2))
        cells = if (h.emoji != null) listOf(list[0], list[1], h.emoji) else list
        strong = h.fix != null
        contentDescription = cells.filterNotNull().joinToString(", ")
        invalidate()
    }

    /** "Nintendo switch" gibi devam önerilerinde yalnız yeni kelime yazılır. */
    private fun shown(i: Int, s: String) = if (i != 1 && cells.any { c -> c != null && c != s && s.startsWith("$c ", true) }) s.substringAfter(' ') else s

    /** Üç eşit bölme; uzun kelime sığmıyorsa genişlik kelimelerin boyuna göre paylaşılır. */
    private fun edges(): FloatArray {
        ink.textSize = dp(17f)
        val need = FloatArray(3) { i -> cells.getOrNull(i)?.let { ink.measureText(shown(i, it)) + dp(16f) } ?: 0f }
        if (need.all { it <= width / 3f }) return FloatArray(4) { it * width / 3f }
        for (i in need.indices) need[i] = need[i].coerceAtLeast(dp(44f))
        val sum = need.sum()
        val out = FloatArray(4)
        for (i in 0..2) out[i + 1] = out[i] + need[i] / sum * width
        return out
    }

    override fun onDraw(canvas: Canvas) {
        val at = edges()
        cells.forEachIndexed { i, s ->
            val x = at[i]
            val w = at[i + 1] - x
            if (i == down) { fill.color = palette.text.alpha(.12f); canvas.drawRoundRect(x + dp(3f), dp(2f), x + w - dp(3f), height - dp(2f), dp(9f), dp(9f), fill) }
            if (i > 0 && s != null && cells[i - 1] != null) { fill.color = palette.text.alpha(.14f); canvas.drawRect(x - dp(.5f), height * .3f, x + dp(.5f), height * .7f, fill) }
            if (s == null) return@forEachIndexed
            ink.color = if (i == 1 && strong) palette.accent else palette.text
            ink.isFakeBoldText = i == 1 && strong
            val shown = shown(i, s)
            ink.textSize = dp(17f)
            val room = (w - dp(12f)) / ink.measureText(shown)
            if (room < 1f) ink.textSize *= room.coerceAtLeast(.68f)
            val t = TextUtils.ellipsize(shown, ink, w - dp(12f), TextUtils.TruncateAt.START)
            canvas.drawText(t, 0, t.length, x + w / 2, height / 2f - (ink.ascent() + ink.descent()) / 2, ink)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { val at = edges(); down = if (e.x < at[1]) 0 else if (e.x < at[2]) 1 else 2; held = false; postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong()) }
            MotionEvent.ACTION_UP -> { removeCallbacks(hold); val s = cells.getOrNull(down); down = -1; if (!held && s != null) { ime.onPress(); ime.typing.choose(s) } }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(hold); down = -1 }
        }
        invalidate()
        return true
    }
}
