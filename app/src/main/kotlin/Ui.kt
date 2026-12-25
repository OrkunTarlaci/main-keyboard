package io.github.orkuntarlaci.klavye

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.PathParser

/** Renkler; koyu tema Gboard görüntülerinden örneklendi. */
class Palette(
    val bg: Int, val key: Int, val func: Int, val text: Int, val funcText: Int, val soft: Int,
    val panel: Int, val field: Int, val accent: Int, val onAccent: Int, val light: Boolean = false,
) {
    companion object {
        val accents = mapOf(
            "mavi" to intArrayOf(0x303C4C, 0xB3CBEF, 0x243D5C, 0xC9D8EE), "yesil" to intArrayOf(0x2B3F36, 0xABD9BF, 0x1F4A35, 0xC8E3D3),
            "turuncu" to intArrayOf(0x46382B, 0xF0CBA2, 0x553615, 0xF0DAC2), "kirmizi" to intArrayOf(0x493133, 0xF1BAB6, 0x5A2622, 0xF0CFCD),
            "gri" to intArrayOf(0x3A3D44, 0xCBCED6, 0x33363D, 0xD3D6DC),
        )
        val accentNames = mapOf("mavi" to "Mavi", "yesil" to "Yeşil", "turuncu" to "Turuncu", "kirmizi" to "Kırmızı", "gri" to "Gri")
        val themes = mapOf("koyu" to "Koyu", "siyah" to "Siyah", "acik" to "Açık", "sistem" to "Sistemle aynı")
        private const val A = 0xFF000000.toInt()

        fun of(context: Context, theme: String = Prefs.theme, accent: String = Prefs.accent): Palette {
            val (func, tint, on, pale) = (accents[accent] ?: accents.getValue("mavi")).map { it or A }
            val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            return when (if (theme == "sistem") (if (night) "koyu" else "acik") else theme) {
                "siyah" -> Palette(A, 0xFF1D2026.toInt(), func, 0xFFE8EAF0.toInt(), 0xFFC3CEDE.toInt(), 0xFF8B8F98.toInt(), A, 0xFF191C22.toInt(), tint, on)
                "acik" -> Palette(0xFFE7EAF1.toInt(), 0xFFFFFFFF.toInt(), pale, 0xFF1B1E25.toInt(), 0xFF2C3442.toInt(), 0xFF656B77.toInt(), 0xFFF1F3F8.toInt(), 0xFFDFE3EB.toInt(), on, 0xFFFFFFFF.toInt(), true)
                else -> Palette(0xFF16191E.toInt(), 0xFF282C35.toInt(), func, 0xFFE0E3EC.toInt(), 0xFFBCC8D8.toInt(), 0xFF8E9199.toInt(), 0xFF101318.toInt(), 0xFF1C2027.toInt(), tint, on)
            }
        }
    }
}

fun Int.alpha(a: Float) = (this and 0xFFFFFF) or ((a * 255).toInt() shl 24)

val Context.density get() = resources.displayMetrics.density
fun Context.dp(v: Float) = v * density
fun Context.px(v: Float) = (v * density + .5f).toInt()
fun View.dp(v: Float) = context.dp(v)
fun View.px(v: Float) = context.px(v)

/** Yol verisinden çizilen simge. */
class Icon(data: String, private val size: Int, color: Int) : Drawable() {
    private val source = PathParser.createPathFromPathData(data)
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    var color: Int
        get() = paint.color
        set(v) { paint.color = v; invalidateSelf() }

    override fun onBoundsChange(b: Rect) {
        val s = minOf(b.width(), b.height()) / 960f
        path.reset()
        path.addPath(source, Matrix().apply { setTranslate(0f, 960f); postScale(s, s); postTranslate(b.left + (b.width() - 960 * s) / 2, b.top + (b.height() - 960 * s) / 2) })
    }
    override fun draw(canvas: Canvas) = canvas.drawPath(path, paint)
    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    override fun setAlpha(a: Int) { paint.alpha = a }
    override fun setColorFilter(f: ColorFilter?) { paint.colorFilter = f }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

fun round(color: Int, radius: Float, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radius
    if (stroke > 0) setStroke(stroke, strokeColor)
}

fun View.touchable(palette: Palette, background: Drawable? = null, radius: Float = dp(100f)) {
    isClickable = true
    this.background = RippleDrawable(ColorStateList.valueOf(palette.text.alpha(.16f)), background, round(-1, radius))
}

fun Context.label(text: String, size: Float, color: Int, lines: Int = 1) = TextView(this).apply {
    this.text = text
    setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
    setTextColor(color)
    if (lines == 1) isSingleLine = true else maxLines = lines
    ellipsize = TextUtils.TruncateAt.END
    gravity = Gravity.CENTER_VERTICAL
    includeFontPadding = false
}

@SuppressLint("ViewConstructor", "AppCompatCustomView")
class IconView(context: Context, data: String, description: String, private val palette: Palette, size: Float = 24f, color: Int = palette.text) : ImageView(context) {
    val icon = Icon(data, context.px(size), color)
    init {
        setImageDrawable(icon)
        scaleType = ScaleType.CENTER
        contentDescription = description
    }
    fun change(data: String, size: Float = 24f, color: Int = icon.color) = setImageDrawable(Icon(data, px(size), color))
    fun circle(color: Int?) = touchable(palette, color?.let { round(it, dp(100f)) })
}

fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)
fun fp(w: Int, h: Int, gravity: Int = Gravity.NO_GRAVITY) = FrameLayout.LayoutParams(w, h, gravity)
const val FILL = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.column(block: LinearLayout.() -> Unit = {}) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; block() }
fun Context.row(block: LinearLayout.() -> Unit = {}) = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; block() }
