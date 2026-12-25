package io.github.orkuntarlaci.klavye

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** Tek emoji; sistemde çizimi yoksa paketle gelen yazı tipini kullanır. */
@SuppressLint("ViewConstructor")
class EmojiCell(context: Context, private val palette: Palette, private val size: Float = 31f) : View(context) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = palette.text }
    private val corner = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.soft }
    private val mark = Path()
    var text = ""
        private set
    private var more = false

    init { touchable(palette, null, dp(10f)) }

    fun set(text: String, more: Boolean, name: String?) {
        this.text = text; this.more = more
        contentDescription = name ?: text
        ink.typeface = context.app.emoji.face(text)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        ink.textSize = dp(size)
        val w = ink.measureText(text)
        if (w > width * .96f) ink.textSize *= width * .96f / w
        canvas.drawText(text, width / 2f, height / 2f - (ink.ascent() + ink.descent()) / 2, ink)
        if (more) {
            val x = width - dp(2f)
            val y = height - dp(3f)
            mark.reset(); mark.moveTo(x, y - dp(4.3f)); mark.lineTo(x, y); mark.lineTo(x - dp(4.3f), y); mark.close()
            canvas.drawPath(mark, corner)
        }
    }
}

private class Hold<V : View>(val view: V) : RecyclerView.ViewHolder(view)

/** Birleştirilmiş emojiler şeridi. */
@SuppressLint("ViewConstructor")
class MixBar(context: Context, private val ime: Ime, private val palette: Palette) : LinearLayout(context) {
    private var list: List<Kitchen.Mix> = emptyList()
    private val rows = RecyclerView(context).apply {
        layoutManager = LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false)
        itemAnimator = null
        overScrollMode = OVER_SCROLL_NEVER
    }
    private val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = list.size
        override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder = Hold(ImageView(context).apply {
            layoutParams = RecyclerView.LayoutParams(px(54f), FILL)
            setPadding(px(5f), px(5f), px(5f), px(5f))
            touchable(palette, null, dp(12f))
        })
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val m = list[position]
            val v = holder.itemView as ImageView
            v.tag = m.name
            v.contentDescription = "Birleşik emoji"
            v.setOnClickListener { ime.sendMix(m) }
            val ready = ime.app.kitchen.cached(m)
            v.setImageBitmap(ready)
            if (ready == null) ime.app.slow.execute {
                if (v.tag != m.name) return@execute
                val b = ime.app.kitchen.load(m)
                v.post { if (v.tag == m.name && b != null) v.setImageBitmap(b) }
            }
        }
    }

    init {
        gravity = Gravity.CENTER_VERTICAL
        rows.adapter = adapter
        addView(rows, lp(0, FILL, 1f).apply { leftMargin = px(6f) })
        addView(IconView(context, Glyphs.CLOSE, "Birleştirmeyi kapat", palette, 19f, palette.soft).apply { circle(null); setOnClickListener { this@MixBar.visibility = GONE } }, lp(px(38f), px(38f)).apply { rightMargin = px(4f) })
        visibility = GONE
    }

    fun show(e: String, before: String?) {
        ime.app.slow.execute {
            val found = ime.app.kitchen.all(e, before)
            post {
                list = found
                @SuppressLint("NotifyDataSetChanged") adapter.notifyDataSetChanged()
                rows.scrollToPosition(0)
                visibility = if (found.isEmpty()) GONE else VISIBLE
            }
        }
    }
}

@SuppressLint("ViewConstructor")
class EmojiPanel(context: Context, private val ime: Ime, private val palette: Palette) : FrameLayout(context) {
    private class Item(val title: String?, val emo: Emo?, val text: String = "", val group: Int = 0)

    private val data = context.app.emoji
    private val items = ArrayList<Item>()
    private val starts = ArrayList<Int>()
    private val tabs = context.row()
    private val tabScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER; addView(tabs) }
    private val manager = GridLayoutManager(context, 8)
    private val grid = RecyclerView(context)
    private val faces = ScrollView(context).apply { isVerticalScrollBarEnabled = false; visibility = GONE }
    private val mix = MixBar(context, ime, palette)
    private val emojiTab = IconView(context, Glyphs.MOOD, "Emoji", palette, 23f)
    private val faceTab = context.label(":-)", 17f, palette.funcText).apply { gravity = Gravity.CENTER }
    private var tab = -1
    private var last: String? = null
    private var card: View? = null

    private val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = items.size
        override fun getItemViewType(position: Int) = if (items[position].title != null) 0 else 1
        override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder = if (type == 0)
            Hold(context.label("", 13.5f, palette.soft).apply { layoutParams = RecyclerView.LayoutParams(FILL, px(27f)); setPadding(px(7f), 0, 0, 0) })
        else Hold(EmojiCell(context, palette).apply { layoutParams = RecyclerView.LayoutParams(FILL, px(50.5f)) })
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val i = items[position]
            if (i.title != null) { (holder.itemView as android.widget.TextView).text = i.title; return }
            val v = holder.itemView as EmojiCell
            val e = i.emo
            val shown = if (i.group == 0 || e == null) i.text else data.favourite(e)
            val colours = data.colours(shown)
            v.set(shown, e != null && e.variants.isNotEmpty() || colours.isNotEmpty(), e?.name)
            v.setOnClickListener { pick(v.text) }
            v.setOnLongClickListener {
                if (colours.isNotEmpty()) { choices(colours, 5, ::pick); true }
                else if (e == null || e.variants.isEmpty()) { if (Prefs.kitchen) mix.show(v.text, null); true } else { variants(e); true }
            }
        }
    }

    init {
        setBackgroundColor(palette.panel)
        manager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() { override fun getSpanSize(position: Int) = if (items[position].title != null) 8 else 1 }
        grid.layoutManager = manager
        grid.adapter = adapter
        grid.itemAnimator = null
        grid.setHasFixedSize(true)
        grid.recycledViewPool.setMaxRecycledViews(1, 48)
        grid.setPadding(px(5f), 0, px(5f), px(4f))
        grid.clipToPadding = false
        grid.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(r: RecyclerView, dx: Int, dy: Int) { val p = manager.findFirstVisibleItemPosition(); select(starts.indexOfLast { it <= p }.coerceAtLeast(0)) }
        })

        val top = context.row {
            addView(IconView(context, Glyphs.ARROW_BACK, "Klavyeye dön", palette, 22f).apply { circle(palette.field); setOnClickListener { ime.closePanel() } }, lp(px(34.5f), px(34.5f)).apply { leftMargin = px(8f) })
            addView(context.row {
                touchable(palette, round(palette.field, dp(18f)), dp(18f))
                addView(IconView(context, Glyphs.SEARCH, "", palette, 20f), lp(px(20f), FILL).apply { leftMargin = px(7.5f) })
                addView(context.label("Ara", 15f, palette.text), lp(WRAP, FILL).apply { leftMargin = px(5f) })
                setOnClickListener { ime.searchEmoji() }
            }, lp(px(110f), px(34.5f)).apply { leftMargin = px(8f); rightMargin = px(8f) })
            addView(tabScroll, lp(0, FILL, 1f))
        }
        val bottom = context.row {
            fun pill(v: View, act: () -> Unit) = addView(v.apply { setOnClickListener { act() } }, lp(0, px(37.5f), 1f).apply { setMargins(px(2.5f), 0, px(2.5f), 0) })
            pill(context.label("ABC", 15f, palette.funcText).apply { gravity = Gravity.CENTER; touchable(palette) }) { ime.closePanel() }
            pill(emojiTab) { mode(false) }
            pill(IconView(context, Glyphs.GIF, "GIF yok", palette, 40f, palette.soft.alpha(.55f)).apply { touchable(palette, round(palette.field, dp(10f)), dp(10f)) }) { context.toast("GIF araması bu sürümde yok") }
            pill(IconView(context, Glyphs.STICKER, "Çıkartma yok", palette, 23f, palette.soft.alpha(.55f)).apply { touchable(palette, round(palette.field, dp(10f)), dp(10f)) }) { context.toast("Çıkartma yerine emoji birleştirmeyi kullanabilirsin") }
            pill(faceTab) { mode(true) }
            addView(IconView(context, Glyphs.BACKSPACE, "Sil", palette, 29f, palette.funcText).apply { touchable(palette); setOnTouchListener(Repeat { ime.onDelete(it) }) }, lp(0, px(37.5f), 1f).apply { setMargins(px(2.5f), 0, px(2.5f), 0) })
            setPadding(px(2.5f), 0, px(2.5f), 0)
        }
        addView(context.column {
            addView(top, lp(FILL, px(44f)))
            addView(mix, lp(FILL, px(54f)))
            addView(FrameLayout(context).apply { addView(grid, fp(FILL, FILL)); addView(faces, fp(FILL, FILL)) }, lp(FILL, 0, 1f))
            addView(bottom, lp(FILL, px(46f)))
        }, fp(FILL, FILL))
        load()
        mode(false)
    }

    private fun load() {
        items.clear(); starts.clear()
        val recent = data.recent
        starts += 0
        if (recent.isNotEmpty()) {
            items += Item("Son Kullanılan Emojiler", null)
            recent.forEach { items += Item(null, data.of(it), it, 0) }
        }
        data.groups.forEachIndexed { g, group ->
            starts += items.size
            items += Item(group.name, null)
            group.list.forEach { items += Item(null, it, it.text, g + 1) }
        }
        val icons = listOf(Glyphs.SCHEDULE_FILL, Glyphs.MOOD_FILL, Glyphs.EMOJI_PEOPLE_FILL, Glyphs.EMOJI_NATURE_FILL, Glyphs.EMOJI_FOOD_BEVERAGE_FILL, Glyphs.EMOJI_TRANSPORTATION_FILL, Glyphs.EMOJI_EVENTS_FILL, Glyphs.EMOJI_OBJECTS_FILL, Glyphs.EMOJI_SYMBOLS_FILL, Glyphs.FLAG_FILL)
        val names = listOf("Son kullanılanlar") + data.groups.map { it.name }
        icons.forEachIndexed { i, icon ->
            tabs.addView(IconView(context, icon, names[i], palette, 20f, palette.soft).apply { circle(null); setOnClickListener { mode(false); grid.stopScroll(); manager.scrollToPositionWithOffset(starts[i], 0); select(i) } }, lp(px(34.2f), px(34.2f)))
        }
        select(if (recent.isEmpty()) 1 else 0)
    }

    private fun select(i: Int) {
        if (i == tab) return
        (tabs.getChildAt(tab) as? IconView)?.let { it.circle(null); it.icon.color = palette.soft }
        tab = i
        val v = tabs.getChildAt(i) as? IconView ?: return
        v.circle(palette.accent)
        v.icon.color = palette.onAccent
        tabScroll.post { tabScroll.smoothScrollTo(v.left - tabScroll.width / 2 + v.width / 2, 0) }
    }

    private fun mode(face: Boolean) {
        grid.visibility = if (face) GONE else VISIBLE
        faces.visibility = if (face) VISIBLE else GONE
        if (face) mix.visibility = GONE
        emojiTab.touchable(palette, round(if (face) palette.field else palette.accent, dp(if (face) 10f else 19f)), dp(19f))
        emojiTab.icon.color = if (face) palette.funcText else palette.onAccent
        faceTab.touchable(palette, round(if (face) palette.accent else palette.field, dp(if (face) 19f else 10f)), dp(19f))
        faceTab.setTextColor(if (face) palette.onAccent else palette.funcText)
        if (face && faces.childCount == 0) faces.addView(context.column {
            setPadding(px(6f), px(4f), px(6f), px(4f))
            var row = context.row()
            var room = 0f
            for (s in EmojiData.EMOTICONS) {
                val w = if (s.length <= 4) 1f else if (s.length <= 9) 2f else 4f
                if (room < w) { row = context.row(); addView(row, lp(FILL, px(46f))); room = 4f }
                room -= w
                row.addView(context.label(s, 16f, palette.text).apply { gravity = Gravity.CENTER; touchable(palette, round(palette.field, dp(12f)), dp(12f)); setOnClickListener { ime.onPress(); ime.insert(s) } }, lp(0, px(40f), w).apply { setMargins(px(3f), 0, px(3f), 0) })
            }
        })
    }

    private fun pick(text: String) {
        ime.insert(text)
        data.used(text)
        if (Prefs.kitchen) mix.show(text, last)
        last = text
    }

    /** Ten rengi ve benzeri çeşitler. */
    private fun variants(e: Emo) {
        val all = listOf(e.text) + e.variants
        val rows = if (all.size > 6) listOf(all.take(1)) + all.drop(1).chunked(5) else listOf(all)
        choices(rows) { t -> data.prefer(e, t); pick(t); adapter.notifyItemRangeChanged(0, items.size) }
    }

    private fun choices(list: List<String>, columns: Int, act: (String) -> Unit) = choices(list.chunked(columns), act)
    private fun choices(rows: List<List<String>>, act: (String) -> Unit) {
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        close()
        val body = context.column {
            background = round(blend(palette.panel, palette.text, .13f), dp(18f))
            setPadding(px(8f), px(8f), px(8f), px(8f))
            rows.forEach { r -> addView(context.row { r.forEach { t -> addView(EmojiCell(context, palette, 32f).apply { set(t, false, null); setOnClickListener { act(t); this@EmojiPanel.close() } }, lp(px(50f), px(48f))) } }) }
        }
        card = FrameLayout(context).apply {
            setBackgroundColor(palette.panel.alpha(.6f))
            setOnClickListener { this@EmojiPanel.close() }
            addView(ScrollView(context).apply { addView(body); isVerticalScrollBarEnabled = false }, fp(WRAP, WRAP, Gravity.CENTER))
        }
        addView(card, fp(FILL, FILL))
    }

    fun close(): Boolean { val c = card ?: return false; removeView(c); card = null; return true }
}

/** Basılı tutunca yineleyen düğme. */
@SuppressLint("ClickableViewAccessibility")
class Repeat(private val act: (Int) -> Unit) : View.OnTouchListener {
    private var n = 0
    private var again: Runnable? = null
    override fun onTouch(v: View, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                v.isPressed = true
                n = 0
                act(0)
                again = object : Runnable { override fun run() { act(++n); v.postDelayed(this, 55) } }.also { v.postDelayed(it, 380) }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.isPressed = false; again?.let(v::removeCallbacks) }
        }
        return true
    }
}

/** Emoji arama: yazı alanı ve sonuçlar; altında normal klavye durur. */
@SuppressLint("ViewConstructor")
class EmojiSearch(context: Context, private val ime: Ime, private val palette: Palette) : LinearLayout(context) {
    val field = InnerField(context, palette, "Emoji ara", ime)
    private var found: List<String> = emptyList()
    private val list = RecyclerView(context)
    private val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = found.size
        override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder = Hold(EmojiCell(context, palette).apply { layoutParams = RecyclerView.LayoutParams(px(48f), FILL) })
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val e = found[position]
            (holder.itemView as EmojiCell).apply { set(e, false, context.app.emoji.of(e)?.name); setOnClickListener { ime.onPress(); ime.insertOutside(e); context.app.emoji.used(e) } }
        }
    }

    init {
        orientation = VERTICAL
        list.layoutManager = LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false)
        list.adapter = adapter
        list.itemAnimator = null
        addView(list, lp(FILL, px(48f)).apply { setMargins(px(4f), px(2f), px(4f), 0) })
        addView(context.row {
            background = round(palette.field, dp(21f))
            addView(IconView(context, Glyphs.ARROW_BACK, "Emojilere dön", palette, 21f).apply { circle(null); setOnClickListener { ime.closeSearch(true) } }, lp(px(40f), px(40f)))
            addView(field, lp(0, FILL, 1f).apply { setMargins(px(4f), 0, px(14f), 0) })
        }, lp(FILL, px(42f)).apply { setMargins(px(10f), px(2f), px(10f), px(2f)) })
        field.changed = { q -> search(q) }
        search("")
    }

    private fun search(q: String) {
        val e = context.app.emoji
        context.app.worker.execute {
            val r = if (q.isBlank()) e.recent else e.search(q)
            post { found = r; @SuppressLint("NotifyDataSetChanged") adapter.notifyDataSetChanged(); list.scrollToPosition(0) }
        }
    }
}
