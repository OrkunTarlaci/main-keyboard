package io.github.orkuntarlaci.klavye

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Typeface
import android.util.Log
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

class Emo(val text: String, val name: String, val variants: List<String>, val words: List<String>)
class EmoGroup(val name: String, val list: List<Emo>)

/** Unicode 18 emojilerinin tamamı, Türkçe ve İngilizce arama kelimeleriyle. */
class EmojiData(private val app: App) {
    val groups: List<EmoGroup> by lazy {
        val out = ArrayList<EmoGroup>()
        var name = ""
        var list = ArrayList<Emo>()
        app.assets.open("emoji.txt").bufferedReader().forEachLine { line ->
            if (line.startsWith("#") && '\t' !in line) {
                if (list.isNotEmpty()) out += EmoGroup(name, list)
                name = line.substring(1); list = ArrayList()
            } else line.split('\t').let { p -> list += Emo(p[0], p[2], p[3].split(' ').filter(String::isNotEmpty), p[4].split(' ')) }
        }
        out += EmoGroup(name, list)
        out
    }
    private val byText by lazy { HashMap<String, Emo>().apply { groups.forEach { g -> g.list.forEach { e -> put(e.text, e); e.variants.forEach { put(it, e) } } } } }
    fun of(text: String) = byText[text]

    /** Telefonun yazı tipinde henüz olmayan yeni emojiler için paketle gelen Noto çizimleri. */
    private val extra by lazy { Typeface.createFromAsset(app.assets, "emoji.ttf") }
    private val probe = Paint()
    private val known = HashMap<String, Boolean>()
    fun inSystem(e: String) = known.getOrPut(e) { probe.hasGlyph(e) }
    fun face(e: String): Typeface = if (inSystem(e)) Typeface.DEFAULT else extra

    private val tr = Locale.forLanguageTag("tr")
    fun search(query: String): List<String> {
        val q = query.lowercase(tr).trim().split(' ').filter { it.isNotEmpty() }
        if (q.isEmpty()) return emptyList()
        val plain = q.map { s -> s.map(KeyMap::plain).joinToString("") }
        val all = groups.flatMap { it.list }
        return all.mapNotNull { e ->
            val score = plain.indices.sumOf { i ->
                e.words.maxOf { w -> val p = w.map(KeyMap::plain).joinToString(""); if (w == q[i]) 4 else if (p == plain[i]) 3 else if (p.startsWith(plain[i])) 2 else if (plain[i].length > 3 && plain[i] in p) 1 else -99 }.coerceAtLeast(-99)
            }
            if (score <= 0) null else e to score
        }.sortedByDescending { it.second }.take(120).map { favourite(it.first) }.let { l -> forWord(q.joinToString(" "))?.let { best -> listOf(best) + (l - best) } ?: l }
    }

    private val words by lazy {
        HashMap<String, String>().apply {
            for (e in groups.flatMap { it.list }) {
                val n = e.name.lowercase(tr)
                if (' ' !in n && n.length > 2) put(n, e.text)
                e.words.take(3).forEach { if (it.length > 2) putIfAbsent(it, e.text) }
            }
            putAll(PICKED)
            PLAIN.forEach(::remove)
        }
    }
    fun forWord(word: String): String? = words[word]

    // Seçilen ten rengi emoji başına hatırlanır.
    private val tones: MutableMap<String, String> by lazy { Prefs.tone.split(' ').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }.toMutableMap() }
    fun favourite(e: Emo) = tones[e.text] ?: inTone(e, Prefs.toneAll) ?: e.text

    /** Aynı şeklin renkleri: kalpler, daireler, kareler… Emojinin kendisi de listededir. */
    fun colours(e: String): List<String> = COLOURS.firstOrNull { e in it }.orEmpty()
    fun prefer(e: Emo, variant: String) {
        if (variant == e.text && Prefs.toneAll == 0) tones.remove(e.text) else tones[e.text] = variant
        Prefs.tone = tones.entries.joinToString(" ") { "${it.key}=${it.value}" }
    }

    val recent get() = Prefs.recentEmoji.split(' ').filter { it.isNotEmpty() }
    fun used(e: String) { Prefs.recentEmoji = (listOf(e) + recent.filter { it != e }).take(40).joinToString(" ") }

    /** Bütün el ve insan emojilerine uygulanan ten rengi; 0 sarı, 1-5 açıktan koyuya. Tek tek seçilenler sıfırlanır. */
    fun toneForAll(tone: Int) { Prefs.toneAll = tone; tones.clear(); Prefs.tone = "" }

    companion object {
        /** [e] emojisinin bütün kişileri aynı tende olan çeşidi. */
        fun inTone(e: Emo, tone: Int): String? {
            if (tone !in 1..5) return null
            val want = 0x1F3FA + tone
            return e.variants.firstOrNull { v -> v.codePoints().toArray().filter { it in 0x1F3FB..0x1F3FF }.let { t -> t.isNotEmpty() && t.all { it == want } } }
        }
        val COLOURS = listOf("❤️ 🩷 🧡 💛 💚 💙 🩵 💜 🩶 🖤 🤎 🤍", "🔴 🟠 🟡 🟢 🔵 🟣 🟤 ⚫ ⚪", "🟥 🟧 🟨 🟩 🟦 🟪 🟫 ⬛ ⬜", "📕 📙 📗 📘", "🔶 🔷", "🔸 🔹", "🍎 🍏").map { it.split(' ') }
        private val PICKED = mapOf(
            "kalp" to "❤️", "seviyorum" to "❤️", "gülmek" to "😂", "haha" to "😂", "hahaha" to "🤣", "ateş" to "🔥", "teşekkürler" to "🙏", "tamam" to "👍", "süper" to "👏",
            "üzgün" to "😔", "ağladım" to "😭", "kahve" to "☕", "çay" to "🍵", "pizza" to "🍕", "doğum" to "🎂", "tebrikler" to "🎉", "merhaba" to "👋", "selam" to "👋",
            "günaydın" to "☀️", "geceler" to "🌙", "araba" to "🚗", "müzik" to "🎵", "telefon" to "📱", "oyun" to "🎮", "nintendo" to "🎮", "love" to "❤️", "fire" to "🔥", "thanks" to "🙏", "hello" to "👋",
        )
        private val PLAIN = listOf("bir", "var", "yok", "için", "ama", "ile", "gibi", "daha", "çok", "yeni", "kadar", "bana", "sana", "ben", "sen", "the", "and", "for", "with", "not", "you", "yer", "olan", "şey", "iki", "büyük", "küçük", "kişi", "insan", "yüz", "kadın", "erkek", "sol", "sağ", "açık", "orta", "koyu")
        val EMOTICONS = listOf(
            ":-)", ":-(", ";-)", ":-D", ":-P", ":-O", ":'(", ":-*", "<3", "</3", "B-)", ":-/", ":-|", ">:(", "O:-)", "^_^", "-_-", "o_O", ">_<", "T_T", "(y)", "\\o/",
            "¯\\_(ツ)_/¯", "(╯°□°)╯︵ ┻━┻", "┬─┬ノ( º _ ºノ)", "( ͡° ͜ʖ ͡°)", "ಠ_ಠ", "(◕‿◕)", "(｡♥‿♥｡)", "(づ｡◕‿‿◕｡)づ", "ʕ•ᴥ•ʔ", "(ง'̀-'́)ง", "(•_•)", "( •_•)>⌐■-■", "(⌐■_■)", "(¬_¬)",
            "(T＿T)", "(≧▽≦)", "(*^_^*)", "(´･ω･`)", "ヽ(´▽`)/", "(ノ^_^)ノ", "♪┏(・o･)┛♪", "(-_-)zzz", "(>_<)", "(^o^)丿", "m(_ _)m", "(☞ﾟヮﾟ)☞", "ლ(ಠ益ಠლ)", "(ಥ﹏ಥ)",
        )
    }
}

/** Emoji birleştirme: hangi ikililerin hazır çizimi olduğunu bilir, çizimi Google'dan indirip saklar. */
class Kitchen(private val app: App) {
    private val ids: List<String>
    private val dates: List<String>
    private val pairs: IntArray
    private val index: Map<String, Int>
    private val folder = File(app.cacheDir, "mutfak").apply { mkdirs() }
    private val memory = LruCache<String, Bitmap>(60)

    init {
        app.assets.open("mutfak.txt").bufferedReader().use { r -> ids = r.readLine().split(' '); dates = r.readLine().split(' ') }
        val bytes = app.assets.open("mutfak.bin").use { it.readBytes() }
        pairs = IntArray(bytes.size / 4).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(it) }
        index = ids.withIndex().associate { (i, s) -> s.replace("-fe0f", "") to i }
    }

    class Mix(val left: String, val right: String, val date: String) {
        val name get() = "${left}_$right"
        private fun part(s: String) = s.split('-').joinToString("-") { "u$it" }
        val url get() = "https://www.gstatic.com/android/keyboard/emojikitchen/$date/${part(left)}/${part(left)}_${part(right)}.png"
    }

    private fun id(e: String): Int? = index[e.codePoints().toArray().filter { it != 0xFE0F && it !in 0x1F3FB..0x1F3FF }.joinToString("-") { Integer.toHexString(it) }]

    private fun find(a: Int, b: Int): Mix? {
        val key = a shl 10 or b
        var lo = 0
        var hi = pairs.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val v = pairs[mid] and 0xFFFFF
            if (v == key) return Mix(ids[a], ids[b], dates[pairs[mid] ushr 20])
            if (v < key) lo = mid + 1 else hi = mid - 1
        }
        return null
    }

    fun mix(a: String, b: String): Mix? {
        val x = id(a) ?: return null
        val y = id(b) ?: return null
        return find(x, y) ?: find(y, x)
    }

    /** [e] ile yapılabilen bütün birleşimler: önce bir önceki emojiyle, sonra kendisiyle, sonra yaygınlık sırasıyla. */
    fun all(e: String, before: String?): List<Mix> {
        val me = id(e) ?: return emptyList()
        val out = LinkedHashMap<String, Mix>()
        fun add(m: Mix?) { if (m != null) out.putIfAbsent(m.name, m) }
        if (before != null) add(mix(before, e))
        add(find(me, me))
        app.emoji.recent.forEach { add(mix(it, e)) }
        val partners = ArrayList<Pair<Int, Mix>>()
        for (p in pairs) {
            val a = p ushr 10 and 1023
            val b = p and 1023
            if (a == me || b == me) partners += (if (a == me) b else a) to Mix(ids[a], ids[b], dates[p ushr 20])
        }
        partners.sortedBy { it.first }.forEach { add(it.second) }
        return out.values.toList()
    }

    fun cached(m: Mix): Bitmap? = memory[m.name]
    fun file(m: Mix) = File(folder, "${m.name}.png")

    /** Arka planda çağrılır. */
    fun load(m: Mix): Bitmap? {
        memory[m.name]?.let { return it }
        val f = file(m)
        if (!f.exists()) runCatching {
            val c = URL(m.url).openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 10000
            try {
                check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
                val temp = File(folder, "${m.name}.${Thread.currentThread().id}")
                temp.outputStream().use { o -> c.inputStream.use { it.copyTo(o) } }
                temp.renameTo(f)
            } finally { c.disconnect() }
            trim()
        }.onFailure { Log.w(TAG, "Birleşim indirilemedi", it); return null }
        val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 3 }) ?: run { f.delete(); return null }
        memory.put(m.name, b)
        return b
    }

    private fun trim() {
        val all = folder.listFiles() ?: return
        if (all.size > 700) all.sortedBy { it.lastModified() }.take(200).forEach { it.delete() }
    }

    /** WhatsApp çıkartması: 512x512, en çok 100 KB. */
    fun sticker(m: Mix): File? {
        val source = BitmapFactory.decodeFile(file(m).path) ?: return null
        val b = Bitmap.createScaledBitmap(source, 512, 512, true)
        var quality = 90
        while (quality > 10) {
            val out = ByteArrayOutputStream()
            b.compress(Bitmap.CompressFormat.WEBP_LOSSY, quality, out)
            if (out.size() < 100_000) return File(folder, "${m.name}.webp").apply { writeBytes(out.toByteArray()) }
            quality -= 15
        }
        return null
    }
}
