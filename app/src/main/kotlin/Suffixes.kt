package io.github.orkuntarlaci.klavye

/**
 * Türkçe ek kuralları. Sözlük "ol-ma-yacak-lar-mış" gibi yığılan ekleri tutamaz; gövde sözlükten,
 * devamı buradan gelir. Büyük harfler ses uyumuna göre değişir: A a/e, I ı/i/u/ü, D d/t;
 * Y, S, N yalnız ünlüden sonra, J (ı/i/u/ü) yalnız ünsüzden sonra gelir.
 */
class Suffixes(dict: Dict) {
    /** Düğüm → bu harflerle biten gövdeye hangi ekler gelebilir. */
    val stems = HashMap<Int, Int>()

    init {
        fun add(stem: String, flag: Int) { val n = dict.node(stem); if (n > 0) stems[n] = (stems[n] ?: 0) or flag }
        dict.each { word, f ->
            if (word.length > 4 && (word.endsWith("mak") || word.endsWith("mek"))) {
                val s = word.dropLast(3)
                if (s.none { it in VOWELS } || back(s.last { it in VOWELS }) != (word[word.length - 2] == 'a')) return@each
                val last = s.last()
                if (last in VOWELS) {
                    add(s, VERB)
                    if (s.count { it in VOWELS } > 1) add(s.dropLast(1), YOR)
                } else if (last == 't' && dict.frequency(s.dropLast(1) + "d" + high(s.last { it in VOWELS }) + "yor") > 0) {
                    add(s, VERB or HARD); add(s.dropLast(1) + "d", VERB or SOFT)
                } else add(s, VERB)
            }
            // Ad sayılması için çoğulu ve bir hâli de kullanılıyor olmalı.
            if (f in 1..127 && word.length > 1) {
                val v = word.lastOrNull { it in VOWELS } ?: return@each
                val a = if (back(v)) 'a' else 'e'
                if (dict.frequency(word + "l" + a + "r") == 0) return@each
                val d = if (word.last() in HARSH) 't' else 'd'
                if (dict.frequency("$word$d$a") == 0 && dict.frequency("$word$d${a}n") == 0) return@each
                val soft = when (word.last()) { 'p' -> 'b'; 'ç' -> 'c'; 't' -> 'd'; 'k' -> 'ğ'; else -> null }?.let { word.dropLast(1) + it }
                if (soft != null && dict.frequency(soft + high(v)) > dict.frequency(word + high(v))) { add(word, NOUN or HARD2); add(soft, NOUN or SOFT2) } else add(word, NOUN)
            }
        }
    }

    class Arc(val shape: String, val to: Int)

    private val cache = HashMap<Long, String>()

    /** Ekin bu sesten sonraki yazılışı; gelemiyorsa null. */
    @Synchronized fun shape(arc: Arc, vowel: Char, last: Char): String? {
        val key = (System.identityHashCode(arc).toLong() shl 32) or (vowel.code.toLong() shl 16) or last.code.toLong()
        return cache.getOrPut(key) { build(arc.shape, vowel, last) }.ifEmpty { null }
    }

    private fun build(shape: String, vowel: Char, last: Char): String {
        var v = vowel
        var p = last
        val out = StringBuilder()
        for (c in shape) {
            val open = p in VOWELS
            val r = when (c) {
                'A' -> if (back(v)) 'a' else 'e'
                'I' -> if (open) return "" else high(v)
                'J' -> if (open) continue else high(v)
                'D' -> if (p in HARSH) 't' else 'd'
                'Y' -> if (open) 'y' else continue
                'S' -> if (open) 's' else continue
                'N' -> if (open) 'n' else continue
                else -> c
            }
            if (r in VOWELS) v = r
            out.append(r); p = r
        }
        return out.toString()
    }

    companion object {
        const val VERB = 1; const val NOUN = 2
        /** Yalnız ünsüzle / yalnız ünlüyle başlayan ek alır: git-ti, gid-iyor; kitap-lar, kitab-ı. */
        const val HARD = 4; const val SOFT = 8; const val HARD2 = 16; const val SOFT2 = 32
        /** Ünlüsü düşmüş gövde: başl-ıyor */
        const val YOR = 64

        const val VOWELS = "aeıioöuüâîû"
        private const val HARSH = "fstkçşhp"
        fun back(v: Char) = v in "aıouâû"
        fun high(v: Char) = when (v) { 'a', 'ı', 'â' -> 'ı'; 'e', 'i', 'î' -> 'i'; 'o', 'u', 'û' -> 'u'; else -> 'ü' }

        const val S_VERB = 0; const val S_YOR = 1; const val S_NOUN = 2
        private const val NEG = 3; private const val TENSE = 4; private const val FUT = 5; private const val FUTS = 6; private const val PAST = 7
        private const val PLUR = 8; private const val MIS = 9; private const val AOR = 10; private const val INF = 11; private const val NPL = 12
        private const val POSS = 13; private const val POSS3 = 14; private const val LOC = 15; private const val END = 16; private const val DIG = 17

        private fun arcs(vararg to: Pair<Int, String>) = to.flatMap { (s, all) -> all.split(' ').map { Arc(it, s) } }.toTypedArray()
        private val AFTER_VERB = arrayOf(
            FUT to "YAcAk", FUTS to "YAcAğ", PAST to "DI sA", TENSE to "mIş mAlI", END to "YAyIm YAlIm sIn sInlAr YIn YInIz YIp YIncA YArAk DIkçA DIktAn YAlI mAdAn",
            INF to "mAk", S_NOUN to "mA YAn YIş", DIG to "DIğ", POSS3 to "DIklArI", S_VERB to "YAbil",
        )
        private val PERSON = arrayOf(END to "YIm sIn YIz sInIz DIr ken", PLUR to "lAr", PAST to "YDI YsA", MIS to "YmIş")
        private val CASE = arrayOf(END to "YI YA YlA", LOC to "DA DAn NIn", PAST to "YDI YsA", MIS to "YmIş")
        private val STATES: Array<Array<Arc>> = arrayOf(
            arcs(*AFTER_VERB, NEG to "mA YAmA", TENSE to "mIyor YAmIyor Iyor", TENSE to "Ir Ar r"),
            arcs(TENSE to "Iyor"),
            arcs(*CASE, END to "YIm YIz DIr sIn", NPL to "lAr", POSS to "Jm Jn JmIz JnIz", POSS3 to "SI lArI"),
            arcs(*AFTER_VERB, AOR to "z", END to "m YIz"),
            arcs(*PERSON),
            arcs(END to "sIn sInIz DIr ken", PLUR to "lAr", POSS3 to "lArI", PAST to "DI sA", MIS to "mIş"),
            arcs(END to "Iz", POSS to "Im In ImIz InIz", POSS3 to "I"),
            arcs(END to "m n k nIz lAr"),
            arcs(END to "DI mIş sA DIr ken"),
            arcs(END to "Im sIn Iz sInIz lAr"),
            arcs(END to "sIn sInIz ken", PLUR to "lAr", PAST to "DI sA", MIS to "mIş"),
            arcs(END to "tA tAn lA"),
            arcs(*CASE, END to "DIr", POSS to "Im In ImIz InIz", POSS3 to "I"),
            arcs(*CASE, END to "DIr"),
            arcs(END to "nI nA YlA DIr", LOC to "ndA ndAn nIn", PAST to "YDI YsA", MIS to "YmIş"),
            arcs(END to "YIm YIz sIn DIr lAr", POSS3 to "ki", PAST to "YDI YsA", MIS to "YmIş"),
            arrayOf(),
            arcs(POSS to "Im In ImIz InIz", POSS3 to "I"),
        )
        /** Tek başına bitemeyen durumlar: "gelmeyeceğ", "geldiğ". */
        fun complete(state: Int) = state != FUTS && state != DIG
        fun arcs(state: Int): Array<Arc> = STATES[state]
        /** Geniş zaman: tek heceliler -ar (yapar), bu kısa liste ve çok heceliler -ır (alır, çalışır). */
        private val RISING = setOf("al", "bil", "bul", "dur", "gel", "gör", "kal", "ol", "öl", "san", "var", "ver", "vur")
        fun aorist(shape: String, stem: String): Boolean = when (shape) {
            "r" -> stem.last() in VOWELS
            "Ir" -> stem.count { it in VOWELS } > 1 || stem in RISING
            "Ar" -> stem.count { it in VOWELS } == 1 && stem !in RISING && stem.last() !in VOWELS
            else -> true
        }
    }
}
