package io.github.orkuntarlaci.klavye

import android.content.Context
import android.provider.UserDictionary
import android.util.Log
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.ZipInputStream
import kotlin.math.ln
import kotlin.math.min

/** Şeritte gösterilecekler. [fix]: boşluğa basınca yazılanın yerine geçecek kelime. */
class Hints(val words: List<String>, val fix: String? = null, val emoji: String? = null)

/** Kullanıcının kendi kelimeleri. Yalnız telefonda durur, hiçbir yere gönderilmez. */
class UserWords(private val file: File?) {
    private val words = HashMap<String, Int>()
    private val pairs = HashMap<String, HashMap<String, Int>>()
    val shortcuts = HashMap<String, String>()
    private var dirty = false

    init {
        runCatching {
            file?.takeIf { it.exists() }?.forEachLine { line ->
                val p = line.split('\t')
                when (p[0]) {
                    "k" -> words[p[1]] = p[2].toInt()
                    "i" -> pairs.getOrPut(p[1]) { HashMap() }[p[2]] = p[3].toInt()
                    "s" -> shortcuts[p[1]] = p[2]
                }
            }
        }.onFailure { Log.w(TAG, "Kişisel sözlük okunamadı", it) }
    }

    @Synchronized fun count(word: String) = words[word] ?: 0
    @Synchronized fun next(word: String): List<Pair<String, Int>> = pairs[word]?.entries?.sortedByDescending { it.value }?.take(6)?.map { it.key to it.value }.orEmpty()
    @Synchronized fun pairCount(a: String, b: String) = pairs[a]?.get(b) ?: 0
    @Synchronized fun all(): List<Pair<String, Int>> = words.entries.sortedByDescending { it.value }.map { it.key to it.value }
    @Synchronized fun <T> each(block: (Map<String, Int>) -> T): T = block(words)

    @Synchronized fun learn(previous: String?, word: String, times: Int = 1) {
        if (word.length > 40) return
        words[word] = (words[word] ?: 0) + times
        if (previous != null) pairs.getOrPut(previous) { HashMap() }.let { it[word] = (it[word] ?: 0) + times }
        dirty = true
        // Yer sınırı: en az kullanılanlar unutulur.
        if (words.size > 12_000) words.entries.sortedBy { it.value }.take(2_000).forEach { words.remove(it.key) }
        if (pairs.size > 12_000) pairs.entries.sortedBy { it.value.values.sum() }.take(2_000).map { it.key }.forEach(pairs::remove)
    }

    @Synchronized fun forget(word: String) {
        words.remove(word)
        shortcuts.values.removeAll { it == word }
        pairs.remove(word)
        pairs.values.forEach { it.remove(word) }
        dirty = true
    }

    @Synchronized fun clear() { words.clear(); pairs.clear(); shortcuts.clear(); dirty = true }
    @Synchronized fun shortcut(key: String, value: String) { shortcuts[key] = value; dirty = true }

    @Synchronized fun save() {
        val file = file ?: return
        if (!dirty) return
        dirty = false
        runCatching {
            val temp = File(file.path + ".yeni")
            temp.bufferedWriter().use { out ->
                words.forEach { (w, n) -> out.write("k\t$w\t$n\n") }
                pairs.forEach { (a, m) -> m.forEach { (b, n) -> out.write("i\t$a\t$b\t$n\n") } }
                shortcuts.forEach { (a, b) -> out.write("s\t$a\t$b\n") }
            }
            check(temp.renameTo(file)) { "Dosya yerine konamadı" }
        }.onFailure { Log.w(TAG, "Kişisel sözlük yazılamadı", it) }
    }
}

/** Bir dilin öneri motoru: hazır sözlük + kullanıcının kelimeleri. */
class Engine(val code: String, private val dict: Dict?, val user: UserWords, private val seeds: Map<String, List<String>> = emptyMap()) {
    private val suffixes = if (code == "tr" && dict != null) Suffixes(dict) else null
    private val extra: Map<String, Int> = if (code == "tr") ROUGH_TR else emptyMap()
    fun known(word: String) = (dict?.frequency(word) ?: 0) > 0 || word in extra || user.count(word) >= 2

    private fun next(word: String): List<String> {
        val mine = user.next(word)
        val strong = mine.filter { it.second >= 2 }.map { it.first }
        return (strong + seeds[word].orEmpty() + dict?.next(word).orEmpty() + mine.map { it.first }).distinct()
    }

    fun predict(previous: String?, lang: Lang): List<String> {
        if (previous == null) return emptyList()
        return next(previous).filter { it.length > 1 || it == "o" || it == "i" }.take(3).map { show(it, lang) }
    }

    private fun show(word: String, lang: Lang) = if (dict?.proper(word) == true || code == "en" && (word == "i" || word.startsWith("i'"))) lang.upper(word.take(1)) + word.drop(1) else word

    private fun booster(previous: String?): (String) -> Float {
        val order = HashMap<String, Float>()
        if (previous != null) {
            next(previous).forEachIndexed { i, w -> order[w] = 2.4f - min(i, 12) * .12f }
            user.next(previous).forEach { (w, n) -> order[w] = 2.4f + min(2f, ln(1f + n)) }
        }
        return { w ->
            val n = user.count(w)
            (order[w] ?: 0f) + if (n > 0) min(3f, ln(1f + n) * .6f) else 0f
        }
    }

    fun suggest(typed: String, previous: String?, lang: Lang, keys: KeyMap, touches: List<FloatArray?>?): Hints {
        val word = lang.lower(typed)
        val matches = ArrayList(dict?.search(word, keys, touches, 8, suffixes, booster(previous)).orEmpty())
        val have = matches.mapTo(HashSet()) { it.word }
        val limit = if (word.length <= 2) .3f else if (word.length <= 4) 1f else 1.6f
        user.each { all ->
            for (from in arrayOf(all, extra)) for ((w, n) in from) {
                if (n < 2 && w != word || w in have || w.length < word.length - 1) continue
                if (keys.cost(word[0], w[0], null) > .8f) continue
                val c = prefixCost(word, w, keys)
                if (c <= limit) matches += Match(w, Dict.userScore(n) - c * Dict.WEIGHT - (w.length - word.length).coerceAtLeast(0) * .12f, c, false, w.length > word.length)
            }
        }
        matches.sortByDescending { it.score }
        val capital = typed.length == 1 && typed[0].isUpperCase() || typed.length > 1 && typed[0].isUpperCase()
        val shout = typed.length > 1 && typed == lang.upper(typed) && typed != word
        fun dress(m: Match) = when {
            shout -> lang.upper(m.word)
            capital || m.proper -> lang.upper(m.word.take(1)) + m.word.drop(1)
            else -> show(m.word, lang)
        }
        // Yanlış da iki kez yazılınca öğrenilir; uzun kelimede çok benzeyen doğrusu varsa bu ona engel olmasın.
        val rival = word.length > 6 && user.count(word) in 2 until SURE && (dict?.frequency(word) ?: 0) == 0 && word !in extra &&
            matches.any { it.word != word && !it.complete && user.count(it.word) <= user.count(word) + 1 && it.cost <= 1.3f }
        if (rival) matches.removeAll { it.word == word }
        val exact = known(word) && !rival
        val top = matches.firstOrNull { it.word != word && !it.complete }
        val same = matches.firstOrNull { it.word == word }
        var fix: String? = user.shortcuts[word]
        if (fix == null && !exact && top != null && top.score > matches[0].score - 3.5f && word.length > 1 && same?.cost != 0f && !wellFormed(word)) {
            val allowed = when { word.length <= 3 -> .75f; word.length <= 5 -> 1.1f; else -> maxOf(1.7f, .16f * word.length) }
            // Düzeltme ancak kelime yeterince sık ve benziyorsa kendiliğinden yapılır.
            // Uzun kelimede benzerlik tek başına yeterli kanıttır: seyrek diye geri durulmaz.
            val common = top.score > 1.2f - top.cost || word.length > 6 && top.cost <= .16f * word.length
            if (top.cost <= allowed && common) fix = dress(top)
        }
        if (fix == null && exact && same != null && dress(same) != typed && !shout) fix = dress(same).takeIf { dict?.proper(word) == true && typed == word && !ambiguous(word) }
        // "ıstanbul" gibi sözlüğe sızmış harfsiz yazımlar: çok daha sık olan doğru yazım seçilir.
        if (fix == null && exact && word.length > 4 && user.count(word) < 2) {
            val mine = dict?.frequency(word) ?: 0
            matches.firstOrNull { it.word != word && it.cost <= .45f && it.word.length == word.length && (dict?.frequency(it.word) ?: 0) > mine + 27 && it.word.map(KeyMap::plain) == word.map(KeyMap::plain) }?.let { fix = dress(it) }
        }
        val out = LinkedHashSet<String>()
        out += typed
        if (fix != null) out += fix
        // Bitmiş bir kelimenin en güçlü devamı da görünür: "nintendo" → "nintendo switch"
        val follow = if (exact && word.length > 3 && (fix == null || lang.lower(fix) == word)) next(word).firstOrNull()?.takeIf { user.pairCount(word, it) >= 2 || seeds[word] != null || dict?.proper(word) == true } else null
        if (follow != null) out += "${fix ?: typed} ${show(follow, lang)}"
        matches.forEach { if (out.size < 4) out += dress(it) }
        return Hints(out.take(3), fix)
    }

    private fun ambiguous(word: String) = word.length <= 3

    /** Türkçe ekler sözlüğe sığmaz: bilinen gövde + ek ise yazılana dokunulmaz. */
    private fun wellFormed(word: String): Boolean {
        if (code != "tr") return false
        for (cut in word.length - 1 downTo 3) if (((dict?.frequency(word.substring(0, cut)) ?: 0) > 25 || word.substring(0, cut) in extra) && SUFFIX.matches(word.substring(cut))) return true
        return false
    }

    fun glide(points: List<FloatArray>, previous: String?, lang: Lang, keys: KeyMap): List<String> {
        val path = GlideCost.resample(points)
        val found = ArrayList(dict?.glide(path, keys, 6, booster(previous)).orEmpty())
        val cost = GlideCost(path, keys)
        val have = found.mapTo(HashSet()) { it.word }
        user.each { all ->
            for (from in arrayOf(all, extra)) for ((w, n) in from) {
                if (n < 2 || w in have || w.length < 2) continue
                val a = keys[w.first()] ?: continue
                val b = keys[w.last()] ?: continue
                if (kotlin.math.hypot(a[0] - path[0][0], a[1] - path[0][1]) > 1.6f || kotlin.math.hypot(b[0] - path.last()[0], b[1] - path.last()[1]) > 1.6f) continue
                val c = cost.of(w)
                if (c < 5f) found += Match(w, Dict.userScore(n) - c * Dict.GLIDE, c, false, false)
            }
        }
        return found.sortedByDescending { it.score }.map { show(it.word, lang) }.distinct().take(4)
    }

    companion object {
        /** Bu kadar yazılan ya da düzeltmesi geri alınan kelime artık kullanıcınındır. */
        const val SURE = 5
        /** Hazır sözlükte olmayan ya da çok geride kalan küfürler; sansürlenmez, başka kelimeye çevrilmez. */
        private val ROUGH_TR = ("sik siki sikik sikiş sikişmek sikko sikim sikimde sikime sikimin sikeyim sikerim sikerler siker sikti siktim siktir siktirgit siktiğimin " +
            "hassiktir amk aq mk oç amına amınakoyim amınakoyayım amcık amcıklar orospu orospuluk orospuçocuğu piç piçlik göt götü götveren götlek yarrak yarrağı yarrağım yarak dalyarak " +
            "taşak taşağı taşaklı kaltak pezevenk ibne ibnelik gavat kahpe kahpelik puşt bok boktan boku sıçtı sıçtım sıçayım sıçmak osur osurmak osuruk ulan lan ananı ananın " +
            "avradını şerefsiz yavşak kevaşe döl dangalak gerizekalı salak mal").split(' ').associateWith { 2 }
        private val SUFFIX = Regex(
            "(l[ae]r)?((y|n|s)?[ıiuüae]|[ıiuü]?[mn]|[ıiuü]?[mn][ıiuü]z|s[ıiuü]|l[ae]r[ıi]|n[ıiuü]n|[ıiuü]n)?(y?[ae]|n?[dt][ae](n|ki)?|y?l[ae]|n?[ıiuü]n?|c[ae]|ki)?" +
                "(m[ae])?([ıiuü]yor|[ae]c[ae][kğ]|[dt][ıiuü]|m[ıiuü]ş|s[ae]|m[ae]l[ıi]|[ae]?r|m[ae]z?|y?[ıiuü]p|m[ae]k|m[ae]d[ae]n)?([dt][ıiuü]|m[ıiuü]ş|s[ae])?(m|n|k|s[ıiuü]n|[ıiuü]m|[ıiuü]z|n[ıiuü]z|s[ıiuü]n[ıiuü]z|l[ae]r)?",
        )
    }
}

/** Dil motorlarını gerektikçe yükler; en çok üçü bellekte durur. */
class Brain(private val app: App) {
    private val engines = object : LinkedHashMap<String, Engine>(4, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Engine>) = (size > 3).also { if (it) eldest.value.user.save() }
    }
    private var readings: Pair<String, Readings>? = null
    private var pinyin: Pinyin? = null
    private var japanese: Japanese? = null

    private fun map(name: String): ByteBuffer = app.assets.openFd("dict/$name.bin").use { fd ->
        fd.createInputStream().channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
    }

    @Synchronized fun engine(code: String): Engine = engines.getOrPut(code) {
        val dict = if (code == "zh" || code == "ja") null else runCatching { Dict(map(code)) }.onFailure { Log.w(TAG, "$code sözlüğü yüklenemedi", it) }.getOrNull()
        Engine(code, dict, UserWords(if (app.unlocked) File(app.filesDir, "kelimeler-$code.txt") else null), if (code == "tr") SEEDS_TR else if (code == "en") SEEDS_EN else emptyMap())
    }

    @Synchronized fun ready(code: String): Engine? = engines[code]
    @Synchronized fun save() = engines.values.forEach { it.user.save() }
    /** Kilit açılınca ya da dışarıdan kelime gelince motorlar yeniden kurulur. */
    @Synchronized fun reload() { engines.values.forEach { it.user.save() }; engines.clear() }

    private fun load(code: String): Readings = readings?.takeIf { it.first == code }?.second ?: Readings(map(code)).also { readings = code to it; pinyin = null; japanese = null }
    @Synchronized fun pinyin(): Pinyin { val r = load("zh"); return pinyin ?: Pinyin(r).also { pinyin = it } }
    @Synchronized fun japanese(): Japanese { val r = load("ja"); return japanese ?: Japanese(r).also { japanese = it } }

    /** Gboard'un "Kişisel sözlük" dışa aktarması (PersonalDictionary.zip) ya da içindeki dictionary.txt. */
    fun importDictionary(input: InputStream, zip: Boolean): Int {
        var n = 0
        fun read(text: String) = text.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.forEach { line ->
            val p = line.split('\t')
            val shortcut = if (p.size > 1) p[0].trim() else ""
            val word = (if (p.size > 1) p[1] else p[0]).trim()
            val tag = p.getOrNull(2)?.substringBefore('-')?.lowercase()?.takeIf { it in app.layouts.all } ?: Prefs.language
            if (word.isEmpty()) return@forEach
            val user = engine(tag).user
            val lang = app.layouts[tag]
            if (' ' !in word) user.learn(null, lang.lower(word), 5)
            else WORD.findAll(lang.lower(word)).map { it.value }.toList().let { ws -> ws.forEachIndexed { i, w -> user.learn(ws.getOrNull(i - 1), w, 3) } }
            if (shortcut.isNotEmpty() && shortcut != word) user.shortcut(lang.lower(shortcut), word)
            n++
        }
        if (zip) ZipInputStream(input).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (!e.isDirectory && e.name.endsWith(".txt")) read(z.readBytes().decodeToString())
            }
        } else read(input.readBytes().decodeToString())
        save()
        return n
    }

    /** Android'in ortak kullanıcı sözlüğü; seçili klavye okuyabilir. */
    fun importSystem(): Int {
        var n = 0
        runCatching {
            app.contentResolver.query(UserDictionary.Words.CONTENT_URI, arrayOf(UserDictionary.Words.WORD, UserDictionary.Words.SHORTCUT, UserDictionary.Words.LOCALE), null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val word = c.getString(0) ?: continue
                    val code = c.getString(2)?.take(2)?.takeIf { it in app.layouts.all } ?: Prefs.language
                    val user = engine(code).user
                    if (user.count(app.layouts[code].lower(word)) < 5) user.learn(null, app.layouts[code].lower(word), 5)
                    c.getString(1)?.takeIf { it.isNotBlank() }?.let { user.shortcut(app.layouts[code].lower(it), word) }
                    n++
                }
            }
            save()
        }.onFailure { Log.w(TAG, "Sistem sözlüğü okunamadı", it) }
        return n
    }

    /** Sohbet dökümündeki kişiler (WhatsApp "Sohbeti dışa aktar"); sohbet değilse boş döner. */
    fun senders(text: String): List<String> = CHAT.findAll(text).map { it.groupValues[1].trim() }.groupingBy { it }.eachCount().filter { it.value > 2 }.entries.sortedByDescending { it.value }.map { it.key }

    fun learnFrom(text: String, sender: String?): Int {
        val lang = app.layouts[Prefs.language]
        val user = engine(lang.code).user
        var n = 0
        text.lineSequence().forEach { line ->
            val m = CHAT.find(line)
            if (sender != null && m?.groupValues?.get(1)?.trim() != sender) return@forEach
            val body = if (m != null) line.substring(m.range.last + 1) else line
            if ("http" in body || body.contains("dahil edilmedi") || body.contains("omitted")) return@forEach
            body.split(Regex("[.!?,;:()\"]+")).forEach { part ->
                var last: String? = null
                WORD.findAll(lang.lower(part)).forEach { user.learn(last, it.value); last = it.value; n++ }
            }
        }
        save()
        return n
    }

    companion object {
        val WORD = Regex("[\\p{L}\\p{M}]+(?:['’][\\p{L}]+)?")
        private val CHAT = Regex("(?m)^\\u200e?\\[?\\d{1,2}[./]\\d{1,2}[./]\\d{2,4},? \\d{1,2}[:.]\\d{2}(?::\\d{2})?\\]?(?: -)? ([^:\\n]{1,40}): ")
        private fun seeds(s: String) = s.trim().lines().associate { it.substringBefore(':').trim() to it.substringAfter(':').trim().split(' ') }
        val SEEDS_TR = seeds("""
            nintendo: switch
            playstation: 5 plus
            xbox: series
            samsung: galaxy
            google: play chrome
            merhaba: nasılsın nasılsınız arkadaşlar
            selam: nasılsın naber kanka
            günaydın: nasılsın canım herkese
            iyi: geceler akşamlar misin
            nasılsın: iyi iyiyim ne
            ne: zaman yapıyorsun kadar
            teşekkür: ederim ederiz
            çok: iyi güzel teşekkürler
            kolay: gelsin
            hayırlı: olsun sabahlar cumalar
            görüşmek: üzere
            geçmiş: olsun
            afiyet: olsun
            doğum: günün günü
            tamam: teşekkürler olur o
            kusura: bakma bakmayın
            haber: ver veririm
            lütfen: bana
            evet: aynen tamam
            hayır: gerek yok
            seni: seviyorum çok
            allah: razı rahmet kabul
            telefon: numarası numaram
        """)
        val SEEDS_EN = seeds("""
            nintendo: switch
            playstation: 5 plus
            xbox: series
            good: morning night luck
            thank: you
            how: are is much
            happy: birthday
            see: you
        """)
    }
}
