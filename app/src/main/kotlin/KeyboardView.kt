package io.github.orkuntarlaci.klavye

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import kotlin.math.abs
import kotlin.math.hypot

interface KeyHost {
    /** [touch]: parmağın tuş birimiyle yeri; düzeltme bunu kullanır. */
    fun onKey(key: Key, text: String, touch: FloatArray?)
    fun onDelete(repeat: Int)
    fun onDeleteSwipe(steps: Int, done: Boolean)
    fun onCursor(steps: Int)
    fun onGlide(points: List<FloatArray>)
    /** Parmak gezerken: o ana kadarki yol. */
    fun onGliding(points: List<FloatArray>)
    fun onHold(key: Key): Boolean
    fun onPress()
}

/** Tuş takımı. Tek bir çizim yüzeyi: tuş başına görünüm yok, bu yüzden hızlı ve hafif. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class KeyboardView(context: Context, private val host: KeyHost, private val popup: PopupLayer) : View(context) {
    var palette = Palette.of(context)
        set(v) { field = v; icons.clear(); invalidate() }
    var rows: List<Row> = emptyList()
        private set
    var shift = 0
        set(v) { if (field != v) { field = v; invalidate(); access.invalidateRoot() } }
    var enterIcon = Glyphs.ARROW_FORWARD
        set(v) { field = v; invalidate() }
    var enterText: String? = null
    var spaceText = ""
    var glideAllowed = false
    var keyMap = KeyMap(emptyMap())
        private set
    private var unit = 1f
    private var rowHeight = 1f
    private val icons = HashMap<String, Icon>()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val rect = RectF()
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val trail = ArrayList<FloatArray>()
    private val access = Access()

    init { ViewCompat.setAccessibilityDelegate(this, access) }

    fun show(rows: List<Row>) {
        cancel()
        this.rows = rows
        place()
        invalidate()
        access.invalidateRoot()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = place()

    private fun place() {
        if (width == 0 || rows.isEmpty()) return
        val pad = dp(2.46f)
        val inner = width - 2 * pad
        rowHeight = height / rows.size.toFloat()
        unit = inner * (rows.flatMap { it.keys }.filter { it.letter }.minOfOrNull { it.width } ?: .1f)
        val at = HashMap<Char, FloatArray>()
        rows.forEachIndexed { r, row ->
            var x = pad + inner * (1f - row.keys.sumOf { it.width.toDouble() }.toFloat()) / 2
            for (k in row.keys) {
                k.x = x; k.y = r * rowHeight; k.w = inner * k.width; k.h = rowHeight
                x += k.w
                if (k.act == Do.TEXT) {
                    val p = point(k.x + k.w / 2, k.y + k.h / 2)
                    if (k.up.length == 1) at.putIfAbsent(k.up.lowercase()[0], p)
                    if (k.low.length == 1) at[k.low[0]] = p
                }
            }
        }
        keyMap = KeyMap(at)
    }

    private fun point(x: Float, y: Float) = floatArrayOf(x / unit, y / rowHeight * 1.2f)

    // ------------------------------------------------------------ Çizim

    private fun icon(data: String, size: Float, color: Int) = icons.getOrPut("$size$color$data") { Icon(data, px(size), color) }

    private fun drawIcon(canvas: Canvas, data: String, size: Float, color: Int, cx: Float, cy: Float) {
        val i = icon(data, size, color)
        val h = i.intrinsicWidth / 2
        i.setBounds(cx.toInt() - h, cy.toInt() - h, cx.toInt() + h, cy.toInt() + h)
        i.draw(canvas)
    }

    private fun drawText(canvas: Canvas, text: String, size: Float, color: Int, cx: Float, cy: Float, limit: Float = Float.MAX_VALUE, bold: Boolean = false) {
        ink.typeface = if (bold) MEDIUM else android.graphics.Typeface.DEFAULT
        ink.textSize = dp(size)
        ink.color = color
        val w = ink.measureText(text)
        if (w > limit) ink.textSize *= limit / w
        canvas.drawText(text, cx, cy - (ink.ascent() + ink.descent()) / 2, ink)
    }

    override fun onDraw(canvas: Canvas) {
        val scale = (rowHeight / dp(50.6f)).coerceIn(.72f, 1.25f)
        val gx = dp(2.46f)
        val gy = dp(4.9f) * scale
        for (row in rows) for (k in row.keys) {
            rect.set(k.x + gx, k.y + gy, k.x + k.w - gx, k.y + k.h - gy)
            val held = pointers.values.any { it.key === k && !it.glide }
            val base = if (k.look == Look.LETTER) palette.key else palette.func
            if (Prefs.borders || k.look != Look.LETTER || k.act == Do.SPACE || held) {
                fill.color = if (held) blend(base, palette.text, .16f) else base
                val r = if (k.look == Look.PILL) rect.height() / 2 else dp(5f)
                canvas.drawRoundRect(rect, r, r, fill)
            }
            val cx = rect.centerX()
            val cy = rect.centerY()
            when (k.act) {
                Do.TEXT -> {
                    val label = k.text(shift > 0)
                    val color = if (k.look == Look.LETTER) palette.text else palette.funcText
                    drawText(canvas, label, (if (label.length > 1) 19f else 22.5f) * scale, color, cx, cy, rect.width() * .92f)
                    if (k.hint != null && Prefs.hints) drawText(canvas, k.hint, 10f * scale, blend(palette.soft, palette.text, .3f), rect.right - dp(4.9f), rect.top + dp(8f) * scale, bold = true)
                }
                Do.SHIFT -> drawIcon(canvas, if (shift == 2) Glyphs.SHIFT_LOCK_FILL else if (shift == 1) Glyphs.SHIFT_FILL else Glyphs.SHIFT, 33f * scale, if (shift > 0) palette.accent else palette.funcText, cx, cy)
                Do.DELETE -> drawIcon(canvas, Glyphs.BACKSPACE, 30f * scale, palette.funcText, cx, cy)
                Do.SYMBOLS, Do.MORE, Do.LETTERS -> drawText(canvas, k.low, 15f * scale, palette.funcText, cx, cy, rect.width() * .8f, true)
                Do.NUMPAD -> { drawText(canvas, "1 2", 12.5f * scale, palette.text, cx, cy - dp(6.3f) * scale, bold = true); drawText(canvas, "3 4", 12.5f * scale, palette.text, cx, cy + dp(6.3f) * scale, bold = true) }
                Do.EMOJI -> drawIcon(canvas, Glyphs.MOOD, 24f * scale, palette.text, cx, cy)
                Do.LANGUAGE -> drawIcon(canvas, Glyphs.LANGUAGE, 23f * scale, palette.text, cx, cy)
                Do.SPACE -> if (k.look == Look.FUNCTION) drawIcon(canvas, Glyphs.SPACE_BAR, 24f * scale, palette.funcText, cx, cy) else if (spaceText.isNotEmpty()) drawText(canvas, spaceText, 13f * scale, palette.soft, cx, cy, rect.width() * .9f)
                Do.ENTER -> enterText?.let { drawText(canvas, it, 14f * scale, palette.funcText, cx, cy, rect.width() * .85f) } ?: drawIcon(canvas, enterIcon, 27f * scale, palette.funcText, cx, cy)
            }
        }
        if (trail.size > 1 && Prefs.glideTrail) drawTrail(canvas)
    }

    /** Parmağın izi: uçta kalın, geriye doğru incelip solar. */
    private fun drawTrail(canvas: Canvas) {
        val now = SystemClock.uptimeMillis() - trailBase
        val from = trail.indexOfFirst { now - it[2] < TRAIL }
        if (from < 0) { trail.clear(); return }
        val layer = canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), 215)
        for (i in maxOf(from, 1) until trail.size) {
            val a = trail[i - 1]
            val b = trail[i]
            val fresh = (1f - (now - b[2]) / TRAIL).coerceIn(0f, 1f)
            // Kelimenin başı da bütün iz boyunca biraz incelir; yoksa hızlı çizilen iz düz bir şerit olur.
            val along = .35f + .65f * i / trail.size
            trailPaint.color = blend(palette.key, palette.accent, .3f + .7f * fresh)
            trailPaint.strokeWidth = dp(1.5f) + dp(9.5f) * fresh * along
            canvas.drawLine(a[0], a[1], b[0], b[1], trailPaint)
        }
        canvas.restoreToCount(layer)
        postInvalidateOnAnimation()
    }

    // ------------------------------------------------------------ Dokunma

    private inner class Pointer(val id: Int, var key: Key, val x: Float, val y: Float, val time: Long) {
        var glide = false
        var dead = false
        var options = false
        var steps = 0
        var swipe = false
        var touch = point(x, y)
        val points = ArrayList<FloatArray>()
        val hold = Runnable { held(this) }
    }

    private val pointers = LinkedHashMap<Int, Pointer>()
    private var trailBase = 0L
    private var lastGuess = 0L

    private fun hit(x: Float, y: Float): Key? {
        val row = rows.getOrNull((y / rowHeight).toInt().coerceIn(0, rows.size - 1)) ?: return null
        return row.keys.minByOrNull { if (x < it.x) it.x - x else if (x > it.x + it.w) x - it.x - it.w else 0f }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                if (pointers.values.any { it.glide || it.options }) return true
                // İkinci parmak indiğinde ilki sayılır: hızlı yazarken harf düşmez.
                pointers.values.toList().forEach { if (it.key.act == Do.TEXT || it.key.act == Do.SPACE) finish(it) }
                val key = hit(e.getX(i), e.getY(i)) ?: return true
                val p = Pointer(e.getPointerId(i), key, e.getX(i), e.getY(i), e.eventTime)
                pointers[p.id] = p
                feedback()
                host.onPress()
                when (key.act) {
                    Do.DELETE -> { host.onDelete(0); postDelayed(p.hold, 380) }
                    Do.SHIFT -> { host.onKey(key, "", null); p.dead = true }
                    else -> { postDelayed(p.hold, Prefs.longPress.toLong()); preview(p) }
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) {
                val p = pointers[e.getPointerId(i)] ?: continue
                if (p.dead) continue
                if (p.key.letter && p.points.isEmpty()) p.points += point(p.x, p.y)
                if (glideAllowed && p.key.letter && pointers.size == 1) {
                    for (h in 0 until e.historySize) {
                        p.points += point(e.getHistoricalX(i, h), e.getHistoricalY(i, h))
                        if (p.glide) trail += floatArrayOf(e.getHistoricalX(i, h), e.getHistoricalY(i, h), (e.getHistoricalEventTime(h) - trailBase).toFloat())
                    }
                    p.points += point(e.getX(i), e.getY(i))
                }
                move(p, e.getX(i), e.getY(i), e.eventTime)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> pointers[e.getPointerId(e.actionIndex)]?.let(::finish)
            MotionEvent.ACTION_CANCEL -> cancel()
        }
        return true
    }

    private fun move(p: Pointer, x: Float, y: Float, time: Long) {
        val dx = x - p.x
        val dy = y - p.y
        when {
            // İlk harfte beklenip seçenekler açılmış olsa da parmak uzaklaşınca kaydırma başlar.
            p.options -> if (canGlide(p) && (dy > rowHeight * .7f || popup.away(x + left(), y + top(), unit * .6f))) startGlide(p, x, y, time) else popup.move(x + left())
            p.glide -> {
                trail += floatArrayOf(x, y, (time - trailBase).toFloat())
                invalidate()
                if (time - lastGuess > 70) { lastGuess = time; host.onGliding(ArrayList(p.points)) }
            }
            p.key.act == Do.SPACE && Prefs.spaceCursor && (p.swipe || abs(dx) > dp(14f)) -> {
                removeCallbacks(p.hold)
                p.swipe = true
                val s = (dx / dp(9f)).toInt()
                if (s != p.steps) { host.onCursor(s - p.steps); p.steps = s }
            }
            p.key.act == Do.DELETE && Prefs.deleteSwipe && (p.swipe || dx < -unit * .9f) -> {
                removeCallbacks(p.hold)
                p.swipe = true
                val s = (-dx / dp(16f)).toInt().coerceAtLeast(0)
                if (s != p.steps) { p.steps = s; host.onDeleteSwipe(s, false) }
            }
            canGlide(p) && hypot(dx, dy) > unit * .85f -> startGlide(p, x, y, time)
            p.key.act == Do.TEXT && hypot(dx, dy) > unit * .5f -> hit(x, y)?.let { k ->
                // Parmak kayarsa bırakıldığı tuş sayılır.
                if (k !== p.key && k.act == Do.TEXT) {
                    p.key = k
                    p.touch = point(x, y)
                    removeCallbacks(p.hold)
                    postDelayed(p.hold, Prefs.longPress.toLong())
                    preview(p)
                    invalidate()
                }
            }
        }
    }

    private fun canGlide(p: Pointer) = p.key.letter && glideAllowed && pointers.size == 1

    private fun startGlide(p: Pointer, x: Float, y: Float, time: Long) {
        removeCallbacks(p.hold)
        popup.hide()
        p.options = false
        p.glide = true
        trail.clear()
        trailBase = time
        lastGuess = time
        trail += floatArrayOf(p.x, p.y, 0f)
        trail += floatArrayOf(x, y, 0f)
        invalidate()
    }

    private fun held(p: Pointer) {
        if (pointers[p.id] !== p) return
        val k = p.key
        when {
            k.act == Do.DELETE -> { p.steps++; host.onDelete(p.steps); postDelayed(p.hold, if (p.steps > 14) 90 else 48) }
            k.more.isNotEmpty() -> {
                p.options = true
                val items = if (shift > 0 && k.letter) k.more.map { if (it == "ß") it else it.uppercase() } else k.more
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                popup.options(items, k.x + left(), k.y + top(), k.w, k.h, palette)
            }
            host.onHold(k) -> { p.dead = true; popup.hide(); performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
        }
    }

    private fun finish(p: Pointer) {
        removeCallbacks(p.hold)
        pointers.remove(p.id)
        val chosen = if (p.options) popup.chosen() else null
        popup.hide()
        invalidate()
        when {
            p.dead -> {}
            p.options -> if (chosen != null) host.onKey(p.key, chosen, null)
            p.glide -> host.onGlide(p.points)
            p.key.act == Do.DELETE -> if (p.swipe) host.onDeleteSwipe(p.steps, true)
            p.swipe -> {}
            else -> host.onKey(p.key, p.key.text(shift > 0), p.touch)
        }
    }

    fun cancel() {
        pointers.values.forEach { removeCallbacks(it.hold) }
        pointers.clear()
        trail.clear()
        popup.hide()
        invalidate()
    }

    private companion object { const val TRAIL = 750f }

    private fun left(): Float = offset().first
    private fun top(): Float = offset().second
    private val mine = IntArray(2)
    private val theirs = IntArray(2)
    private fun offset(): Pair<Float, Float> {
        getLocationInWindow(mine)
        popup.getLocationInWindow(theirs)
        return (mine[0] - theirs[0]).toFloat() to (mine[1] - theirs[1]).toFloat()
    }

    private fun preview(p: Pointer) {
        if (!Prefs.preview || p.key.act != Do.TEXT || p.key.look != Look.LETTER) return popup.hide()
        popup.preview(p.key.text(shift > 0), p.key.x + left(), p.key.y + top(), p.key.w, p.key.h, palette)
    }

    fun feedback() {
        if (Prefs.vibrate) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (Prefs.sound) context.getSystemService(android.media.AudioManager::class.java).playSoundEffect(android.media.AudioManager.FX_KEYPRESS_STANDARD, .4f)
    }

    // ------------------------------------------------------------ TalkBack

    override fun dispatchHoverEvent(e: MotionEvent) = access.dispatchHoverEvent(e) || super.dispatchHoverEvent(e)

    private inner class Access : ExploreByTouchHelper(this) {
        private fun flat() = rows.flatMap { it.keys }
        override fun getVirtualViewAt(x: Float, y: Float) = hit(x, y)?.let { flat().indexOf(it) } ?: INVALID_ID
        override fun getVisibleVirtualViews(ids: MutableList<Int>) { ids += flat().indices }
        override fun onPopulateNodeForVirtualView(id: Int, node: AccessibilityNodeInfoCompat) {
            val k = flat().getOrNull(id)
            node.contentDescription = when (k?.act) {
                null -> ""
                Do.TEXT -> k.text(shift > 0)
                Do.SHIFT -> "Büyük harf"
                Do.DELETE -> "Sil"
                Do.SYMBOLS, Do.MORE -> "Semboller"
                Do.LETTERS -> "Harfler"
                Do.NUMPAD -> "Sayı tuşları"
                Do.EMOJI -> "Emoji"
                Do.LANGUAGE -> "Dil değiştir"
                Do.SPACE -> "Boşluk"
                Do.ENTER -> "Enter"
            }
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)
            @Suppress("DEPRECATION")
            node.setBoundsInParent(if (k == null) Rect(0, 0, 1, 1) else Rect(k.x.toInt(), k.y.toInt(), (k.x + k.w).toInt(), (k.y + k.h).toInt()))
        }
        override fun onPerformActionForVirtualView(id: Int, action: Int, arguments: Bundle?): Boolean {
            val k = flat().getOrNull(id) ?: return false
            if (action != AccessibilityNodeInfoCompat.ACTION_CLICK) return false
            if (k.act == Do.DELETE) host.onDelete(0) else host.onKey(k, k.text(shift > 0), null)
            sendEventForVirtualView(id, AccessibilityEvent.TYPE_VIEW_CLICKED)
            return true
        }
    }
}

fun blend(a: Int, b: Int, t: Float): Int {
    fun c(s: Int) = (((a shr s) and 255) * (1 - t) + ((b shr s) and 255) * t).toInt() shl s
    return 0xFF000000.toInt() or c(16) or c(8) or c(0)
}

/** Basılan harfin büyütülmüş hâli ve uzun basınca çıkan seçenekler; tuşların üstüne çizilir. */
class PopupLayer(context: Context) : View(context) {
    private var items: List<String> = emptyList()
    private var single = false
    private var picked = 0
    private val box = RectF()
    private var cell = 0f
    private var palette = Palette.of(context)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun preview(text: String, x: Float, y: Float, w: Float, h: Float, p: Palette) {
        palette = p; items = listOf(text); single = true; picked = -1
        cell = w.coerceAtLeast(dp(34f))
        val cx = (x + w / 2).coerceIn(cell / 2, width - cell / 2)
        val top = (y - h * .92f).coerceAtLeast(0f)
        box.set(cx - cell / 2, top, cx + cell / 2, top + h * .92f)
        invalidate()
    }

    fun options(list: List<String>, x: Float, y: Float, w: Float, h: Float, p: Palette) {
        palette = p; items = list; single = false; picked = 0
        cell = minOf(w.coerceAtLeast(dp(38f)), (width - dp(12f)) / list.size)
        val total = cell * list.size
        val from = (x + w / 2 - cell / 2).coerceAtMost(width - total - dp(6f)).coerceAtLeast(dp(6f))
        // Sağa sığmazsa liste ters döner ki ilk seçenek hep parmağın üstünde kalsın.
        start = (((x + w / 2) - from) / cell).toInt().coerceIn(0, list.size - 1)
        if (start > 0) { items = list.toMutableList().apply { add(start.coerceAtMost(size - 1), removeAt(0)) } }
        picked = start
        val top = (y - h * .95f).coerceAtLeast(0f)
        box.set(from, top, from + total, top + h * .92f)
        invalidate()
    }
    private var start = 0

    fun move(x: Float) {
        val i = ((x - box.left) / cell).toInt().coerceIn(0, items.size - 1)
        if (i != picked) { picked = i; performHapticFeedback(HapticFeedbackConstants.TEXT_HANDLE_MOVE); invalidate() }
    }
    /** Parmak seçeneklerin yanından ya da üstünden iyice uzaklaştı mı? */
    fun away(x: Float, y: Float, by: Float) = x < box.left - by || x > box.right + by || y < box.top - by
    fun chosen(): String? = if (single) null else items.getOrNull(picked)
    fun hide() { if (items.isNotEmpty()) { items = emptyList(); invalidate() } }

    override fun onDraw(canvas: Canvas) {
        if (items.isEmpty()) return
        val r = if (single) dp(10f) else box.height() / 2
        fill.color = blend(palette.func, palette.text, .08f)
        canvas.drawRoundRect(box, r, r, fill)
        items.forEachIndexed { i, s ->
            val cx = box.left + cell * (i + .5f)
            val on = i == picked && !single
            if (on) {
                fill.color = palette.accent
                canvas.drawRoundRect(cx - cell / 2 + dp(2f), box.top + dp(2f), cx + cell / 2 - dp(2f), box.bottom - dp(2f), r, r, fill)
            }
            val color = if (on) palette.onAccent else palette.text
            val glyph = when (s) { "ayar" -> Glyphs.SETTINGS; "tekel" -> Glyphs.MOBILE_HAND; "kayan" -> Glyphs.PICTURE_IN_PICTURE_ALT; else -> null }
            if (glyph != null) Icon(glyph, px(22f), color).run {
                setBounds((cx - dp(11f)).toInt(), (box.centerY() - dp(11f)).toInt(), (cx + dp(11f)).toInt(), (box.centerY() + dp(11f)).toInt())
                draw(canvas)
            } else {
                ink.color = color
                ink.textSize = dp(if (single) 27f else 21f)
                val w = ink.measureText(s)
                if (w > cell * .88f) ink.textSize *= cell * .88f / w
                canvas.drawText(s, cx, box.centerY() - (ink.ascent() + ink.descent()) / 2, ink)
            }
        }
    }
}

private val MEDIUM = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
