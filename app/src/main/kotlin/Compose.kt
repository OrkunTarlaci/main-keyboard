package io.github.orkuntarlaci.klavye

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer

/** Seçilebilen bir karşılık; [used] yazılanın kaçının kullanıldığı. */
class Option(val text: String, val used: Int)

/** `araclar/veri.py` ile üretilen okunuş sözlüğü (Çince pinyin, Japonca kana). Bellek kopyası tutmaz. */
class Readings(source: ByteBuffer) {
    private val b = source.duplicate().order(ByteOrder.LITTLE_ENDIAN)
    val keys = b.getInt(4)
    private val words = b.getInt(8)
    private val keyChars = b.getInt(12)
    private val sorted = b.getInt(20)
    private val keyAt = 24
    private val listAt = keyAt + 4 * (keys + 1)
    private val wordAt = listAt + 4 * (keys + 1)
    private val initialsAt = wordAt + 4 * (words + 1)
    private val costAt = initialsAt + 4 * sorted
    private val keyText = costAt + 2 * words
    private val wordText = keyText + 2 * keyChars

    init { require(b.getInt(0) == 0x31434B4D) { "Okunuş sözlüğü tanınmadı" } }

    private fun text(base: Int, from: Int, to: Int) = CharArray(to - from) { b.getChar(base + 2 * (from + it)) }.concatToString()
    fun key(i: Int) = text(keyText, b.getInt(keyAt + 4 * i), b.getInt(keyAt + 4 * i + 4))
    fun word(i: Int) = text(wordText, b.getInt(wordAt + 4 * i), b.getInt(wordAt + 4 * i + 4))
    fun cost(i: Int) = b.getShort(costAt + 2 * i).toInt() and 0xFFFF
    fun list(i: Int) = b.getInt(listAt + 4 * i) until b.getInt(listAt + 4 * i + 4)
    fun cheapest(i: Int) = cost(b.getInt(listAt + 4 * i))

    /** [k] ya da ondan sonra gelen ilk anahtar. */
    fun lower(k: String): Int {
        var lo = 0
        var hi = keys
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (compare(mid, k) < 0) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun compare(i: Int, k: String): Int {
        val from = b.getInt(keyAt + 4 * i)
        val len = b.getInt(keyAt + 4 * i + 4) - from
        for (x in 0 until minOf(len, k.length)) {
            val d = b.getChar(keyText + 2 * (from + x)) - k[x]
            if (d != 0) return d
        }
        return len - k.length
    }

    fun exact(k: String): Int = lower(k).let { if (it < keys && compare(it, k) == 0) it else -1 }
    fun hasPrefix(k: String): Boolean = lower(k).let { it < keys && key(it).startsWith(k) }

    private fun initials(i: Int): String {
        val k = key(i)
        val sb = StringBuilder().append(k[0])
        for (x in 1 until k.length) if (k[x - 1] == '\'') sb.append(k[x])
        return sb.toString()
    }

    /** Yalnız baş harfleri [s] olan anahtarlar (nh → 你好). */
    fun byInitials(s: String, max: Int = 3000): List<Int> {
        var lo = 0
        var hi = sorted
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (initials(b.getInt(initialsAt + 4 * mid)) < s) lo = mid + 1 else hi = mid
        }
        val out = ArrayList<Int>()
        while (lo < sorted && out.size < max) {
            val i = b.getInt(initialsAt + 4 * lo++)
            if (initials(i) != s) break
            out += i
        }
        return out
    }
}

/** Latin harfli pinyin yazımından Çince karşılıklar. */
class Pinyin(private val dict: Readings) {
    private val syllables: Set<String> = HashSet<String>().apply {
        var i = 0
        // Heceler: içinde ' geçmeyen anahtarlar. Aynı heceyle başlayan öbek atlanır.
        while (i < dict.keys) {
            val s = dict.key(i).substringBefore('\'')
            add(s)
            i = dict.lower("$s(").coerceAtLeast(i + 1)
        }
    }

    private class Edge(val to: Int, val key: Int)

    fun options(raw: String): List<Option> {
        val n = raw.length
        if (n == 0) return emptyList()
        val edges = Array(n) { ArrayList<Edge>() }
        fun grow(from: Int, at: Int, key: String, depth: Int) {
            for (len in 1..6) {
                val to = at + len
                if (to > n) break
                val s = raw.substring(at, to)
                if ('\'' in s) break
                if (s !in syllables) continue
                val k = if (key.isEmpty()) s else "$key'$s"
                val end = if (to < n && raw[to] == '\'') to + 1 else to
                val i = dict.exact(k)
                if (i >= 0) edges[from] += Edge(end, i)
                if (depth < 7 && end < n && dict.hasPrefix("$k'")) grow(from, end, k, depth + 1)
            }
        }
        for (i in 0 until n) if (raw[i] != '\'') grow(i, i, "", 1)

        val cost = IntArray(n + 1) { Int.MAX_VALUE / 2 }
        val back = arrayOfNulls<Pair<Int, Int>>(n + 1)
        cost[0] = 0
        for (i in 0 until n) if (cost[i] < Int.MAX_VALUE / 2) for (e in edges[i]) {
            val c = cost[i] + dict.cheapest(e.key)
            if (c < cost[e.to]) { cost[e.to] = c; back[e.to] = i to dict.list(e.key).first }
        }
        fun sentence(end: Int): String {
            val parts = ArrayList<String>()
            var at = end
            while (at > 0) { val (p, w) = back[at] ?: return ""; parts += dict.word(w); at = p }
            return parts.asReversed().joinToString("")
        }

        val out = LinkedHashMap<String, Int>()
        fun add(text: String, used: Int) { if (text.isNotEmpty()) out.putIfAbsent(text, used) }
        if (back[n] != null) add(sentence(n), n)
        edges[0].filter { it.to == n }.flatMap { dict.list(it.key).toList() }.sortedBy { dict.cost(it) }.take(60).forEach { add(dict.word(it), n) }
        // Son hece yarım: "nih" → 你好
        if (back[n] == null) {
            val at = (n - 1 downTo 0).firstOrNull { cost[it] < Int.MAX_VALUE / 2 && (it == 0 || back[it] != null) && syllables.any { s -> s.startsWith(raw.substring(it)) } }
            if (at != null) {
                val tail = raw.substring(at)
                val head = segments(raw.substring(0, at))
                val prefix = (head + tail).joinToString("'")
                complete(prefix).forEach { add(it, n) }
                val end = complete(tail, single = true).firstOrNull()
                if (at > 0 && end != null) add(sentence(at) + end, n)
            }
        }
        val letters = raw.replace("'", "")
        if (letters.length in 2..7 && (back[n] == null || out.size < 6)) {
            dict.byInitials(letters).sortedBy { dict.cheapest(it) }.take(12).forEach { add(dict.word(dict.list(it).first), n) }
        }
        edges[0].filter { it.to < n }.sortedByDescending { it.to }.forEach { e -> dict.list(e.key).take(40).forEach { add(dict.word(it), e.to) } }
        return out.map { Option(it.key, it.value) }
    }

    private fun complete(prefix: String, single: Boolean = false): List<String> {
        val marks = prefix.count { it == '\'' }
        val found = ArrayList<Int>()
        var i = dict.lower(prefix)
        var seen = 0
        while (i < dict.keys && seen++ < 4000) {
            val k = dict.key(i)
            if (!k.startsWith(prefix)) break
            if (k.count { it == '\'' } == marks) found += i
            i++
        }
        return found.sortedBy { dict.cheapest(it) }.take(if (single) 1 else 10).map { dict.word(dict.list(it).first) }
    }

    /** En az heceli bölme; ekranda "ni hao" diye gösterilir. */
    fun segments(raw: String): List<String> {
        val n = raw.length
        val from = IntArray(n + 1) { -1 }
        val count = IntArray(n + 1) { 99 }
        count[0] = 0
        for (i in 0 until n) {
            if (count[i] == 99) continue
            if (raw[i] == '\'') { if (count[i] < count[i + 1]) { count[i + 1] = count[i]; from[i + 1] = i }; continue }
            for (len in 1..6) if (i + len <= n && raw.substring(i, i + len) in syllables && count[i] + 1 < count[i + len]) { count[i + len] = count[i] + 1; from[i + len] = i }
        }
        var end = n
        while (end > 0 && count[end] == 99) end--
        val out = ArrayList<String>()
        if (end < n) out += raw.substring(end)
        while (end > 0) { out += raw.substring(from[end], end); end = from[end] }
        return out.asReversed().filter { it != "'" }
    }
}

/** Romaji → kana → kanji. */
class Japanese(private val dict: Readings) {
    fun options(kana: String): List<Option> {
        val n = kana.length
        if (n == 0) return emptyList()
        val edges = Array(n) { i -> (i + 1..minOf(n, i + 12)).mapNotNull { j -> dict.exact(kana.substring(i, j)).takeIf { it >= 0 }?.let { j to it } } }
        val cost = IntArray(n + 1) { Int.MAX_VALUE / 2 }
        val back = arrayOfNulls<Pair<Int, String>>(n + 1)
        cost[0] = 0
        for (i in 0 until n) {
            for ((j, k) in edges[i]) {
                val c = cost[i] + dict.cheapest(k) + 2600
                if (c < cost[j]) { cost[j] = c; back[j] = i to dict.word(dict.list(k).first) }
            }
            if (cost[i] + 12000 < cost[i + 1]) { cost[i + 1] = cost[i] + 12000; back[i + 1] = i to kana.substring(i, i + 1) }
        }
        val parts = ArrayList<String>()
        var at = n
        while (at > 0) { val (p, w) = back[at]!!; parts += w; at = p }
        val out = LinkedHashMap<String, Int>()
        fun add(t: String, u: Int) { out.putIfAbsent(t, u) }
        add(parts.asReversed().joinToString(""), n)
        edges[0].firstOrNull { it.first == n }?.let { (_, k) -> dict.list(k).take(40).forEach { add(dict.word(it), n) } }
        add(kana, n)
        add(katakana(kana), n)
        if (n >= 2) {
            var i = dict.lower(kana)
            val more = ArrayList<Int>()
            var seen = 0
            while (i < dict.keys && seen++ < 800) { if (!dict.key(i).startsWith(kana)) break; more += i++ }
            more.sortedBy { dict.cheapest(it) }.take(6).forEach { add(dict.word(dict.list(it).first), n) }
        }
        edges[0].filter { it.first < n }.sortedByDescending { it.first }.forEach { (j, k) -> dict.list(k).take(20).forEach { add(dict.word(it), j) } }
        return out.map { Option(it.key, it.value) }
    }

    companion object {
        fun katakana(s: String) = s.map { if (it in 'ぁ'..'ゖ') it + 0x60 else it }.joinToString("")
        private val table = HashMap<String, String>().apply {
            fun row(c: String, k: String) = "aiueo".forEachIndexed { i, v -> put(c + v, k.split(" ")[i]) }
            row("", "あ い う え お"); row("k", "か き く け こ"); row("s", "さ し す せ そ"); row("t", "た ち つ て と"); row("n", "な に ぬ ね の")
            row("h", "は ひ ふ へ ほ"); row("m", "ま み む め も"); row("r", "ら り る れ ろ"); row("g", "が ぎ ぐ げ ご"); row("z", "ざ じ ず ぜ ぞ")
            row("d", "だ ぢ づ で ど"); row("b", "ば び ぶ べ ぼ"); row("p", "ぱ ぴ ぷ ぺ ぽ"); row("f", "ふぁ ふぃ ふ ふぇ ふぉ"); row("v", "ゔぁ ゔぃ ゔ ゔぇ ゔぉ")
            row("x", "ぁ ぃ ぅ ぇ ぉ"); row("l", "ぁ ぃ ぅ ぇ ぉ"); row("w", "わ うぃ う うぇ を"); row("j", "じゃ じ じゅ じぇ じょ")
            row("sh", "しゃ し しゅ しぇ しょ"); row("ch", "ちゃ ち ちゅ ちぇ ちょ"); row("ts", "つぁ つぃ つ つぇ つぉ")
            for ((c, k) in listOf("k" to "き", "s" to "し", "t" to "ち", "n" to "に", "h" to "ひ", "m" to "み", "r" to "り", "g" to "ぎ", "z" to "じ", "j" to "じ", "d" to "ぢ", "b" to "び", "p" to "ぴ"))
                row(c + "y", "${k}ゃ ${k}ぃ ${k}ゅ ${k}ぇ ${k}ょ")
            row("th", "てゃ てぃ てゅ てぇ てょ"); row("dh", "でゃ でぃ でゅ でぇ でょ")
            put("ya", "や"); put("yu", "ゆ"); put("yo", "よ"); put("ye", "いぇ"); put("nn", "ん"); put("n'", "ん")
            put("xtu", "っ"); put("ltu", "っ"); put("xtsu", "っ"); put("xya", "ゃ"); put("xyu", "ゅ"); put("xyo", "ょ"); put("-", "ー")
        }

        /** Sondaki latin harfleri kanaya çevirir: "kyo" → "きょ", "shinb" → "しんb". */
        fun type(text: String): String {
            val at = text.indexOfLast { it > '\u007f' } + 1
            var tail = text.substring(at)
            val done = StringBuilder(text.substring(0, at))
            while (tail.isNotEmpty()) {
                val hit = (minOf(4, tail.length) downTo 1).firstNotNullOfOrNull { l -> table[tail.substring(0, l)]?.let { l to it } }
                when {
                    hit != null && !(hit.first == 1 && tail == "n") -> { done.append(hit.second); tail = tail.substring(hit.first) }
                    tail.length > 1 && tail[0] == tail[1] && tail[0] !in "aiueon" -> { done.append('っ'); tail = tail.substring(1) }
                    tail.length > 1 && tail[0] == 'n' && tail[1] !in "aiueoyn'" -> { done.append('ん'); tail = tail.substring(1) }
                    else -> return done.append(tail).toString()
                }
            }
            return done.toString()
        }

        fun finish(text: String) = if (text.endsWith("n")) text.dropLast(1) + "ん" else text
    }
}

/** Tek tek yazılan Korece harfleri hecelere birleştirir. */
object Hangul {
    private const val L = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
    private const val V = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ"
    private const val T = " ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ"
    private val joined = mapOf(
        "ㅗㅏ" to 'ㅘ', "ㅗㅐ" to 'ㅙ', "ㅗㅣ" to 'ㅚ', "ㅜㅓ" to 'ㅝ', "ㅜㅔ" to 'ㅞ', "ㅜㅣ" to 'ㅟ', "ㅡㅣ" to 'ㅢ',
        "ㄱㅅ" to 'ㄳ', "ㄴㅈ" to 'ㄵ', "ㄴㅎ" to 'ㄶ', "ㄹㄱ" to 'ㄺ', "ㄹㅁ" to 'ㄻ', "ㄹㅂ" to 'ㄼ', "ㄹㅅ" to 'ㄽ', "ㄹㅌ" to 'ㄾ', "ㄹㅍ" to 'ㄿ', "ㄹㅎ" to 'ㅀ', "ㅂㅅ" to 'ㅄ',
    )
    private fun vowel(c: Char) = c in V

    fun compose(jamo: CharSequence): String {
        val out = StringBuilder()
        var i = 0
        while (i < jamo.length) {
            val c = jamo[i]
            if (c !in L || i + 1 >= jamo.length || !vowel(jamo[i + 1])) {
                if (vowel(c) && i + 1 < jamo.length && joined["$c${jamo[i + 1]}"]?.let(::vowel) == true) { out.append(joined["$c${jamo[i + 1]}"]); i += 2 } else { out.append(c); i++ }
                continue
            }
            var v = jamo[i + 1]
            i += 2
            if (i < jamo.length) joined["$v${jamo[i]}"]?.takeIf(::vowel)?.let { v = it; i++ }
            var t = 0
            // Sessiz harf, ardından sesli gelmiyorsa hecenin sonuna eklenir.
            if (i < jamo.length && T.indexOf(jamo[i]) > 0 && !vowel(jamo[i]) && !(i + 1 < jamo.length && vowel(jamo[i + 1]))) {
                t = T.indexOf(jamo[i])
                i++
                if (i < jamo.length && !(i + 1 < jamo.length && vowel(jamo[i + 1]))) {
                    val two = joined["${T[t]}${jamo[i]}"]
                    if (two != null && T.indexOf(two) > 0) { t = T.indexOf(two); i++ }
                }
            }
            out.append((0xAC00 + (L.indexOf(c) * 21 + V.indexOf(v)) * 28 + t).toChar())
        }
        return out.toString()
    }
}

/** Vietnamca Telex: "tieengs" → "tiếng". */
object Telex {
    private const val TONES = "sfrxj"
    private val marks = charArrayOf('\u0301', '\u0300', '\u0309', '\u0303', '\u0323')
    private const val VOWELS = "aăâeêioôơuưy"

    fun add(word: String, key: Char): String {
        val k = key.lowercaseChar()
        val d = Normalizer.normalize(word, Normalizer.Form.NFD)
        var tone = d.firstOrNull { it in marks }
        var w = Normalizer.normalize(d.filter { it !in marks }, Normalizer.Form.NFC)
        val low = w.lowercase()
        val hasVowel = low.any { it in VOWELS }
        fun swap(i: Int, c: Char) { w = w.substring(0, i) + (if (w[i].isUpperCase()) c.uppercaseChar() else c) + w.substring(i + 1) }
        when {
            k in TONES && hasVowel -> {
                val t = marks[TONES.indexOf(k)]
                if (tone == t) { tone = null; w += key } else tone = t
            }
            k == 'z' && tone != null -> tone = null
            k == 'd' && low.startsWith("d") && 'đ' !in low -> swap(0, 'đ')
            k in "aeo" && low.lastIndexOf(k) >= 0 && low.substring(low.lastIndexOf(k) + 1).none { it in VOWELS && it != 'i' && it != 'u' } ->
                swap(low.lastIndexOf(k), when (k) { 'a' -> 'â'; 'e' -> 'ê'; else -> 'ô' })
            k == 'w' && low.any { it in "aou" } -> {
                val uo = low.indexOf("uo")
                if (uo >= 0) { swap(uo, 'ư'); swap(uo + 1, 'ơ') } else {
                    val i = low.indexOfLast { it in "aou" }
                    swap(i, when (low[i]) { 'a' -> 'ă'; 'o' -> 'ơ'; else -> 'ư' })
                }
            }
            k == 'w' -> w += if (key.isUpperCase()) 'Ư' else 'ư'
            else -> w += key
        }
        val t = tone ?: return w
        val i = place(w.lowercase())
        return if (i < 0) w else Normalizer.normalize(w.substring(0, i + 1) + t + w.substring(i + 1), Normalizer.Form.NFC)
    }

    private fun place(w: String): Int {
        val marked = w.indexOfLast { it in "ăâêôơư" }
        if (marked >= 0) return marked
        var from = w.indexOfFirst { it in VOWELS }
        if (from < 0) return -1
        if ((w.startsWith("qu") || w.startsWith("gi")) && from == 1 && w.length > 2 && w[2] in VOWELS) from = 2
        var to = from
        while (to + 1 < w.length && w[to + 1] in VOWELS) to++
        val len = to - from + 1
        return when {
            len == 1 -> from
            to < w.length - 1 -> to
            len == 2 -> from
            else -> from + 1
        }
    }
}
