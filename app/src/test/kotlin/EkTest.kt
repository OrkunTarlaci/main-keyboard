package io.github.orkuntarlaci.klavye

import java.io.File
import java.nio.ByteBuffer
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.json.Json

/** Sözlüğe sığmayan ekli kelimeler: yanlış yazılınca düzelir, doğru yazılınca dokunulmaz. */
class EkTest {
    private val dict = Dict(ByteBuffer.wrap(File("src/main/assets/dict/tr.bin").readBytes()))
    private val lang = Json { ignoreUnknownKeys = true }.decodeFromString<Map<String, LangData>>(File("src/main/assets/duzen.json").readText()).getValue("tr").let { Lang("tr", it) }
    private val keys = run {
        val rows = lang.data.rows; val columns = rows.maxOf { it.size }; val at = HashMap<Char, FloatArray>()
        rows.forEachIndexed { r, row -> row.forEachIndexed { i, c -> at[c[0]] = floatArrayOf((columns - row.size) / 2f + i + .5f, (r + .5f) * 1.2f) } }
        KeyMap(at)
    }
    private val tr = Engine("tr", dict, UserWords(null), Brain.SEEDS_TR)
    private fun hints(w: String, e: Engine = tr) = e.suggest(w, null, lang, keys, null)

    private val right = ("olmayacaklarmış olacaklarmış gelmeyeceklermiş yapamayacaklarmış göndermeyecekmişsin görünmüyormuş düzeltmiyor kolaylaştırması zorlaştırıyor söyleyemedin bilgisayarlarımızda " +
        "gidemeyeceğim yapmayacağım kaldıramıyorum arkadaşlarımızdan konuşuyorlardı anlatamıyorsun bekliyormuş çalışmayacağız istemiyormuşsun getirmeyecektim okuyamıyordum başlıyormuş unutmuşsundur " +
        "göremeyeceksiniz alabilecek verebilirsiniz bulamazsınız kullanıyorlarmış telefonlarımızdan mesajlarınızı fotoğraflarını evlerimizde arabalarından işlerimizi yazıyormuşum öğrenemedik " +
        "sevmeyenler gidiyorlarmış ediyormuş hissetmiyordum izleyemeyeceğiz dinliyormuşsun açılmıyormuş kapanmayacakmış yükleyemiyorum silmediğini gönderdiklerini geldiğimizde aradığımda bitirmeden " +
        "uyuyamıyorum kaybetmişsin kazanamayacaklar değiştirmeyecekler çıkarmıyor yetişemeyeceğim hatırlamıyormuş inanmayacaksın tanışmıştık").split(' ')

    @Test fun bildirilenKelime() {
        val h = hints("olaxacaklarmış")
        println("olaxacaklarmış -> ${h.fix} ${h.words}")
        assertEquals("olmayacaklarmış", h.fix)
    }

    @Test fun ekliDogruyaDokunulmaz() {
        val bad = right.mapNotNull { w -> hints(w).fix?.let { "$w->$it" } }
        println("doğruyu bozan: $bad"); println("kuralla tanınmayan: " + right.filter { w -> dict.frequency(w) == 0 && hints(w).words.none { false } && dict.search(w, keys, null, 8, Suffixes(dict)).none { it.word == w && it.cost == 0f } })
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun yabanciVeYeniKelimeler() {
        val list = "launcher github herbokolog youtube spotify whatsapp instagram bluetooth playstation claude gemini android samsung xiaomi bitwarden discord telegram netflix screenshot dashboard backend frontend deploy kotlin tarlacı orkun bekircan reelsler storyde linkedin temu trendyol getir yemeksepeti sahibinden hepsiburada papara enpara".split(' ')
        val bad = list.mapNotNull { w -> hints(w).fix?.let { "$w->$it" } }
        println("yabancıyı bozan ${bad.size}/${list.size}: $bad")
    }

    private fun spoil(w: String, r: Random, letters: List<Char>): String {
        val i = 1 + r.nextInt(w.length - 1)
        return when (r.nextInt(10)) {
            in 0..4 -> { val near = letters.filter { it != w[i] && KeyMap.plain(it) != KeyMap.plain(w[i]) && keys.cost(w[i], it, null) < 1f }; if (near.isEmpty()) w.removeRange(i, i + 1) else w.replaceRange(i, i + 1, near[r.nextInt(near.size)].toString()) }
            in 5..6 -> w.removeRange(i, i + 1)
            7 -> w.substring(0, i) + letters[r.nextInt(letters.size)] + w.substring(i)
            8 -> if (i + 1 < w.length) w.substring(0, i) + w[i + 1] + w[i] + w.substring(i + 2) else w.dropLast(1)
            else -> w.map(KeyMap::plain).joinToString("")
        }
    }

    @Test fun rastgeleYanlislar() {
        val letters = lang.data.rows.flatten().map { it[0] }.filter { it.isLetter() }
        for (errors in 1..2) {
            val r = Random(11); var fixed = 0; var shown = 0; var wrong = 0; var all = 0; var time = 0L; var slow = 0L
            val miss = ArrayList<String>()
            for (w in right) repeat(4) {
                var t = w; repeat(errors) { t = spoil(t, r, letters) }
                if (t == w) return@repeat
                val a = System.nanoTime(); val h = hints(t); val d = System.nanoTime() - a; time += d; slow = maxOf(slow, d)
                all++
                if (h.fix == w) fixed++ else if (h.fix != null) wrong++
                if (w in h.words) shown++ else miss += "$t($w)->${h.fix}"
            }
            println("$errors yanlış: düzeltilen $fixed/$all, üstte görünen $shown/$all, başka kelimeye giden $wrong, ort ${time / all / 1000} µs, en yavaş ${slow / 1000} µs")
            println("  " + miss.shuffled(Random(1)).take(25))
        }
    }

    @Test fun yanlisOgrenilmez() {
        val e = Engine("tr", dict, UserWords(null), Brain.SEEDS_TR)
        repeat(3) { e.user.learn(null, "gidemeyecegim") }
        assertEquals("gidemeyeceğim", hints("gidemeyecegim", e).fix)
        e.user.learn(null, "gidemeyecegim", Engine.SURE)
        assertEquals("geri alınan düzeltme bir daha yapılmaz", null, hints("gidemeyecegim", e).fix)
    }

    @Test fun yukleme() { repeat(3) { val a = System.nanoTime(); val s = Suffixes(dict); println("ek kuralları ${(System.nanoTime() - a) / 1_000_000} ms, gövde ${s.stems.size}") } }

    @Test fun gonderilenSes() {
        assertTrue(Typing.emptied("", ""))
        assertFalse(Typing.emptied("k", ""))
        assertFalse("yanıt vermeyen alan boş sayılmaz", Typing.emptied(null, null))
    }
}
