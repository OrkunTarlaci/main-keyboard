package io.github.orkuntarlaci.klavye

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/** Harflerin tuş takımındaki yeri; birim bir tuş genişliği. Düzeltme ve kaydırarak yazma bunu kullanır. */
class KeyMap(private val at: Map<Char, FloatArray>) {
    operator fun get(c: Char): FloatArray? = at[c] ?: at[plain(c)]

    /** [typed] yerine [wanted] yazılmak istenmiş olmasının bedeli; [touch] parmağın gerçek yeri. */
    fun cost(typed: Char, wanted: Char, touch: FloatArray?): Float {
        if (typed == wanted) return 0f
        if (plain(typed) == plain(wanted)) return .2f
        val b = this[wanted] ?: return FAR
        val a = touch ?: this[typed] ?: return FAR
        val d = hypot(a[0] - b[0], a[1] - b[1])
        return if (d > 1.7f) FAR else .25f + .5f * d
    }

    companion object {
        const val FAR = 1.25f
        private const val FROM = "çğıiöşüâîûáàãäåāăąéèêëēėęěíìïīįóòôõőōøúùūůűųýÿñńňćčďđřŕśšșťțžźżłľļķņģёѓќўїґ"
        private const val TO = "cgiiosuaiuaaaaaaaaeeeeeeeeiiiiiooooooouuuuuuyynnnccddrrsssttzzzlllkngеггуіг"

        fun plain(c: Char): Char {
            if (c < '\u0080') return c
            val i = FROM.indexOf(c)
            return if (i < 0) c else TO[i]
        }
    }
}

class Match(val word: String, val score: Float, val cost: Float, val proper: Boolean, val complete: Boolean)

/** `araclar/sozluk.py` ile üretilen harf ağacı. */
class Dict(source: ByteBuffer) {
    private val size: Int
    private val chars: CharArray
    private val first: IntArray
    private val freq: ByteArray
    private val best: ByteArray
    private val pairFrom: java.nio.IntBuffer
    private val pairStart: java.nio.IntBuffer
    private val pairTo: java.nio.IntBuffer
    private val pairs: Int
    private val parentCache = HashMap<Int, String>()

    init {
        val b = source.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        require(b.getInt(0) == 0x31444B4D) { "Sözlük biçimi tanınmadı" }
        size = b.getInt(4)
        pairs = b.getInt(8)
        val next = b.getInt(12)
        var at = 16
        fun part(bytes: Int): ByteBuffer {
            b.limit(at + bytes).position(at)
            at += bytes
            return b.slice().order(ByteOrder.LITTLE_ENDIAN).also { b.limit(b.capacity()) }
        }
        chars = CharArray(size).also { part(size * 2).asCharBuffer().get(it) }
        first = IntArray(size + 1).also { part((size + 1) * 4).asIntBuffer().get(it) }
        freq = ByteArray(size).also { part(size).get(it) }
        pairFrom = part(pairs * 4).asIntBuffer()
        pairStart = part((pairs + 1) * 4).asIntBuffer()
        pairTo = part(next * 4).asIntBuffer()
        // Her düğümün altındaki en sık kelime: tamamlama ve budama bununla hızlanır.
        best = ByteArray(size)
        for (i in size - 1 downTo 0) {
            var m = freq[i].toInt() and 127
            for (c in first[i] until first[i + 1]) m = max(m, best[c].toInt())
            best[i] = m.toByte()
        }
    }

    private fun child(node: Int, c: Char): Int {
        var lo = first[node]
        var hi = first[node + 1] - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (chars[mid] == c) return mid
            if (chars[mid] < c) lo = mid + 1 else hi = mid - 1
        }
        return -1
    }

    private fun find(word: String): Int {
        var n = 0
        for (c in word) {
            n = child(n, c)
            if (n < 0) return -1
        }
        return n
    }

    fun node(word: String): Int = find(word)

    /** Bütün kelimeler; ağaç bir kez gezilir. */
    fun each(block: (String, Int) -> Unit) {
        val sb = StringBuilder()
        fun go(n: Int) {
            val f = freq[n].toInt()
            if (f != 0) block(sb.toString(), f)
            for (c in first[n] until first[n + 1]) { sb.append(chars[c]); go(c); sb.setLength(sb.length - 1) }
        }
        go(0)
    }

    /** 0: sözlükte yok, 1..127: sıklık. */
    fun frequency(word: String): Int = find(word).let { if (it < 0) 0 else freq[it].toInt() and 127 }
    fun proper(word: String): Boolean = find(word).let { it >= 0 && freq[it] < 0 }

    private fun text(node: Int): String = parentCache.getOrPut(node) {
        val sb = StringBuilder()
        var n = node
        while (n > 0) {
            sb.append(chars[n])
            // Düğümler genişlik öncelikli sırada: ebeveyn, first dizisinde ikili aramayla bulunur.
            var lo = 0
            var hi = n
            while (lo < hi) {
                val mid = (lo + hi + 1) ushr 1
                if (first[mid] <= n) lo = mid else hi = mid - 1
            }
            n = lo
        }
        if (parentCache.size > 4000) parentCache.clear()
        sb.reverse().toString()
    }

    /** En sık [n] kelime. */
    fun top(n: Int): List<String> = (0 until size).filter { freq[it].toInt() != 0 }.sortedByDescending { freq[it].toInt() and 127 }.take(n).map(::text)

    /** Bu kelimeden sonra en çok gelen kelimeler, sırayla. */
    fun next(word: String): List<String> {
        val node = find(word)
        if (node < 0) return emptyList()
        var lo = 0
        var hi = pairs - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val v = pairFrom.get(mid)
            if (v == node) return (pairStart.get(mid) until pairStart.get(mid + 1)).map { text(pairTo.get(it)) }
            if (v < node) lo = mid + 1 else hi = mid - 1
        }
        return emptyList()
    }

    /** Yazılana benzeyen ve onunla başlayan kelimeler, en olasıdan başlayarak. */
    fun search(typed: String, keys: KeyMap, touches: List<FloatArray?>?, count: Int = 8, suffixes: Suffixes? = null, boost: (String) -> Float = { 0f }): List<Match> {
        val n = typed.length
        if (n == 0 || n > 30) return emptyList()
        val limit = when {
            n == 1 -> .3f
            n == 2 -> .75f
            n == 3 -> 1f
            n <= 5 -> 1.35f
            n <= 9 -> 2f
            else -> 2.3f
        }
        val found = HashMap<String, Match>()
        val scores = PriorityQueue<Float>()
        val sb = StringBuilder()
        fun floor() = if (scores.size < count + 4) -100f else scores.peek()!!
        fun offer(node: Int, cost: Float, extra: Int) {
            val f = freq[node].toInt()
            if (f == 0) return
            val word = sb.toString()
            val score = (f and 127) * UNIT - cost * WEIGHT - extra * .12f + boost(word)
            val old = found[word]
            if (old != null && old.score >= score) return
            found[word] = Match(word, score, cost, f < 0, extra > 0)
            scores.add(score)
            if (scores.size > count + 4) scores.poll()
        }

        fun complete(root: Int, cost: Float, max: Int) {
            // En sık dallardan başlayan arama: birkaç adımda en iyi tamamlamalar bulunur.
            class Open(val node: Int, val text: String, val rank: Int, val word: Boolean)
            val queue = PriorityQueue<Open>(16) { a, b -> b.rank - a.rank }
            fun expand(node: Int, text: String) {
                for (c in first[node] until first[node + 1]) queue.add(Open(c, text + chars[c], best[c].toInt(), false))
            }
            expand(root, "")
            var left = max
            var steps = 0
            val base = sb.length
            while (left > 0 && queue.isNotEmpty() && steps++ < 400) {
                val o = queue.poll()!!
                if (o.rank * UNIT - cost * WEIGHT < floor()) break
                if (o.word) {
                    sb.append(o.text)
                    offer(o.node, cost, o.text.length)
                    sb.setLength(base)
                    left--
                    continue
                }
                val f = freq[o.node].toInt() and 127
                if (f > 0) queue.add(Open(o.node, o.text, f, true))
                expand(o.node, o.text)
            }
        }

        // Yanlışlıkla basılan harf çoğunlukla komşu tuştur; uzaktaki bir harfin fazladan basılması daha seyrektir.
        val drop = FloatArray(n) { i ->
            fun near(j: Int) = j in 0 until n && keys.cost(typed[i], typed[j], null) < KeyMap.FAR
            if (i > 0 && typed[i] == typed[i - 1]) .5f else if (near(i - 1) || near(i + 1)) 1f else 1.15f
        }

        /** Gövdeden sonrasını ek kurallarıyla sürdürür. [hold]: yer değiştirmiş iki harften beklenen ikincisi. */
        fun inflect(root: Int, flags: Int, from: Int, spent: Float) {
            val s = suffixes!!
            val stem = sb.toString()
            val base = RARE + best[root] * UNIT * .15f
            fun put(cost: Float, count: Int, extra: Int) {
                val word = sb.toString()
                val score = base - count * .12f - cost * WEIGHT - extra * .12f + boost(word)
                val old = found[word]
                if (old != null && old.score >= score) return
                found[word] = Match(word, score, cost, false, extra > 0)
                scores.add(score)
                if (scores.size > count + 4) scores.poll()
            }
            fun state(at: Int, vowel: Char, last: Char, i: Int, cost: Float, hold: Char?, depth: Int, start: Int) {
                if (base - depth * .12f - cost * WEIGHT + 2f < floor()) return
                if (depth > 0 && hold == null && Suffixes.complete(at)) {
                    if (i == n) put(cost, depth, 0) else if (i == n - 1 && cost + drop[i] <= limit) put(cost + drop[i], depth, 0)
                }
                if (depth > 6) return
                for (arc in Suffixes.arcs(at)) {
                    if (at == Suffixes.S_VERB && !Suffixes.aorist(arc.shape, sb.toString())) continue
                    val text = s.shape(arc, vowel, last) ?: continue
                    if (depth == 0) {
                        val open = text[0] in Suffixes.VOWELS
                        if (start and 1 != 0 && open || start and 2 != 0 && !open) continue
                    }
                    var v = vowel
                    for (c in text) if (c in Suffixes.VOWELS) v = c
                    fun letters(k: Int, i: Int, cost: Float, hold: Char?) {
                        if (k == text.length) return state(arc.to, v, text.last(), i, cost, hold, depth + 1, 0)
                        val ch = text[k]
                        if (hold != null) {
                            if (ch == hold) { sb.append(ch); letters(k + 1, i, cost, null); sb.setLength(sb.length - 1) }
                            return
                        }
                        if (i == n) {
                            // Yazılan ekin ortasında bitti: ekin kalanı tamamlama sayılır.
                            if (k > 0 && cost <= 1f && Suffixes.complete(arc.to)) { val m = sb.length; sb.append(text, k, text.length); put(cost, depth + 1, text.length - k); sb.setLength(m) }
                            if (cost + .95f > limit) return
                        } else if (cost + drop[i] <= limit) letters(k, i + 1, cost + drop[i], null)
                        sb.append(ch)
                        if (i < n) {
                            val c = cost + keys.cost(typed[i], ch, touches?.getOrNull(i))
                            if (c <= limit) letters(k + 1, i + 1, c, null)
                            if (i + 1 < n && ch == typed[i + 1] && ch != typed[i] && cost + .7f <= limit) letters(k + 1, i + 2, cost + .7f, typed[i])
                        }
                        val m = cost + if (sb.length > 1 && sb[sb.length - 2] == ch) .5f else .95f
                        if (m <= limit) letters(k + 1, i, m, null)
                        sb.setLength(sb.length - 1)
                    }
                    letters(0, i, cost, hold)
                }
            }
            val vowel = stem.lastOrNull { it in Suffixes.VOWELS } ?: return
            if (flags and Suffixes.VERB != 0) state(Suffixes.S_VERB, vowel, stem.last(), from, spent, null, 0, (if (flags and Suffixes.HARD != 0) 1 else 0) or if (flags and Suffixes.SOFT != 0) 2 else 0)
            if (flags and Suffixes.YOR != 0) state(Suffixes.S_YOR, vowel, stem.last(), from, spent, null, 0, 0)
            if (flags and Suffixes.NOUN != 0) state(Suffixes.S_NOUN, vowel, stem.last(), from, spent, null, 0, (if (flags and Suffixes.HARD2 != 0) 1 else 0) or if (flags and Suffixes.SOFT2 != 0) 2 else 0)
        }

        fun walk(node: Int, i: Int, cost: Float) {
            if (suffixes != null && n > 4 && i < n) suffixes.stems[node]?.let { inflect(node, it, i, cost) }
            if (best[node] * UNIT - cost * WEIGHT + 2f < floor()) return
            if (i == n) {
                offer(node, cost, 0)
                complete(node, cost, if (cost == 0f) count else 2)
            } else {
                // Fazladan basılmış harf
                val skip = cost + drop[i]
                if (n > 2 && skip <= limit) walk(node, i + 1, skip)
            }
            for (c in first[node] until first[node + 1]) {
                val ch = chars[c]
                if (i < n) {
                    val s = cost + keys.cost(typed[i], ch, touches?.getOrNull(i)) + if (i == 0 && typed[0] != ch && KeyMap.plain(typed[0]) != KeyMap.plain(ch)) .25f else 0f
                    if (s <= limit) {
                        sb.append(ch)
                        walk(c, i + 1, s)
                        sb.setLength(sb.length - 1)
                    }
                    // Unutulmuş harf
                    val m = cost + if (ch == '\'' || ch == '-') .15f else if (sb.isNotEmpty() && sb.last() == ch) .5f else .95f
                    if (m <= limit && i > 0) {
                        sb.append(ch)
                        walk(c, i, m)
                        sb.setLength(sb.length - 1)
                    }
                    // Yer değiştirmiş iki harf
                    if (i + 1 < n && ch == typed[i + 1] && ch != typed[i] && cost + .7f <= limit) {
                        val g = child(c, typed[i])
                        if (g >= 0) {
                            sb.append(ch).append(typed[i])
                            walk(g, i + 2, cost + .7f)
                            sb.setLength(sb.length - 2)
                        }
                    }
                }
            }
        }
        walk(0, 0, 0f)
        return found.values.sortedByDescending { it.score }.take(count)
    }

    /** Parmağın çizdiği yola en uygun kelimeler. [path] eşit aralıklı noktalar, birim tuş genişliği. */
    fun glide(path: List<FloatArray>, keys: KeyMap, count: Int = 6, boost: (String) -> Float = { 0f }): List<Match> {
        val m = path.size
        if (m < 3) return emptyList()
        val decoder = GlideCost(path, keys)
        val found = ArrayList<Match>()
        val scores = PriorityQueue<Float>()
        val sb = StringBuilder()
        fun walk(node: Int, state: FloatArray, last: FloatArray?) {
            for (c in first[node] until first[node + 1]) {
                val ch = chars[c]
                val key = keys[ch]
                val next: FloatArray
                if (key == null) {
                    if (ch != '\'' && ch != '-') continue
                    next = state
                } else {
                    next = decoder.step(state, last, key, sb.isEmpty())
                    val low = next.min()
                    if (low > 4.2f) continue
                    if (scores.size >= count && best[c] * UNIT - low * GLIDE + 2.5f < scores.peek()!!) continue
                }
                sb.append(ch)
                val f = freq[c].toInt()
                if (f != 0) {
                    val word = sb.toString()
                    val cost = decoder.finish(next)
                    val score = (f and 127) * UNIT - cost * GLIDE + boost(word)
                    found += Match(word, score, cost, f < 0, false)
                    scores.add(score)
                    if (scores.size > count) scores.poll()
                }
                walk(c, next, key ?: last)
                sb.setLength(sb.length - 1)
            }
        }
        walk(0, FloatArray(m), null)
        return found.sortedByDescending { it.score }.take(count)
    }

    companion object {
        const val UNIT = .11f
        const val WEIGHT = 4.4f
        /** Sözlüğe girmemiş ekli kelimenin puanı: listedeki seyrek kelimeler kadar. */
        const val RARE = .2f
        const val GLIDE = 2.6f
        fun userScore(count: Int) = 5.2f + min(3f, ln(count.toFloat()) * .7f)
    }
}

/** Yolun kelimeyle örtüşme bedeli: durum[j], son harfin yolun j. noktasına düştüğü en ucuz eşleşme. */
class GlideCost(private val path: List<FloatArray>, private val keys: KeyMap) {
    private val m = path.size
    private val gap = hypot(path[1][0] - path[0][0], path[1][1] - path[0][1]).coerceAtLeast(.05f)

    fun step(state: FloatArray, last: FloatArray?, key: FloatArray, start: Boolean): FloatArray {
        val out = FloatArray(m) { INF }
        if (start) {
            for (j in 0 until min(m, 4)) out[j] = near(j, key) * 2f + j * gap * .6f
            return out
        }
        val straight = if (last == null) 0f else hypot(key[0] - last[0], key[1] - last[1])
        for (j in 0 until m) {
            val d = near(j, key)
            if (d > 2.6f) continue
            var low = INF
            for (k in 0..j) {
                if (state[k] >= low) continue
                val arc = (j - k) * gap
                // Yol iki harf arasındaki düz çizgiden ne kadar uzunsa o kadar olası değil.
                val v = state[k] + if (arc >= straight) max(0f, arc - straight - .2f) * .9f else max(0f, straight - arc - SLACK) * .8f
                if (v < low) low = v
            }
            out[j] = low + d
        }
        return out
    }

    fun finish(state: FloatArray): Float {
        var low = INF
        for (j in max(0, m - 5) until m) low = min(low, state[j] + (m - 1 - j) * gap * .8f)
        return low
    }

    private fun near(j: Int, key: FloatArray): Float {
        val d = hypot(path[j][0] - key[0], path[j][1] - key[1])
        return if (d < .35f) 0f else (d - .35f) * (d - .35f) * 1.6f + (d - .35f) * .5f
    }

    fun of(word: String): Float {
        var s = FloatArray(m)
        var last: FloatArray? = null
        for (c in word) {
            val k = keys[c] ?: continue
            s = step(s, last, k, last == null)
            last = k
        }
        return if (last == null) INF else finish(s)
    }

    companion object {
        const val INF = 1000f
        /** Köşeyi kesen parmağın yolu iki harfin arasından bu kadar kısa olabilir. */
        const val SLACK = .9f

        /** Ham dokunuş noktalarını eşit aralıklı en çok 40 noktaya indirir. */
        fun resample(points: List<FloatArray>): List<FloatArray> {
            var total = 0f
            for (i in 1 until points.size) total += hypot(points[i][0] - points[i - 1][0], points[i][1] - points[i - 1][1])
            val n = (total / .3f).toInt().coerceIn(3, 64)
            val step = total / (n - 1)
            if (step <= 0f) return List(3) { points.first() }
            val out = ArrayList<FloatArray>(n).apply { add(points.first()) }
            var need = step
            for (i in 1 until points.size) {
                var a = points[i - 1]
                val b = points[i]
                var d = hypot(b[0] - a[0], b[1] - a[1])
                while (d >= need && out.size < n) {
                    val t = need / d
                    a = floatArrayOf(a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t)
                    out += a
                    d = hypot(b[0] - a[0], b[1] - a[1])
                    need = step
                }
                need -= d
            }
            while (out.size < n) out += points.last()
            return out
        }
    }
}

/** Yazılanın, [word] kelimesinin başına uyma bedeli (kullanıcının kendi kelimeleri için). */
fun prefixCost(typed: String, word: String, keys: KeyMap): Float {
    val n = typed.length
    val w = min(word.length, n + 2)
    if (w < n - 1) return 9f
    var row = FloatArray(w + 1) { it * .95f }
    for (i in 1..n) {
        val next = FloatArray(w + 1)
        next[0] = i.toFloat()
        for (j in 1..w) next[j] = min(row[j - 1] + keys.cost(typed[i - 1], word[j - 1], null), min(row[j] + 1f, next[j - 1] + .95f))
        row = next
    }
    // Kelimenin kalanı tamamlama sayılır.
    var low = 9f
    for (j in max(0, n - 1)..w) low = min(low, row[j])
    return low
}

internal fun close(a: Float, b: Float) = abs(a - b) < 1e-4f
