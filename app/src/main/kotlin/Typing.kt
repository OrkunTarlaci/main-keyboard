package io.github.orkuntarlaci.klavye

import android.icu.text.BreakIterator
import android.os.SystemClock
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection

/** Tuşların yazıya dönüştüğü yer: kelime oluşturma, düzeltme, öğrenme, silme. */
class Typing(private val ime: Ime) {
    private val app get() = ime.app
    private val lang get() = ime.lang
    private val ic: InputConnection? get() = ime.connection()
    private val main = ime.handler

    /** Yazılmakta olan, henüz kesinleşmemiş kelime. */
    private val word = StringBuilder()
    /** Çince, Japonca ve Korecede kelimenin ham harfleri. */
    private var raw = ""
    private val touches = ArrayList<FloatArray?>()
    private var previous: String? = null
    private var hints = Hints(emptyList())
    private var hintsFor = -1
    private var options: List<Option> = emptyList()
    private var turn = 0
    private var autoSpace = false
    private var keepTyped = false
    private var lastSpace = 0L
    private var lastEdit = 0L
    private var undo: Pair<String, String>? = null
    val composing get() = word.isNotEmpty() || raw.isNotEmpty()

    /** Bu alanda kelime kelime mi yazılıyor, yoksa harfler doğrudan mı gidiyor? */
    private val whole get() = lang.converts && ime.field != Field.PASSWORD && ime.field != Field.NUMBER || ime.suggesting
    private val learning get() = ime.suggesting && Prefs.learn && !ime.incognito && app.unlocked

    private inline fun edit(block: InputConnection.() -> Unit) {
        val c = ic ?: return
        lastEdit = SystemClock.uptimeMillis()
        c.beginBatchEdit()
        try { c.block() } finally { c.endBatchEdit() }
        ime.edited()
    }

    fun reset() {
        turn++
        word.setLength(0); raw = ""; touches.clear(); keepTyped = false
        hints = Hints(emptyList()); options = emptyList(); undo = null
    }

    /** Kelimeyi olduğu gibi bırakır (dil değişimi, panel açılması, sesle yazma). */
    fun settle() {
        if (composing) {
            if (lang.code == "ja") raw = Japanese.finish(raw)
            val text = if (lang.converts) raw else word.toString()
            edit { commitText(text, 1) }
            learn(text)
        }
        reset()
        ime.showHints(null)
    }

    private fun isWord(s: String) = s.isNotEmpty() && s.all { it.isLetter() || Character.getType(it) == Character.NON_SPACING_MARK.toInt() || Character.getType(it) == Character.COMBINING_SPACING_MARK.toInt() || it == '\u200c' || it == '\u200d' } ||
        composing && !lang.converts && (s == "'" || s == "’" || s.all { it.isDigit() })

    fun type(s: String, touch: FloatArray?) {
        undo = null
        if (!whole) {
            edit { commitText(s, 1) }
            autoSpace = false
            return
        }
        if (lang.converts && (s.length == 1 && (s[0] in 'a'..'z' || s[0] in 'A'..'Z' || composing && s == "'") || lang.code == "ja" && s == "ー")) return convert(s.lowercase())
        if (isWord(s)) {
            autoSpace = false
            if (!composing) touches.clear()
            when (lang.code) {
                "ko" -> { raw += s; word.setLength(0); word.append(Hangul.compose(raw)) }
                "vi" -> { val t = if (s.length == 1) Telex.add(word.toString(), s[0]) else word.toString() + s; word.setLength(0); word.append(t) }
                else -> { word.append(s); touches += touch }
            }
            edit { setComposingText(word, 1) }
            return refresh()
        }
        separator(s)
    }

    private fun separator(s: String) {
        val tight = s in CLOSERS && autoSpace && !composing
        val fixable = s.length == 1 && s[0] in ".,!?:;)…،؟।"
        edit {
            if (composing) place(fixable)
            if (tight) deleteSurroundingText(1, 0)
            commitText(if (tight && s !in ")") "$s " else s, 1)
        }
        autoSpace = tight
        if (s.last() in ".!?\n:;") previous = null
        predict()
    }

    fun space() {
        if (lang.converts && composing) return options.firstOrNull()?.let(::choose) ?: settle()
        val now = SystemClock.uptimeMillis()
        if (!composing && Prefs.doubleSpace && ime.field == Field.TEXT && now - lastSpace < 700 && undo == null) {
            val before = ic?.getTextBeforeCursor(2, 0)
            if (before != null && before.length == 2 && before[1] == ' ' && (before[0].isLetterOrDigit() || before[0] in ")\"'")) {
                edit { deleteSurroundingText(1, 0); commitText("${lang.period} ", 1) }
                lastSpace = 0; previous = null; autoSpace = false
                ime.updateShift()
                return predict()
            }
        }
        if (autoSpace && !composing) { autoSpace = false; lastSpace = now; return }
        edit {
            if (composing) place(true)
            commitText(" ", 1)
        }
        autoSpace = false
        lastSpace = now
        predict()
    }

    fun enter() {
        val info = ime.info
        if (composing && lang.converts) return settle()
        if (composing) edit { place(false) }
        reset()
        if (ime.enterInside()) return
        val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
        val real = info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0
        when {
            info.actionLabel != null && info.actionId != 0 -> ic?.performEditorAction(info.actionId)
            real && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED -> ic?.performEditorAction(action)
            ime.field == Field.RAW -> ime.sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
            else -> { edit { commitText("\n", 1) }; previous = null; ime.updateShift(); predict() }
        }
    }

    /** Oluşan kelimeyi yerine yazar; [fix] ise gerekirse düzelterek. */
    private fun InputConnection.place(fix: Boolean) {
        val typed = word.toString()
        if (hintsFor != turn && fix && Prefs.autocorrect && ime.suggesting) hints = compute(typed)
        val fixed = hints.fix.takeIf { fix && Prefs.autocorrect && !keepTyped && ime.suggesting }
        val text = fixed ?: typed
        commitText(text, 1)
        undo = if (fixed != null && fixed != typed) typed to fixed else null
        val saved = undo
        learn(text)
        reset()
        undo = saved
    }

    private fun learn(text: String) {
        val w = lang.lower(text.substringBefore('\'').substringBefore('’'))
        val ok = w.length in 1..30 && w.none { it.isDigit() || it == ' ' }
        if (ok && learning) {
            val p = previous
            val code = lang.code
            app.worker.execute { app.brain.engine(code).user.learn(p, w) }
        }
        previous = w.takeIf { ok }
    }

    fun delete(times: Int) {
        val c = ic ?: return
        if (times == 0) undo?.let { (typed, fixed) ->
            // Düzeltmenin hemen ardından silme: yazdığın geri gelir ve bir daha düzeltilmez.
            val before = c.getTextBeforeCursor(fixed.length + 1, 0)?.toString()
            if (before != null && before.startsWith(fixed)) {
                edit { deleteSurroundingText(before.length, 0); setComposingText(typed, 1) }
                reset()
                word.append(typed); keepTyped = true
                repeat(typed.length) { touches += null }
                if (learning) { val code = lang.code; val w = lang.lower(typed); app.worker.execute { app.brain.engine(code).user.learn(null, w, Engine.SURE) } }
                return refresh()
            }
        }
        undo = null
        autoSpace = false
        if (composing) {
            when {
                lang.converts -> { raw = raw.dropLast(1); return if (raw.isEmpty()) { edit { commitText("", 1) }; reset(); predict() } else convert("") }
                lang.code == "ko" && raw.isNotEmpty() -> { raw = raw.dropLast(1); word.setLength(0); word.append(Hangul.compose(raw)) }
                else -> { word.setLength(word.offsetByCodePoints(word.length, -1)); touches.removeLastOrNull() }
            }
            if (word.isEmpty()) { edit { commitText("", 1) }; reset(); ime.updateShift(); return predict() }
            edit { setComposingText(word, 1) }
            return refresh()
        }
        if (ime.field == Field.RAW) return ime.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        if (!c.getSelectedText(0).isNullOrEmpty()) { edit { commitText("", 1) }; return context(false) }
        val before = c.getTextBeforeCursor(64, 0)
        if (before.isNullOrEmpty()) return ime.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        val length = if (times > 22) wordBack(before) else {
            val b = BreakIterator.getCharacterInstance()
            b.setText(before.toString())
            val end = b.last()
            end - b.previous()
        }
        edit { deleteSurroundingText(length, 0) }
        context(true)
    }

    private fun wordBack(text: CharSequence): Int {
        var i = text.length
        while (i > 0 && !text[i - 1].isLetterOrDigit()) i--
        while (i > 0 && text[i - 1].isLetterOrDigit()) i--
        return text.length - i
    }

    /** Silme tuşundan sola çekince kelime kelime seçer, bırakınca siler. */
    fun deleteSwipe(steps: Int, done: Boolean) {
        if (composing) { edit { finishComposingText() }; reset() }
        val c = ic ?: return
        val e = c.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) ?: return
        val end = maxOf(e.selectionStart, e.selectionEnd)
        if (end < 0) return
        val text = e.text.subSequence(0, end.coerceAtMost(e.text.length))
        var from = text.length
        repeat((steps + 1) / 2) { from -= wordBack(text.subSequence(0, from)) }
        if (done) { edit { if (from < end) commitText("", 1) }; context(false) } else edit { setSelection(e.startOffset + end, e.startOffset + from) }
    }

    private var guessing = false

    /** Parmak gezerken o ana kadarki yolun kelimesini şeritte gösterir; metne dokunmaz. */
    fun gliding(points: List<FloatArray>) {
        if (guessing) return
        guessing = true
        val keys = ime.keyMap()
        val code = lang.code
        val l = lang
        val before = previous
        val upper = ime.board.shift
        val mine = turn
        app.worker.execute {
            val best = app.brain.engine(code).glide(points, before, l, keys).firstOrNull()
            main.post {
                guessing = false
                if (mine == turn && best != null) ime.showHints(Hints(listOf(when (upper) { 2 -> l.upper(best); 1 -> l.upper(best.take(1)) + best.drop(1); else -> best })))
            }
        }
    }

    fun glide(points: List<FloatArray>) {
        val keys = ime.keyMap()
        val code = lang.code
        val l = lang
        if (composing) edit { place(false) }
        val spaceFirst = needsSpace()
        val before = previous
        val upper = ime.takeShift()
        val mine = ++turn
        app.worker.execute {
            val found = app.brain.engine(code).glide(points, before, l, keys)
            main.post {
                if (mine != turn || found.isEmpty()) return@post
                fun dress(w: String) = when (upper) { 2 -> l.upper(w); 1 -> l.upper(w.take(1)) + w.drop(1); else -> w }
                if (spaceFirst) edit { commitText(" ", 1) }
                word.append(dress(found[0]))
                repeat(word.length) { touches += null }
                keepTyped = true
                edit { setComposingText(word, 1) }
                hints = Hints(found.take(3).map(::dress))
                hintsFor = turn
                ime.showHints(hints)
            }
        }
    }

    private fun needsSpace(): Boolean {
        if (!lang.spaces) return false
        val c = ic?.getTextBeforeCursor(1, 0) ?: return false
        return c.isNotEmpty() && !c[0].isWhitespace() && c[0] !in "([{\"'“‘«/@#-_"
    }

    /** Şeritteki kelimeye dokunuldu. */
    fun choose(text: String) {
        val l = lang
        edit { commitText(if (l.spaces) "$text " else text, 1) }
        val parts = Brain.WORD.findAll(l.lower(text)).map { it.value }.toList()
        reset()
        parts.forEach { learn(it) }
        autoSpace = l.spaces
        predict()
    }

    fun choose(option: Option) {
        val rest = raw.drop(option.used)
        edit { commitText(option.text, 1); if (rest.isNotEmpty()) setComposingText(rest, 1) }
        if (learning) { val code = lang.code; app.worker.execute { app.brain.engine(code).user.learn(null, option.text) } }
        reset()
        if (rest.isEmpty()) { ime.showHints(null); return }
        raw = rest
        convert("")
    }

    private fun convert(add: String) {
        raw = if (lang.code == "ja") Japanese.type(raw + add) else raw + add
        val mine = ++turn
        val code = lang.code
        val text = raw
        // Ham harfler hemen görünür, karşılıklar arkada bulunur.
        edit { setComposingText(text, 1) }
        app.worker.execute {
            val user = app.brain.engine(code).user
            val found = if (code == "zh") app.brain.pinyin().options(text) else app.brain.japanese().options(Japanese.finish(text).takeIf { it.all { c -> c > '\u007f' } } ?: text.dropLastWhile { it <= '\u007f' })
            // Daha önce seçtiğin karşılık öne gelir.
            val sorted = found.sortedByDescending { if (it.used >= text.length) minOf(user.count(it.text), 9) else -1 }
            main.post { if (mine == turn) { options = sorted; ime.showOptions(sorted) } }
        }
        ime.consumeShift()
    }

    private fun compute(typed: String): Hints {
        if (typed.any { it.isDigit() || it == '\'' && lang.code == "tr" }) return Hints(listOf(typed))
        return app.brain.engine(lang.code).suggest(typed, previous, lang, ime.keyMap(), touches.takeIf { it.size == typed.length }?.toList())
    }

    private fun refresh() {
        ime.consumeShift()
        val mine = ++turn
        val typed = word.toString()
        val l = lang
        val before = previous
        val keys = ime.keyMap()
        val t = touches.takeIf { it.size == typed.length }?.toList()
        val plain = typed.none { it.isDigit() || it == '\'' && l.code == "tr" }
        app.worker.execute {
            if (mine != turn) return@execute
            val h = if (plain) app.brain.engine(l.code).suggest(typed, before, l, keys, t) else Hints(listOf(typed))
            val e = if (Prefs.emojiHints && typed.length > 2) app.emoji.forWord(l.lower(typed)) else null
            main.post {
                if (mine != turn) return@post
                hints = if (keepTyped || !ime.correcting) Hints(h.words) else h
                hintsFor = mine
                ime.showHints(Hints(hints.words, hints.fix.takeIf { Prefs.autocorrect }, e.takeIf { hints.words.take(3).none { w -> w.startsWith(typed, true) && ' ' in w } }))
            }
        }
    }

    private fun predict() {
        ime.updateShift()
        val mine = ++turn
        val before = previous
        if (!Prefs.nextWord || !ime.suggesting || before == null || lang.converts) return ime.showHints(null)
        val l = lang
        app.worker.execute {
            val list = app.brain.engine(l.code).predict(before, l)
            main.post { if (mine == turn && !composing) ime.showHints(if (list.isEmpty()) null else Hints(if (ime.board.shift > 0) list.map { l.upper(it.take(1)) + it.drop(1) } else list)) }
        }
    }

    /** İmleç kullanıcı tarafından oynatıldıysa bağlam yeniden okunur. */
    fun selection(start: Int, end: Int, composeStart: Int, composeEnd: Int) {
        if (composing) {
            if (composeEnd == end && start == end) return
            if (SystemClock.uptimeMillis() - lastEdit < 350) return
            edit { finishComposingText() }
            reset()
        } else if (SystemClock.uptimeMillis() - lastEdit < 350) return
        undo = null
        autoSpace = false
        context(start == end)
    }

    private val read = Runnable { readContext() }
    private var recompose = false
    fun context(resume: Boolean) {
        recompose = resume
        main.removeCallbacks(read)
        main.postDelayed(read, 60)
    }

    private fun readContext() {
        if (composing) return
        ime.updateShift()
        if (!ime.suggesting) return
        val c = ic ?: return
        val before = c.getTextBeforeCursor(64, 0)?.toString() ?: return
        val tail = before.takeLastWhile { it.isLetter() }
        val head = before.dropLast(tail.length)
        previous = head.trimEnd(' ').takeIf { it.length < head.length }?.takeLastWhile { it.isLetter() || it == '\'' }?.let { lang.lower(it.substringBefore('\'')) }?.takeIf { it.isNotEmpty() }
        val after = c.getTextAfterCursor(1, 0)
        if (recompose && tail.isNotEmpty() && tail.length < 30 && !lang.converts && lang.code != "ko" && lang.spaces && (after.isNullOrEmpty() || !after[0].isLetterOrDigit()) && c.getSelectedText(0).isNullOrEmpty()) {
            val e = c.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0)
            if (e != null && e.selectionStart == e.selectionEnd && e.selectionEnd >= tail.length) {
                val end = e.startOffset + e.selectionEnd
                lastEdit = SystemClock.uptimeMillis()
                c.setComposingRegion(end - tail.length, end)
                word.append(tail)
                repeat(tail.length) { touches += null }
                keepTyped = true
                return refresh()
            }
        }
        if (tail.isEmpty()) predict() else ime.showHints(null)
    }

    // ------------------------------------------------------------ Sesle yazma

    private var spoken = false
    fun speech(said: String, final: Boolean) {
        val text = said.trim()
        if (composing) settle()
        if (text.isEmpty() && !spoken) return
        // Mesaj gönderilip alan boşaldıysa bu ses hâlâ gönderilen cümledir; boş alana yeniden yazılmaz.
        if (spoken && speechGone()) return ime.speechSent()
        val lead = if (!spoken) { voiceLead = if (needsSpace()) " " else ""; voiceUp = ime.board.shift > 0; voiceLead } else voiceLead
        val body = if (voiceUp && text.isNotEmpty()) lang.upper(text.take(1)) + text.drop(1) else text
        edit { if (final) commitText(if (text.isEmpty()) "" else lead + body, 1) else setComposingText(lead + body, 1) }
        spoken = !final
        if (final) { reset(); previous = text.substringAfterLast(' ').let(lang::lower).takeIf { it.isNotEmpty() }; ime.updateShift() }
    }
    /** Sesle yazılmakta olan metin uygulama tarafından silindi mi? */
    fun speechGone(): Boolean {
        val c = ic ?: return false
        return emptied(c.getTextBeforeCursor(1, 0), c.getTextAfterCursor(1, 0))
    }
    /** Gönderilen cümleyi unutur; bundan sonra söylenen yeni yazıdır. */
    fun speechDrop() { spoken = false; reset(); previous = null; ime.updateShift() }
    private var voiceLead = ""
    private var voiceUp = false
    fun speechEnd() { if (spoken) { edit { finishComposingText() }; spoken = false } }

    companion object {
        fun emptied(before: CharSequence?, after: CharSequence?) = before != null && after != null && before.isEmpty() && after.isEmpty()
        private const val CLOSERS = ".,!?:;)…،؟"
    }
}
