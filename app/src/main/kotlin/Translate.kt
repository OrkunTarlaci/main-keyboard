package io.github.orkuntarlaci.klavye

import android.os.Bundle
import android.content.Intent
import android.app.Activity
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.net.ConnectivityManager
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.mlkit.common.MlKit
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions

/** Çeviri telefonda yapılır; internet yalnız dil modelini ilk kez indirirken kullanılır. */
class Translating(private val app: App) {
    private var translator: Translator? = null
    private var pair = ""
    private var ready = false
    private var wanted: String? = null
    private var busy = false
    var onText: (String) -> Unit = {}
    /** Durum yazısı; ikinci değer doğruysa dokununca mobil veriyle iner. */
    var onStatus: (String?, Boolean) -> Unit = { _, _ -> }

    private fun start() { if (!started) { started = true; runCatching { MlKit.initialize(app) } } }

    fun open(from: String, to: String, anyNetwork: Boolean = false) {
        start()
        val key = "$from>$to"
        if (pair == key && (ready || !anyNetwork)) return
        close()
        pair = key
        val t = runCatching { Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(from).setTargetLanguage(to).build()) }.getOrElse {
            Log.w(TAG, "Çeviri açılamadı", it)
            pair = ""
            onStatus("Çeviri açılamadı", false)
            return
        }
        translator = t
        val metered = app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
        val conditions = DownloadConditions.Builder().apply { if (!anyNetwork) requireWifi() }.build()
        val status = Runnable { if (translator === t && !ready) onStatus(if (metered && !anyNetwork) "Wi-Fi bekleniyor, mobil veriyle indirmek için dokun" else "Dil indiriliyor (yaklaşık 30 MB)", metered && !anyNetwork) }
        app.mainExecutorPost(status, 350)
        t.downloadModelIfNeeded(conditions).addOnSuccessListener {
            if (translator !== t) return@addOnSuccessListener
            ready = true
            onStatus(null, false)
            next()
        }.addOnFailureListener {
            if (translator !== t) return@addOnFailureListener
            Log.w(TAG, "Çeviri dili inmedi", it)
            pair = ""
            onStatus("Dil indirilemedi, yeniden denemek için dokun", true)
        }
    }

    fun request(text: String) { wanted = text; next() }

    private fun next() {
        val t = translator ?: return
        val text = wanted ?: return
        if (!ready || busy) return
        wanted = null
        if (text.isBlank()) { onText(""); return }
        busy = true
        val from = SystemClock.elapsedRealtime()
        t.translate(text).addOnCompleteListener { r ->
            busy = false
            if (translator === t) {
                if (r.isSuccessful) { Log.i(TAG, "Çeviri ${SystemClock.elapsedRealtime() - from} ms"); if (wanted == null) onText(r.result) } else Log.w(TAG, "Çevrilemedi", r.exception)
                next()
            }
        }
    }

    fun close() { translator?.close(); translator = null; ready = false; busy = false; wanted = null; pair = "" }

    fun downloaded(done: (Set<String>) -> Unit) {
        start()
        RemoteModelManager.getInstance().getDownloadedModels(TranslateRemoteModel::class.java).addOnSuccessListener { l -> done(l.mapTo(HashSet()) { it.language }) }
    }
    fun remove(code: String, done: () -> Unit) {
        start()
        RemoteModelManager.getInstance().deleteDownloadedModel(TranslateRemoteModel.Builder(code).build()).addOnCompleteListener { done() }
    }

    private companion object { var started = false }
}

private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
fun App.mainExecutorPost(r: Runnable, delay: Long) = mainHandler.postDelayed(r, delay)

/** Klavyenin kendi içindeki yazı alanı (çeviri, emoji arama). Odak almaz; tuşlar doğrudan buna bağlanır. */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
class InnerField(context: Context, private val palette: Palette, hintText: String, private val ime: Ime) : EditText(context) {
    val editor = EditorInfo()
    val connection: InputConnection by lazy { onCreateInputConnection(editor) }
    private val caret = Paint().apply { color = palette.accent; strokeWidth = dp(2f) }
    var changed: (String) -> Unit = {}
    private var quiet = false
    override fun isSuggestionsEnabled() = false

    init {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        editor.inputType = inputType
        background = null
        hint = hintText
        setHintTextColor(palette.soft)
        setTextColor(palette.text)
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17f)
        setPadding(0, 0, 0, 0)
        gravity = Gravity.CENTER_VERTICAL
        isSingleLine = true
        isFocusable = false
        isLongClickable = false
        showSoftInputOnFocus = false
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable) { if (!quiet) changed(s.toString()) }
        })
    }

    fun empty() { quiet = true; text.clear(); quiet = false }

    override fun onSelectionChanged(start: Int, end: Int) {
        super.onSelectionChanged(start, end)
        @Suppress("UNNECESSARY_SAFE_CALL")
        val e = text ?: return
        ime?.innerSelection(this, start, end, BaseInputConnection.getComposingSpanStart(e), BaseInputConnection.getComposingSpanEnd(e))
        layout?.let { bringPointIntoView(end.coerceIn(0, e.length)) }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) setSelection(getOffsetForPosition(e.x, e.y).coerceIn(0, text.length))
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val on = SystemClock.uptimeMillis() / 530 % 2 == 0L
        val l = layout
        if (on) {
            val x = if (l == null || text.isEmpty()) 1f + scrollX else l.getPrimaryHorizontal(selectionEnd.coerceIn(0, text.length)).coerceAtLeast(1f)
            canvas.drawLine(x, height * .22f, x, height * .78f, caret)
        }
        postInvalidateDelayed(530)
    }
}

/** Çeviri çubuğu: iki dil ve yazı alanı. Hangi dile dokunulursa klavye o dile geçer, çeviri ötekine yapılır. */
@SuppressLint("ViewConstructor")
class TranslateBar(context: Context, private val ime: Ime, private val palette: Palette) : LinearLayout(context) {
    private val app = context.app
    val field = InnerField(context, palette, "Çevrilecek metni yaz", ime)
    private val left: TextView
    private val right: TextView
    private val leftMore: View
    private val rightMore: View
    private val status = context.label("", 13f, palette.soft)
    private val clear = IconView(context, Glyphs.CLOSE, "Temizle", palette, 20f, palette.soft)
    private val google = IconView(context, Glyphs.G_TRANSLATE, "Google Çeviri uygulamasıyla çevir", palette, 21f, palette.text)
    private val room = px(if (googleTranslate(context) != null) 84f else 44f)
    private var a = Prefs.from
    private var b = Prefs.to
    /** Yazılan taraf: 0 sol dil, 1 sağ dil. */
    private var side = 0
    private var anyNetwork = false
    val typing get() = if (side == 0) a else b
    private val target get() = if (side == 0) b else a

    init {
        orientation = VERTICAL
        val (l, lm) = side(0)
        val (r, rm) = side(1)
        left = l; leftMore = lm; right = r; rightMore = rm
        addView(context.row {
            addView(IconView(context, Glyphs.ARROW_BACK, "Çeviriyi kapat", palette, 22f).apply { circle(null); setOnClickListener { ime.closeTranslate() } }, lp(px(40f), px(40f)))
            addView(l.parent as View, lp(0, px(36f), 1f))
            addView(IconView(context, Glyphs.SWAP_HORIZ, "Dilleri değiştir", palette, 22f).apply { circle(null); setOnClickListener { swap() } }, lp(px(42f), px(40f)))
            addView(r.parent as View, lp(0, px(36f), 1f))
        }, lp(FILL, px(44f)).apply { setMargins(px(6f), px(2f), px(10f), 0) })
        addView(FrameLayout(context).apply {
            background = round(palette.field, dp(22f))
            addView(field, fp(FILL, FILL).apply { setMargins(px(16f), 0, room, 0) })
            if (googleTranslate(context) != null) {
                google.circle(null)
                google.setOnClickListener { ime.askGoogle(field.text.toString(), typing, target) }
                addView(google, fp(px(40f), px(40f), Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = px(40f) })
            }
            clear.circle(null)
            clear.setOnClickListener { ime.typing.reset(); field.empty(); ime.translated(""); refresh() }
            addView(clear, fp(px(40f), px(40f), Gravity.END or Gravity.CENTER_VERTICAL))
        }, lp(FILL, px(42f)).apply { setMargins(px(10f), px(2f), px(10f), px(4f)) })
        status.gravity = Gravity.CENTER
        addView(status, lp(FILL, px(26f)))
        status.setOnClickListener { anyNetwork = true; connect() }
        field.changed = { text -> clear.visibility = if (text.isEmpty()) INVISIBLE else VISIBLE; google.visibility = clear.visibility; app.translating.request(text) }
        app.translating.onText = { ime.translated(it) }
        app.translating.onStatus = { text, tap ->
            status.text = text.orEmpty()
            status.isClickable = tap
            status.visibility = if (text == null) GONE else VISIBLE
        }
        refresh()
    }

    private fun side(i: Int): Pair<TextView, View> {
        val name = context.label("", 15f, palette.text).apply { gravity = Gravity.CENTER }
        val more = IconView(context, Glyphs.EXPAND_MORE, "Dil seç", palette, 20f)
        context.row {
            addView(name, lp(0, FILL, 1f).apply { leftMargin = px(12f) })
            addView(more, lp(px(34f), FILL))
        }
        name.setOnClickListener { ime.closePanel(); if (side != i) activate(i) }
        more.setOnClickListener { ime.pickTranslate(i) }
        return name to more
    }

    private fun connect() { app.translating.open(typing, target, anyNetwork) }

    private fun refresh() {
        listOf(Triple(left, leftMore, a), Triple(right, rightMore, b)).forEachIndexed { i, (name, more, code) ->
            val on = i == side
            name.text = app.layouts[code].data.turkish
            name.setTextColor(if (on) palette.onAccent else palette.text)
            (more as IconView).change(Glyphs.EXPAND_MORE, 20f, if (on) palette.onAccent else palette.text)
            (name.parent as View).touchable(palette, round(if (on) palette.accent else palette.key, dp(18f)), dp(18f))
        }
        clear.visibility = if (field.text.isEmpty()) INVISIBLE else VISIBLE
        google.visibility = clear.visibility
        status.visibility = GONE
    }

    /** Bu taraftan yazılacak: klavye düzeni, sözlüğü ve sesle yazma o dile geçer. */
    fun activate(i: Int) {
        ime.typing.settle()
        ime.translateDone()
        field.empty()
        side = i
        anyNetwork = false
        refresh()
        connect()
        ime.useLanguage(typing, save = false)
    }

    private fun swap() { val t = a; a = b; b = t; store(); side = 1 - side; activate(1 - side) }

    fun set(i: Int, code: String) {
        val other = if (i == 0) b else a
        if (code == other) { val t = a; a = b; b = t } else if (i == 0) a = code else b = code
        store()
        if (code == other || i == side) return activate(i)
        // Yalnız hedef dil değişti: yazılan metin durur, yeni dile yeniden çevrilir.
        ime.typing.settle()
        anyNetwork = false
        refresh()
        connect()
        app.translating.request(field.text.toString())
    }

    private fun store() {
        Prefs.from = a; Prefs.to = b
        Prefs.recentTranslate = (listOf(a, b) + Prefs.recentTranslate.split(' ')).filter { it.isNotEmpty() }.distinct().take(8).joinToString(" ")
    }
}

/** Telefondaki Google Çeviri uygulamasının metin alan ekranı; kurulu değilse null. */
fun googleTranslate(context: Context): Intent? = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain").setPackage("com.google.android.apps.translate")
    .takeIf { it.resolveActivity(context.packageManager) != null }

/** Metni Google Çeviri uygulamasına verir, oradan dönen çeviriyi klavyeye bırakır. */
class TranslateActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (state != null) return
        val go = googleTranslate(this) ?: return finish()
        go.putExtra(Intent.EXTRA_PROCESS_TEXT, intent.getStringExtra("metin"))
        go.putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false)
        go.putExtra("key_language_from", intent.getStringExtra("kaynak"))
        go.putExtra("key_language_to", intent.getStringExtra("hedef"))
        runCatching { @Suppress("DEPRECATION") startActivityForResult(go, 1) }.onFailure { finish() }
    }
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        data?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.takeIf { result == RESULT_OK && it.isNotBlank() }?.let { app.fromGoogle = it }
        finish()
    }
}
