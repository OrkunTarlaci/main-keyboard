package io.github.orkuntarlaci.klavye

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.abs
import kotlin.math.roundToInt

enum class Tool(val title: String, val icon: String, val opens: Boolean = false, val enabled: Boolean = true) {
    PANO("Pano", Glyphs.ASSIGNMENT, true), TEMA("Tema", Glyphs.PALETTE, true), TEK_EL("Tek elle", Glyphs.MOBILE_HAND), GIF("GIF", Glyphs.GIF, true, false),
    METIN("Metin düzenleme", Glyphs.ARROW_RANGE, true), PAYLAS("Klavyeyi paylaş", Glyphs.SHARE),
    KAYAN("Kayan", Glyphs.KEYBOARD_ONSCREEN), BOYUT("Yeniden boyutlandır", Glyphs.SELECT), EMOJI("Emoji", Glyphs.MOOD, true), GERI("Geri al", Glyphs.UNDO),
    CIKARTMA("Çıkartma", Glyphs.STICKER, true, false), AYARLAR("Ayarlar", Glyphs.SETTINGS_FILL, true), CEVIRI("Çeviri", Glyphs.TRANSLATE, true),
}

/** Araç menüsü: sayfa başına altı hap, altta noktalar ve düzenleme düğmesi. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class ToolsPanel(context: Context, private val ime: Ime, private val palette: Palette) : FrameLayout(context) {
    private val order: MutableList<Tool> = (Prefs.tools.split(' ').mapNotNull { id -> Tool.entries.find { it.name == id } } + Tool.entries).distinct().toMutableList()
    private val pager = object : HorizontalScrollView(context) {
        private var from = 0f
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                val moved = scrollX - page * width
                super.onTouchEvent(MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL })
                val to = (page + if (abs(moved) > width / 9) (if (moved > 0) 1 else -1) else 0).coerceIn(0, pages - 1)
                postOnAnimation { go(to) }
                return true
            }
            return super.onTouchEvent(e)
        }
        override fun onInterceptTouchEvent(e: MotionEvent) = !dragging && super.onInterceptTouchEvent(e)
        override fun fling(v: Int) {}
    }.apply { isHorizontalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER }
    private val holder = FrameLayout(context)
    private val dots = Dots(context)
    private val pencil = IconView(context, Glyphs.EDIT, "Araçları düzenle", palette, 22f, palette.soft)
    private val help = context.label("Dokun: çubuğa sabitle  ·  Sürükle: yerini değiştir", 12f, palette.soft)
    private val pages get() = (order.size + 5) / 6
    private var page = 0
    private var editing = false
    private var dragging = false
    private val pills = ArrayList<View>()

    init {
        pager.addView(holder)
        addView(pager, fp(FILL, FILL))
        addView(dots, fp(px(40f), px(12f), Gravity.CENTER_HORIZONTAL).apply { topMargin = px(182f) })
        addView(help, fp(WRAP, px(30f)).apply { leftMargin = px(24f); topMargin = px(174f) })
        addView(pencil, fp(px(72f), px(32.5f), Gravity.END).apply { setMargins(0, px(172f), px(24f), 0) })
        pencil.setOnClickListener { editing = !editing; fill() }
        fill()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { if (w != ow || h != oh) post { fill() } }

    /** Klavye alçaltılınca satırlar da sıkışır; alttaki kalem kesilmez. */
    private val fit get() = if (height == 0) 1f else (height / dp(212f)).coerceIn(.5f, 1f)
    private fun place(v: View, top: Float, tall: Float) { v.layoutParams = (v.layoutParams as LayoutParams).apply { topMargin = px(top * fit); height = px(tall * fit) } }

    private fun go(p: Int) { page = p; pager.smoothScrollTo(p * width, 0); dots.invalidate() }

    private fun at(i: Int, w: Int): Pair<Int, Int> {
        val pill = (w - px(48f) - px(8.6f)) / 2
        return i / 6 * w + px(24f) + (i % 2) * (pill + px(8.6f)) to px(16.6f * fit) + (i % 6) / 2 * px(52f * fit)
    }

    private fun fill() {
        val w = width
        if (w == 0) return
        place(dots, 182f, 12f); place(help, 174f, 30f); place(pencil, 172f, 32.5f)
        holder.removeAllViews()
        pills.clear()
        holder.minimumWidth = w * pages
        holder.addView(View(context), fp(w * pages, 1))
        val pinned = Prefs.pinned.split(' ')
        val pill = (w - px(48f) - px(8.6f)) / 2
        // Tek el ve yüzen klavyede haplar dardır; boşluklar azalır ki ad sığsın.
        val slim = if (pill < px(150f)) .5f else 1f
        order.forEachIndexed { i, t ->
            val (x, y) = at(i, w)
            val v = context.row {
                touchable(palette, round(palette.key, dp(23f)), dp(23f))
                addView(IconView(context, t.icon, "", palette, 25f), lp(px(25f), FILL).apply { leftMargin = px(17.5f * slim) })
                addView(context.label(t.title, 15f, palette.text).apply {
                    ellipsize = TextUtils.TruncateAt.MARQUEE
                    marqueeRepeatLimit = -1
                    isSelected = true
                    isHorizontalFadingEdgeEnabled = true
                    setFadingEdgeLength(px(8f))
                }, lp(0, FILL, 1f).apply { leftMargin = px(13.5f * slim); rightMargin = px((if (t.opens || editing) 4f else 17f) * slim) })
                if (editing) addView(IconView(context, if (t.name in pinned) Glyphs.KEEP_FILL else Glyphs.KEEP, "", palette, 18f, if (t.name in pinned) palette.accent else palette.soft), lp(px(30f), FILL).apply { rightMargin = px(10f) })
                else if (t.opens) addView(IconView(context, Glyphs.CHEVRON_RIGHT, "", palette, 23f), lp(px(28f), FILL).apply { rightMargin = px(14f * slim * slim) })
                contentDescription = t.title
                if (!t.enabled) { alpha = .42f; isEnabled = false }
                if (editing) setOnTouchListener(Drag(t)) else setOnClickListener { if (t.enabled) ime.tool(t) }
            }
            pills += v
            holder.addView(v, fp(pill, px(44.3f * fit)).apply { leftMargin = x; topMargin = y })
        }
        pencil.background = round(if (editing) palette.accent else 0, dp(17f), px(1f), if (editing) palette.accent else palette.soft)
        pencil.change(if (editing) Glyphs.CHECK else Glyphs.EDIT, 22f, if (editing) palette.onAccent else palette.soft)
        help.visibility = if (editing) VISIBLE else GONE
        dots.visibility = if (editing) GONE else VISIBLE
        pager.scrollTo(page * w, 0)
    }

    private inner class Drag(val tool: Tool) : OnTouchListener {
        private var x = 0f
        private var y = 0f
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x = e.rawX; y = e.rawY; dragging = true; v.elevation = dp(4f) }
                MotionEvent.ACTION_MOVE -> { v.translationX = e.rawX - x; v.translationY = e.rawY - y }
                MotionEvent.ACTION_UP -> {
                    dragging = false
                    if (abs(e.rawX - x) + abs(e.rawY - y) < dp(10f)) {
                        val p = Prefs.pinned.split(' ').filter { it.isNotEmpty() }
                        if (tool.enabled) Prefs.pinned = (if (tool.name in p) p - tool.name else (p + tool.name).takeLast(6)).joinToString(" ")
                        ime.strip.pinned()
                    } else {
                        val cx = v.x + v.width / 2
                        val cy = v.y + v.height / 2
                        val to = pills.indices.minBy { abs(pills[it].left + v.width / 2 - cx) + abs(pills[it].top + v.height / 2 - cy) }
                        val from = order.indexOf(tool)
                        order[from] = order[to].also { order[to] = tool }
                        Prefs.tools = order.joinToString(" ") { it.name }
                    }
                    fill()
                }
                MotionEvent.ACTION_CANCEL -> { dragging = false; fill() }
            }
            return true
        }
    }

    private inner class Dots(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) = repeat(pages) { i ->
            paint.color = if (i == page) palette.soft else palette.soft.alpha(.4f)
            canvas.drawCircle(width / 2f + (i - (pages - 1) / 2f) * dp(12.3f), height / 2f, dp(3f), paint)
        }
    }
}

/** Başlıklı panellerin ortak üst satırı. */
fun Context.panelTop(palette: Palette, title: String, back: () -> Unit, extra: LinearLayout.() -> Unit = {}) = row {
    addView(IconView(context, Glyphs.ARROW_BACK, "Geri", palette, 22f).apply { circle(null); setOnClickListener { back() } }, lp(px(40f), px(40f)))
    addView(label(title, 16f, palette.text), lp(0, FILL, 1f).apply { leftMargin = px(8f) })
    extra()
    setPadding(px(8f), 0, px(8f), 0)
}

@SuppressLint("ViewConstructor")
class ClipPanel(context: Context, private val ime: Ime, private val palette: Palette) : LinearLayout(context) {
    private val list = context.column { setPadding(px(10f), 0, px(10f), px(8f)) }

    init {
        orientation = VERTICAL
        addView(context.panelTop(palette, "Pano", { ime.closePanel() }) {
            addView(IconView(context, Glyphs.DELETE, "Sabitlenmeyenleri sil", palette, 21f, palette.soft).apply { circle(null); setOnClickListener { ime.app.clips.clear(); fill() } }, lp(px(40f), px(40f)))
        }, lp(FILL, px(42f)))
        addView(ScrollView(context).apply { addView(list); isVerticalScrollBarEnabled = false }, lp(FILL, 0, 1f))
        fill()
    }

    private fun fill() {
        list.removeAllViews()
        val all = ime.app.clips.all()
        if (all.isEmpty()) {
            list.addView(context.label(if (Prefs.clipboard) "Kopyaladığın yazılar burada bir saat durur. Kalmasını istediğini sabitle." else "Pano geçmişi kapalı. Ayarlardan açabilirsin.", 14f, palette.soft, 3).apply { gravity = Gravity.CENTER; setPadding(px(20f), px(30f), px(20f), 0) }, lp(FILL, WRAP))
            return
        }
        all.chunked(2).forEach { pair ->
            list.addView(context.row {
                gravity = Gravity.TOP
                pair.forEach { c -> addView(card(c), lp(0, WRAP, 1f).apply { setMargins(px(4f), px(4f), px(4f), px(4f)) }) }
                if (pair.size == 1) addView(View(context), lp(0, 1, 1f).apply { setMargins(px(4f), 0, px(4f), 0) })
            }, lp(FILL, WRAP))
        }
    }

    private fun card(c: Clip): View = context.row {
        gravity = Gravity.TOP
        touchable(palette, round(palette.key, dp(12f)), dp(12f))
        addView(context.label(c.text, 14f, palette.text, 4).apply { setPadding(px(12f), px(10f), 0, px(10f)); setLineSpacing(0f, 1.1f) }, lp(0, WRAP, 1f))
        addView(context.column {
            addView(IconView(context, if (c.pinned) Glyphs.KEEP_FILL else Glyphs.KEEP, if (c.pinned) "Sabitlemeyi kaldır" else "Sabitle", palette, 17f, if (c.pinned) palette.accent else palette.soft).apply { circle(null); setOnClickListener { ime.app.clips.pin(c); fill() } }, lp(px(34f), px(34f)))
            addView(IconView(context, Glyphs.CLOSE, "Sil", palette, 17f, palette.soft).apply { circle(null); setOnClickListener { ime.app.clips.remove(c); fill() } }, lp(px(34f), px(34f)))
        })
        setOnClickListener { ime.paste(c.text) }
    }
}

@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class EditPanel(context: Context, private val ime: Ime, private val palette: Palette) : LinearLayout(context) {
    private var selecting = false
    /** Alçak klavyede tuş araları daralır ki yazılar kırpılmasın. */
    private val gap = if (ime.bodyHeight() < px(200f)) px(1.5f) else px(3f)
    private val select = context.label("Seç", 15f, palette.text).apply { gravity = Gravity.CENTER }

    private fun send(code: Int) = ime.sendKey(code, if (selecting) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0)

    private fun LinearLayout.key(icon: String?, text: String, weight: Float = 1f, repeats: Boolean = false, act: () -> Unit) = addView(
        (if (icon != null) IconView(context, icon, text, palette, 25f) else context.label(text, 14.5f, palette.text).apply { gravity = Gravity.CENTER; setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP) }).apply {
            touchable(palette, round(palette.key, dp(10f)), dp(10f))
            if (!repeats) setOnClickListener { act() } else {
                val again = object : Runnable { override fun run() { act(); postDelayed(this, 60) } }
                setOnTouchListener { v, e ->
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> { v.isPressed = true; act(); postDelayed(again, 380) }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.isPressed = false; removeCallbacks(again) }
                    }
                    true
                }
            }
        }, lp(0, FILL, weight).apply { setMargins(px(3f), gap, px(3f), gap) },
    )

    init {
        orientation = VERTICAL
        setPadding(px(6f), 0, px(6f), px(4f))
        addView(context.panelTop(palette, "Metin düzenleme", { ime.closePanel() }), lp(FILL, px(40f)))
        addView(context.row {
            addView(context.column {
                addView(context.row {
                    key(Glyphs.KEYBOARD_ARROW_LEFT, "Sola", 1f, true) { send(KeyEvent.KEYCODE_DPAD_LEFT) }
                    addView(context.column {
                        addView(context.row { key(Glyphs.KEYBOARD_ARROW_UP, "Yukarı", 1f, true) { send(KeyEvent.KEYCODE_DPAD_UP) } }, lp(FILL, 0, 1f))
                        addView(context.row { addView(select, lp(FILL, FILL).apply { setMargins(px(3f), gap, px(3f), gap) }) }, lp(FILL, 0, 1f))
                        addView(context.row { key(Glyphs.KEYBOARD_ARROW_DOWN, "Aşağı", 1f, true) { send(KeyEvent.KEYCODE_DPAD_DOWN) } }, lp(FILL, 0, 1f))
                    }, lp(0, FILL, 1.25f))
                    key(Glyphs.KEYBOARD_ARROW_RIGHT, "Sağa", 1f, true) { send(KeyEvent.KEYCODE_DPAD_RIGHT) }
                }, lp(FILL, 0, 3f))
                addView(context.row {
                    key(Glyphs.FIRST_PAGE, "Satır başı") { send(KeyEvent.KEYCODE_MOVE_HOME) }
                    key(Glyphs.LAST_PAGE, "Satır sonu") { send(KeyEvent.KEYCODE_MOVE_END) }
                }, lp(FILL, 0, 1f))
            }, lp(0, FILL, 2.2f))
            addView(context.column {
                addView(context.row { key(null, "Tümünü seç") { ime.menu(android.R.id.selectAll) } }, lp(FILL, 0, 1f))
                addView(context.row { key(null, "Kes") { ime.menu(android.R.id.cut); mode(false) } }, lp(FILL, 0, 1f))
                addView(context.row { key(null, "Kopyala") { ime.menu(android.R.id.copy); mode(false) } }, lp(FILL, 0, 1f))
                addView(context.row { key(null, "Yapıştır") { ime.menu(android.R.id.paste); mode(false) } }, lp(FILL, 0, 1f))
                addView(context.row { key(Glyphs.BACKSPACE, "Sil", 1f, true) { ime.onDelete(0) } }, lp(FILL, 0, 1f))
            }, lp(0, FILL, 1f))
        }, lp(FILL, 0, 1f))
        select.setOnClickListener { mode(!selecting) }
        mode(false)
    }

    private fun mode(on: Boolean) {
        selecting = on
        select.touchable(palette, round(if (on) palette.accent else palette.key, dp(10f)), dp(10f))
        select.setTextColor(if (on) palette.onAccent else palette.text)
    }
}

@SuppressLint("ViewConstructor")
class ThemePanel(context: Context, ime: Ime, palette: Palette) : ScrollView(context) {
    init {
        addView(context.column {
            addView(context.panelTop(palette, "Tema", { ime.closePanel() }), lp(FILL, px(42f)))
            addView(context.row {
                Palette.themes.forEach { (id, name) ->
                    addView(context.label(name, 13.5f, if (Prefs.theme == id) palette.onAccent else palette.text).apply {
                        gravity = Gravity.CENTER
                        touchable(palette, round(if (Prefs.theme == id) palette.accent else palette.key, dp(20f)), dp(20f))
                        setOnClickListener { Prefs.theme = id; ime.rebuild(Tool.TEMA) }
                    }, lp(0, px(40f), if (name.length > 8) 1.6f else 1f).apply { setMargins(px(4f), 0, px(4f), 0) })
                }
            }, lp(FILL, WRAP).apply { setMargins(px(12f), px(6f), px(12f), 0) })
            addView(context.row {
                gravity = Gravity.CENTER
                Palette.accents.keys.forEach { id ->
                    val p = Palette.of(context, accent = id)
                    addView(FrameLayout(context).apply {
                        contentDescription = Palette.accentNames[id]
                        touchable(palette, round(p.func, dp(24f), px(if (Prefs.accent == id) 3f else 0f), p.accent))
                        addView(View(context).apply { background = round(p.accent, dp(24f)) }, fp(px(20f), px(20f), Gravity.CENTER))
                        setOnClickListener { Prefs.accent = id; ime.rebuild(Tool.TEMA) }
                    }, lp(px(48f), px(48f)).apply { setMargins(px(8f), 0, px(8f), 0) })
                }
            }, lp(FILL, px(76f)))
        })
        isVerticalScrollBarEnabled = false
    }
}

/** Dil listeleri: klavye dili seçimi ve çeviri dili seçimi. */
@SuppressLint("ViewConstructor")
class PickPanel(context: Context, ime: Ime, palette: Palette, title: String, items: List<Lang>, chosen: String?, marked: Set<String>, footer: Pair<String, () -> Unit>?, back: () -> Unit, pick: (Lang) -> Unit) : LinearLayout(context) {
    init {
        orientation = VERTICAL
        addView(context.panelTop(palette, title, back) {
            if (footer != null) addView(context.label(footer.first, 14f, palette.accent).apply { gravity = Gravity.CENTER; setPadding(px(14f), 0, px(14f), 0); touchable(palette); setOnClickListener { footer.second() } }, lp(WRAP, px(38f)))
        }, lp(FILL, px(42f)))
        addView(ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(context.column {
                setPadding(px(10f), 0, px(10f), px(8f))
                items.chunked(2).forEach { pair ->
                    addView(context.row {
                        pair.forEach { l ->
                            addView(context.row {
                                val on = l.code == chosen
                                touchable(palette, round(if (on) palette.accent else palette.key, dp(12f)), dp(12f))
                                setPadding(px(14f), 0, px(8f), 0)
                                addView(context.column {
                                    addView(context.label(l.data.turkish, 15f, if (on) palette.onAccent else palette.text))
                                    addView(context.label(l.data.name, 12f, if (on) palette.onAccent.alpha(.8f) else palette.soft).apply { setPadding(0, px(2f), 0, 0) })
                                }, lp(0, WRAP, 1f))
                                if (l.code in marked) addView(IconView(context, Glyphs.CHECK, "İndirildi", palette, 18f, if (on) palette.onAccent else palette.soft), lp(px(28f), px(28f)))
                                setOnClickListener { pick(l) }
                            }, lp(0, px(50f), 1f).apply { setMargins(px(3f), px(3f), px(3f), px(3f)) })
                        }
                        if (pair.size == 1) addView(View(context), lp(0, 1, 1f).apply { setMargins(px(3f), 0, px(3f), 0) })
                    }, lp(FILL, WRAP))
                }
            })
        }, lp(FILL, 0, 1f))
    }
}

/** Yükseklik ayarı: tutamacı sürükle, bırakınca kalır. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class ResizePanel(context: Context, private val ime: Ime, palette: Palette) : FrameLayout(context) {
    init {
        setBackgroundColor(palette.bg.alpha(.72f))
        isClickable = true
        var y = 0f
        var start = 0
        addView(IconView(context, Glyphs.DRAG_HANDLE, "Yüksekliği sürükleyerek ayarla", palette, 28f, palette.onAccent).apply {
            background = round(palette.accent, dp(18f))
            setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { y = e.rawY; start = Prefs.height }
                    MotionEvent.ACTION_MOVE -> { Prefs.height = (start + (y - e.rawY) / dp(2.03f)).roundToInt().coerceIn(75, 135); ime.resized() }
                }
                true
            }
        }, fp(px(72f), px(36f), Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = px(6f) })
        addView(context.row {
            fun button(icon: String, name: String, act: () -> Unit) = addView(IconView(context, icon, name, palette, 24f).apply { circle(palette.key); setOnClickListener { act() } }, lp(px(52f), px(52f)).apply { setMargins(px(10f), 0, px(10f), 0) })
            button(Glyphs.REFRESH, "Sıfırla") { Prefs.height = 100; ime.resized() }
            button(Glyphs.CHECK, "Tamam") { ime.closePanel() }
        }, fp(WRAP, WRAP, Gravity.CENTER))
    }
}

fun Context.shareKeyboard() = open(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Main Keyboard: https://github.com/${BuildConfig.REPO}"), "Klavyeyi paylaş").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
