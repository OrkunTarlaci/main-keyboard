package io.github.orkuntarlaci.klavye

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Region
import android.graphics.drawable.Icon as SystemIcon
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.util.Size
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.inline.InlinePresentationSpec
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.ImageViewStyle
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi
import androidx.core.content.FileProvider

/** Klavye hizmeti: Android'in yazı alanı ile görünümleri birbirine bağlar. */
class Ime : InputMethodService(), KeyHost, Voice.Out {
    val app get() = applicationContext as App
    val handler = Handler(Looper.getMainLooper())
    val typing = Typing(this)
    lateinit var lang: Lang
        private set
    var field = Field.TEXT
        private set
    var suggesting = false
        private set
    var incognito = false
        private set
    var info = EditorInfo()
        private set

    private lateinit var palette: Palette
    private lateinit var root: FrameLayout
    private lateinit var frame: LinearLayout
    private lateinit var column: LinearLayout
    private lateinit var body: FrameLayout
    private lateinit var top: FrameLayout
    private lateinit var popup: PopupLayer
    lateinit var board: KeyboardView
        private set
    lateinit var strip: Strip
        private set
    private var full: EmojiPanel? = null
    private var translate: TranslateBar? = null
    private var search: EmojiSearch? = null
    private var tools = false
    private var kind = Board.LETTERS
    private var shiftAt = 0L
    private var shiftByHand = false
    private var symbolTyped = false
    private var bottom = 0
    private var look = ""
    private lateinit var voice: Voice

    // ------------------------------------------------------------ Yaşam döngüsü

    override fun onCreate() {
        super.onCreate()
        lang = app.layouts[Prefs.language]
        voice = Voice(this, this)
        app.clips.listen(true)
        app.clips.changed = { if (::strip.isInitialized && !typing.composing) strip.show(null) }
        app.worker.execute { app.brain.engine(lang.code) }
    }

    override fun onDestroy() {
        app.clips.listen(false)
        app.clips.changed = null
        voice.close()
        app.translating.close()
        app.worker.execute { app.brain.save() }
        super.onDestroy()
    }

    override fun onEvaluateFullscreenMode() = false

    private fun signature() = with(Prefs) { "$theme$accent$hand$floating$height$voice$numberRow$languages$borders$hints${resources.configuration.uiMode}${resources.configuration.orientation}" }

    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); if (::root.isInitialized) rebuild(null) }

    fun rebuild(open: Tool?) {
        voice.stop()
        full = null; translate = null; search = null; tools = false
        setInputView(onCreateInputView())
        layoutKeys()
        updateShift()
        open?.let(::tool)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreateInputView(): View {
        palette = Palette.of(this)
        look = signature()
        val root = FrameLayout(this).apply { clipChildren = false }
        this.root = root
        popup = PopupLayer(this)
        board = KeyboardView(this, this, popup).also { it.palette = palette }
        strip = Strip(this, this, palette)
        top = FrameLayout(this)
        body = FrameLayout(this).apply { addView(board, fp(FILL, FILL)) }
        column = column {
            addView(this@Ime.top, lp(FILL, WRAP))
            addView(strip, lp(FILL, px(47f)))
            addView(body, lp(FILL, bodyHeight()))
        }
        frame = row { gravity = Gravity.BOTTOM; setBackgroundColor(palette.bg) }
        val floating = Prefs.floating
        if (floating) {
            frame.orientation = LinearLayout.VERTICAL
            frame.background = round(palette.bg, dp(18f), px(1f), palette.key)
            frame.clipToOutline = true
            frame.addView(column, lp(FILL, WRAP))
            frame.addView(floatBar(), lp(FILL, px(34f)))
            val metrics = resources.displayMetrics
            root.minimumHeight = metrics.heightPixels
            root.addView(frame, fp((minOf(metrics.widthPixels, metrics.heightPixels) * .8f).toInt(), WRAP))
            frame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> float(0f, 0f) }
        } else {
            val hand = Prefs.hand
            if (hand == 1) frame.addView(handBar(), lp(0, FILL, .14f))
            frame.addView(column, lp(0, WRAP, if (hand == 0) 1f else .86f))
            if (hand == 2) frame.addView(handBar(), lp(0, FILL, .14f))
            root.addView(frame, fp(FILL, WRAP, Gravity.BOTTOM))
        }
        root.addView(popup, fp(FILL, FILL))
        popup.isClickable = false
        root.setOnApplyWindowInsetsListener { _, insets ->
            bottom = insets.getInsets(WindowInsets.Type.navigationBars() or WindowInsets.Type.tappableElement()).bottom
            pad()
            insets
        }
        pad()
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> watchBack(opened) }
        return root
    }

    private fun pad() {
        val p = px(5f) + if (Prefs.floating) 0 else bottom
        if (frame.paddingBottom != p) frame.setPadding(0, 0, 0, p)
        frame.setBackgroundColorKeeping(if (full != null) palette.panel else palette.bg)
    }
    private fun View.setBackgroundColorKeeping(c: Int) { if (Prefs.floating) (background as? android.graphics.drawable.GradientDrawable)?.setColor(c) else setBackgroundColor(c) }

    fun bodyHeight(): Int {
        val rows = if (::board.isInitialized && board.rows.isNotEmpty()) board.rows.size else 4
        val land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE && !Prefs.floating
        val row = 50.6f * Prefs.height / 100f * (if (land) .76f else 1f) * (if (Prefs.floating) .86f else 1f)
        return px(row * if (rows <= 4) 4f else 4.6f)
    }

    /** Tuş yüksekliği değişti (yeniden boyutlandırma ya da fazladan satır). */
    fun resized() {
        val h = bodyHeight()
        if (body.layoutParams.height != h) { body.layoutParams.height = h; body.requestLayout() }
        look = signature()
    }

    private fun handBar() = column {
        gravity = Gravity.CENTER
        val left = Prefs.hand == 1
        addView(IconView(context, Glyphs.OPEN_IN_FULL, "Tam genişlik", palette, 22f).apply { circle(null); setOnClickListener { Prefs.hand = 0; rebuild(null) } }, lp(px(44f), px(48f)))
        addView(IconView(context, if (left) Glyphs.CHEVRON_LEFT else Glyphs.CHEVRON_RIGHT, "Öbür tarafa al", palette, 26f).apply { circle(null); setOnClickListener { Prefs.hand = if (left) 2 else 1; rebuild(null) } }, lp(px(44f), px(60f)))
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun floatBar() = FrameLayout(this).apply {
        addView(IconView(context, Glyphs.KEYBOARD_ARROW_DOWN, "Alta sabitle", palette, 22f, palette.soft).apply { circle(null); setOnClickListener { Prefs.floating = false; rebuild(null) } }, fp(px(44f), FILL, Gravity.END))
        addView(View(context).apply { background = round(palette.soft, dp(3f)) }, fp(px(44f), px(5f), Gravity.CENTER))
        var x = 0f
        var y = 0f
        setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x = e.rawX; y = e.rawY }
                MotionEvent.ACTION_MOVE -> { float(e.rawX - x, e.rawY - y); x = e.rawX; y = e.rawY }
                MotionEvent.ACTION_UP -> { Prefs.floatX = floatX.toInt(); Prefs.floatY = floatY.toInt() }
            }
            true
        }
    }
    private var floatX = -1f
    private var floatY = -1f
    private fun float(dx: Float, dy: Float) {
        val w = (root.width - frame.width).coerceAtLeast(1)
        val h = (root.height - frame.height).coerceAtLeast(1)
        if (floatX < 0) { floatX = w * .5f; floatY = Prefs.floatY.toFloat().takeIf { it > 100 } ?: (h * .75f); if (Prefs.floatY > 100) floatX = Prefs.floatX.toFloat() }
        floatX = (floatX + dx).coerceIn(0f, w.toFloat())
        floatY = (floatY + dy).coerceIn(0f, h.toFloat())
        frame.translationX = floatX
        frame.translationY = floatY
    }

    override fun onComputeInsets(out: Insets) {
        super.onComputeInsets(out)
        if (!::root.isInitialized || !root.isAttachedToWindow) return
        val at = IntArray(2)
        frame.getLocationInWindow(at)
        if (Prefs.floating) {
            out.contentTopInsets = root.height
            out.visibleTopInsets = root.height
            out.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
            out.touchableRegion.set(Region(at[0], at[1], at[0] + frame.width, at[1] + frame.height))
        } else {
            out.contentTopInsets = at[1]
            out.visibleTopInsets = at[1]
        }
    }

    override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        // Aynı alan yeniden başlarsa sistem öneriyi tekrar yollamaz; yalnız uygulama değişince silinir.
        if (attribute.packageName != info.packageName) autofill = emptyList()
        info = attribute
        if (!restarting) typing.reset()
    }

    override fun onStartInputView(editor: EditorInfo, restarting: Boolean) {
        super.onStartInputView(editor, restarting)
        info = editor
        val before = field
        field = editor.field()
        incognito = editor.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0
        val flags = editor.inputType
        suggesting = Prefs.suggestions && suggests(field, flags)
        typing.reset()
        if (Prefs.language !in Prefs.languageList) Prefs.language = Prefs.languageList.firstOrNull() ?: "tr"
        // Çeviri gibi uygulamalar alanın dilini bildirir; elle başka dil seçilmişse bildirilen dil değişene dek o kalır.
        val told = editor.hintLocales?.let { l -> (0 until l.size()).firstNotNullOfOrNull { app.layouts.code(l[it]) } }
        if (told != asked || editor.packageName != askedBy) { asked = told; askedBy = editor.packageName; askedOff = false }
        if (translate == null) lang = app.layouts[own]
        if (look != signature()) rebuild(null)
        if (!restarting || field != before) {
            closeSearch(false)
            closePanel()
            if (translate != null) closeTranslate()
            kind = if (field == Field.NUMBER) Board.NUMPAD else Board.LETTERS
        }
        window.window?.apply { navigationBarColor = Color.TRANSPARENT; isNavigationBarContrastEnforced = false; insetsController?.setSystemBarsAppearance(if (palette.light) android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS else 0, android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS) }
        shiftByHand = false
        layoutKeys()
        updateShift()
        strip.show(null)
        app.fromGoogle?.let { t -> if (editor.packageName == app.googleFor) { app.fromGoogle = null; currentInputConnection?.commitText(t, 1) } }
        typing.context(false)
        val code = lang.code
        app.worker.execute { app.brain.engine(code); if (code == "zh") app.brain.pinyin() else if (code == "ja") app.brain.japanese(); if (Prefs.emojiHints) app.emoji.forWord("") }
        if (field != Field.PASSWORD && field != Field.NUMBER) handler.post { voice.warm(lang.tag) }
    }

    override fun onWindowShown() { super.onWindowShown(); watchBack(opened) }
    override fun onWindowHidden() { watchBack(false); super.onWindowHidden() }

    override fun onFinishInputView(finishing: Boolean) {
        voice.stop()
        if (translate != null) translateDone()
        typing.reset()
        board.cancel()
        super.onFinishInputView(finishing)
        app.worker.execute { app.brain.save() }
    }

    override fun onUpdateSelection(oldStart: Int, oldEnd: Int, start: Int, end: Int, composeStart: Int, composeEnd: Int) {
        super.onUpdateSelection(oldStart, oldEnd, start, end, composeStart, composeEnd)
        if (inner != null) return
        if (!voice.on) typing.selection(start, end, composeStart, composeEnd)
        else if (end == 0 && oldEnd > 0 && typing.speechGone()) speechSent()
    }

    fun innerSelection(from: InnerField, start: Int, end: Int, composeStart: Int, composeEnd: Int) {
        if (from === inner && !voice.on) typing.selection(start, end, composeStart, composeEnd)
    }

    @Deprecated("Deprecated in Java")
    override fun onKeyDown(code: Int, event: KeyEvent): Boolean =
        if (code == KeyEvent.KEYCODE_BACK && isInputViewShown && stepBack()) true else super.onKeyDown(code, event)

    private val opened get() = search != null || full != null || body.childCount > 1 || translate != null

    /** Geri: önce açık kart, arama, panel ya da çeviri kapanır; hiçbiri yoksa klavye iner. */
    private fun stepBack(): Boolean {
        when {
            full?.close() == true -> {}
            search != null -> closeSearch(true)
            full != null || body.childCount > 1 -> closePanel()
            translate != null -> closeTranslate()
            else -> return false
        }
        return true
    }

    // Android 13'ten beri geri hareketi tuş olarak gelmez; açık panel varken biz karşılarız.
    private var backOn = false
    private val back by lazy { android.window.OnBackInvokedCallback { stepBack() } }
    private fun watchBack(want: Boolean) {
        if (android.os.Build.VERSION.SDK_INT < 33 || !::body.isInitialized) return
        if (want == backOn) return
        val d = window.window?.onBackInvokedDispatcher ?: return
        backOn = want
        if (want) d.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, back) else d.unregisterOnBackInvokedCallback(back)
    }

    private var asked: String? = null
    private var askedBy: String? = null
    private var askedOff = false
    /** Çeviri çubuğu kapalıyken geçerli dil. */
    private val own get() = asked?.takeIf { !askedOff } ?: Prefs.language

    /** Adres çubuğunda da öneri çıkar; orada kelime kendiliğinden düzeltilmez. */
    private fun suggests(f: Field, type: Int) = f == Field.URL || f == Field.TEXT && type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS == 0
    val correcting get() = inner != null || field != Field.URL

    // ------------------------------------------------------------ Bağlantı

    private val inner: InnerField? get() = search?.field ?: translate?.field
    fun connection(): InputConnection? = inner?.connection ?: currentInputConnection
    fun keyMap() = board.keyMap
    fun edited() {}

    /** İç alandayken Enter: çeviride sonucu gönderir, aramada bir şey yapmaz. */
    fun enterInside(): Boolean {
        if (search != null) return true
        val bar = translate ?: return false
        translateDone()
        bar.field.empty()
        val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0 && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) currentInputConnection?.performEditorAction(action)
        else currentInputConnection?.commitText("\n", 1)
        return true
    }

    fun insert(text: String) { typing.settle(); connection()?.commitText(text, 1); typing.context(false) }
    fun insertOutside(text: String) { currentInputConnection?.commitText(text, 1) }
    fun paste(text: String) { onPress(); insert(text) }
    fun menu(id: Int) { typing.settle(); connection()?.performContextMenuAction(id) }

    fun sendKey(code: Int, meta: Int) {
        typing.settle()
        val c = connection() ?: return
        val now = SystemClock.uptimeMillis()
        val source = android.view.KeyCharacterMap.VIRTUAL_KEYBOARD
        if (meta != 0) c.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, 0, meta, source, 0, KeyEvent.FLAG_SOFT_KEYBOARD))
        c.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta, source, 0, KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE))
        c.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, meta, source, 0, KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE))
        if (meta != 0) c.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0, source, 0, KeyEvent.FLAG_SOFT_KEYBOARD))
    }

    fun forget(word: String) {
        val w = lang.lower(word)
        val code = lang.code
        app.worker.execute { app.brain.engine(code).user.forget(w) }
        toast("\"$word\" öğrenilenlerden silindi")
        strip.show(null)
    }

    // ------------------------------------------------------------ Tuşlar

    private fun layoutKeys() {
        val f = if (inner != null) Field.TEXT else field
        board.spaceText = if (Prefs.languageList.size > 1 || translate != null || lang.code != Prefs.language) lang.data.name else ""
        board.glideAllowed = Prefs.glide && (f == Field.TEXT || f == Field.URL) && kind == Board.LETTERS && !lang.converts && lang.spaces && lang.code != "ko" && lang.code != "vi"
        val label = info.actionLabel?.toString()?.takeIf { info.actionId != 0 && it.length <= 8 }
        board.enterText = label
        val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
        board.enterIcon = when {
            info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0 -> Glyphs.KEYBOARD_RETURN
            action == EditorInfo.IME_ACTION_SEARCH -> Glyphs.SEARCH
            action == EditorInfo.IME_ACTION_SEND -> Glyphs.SEND
            action == EditorInfo.IME_ACTION_DONE -> Glyphs.CHECK
            action == EditorInfo.IME_ACTION_NEXT -> Glyphs.KEYBOARD_TAB
            action == EditorInfo.IME_ACTION_GO -> Glyphs.ARROW_FORWARD
            else -> Glyphs.KEYBOARD_RETURN
        }
        board.show(app.layouts.build(kind, lang, f, Prefs.languageList.size > 1 && translate == null))
        resized()
    }

    private fun to(k: Board) { kind = k; symbolTyped = false; layoutKeys() }

    override fun onPress() { if (voice.on) { voice.stop(); typing.speechEnd() } }

    override fun onKey(key: Key, text: String, touch: FloatArray?) {
        when (key.act) {
            Do.TEXT -> when (text) {
                "ayar" -> tool(Tool.AYARLAR)
                "tekel" -> tool(Tool.TEK_EL)
                "kayan" -> tool(Tool.KAYAN)
                else -> {
                    typing.type(text, touch)
                    if (kind == Board.SYMBOLS || kind == Board.MORE) { if (text == "'") to(Board.LETTERS) else if (!text[0].isDigit()) symbolTyped = true }
                    else if (key.letter) consumeShift()
                }
            }
            Do.SPACE -> { typing.space(); if (symbolTyped) to(Board.LETTERS) }
            Do.ENTER -> typing.enter()
            Do.SHIFT -> {
                val now = SystemClock.uptimeMillis()
                board.shift = if (lang.hasCase && board.shift == 1 && now - shiftAt < 350) 2 else if (board.shift == 0) 1 else 0
                shiftAt = now
                shiftByHand = true
            }
            Do.SYMBOLS -> to(Board.SYMBOLS)
            Do.MORE -> to(Board.MORE)
            Do.LETTERS -> { to(Board.LETTERS); updateShift() }
            Do.NUMPAD -> to(Board.NUMPAD)
            Do.EMOJI -> tool(Tool.EMOJI)
            Do.LANGUAGE -> { val l = Prefs.languageList; useLanguage(l[(l.indexOf(lang.code) + 1) % l.size], true) }
            Do.DELETE -> {}
        }
    }

    override fun onHold(key: Key): Boolean = when (key.act) {
        Do.SPACE, Do.LANGUAGE -> { languages(); true }
        Do.ENTER -> { typing.settle(); connection()?.commitText("\n", 1); true }
        else -> false
    }
    override fun onDelete(repeat: Int) { onPress(); typing.delete(repeat); if (repeat > 0 && repeat % 3 == 0) board.feedback() }
    override fun onDeleteSwipe(steps: Int, done: Boolean) = typing.deleteSwipe(steps, done)
    private var cursorText: CharSequence? = null
    private var cursorFrom = 0
    private var cursorAt = 0
    private var cursorTime = 0L

    /** Boşlukta kaydırma: imleç parmakla birlikte harf harf gider, metnin dışına taşmaz. */
    override fun onCursor(steps: Int) {
        val now = SystemClock.uptimeMillis()
        val c = connection() ?: return
        if (cursorText == null || now - cursorTime > 700) {
            typing.settle()
            val t = c.getExtractedText(android.view.inputmethod.ExtractedTextRequest().apply { hintMaxChars = 20_000 }, 0)
            cursorText = t?.text
            cursorFrom = t?.startOffset ?: 0
            cursorAt = t?.let { if (steps < 0) minOf(it.selectionStart, it.selectionEnd) else maxOf(it.selectionStart, it.selectionEnd) } ?: 0
        }
        cursorTime = now
        val text = cursorText
        if (text == null || cursorAt !in 0..text.length) {
            val k = if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
            return repeat(kotlin.math.abs(steps).coerceAtMost(12)) { sendKey(k, 0) }
        }
        val to = moveCursor(text, cursorAt, steps)
        if (to != cursorAt) { cursorAt = to; c.setSelection(cursorFrom + to, cursorFrom + to) }
    }
    override fun onGlide(points: List<FloatArray>) = typing.glide(points)
    override fun onGliding(points: List<FloatArray>) = typing.gliding(points)

    /** Harf yazıldı: tek seferlik büyük harf kapanır. */
    fun consumeShift() { if (board.shift == 1) { board.shift = 0; shiftByHand = false } }
    fun takeShift(): Int = board.shift.also { consumeShift() }

    /** Cümle başındaysa büyük harfe geçer. */
    fun updateShift() {
        if (!::board.isInitialized || board.shift == 2 || !lang.hasCase || shiftByHand && board.shift == 1) return
        val type = if (inner != null) (if (search != null) 0 else inner!!.editor.inputType) else info.inputType
        val caps = Prefs.autoCaps && !lang.converts && type and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT && (inner != null || field == Field.TEXT) &&
            type and (InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0 &&
            (connection()?.getCursorCapsMode(type) ?: 0) != 0
        board.shift = if (caps) 1 else 0
    }

    fun showHints(h: Hints?) = strip.show(h)
    fun showOptions(list: List<Option>) = strip.options(list)

    fun useLanguage(code: String, save: Boolean) {
        typing.settle()
        if (save) { Prefs.language = code; askedOff = true }
        lang = app.layouts[code]
        kind = Board.LETTERS
        suggesting = if (inner != null) true else Prefs.suggestions && suggests(field, info.inputType)
        board.shift = 0
        layoutKeys()
        updateShift()
        app.worker.execute { app.brain.engine(code); if (code == "zh") app.brain.pinyin() else if (code == "ja") app.brain.japanese() }
        voice.warm(lang.tag)
    }

    // ------------------------------------------------------------ Paneller

    fun toggleTools() { if (tools || body.childCount > 1) closePanel() else panel(ToolsPanel(this, this, palette)).also { tools = true; strip.tools(true) } }

    private fun panel(v: View) {
        onPress()
        typing.settle()
        while (body.childCount > 1) body.removeViewAt(1)
        board.visibility = if (v is ResizePanel) View.VISIBLE else View.INVISIBLE
        body.addView(v, fp(FILL, FILL))
        if (v !is ToolsPanel) { tools = false; strip.tools(true) }
    }

    fun closePanel() {
        tools = false
        while (body.childCount > 1) body.removeViewAt(1)
        board.visibility = View.VISIBLE
        full?.let { column.removeView(it); full = null; strip.visibility = View.VISIBLE; body.visibility = View.VISIBLE; top.visibility = View.VISIBLE; pad() }
        strip.tools(false)
        strip.show(null)
        updateShift()
    }

    fun tool(t: Tool) {
        when (t) {
            Tool.PANO -> panel(ClipPanel(this, this, palette))
            Tool.TEMA -> panel(ThemePanel(this, this, palette))
            Tool.METIN -> panel(EditPanel(this, this, palette))
            Tool.BOYUT -> panel(ResizePanel(this, this, palette))
            Tool.TEK_EL -> { Prefs.floating = false; Prefs.hand = if (Prefs.hand == 0) 2 else 0; rebuild(null) }
            Tool.KAYAN -> { Prefs.hand = 0; Prefs.floating = !Prefs.floating; floatX = -1f; rebuild(null) }
            Tool.EMOJI -> openEmoji()
            Tool.GERI -> { closePanel(); menu(android.R.id.undo) }
            Tool.PAYLAS -> { requestHideSelf(0); shareKeyboard() }
            Tool.AYARLAR -> { requestHideSelf(0); open(Intent(this, SettingsActivity::class.java)) }
            Tool.CEVIRI -> openTranslate()
            Tool.GIF, Tool.CIKARTMA -> {}
        }
    }

    private fun openEmoji() {
        closePanel()
        typing.settle()
        val h = strip.height + body.layoutParams.height + top.height
        full = EmojiPanel(this, this, palette)
        strip.visibility = View.GONE; body.visibility = View.GONE; top.visibility = View.GONE
        val land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        column.addView(full, lp(FILL, h.coerceAtLeast(px(249f)) + if (land || Prefs.floating) 0 else px(123f)))
        pad()
    }

    fun searchEmoji() {
        closePanel()
        search = EmojiSearch(this, this, palette)
        top.removeAllViews()
        top.addView(search)
        useLanguage(lang.code, false)
    }

    fun closeSearch(back: Boolean) {
        if (search == null) return
        typing.reset()
        search = null
        top.removeAllViews()
        translate?.let { top.addView(it) }
        useLanguage(lang.code, false)
        if (back) openEmoji()
    }

    private fun languages() {
        val l = Prefs.languageList.map { app.layouts[it] }
        panel(PickPanel(this, this, palette, "Klavye dili", l, lang.code, emptySet(), "Dil ekle" to {
            val rest = app.layouts.sorted.filter { it.code !in Prefs.languageList }
            panel(PickPanel(this, this, palette, "Dil ekle", rest, null, emptySet(), null, { languages() }) { p -> Prefs.languages += " ${p.code}"; closePanel(); useLanguage(p.code, true); look = signature() })
        }, { closePanel() }) { p -> closePanel(); useLanguage(p.code, true) })
    }

    // ------------------------------------------------------------ Çeviri

    private fun openTranslate() {
        closePanel()
        if (translate != null) return closeTranslate()
        typing.settle()
        val bar = TranslateBar(this, this, palette)
        translate = bar
        top.removeAllViews()
        top.addView(bar)
        bar.activate(0)
    }

    fun closeTranslate() {
        if (translate == null) return
        voice.stop()
        translateDone()
        typing.reset()
        translate = null
        top.removeAllViews()
        app.translating.close()
        useLanguage(own, false)
        strip.show(null)
    }

    fun translated(text: String) { lastTranslated = text; if (translate != null) currentInputConnection?.setComposingText(text, 1) }
    fun translateDone() { currentInputConnection?.finishComposingText() }

    private var lastTranslated = ""

    /** Google Çeviri uygulaması açılır; vazgeçilirse klavyenin kendi çevirisi yerinde kalır. */
    fun askGoogle(text: String, from: String, to: String) {
        if (text.isBlank()) return
        app.fromGoogle = lastTranslated.ifEmpty { null }
        app.googleFor = info.packageName
        translated("")
        open(Intent(this, TranslateActivity::class.java).putExtra("metin", text).putExtra("kaynak", from).putExtra("hedef", to))
    }

    fun pickTranslate(side: Int) {
        val recent = Prefs.recentTranslate.split(' ').filter { it.isNotEmpty() }
        val list = recent.map { app.layouts[it] } + app.layouts.sorted.filter { it.code !in recent }
        app.translating.downloaded { have ->
            if (translate != null) panel(PickPanel(this, this, palette, "Çeviri dili", list, null, have, null, { closePanel() }) { l -> closePanel(); translate?.set(side, l.code) })
        }
    }

    // ------------------------------------------------------------ Ses

    fun toggleVoice() {
        if (voice.on) return onPress()
        if (field == Field.PASSWORD && inner == null) return toast("Parola alanında sesle yazma kapalı")
        closePanel()
        typing.settle()
        board.feedback()
        voice.start(lang.tag)
    }
    override fun onVoiceText(text: String, final: Boolean) = typing.speech(text, final)
    /** Sesle yazılan mesaj gönderildi: o cümlenin kalanı atılır, sıradaki söz için dinleme baştan başlar. */
    fun speechSent() {
        typing.speechDrop()
        voice.again()
    }
    override fun onVoiceLevel(level: Float) = strip.level(level)
    override fun onVoiceState(on: Boolean, message: String?) {
        if (!on) typing.speechEnd()
        strip.voice(on, message)
        if (!on) if (message == null) strip.show(null) else handler.postDelayed({ if (!voice.on) strip.show(null) }, 2500)
    }

    // ------------------------------------------------------------ Birleşik emoji

    fun sendMix(m: Kitchen.Mix) {
        onPress()
        val types = info.contentMimeTypes?.toList().orEmpty()
        val target = info
        app.slow.execute {
            if (app.kitchen.load(m) == null) return@execute handler.post { toast("Çizim indirilemedi") }.let {}
            val sticker = types.any { it == "image/webp.wasticker" }
            val file = if (sticker) app.kitchen.sticker(m) else null
            val mime = if (file != null) "image/webp.wasticker" else "image/png"
            val uri = FileProvider.getUriForFile(this, "$packageName.dosya", file ?: app.kitchen.file(m))
            handler.post {
                val description = ClipDescription("Birleşik emoji", arrayOf(mime))
                val takes = types.any { ClipDescription.compareMimeTypes(mime, it) }
                val sent = takes && info === target && currentInputConnection?.commitContent(InputContentInfo(uri, description, null), InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null) == true
                if (!sent) {
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData(description, ClipData.Item(uri)))
                    toast("Bu alan resim almıyor, panoya kopyalandı")
                }
            }
        }
    }

    // ------------------------------------------------------------ Bitwarden ve diğer otomatik doldurma hizmetleri

    var autofill: List<View> = emptyList()
        private set
    private var autofillTurn = 0

    @SuppressLint("RestrictedApi")
    override fun onCreateInlineSuggestionsRequest(extras: Bundle): InlineSuggestionsRequest? {
        if (!UiVersions.getVersions(extras).contains(UiVersions.INLINE_UI_VERSION_1)) return null
        val p = Palette.of(this)
        val tint = android.content.res.ColorStateList.valueOf(p.text)
        val style = InlineSuggestionUi.newStyleBuilder()
            .setSingleIconChipStyle(ViewStyle.Builder().setBackground(SystemIcon.createWithResource(this, R.drawable.chip).setTint(p.key)).setPadding(px(8f), 0, px(8f), 0).build())
            .setChipStyle(ViewStyle.Builder().setBackground(SystemIcon.createWithResource(this, R.drawable.chip).setTint(p.key)).setPadding(px(12f), 0, px(12f), 0).build())
            .setStartIconStyle(ImageViewStyle.Builder().setLayoutMargin(0, 0, px(8f), 0).build())
            .setTitleStyle(TextViewStyle.Builder().setTextColor(p.text).setTextSize(15f).build())
            .setSubtitleStyle(TextViewStyle.Builder().setTextColor(p.soft).setTextSize(14f).setLayoutMargin(px(6f), 0, 0, 0).build())
            .setEndIconStyle(ImageViewStyle.Builder().setTintList(tint).build())
            .build()
        val styles = UiVersions.newStylesBuilder().addStyle(style).build()
        val spec = InlinePresentationSpec.Builder(Size(px(60f), px(34f)), Size(px(280f), px(34f))).setStyle(styles).build()
        return InlineSuggestionsRequest.Builder(listOf(spec)).setMaxSuggestionCount(6).build()
    }

    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        val list = response.inlineSuggestions
        if (!::strip.isInitialized) return false
        val turn = ++autofillTurn
        if (list.isEmpty()) { autofill = emptyList(); strip.show(null); return true }
        val views = arrayOfNulls<View>(list.size)
        var left = list.size
        list.forEachIndexed { i, s ->
            s.inflate(this, Size(WRAP, px(34f)), mainExecutor) { v ->
                views[i] = v
                if (--left == 0 && turn == autofillTurn) { autofill = views.filterNotNull(); strip.show(null) }
            }
        }
        return true
    }
}

fun Context.keyboardEnabled() = getSystemService(InputMethodManager::class.java).enabledInputMethodList.any { it.packageName == packageName }
fun Context.keyboardChosen() = android.provider.Settings.Secure.getString(contentResolver, android.provider.Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith("$packageName/") == true

/** İmlecin [steps] harf sonraki yeri; emoji gibi birleşik işaretler tek harf sayılır. */
fun moveCursor(text: CharSequence, from: Int, steps: Int): Int {
    val b = java.text.BreakIterator.getCharacterInstance()
    b.setText(text.toString())
    var at = from
    repeat(kotlin.math.abs(steps)) {
        val n = if (steps < 0) (if (at > 0) b.preceding(at) else -1) else (if (at < text.length) b.following(at) else -1)
        if (n < 0) return at
        at = n
    }
    return at
}
