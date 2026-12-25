package io.github.orkuntarlaci.klavye

import java.io.File
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.json.Json

class EngineTest {
    private fun asset(n: String) = ByteBuffer.wrap(File("src/main/assets/$n").readBytes())
    private val langs = Json { ignoreUnknownKeys = true }.decodeFromString<Map<String, LangData>>(File("src/main/assets/duzen.json").readText()).mapValues { Lang(it.key, it.value) }

    /** Gerçek düzendeki tuş ortaları. */
    private fun keys(code: String): KeyMap {
        val rows = langs.getValue(code).data.rows
        val columns = rows.maxOf { it.size }
        val at = HashMap<Char, FloatArray>()
        rows.forEachIndexed { r, row -> row.forEachIndexed { i, c -> at[c[0]] = floatArrayOf((columns - row.size) / 2f + i + .5f, (r + .5f) * 1.2f) } }
        return KeyMap(at)
    }
    private val tr by lazy { Engine("tr", Dict(asset("dict/tr.bin")), UserWords(null), Brain.SEEDS_TR) }
    private val trKeys = keys("tr")
    private fun hints(t: String, before: String? = null, e: Engine = tr) = e.suggest(t, before, langs.getValue(e.code), if (e.code == "tr") trKeys else keys(e.code), null)

    @Test fun duzeltme() {
        for ((typed, want) in listOf("merhava" to "merhaba", "gidiyoeum" to "gidiyorum", "cok" to "çok", "degil" to "değil", "tesekkurler" to "teşekkürler", "nasilsin" to "nasılsın", "yarim" to null, "güzwl" to "güzel", "arkdaş" to "arkadaş", "bilgisyar" to "bilgisayar", "Istanbul" to "İstanbul", "ankara" to "Ankara")) {
            val h = hints(typed)
            println("$typed -> ${h.fix}  ${h.words}")
            if (want != null) assertEquals(typed, want, h.fix)
        }
    }

    @Test fun dogruYazilanaDokunulmaz() {
        val bad = listOf("geliyorum", "evdeyim", "kitabını", "telefonumdan", "arkadaşlarımla", "bilgisayarımdaki", "yapabilirsen", "görüşürüz", "klavyemizi", "uygulamamızda", "konuşuyorduk", "naber", "hallettim", "güncelledim", "kaydırınca", "launcher")
            .mapNotNull { w -> hints(w).fix?.let { "$w->$it" } }
        println("yanlış düzeltilen: $bad")
        assertTrue("$bad", bad.size <= 1)
    }

    @Test fun sonrakiKelime() {
        assertEquals("switch", tr.predict("nintendo", langs.getValue("tr")).first().lowercase())
        println(listOf("merhaba", "çok", "nasıl", "bugün", "yarın", "seni", "ne").associateWith { tr.predict(it, langs.getValue("tr")) })
        val h = hints("nintendo")
        println(h.words)
        assertTrue(h.words.any { it.equals("nintendo switch", true) })
    }

    @Test fun ogrenme() {
        val e = Engine("tr", Dict(asset("dict/tr.bin")), UserWords(null))
        repeat(3) { e.user.learn("herbokolog", "programı") ; e.user.learn(null, "herbokolog") }
        assertTrue(hints("herbok", e = e).words.contains("herbokolog"))
        assertEquals(null, hints("herbokolog", e = e).fix)
        assertEquals("programı", e.predict("herbokolog", langs.getValue("tr")).first())
        e.user.forget("herbokolog")
        assertTrue(e.predict("herbokolog", langs.getValue("tr")).isEmpty())
    }

    @Test fun kaydirarakYazma() {
        val random = java.util.Random(4)
        val words = listOf("merhaba", "nasılsın", "bugün", "geliyorum", "teşekkürler", "tamam", "evet", "hayır", "akşam", "görüşürüz", "çok", "güzel", "telefon", "yarın", "değil", "sonra", "kahve", "arkadaş", "istanbul", "bilgisayar")
        var hit = 0; var top3 = 0; var time = 0L
        for (w in words) {
            val points = ArrayList<FloatArray>()
            val centers = w.map { trKeys[it]!! }.map { floatArrayOf(it[0] + random.nextGaussian().toFloat() * .22f, it[1] + random.nextGaussian().toFloat() * .22f) }
            for (i in 0 until centers.size - 1) for (s in 0 until 12) { val t = s / 12f; points += floatArrayOf(centers[i][0] + (centers[i + 1][0] - centers[i][0]) * t, centers[i][1] + (centers[i + 1][1] - centers[i][1]) * t) }
            points += centers.last()
            val a = System.nanoTime()
            val r = tr.glide(points, null, langs.getValue("tr"), trKeys)
            time += System.nanoTime() - a
            if (r.firstOrNull()?.lowercase(langs.getValue("tr").locale) == w) hit++ else println("$w -> $r")
            if (r.any { it.lowercase(langs.getValue("tr").locale) == w }) top3++
        }
        println("kaydırma: ilk $hit/20, listede $top3/20, ortalama ${time / 20_000_000} ms")
        assertTrue(hit >= 15 && top3 >= 18)
    }

    /** Gerçek parmak: harfin tam ortasından geçmez, köşeleri keser, sonda biraz taşar. */
    @Test fun titrekKaydirma() {
        val list = ("naber merhaba nasılsın tamam güzel evet hayır teşekkürler görüşürüz yarın bugün akşam sabah okul para araba telefon bilgisayar neden çünkü " +
            "gidiyorum geliyorum yapıyorum istiyorum seviyorum biliyorum bekle hemen şimdi sonra belki lazım kardeşim abi hocam nerede kaç saat gün hafta").split(' ')
        val lang = langs.getValue("tr")
        for (noise in listOf(.2f, .35f, .5f)) {
            val r = java.util.Random(7)
            var hit = 0; var top = 0; var all = 0
            for (w in list) repeat(3) {
                val c = w.map { ch -> trKeys[ch]!!.let { floatArrayOf(it[0] + r.nextGaussian().toFloat() * noise, it[1] + r.nextGaussian().toFloat() * noise * .8f) } }
                val raw = ArrayList<FloatArray>()
                for (i in 0 until c.size - 1) { val n = (kotlin.math.hypot(c[i + 1][0] - c[i][0], c[i + 1][1] - c[i][1]) / .1f).toInt().coerceAtLeast(1); for (s in 0 until n) { val t = s / n.toFloat(); raw += floatArrayOf(c[i][0] + (c[i + 1][0] - c[i][0]) * t, c[i][1] + (c[i + 1][1] - c[i][1]) * t) } }
                raw += c.last()
                val soft = raw.indices.map { i -> val n = raw.subList(maxOf(0, i - 5), minOf(raw.size, i + 6)); floatArrayOf(n.map { it[0] }.average().toFloat(), n.map { it[1] }.average().toFloat()) }
                val got = tr.glide(soft, null, lang, trKeys).map { it.lowercase(lang.locale) }
                all++
                if (got.firstOrNull() == w) hit++ else if (noise < .4f) println("  $noise $w -> $got")
                if (w in got) top++
            }
            println("titrek $noise: ilk $hit/$all, listede $top/$all")
            if (noise < .3f) assertTrue(hit >= all * .9 && top >= all * .95)
        }
    }

    @Test fun hiz() {
        val list = listOf("merhaba", "bilgisayarımdan", "gorusmek", "a", "ka", "teşekkür", "çalışıyorm", "xqzwk", "güncellemeleri")
        repeat(3) { list.forEach { hints(it, "çok") } }
        list.forEach { w -> val a = System.nanoTime(); repeat(5) { hints(w, "çok") }; println("$w ${(System.nanoTime() - a) / 5_000} µs") }
    }

    @Test fun cince() {
        val p = Pinyin(Readings(asset("dict/zh.bin")))
        for ((raw, want) in listOf("nihao" to "你好", "zhongguo" to "中国", "xiexie" to "谢谢", "woaini" to "我爱你", "nh" to "你好", "beijing" to "北京", "xi'an" to "西安", "nihaoma" to "你好吗", "zaijian" to "再见", "jintiantianqihenhao" to "今天天气很好", "zhongg" to "中国", "wo" to "我")) {
            val o = p.options(raw)
            println("$raw -> ${o.take(6).map { it.text }}  ${p.segments(raw)}")
            assertTrue("$raw ${o.take(4).map { it.text }}", o.take(4).any { it.text == want })
        }
        assertEquals(2, p.options("nihao").first { it.text == "你" }.used)
    }

    @Test fun japonca() {
        assertEquals("こんにちは", Japanese.finish("konnnichiha".fold("") { a, c -> Japanese.type(a + c) }))
        assertEquals("きょうと", "kyouto".fold("") { a, c -> Japanese.type(a + c) })
        assertEquals("がっこう", "gakkou".fold("") { a, c -> Japanese.type(a + c) })
        assertEquals("しんぶん", Japanese.finish("shinbun".fold("") { a, c -> Japanese.type(a + c) }))
        val j = Japanese(Readings(asset("dict/ja.bin")))
        for ((k, want) in listOf("にほん" to "日本", "ありがとう" to "ありがとう", "とうきょう" to "東京", "わたし" to "私", "がっこう" to "学校")) {
            val o = j.options(k).take(5).map { it.text }
            println("$k -> $o")
            assertTrue("$k $o", want in o)
        }
        println(j.options("わたしはがくせいです").first().text)
    }

    @Test fun koreceVeVietnamca() {
        assertEquals("안녕하세요", Hangul.compose("ㅇㅏㄴㄴㅕㅇㅎㅏㅅㅔㅇㅛ"))
        assertEquals("한국어", Hangul.compose("ㅎㅏㄴㄱㅜㄱㅇㅓ"))
        assertEquals("괜찮아", Hangul.compose("ㄱㅗㅐㄴㅊㅏㄴㅎㅇㅏ"))
        assertEquals("닭", Hangul.compose("ㄷㅏㄹㄱ"))
        fun v(s: String) = s.fold("") { a, c -> Telex.add(a, c) }
        assertEquals("tiếng", v("tieengs"))
        assertEquals("việt", v("vieetj"))
        assertEquals("đường", v("dduowngf"))
        assertEquals("người", v("nguwowif"))
        assertEquals("chào", v("chaof"))
    }

    /** Vietnamca işaretler Telex ile yazılır; tuşta yalnız temel harf aranır. */
    private fun c0(c: Char) = if (c == 'đ') 'd' else java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFD)[0]

    /** Çeviri istenen her dilin düzeni, harfleri ve sözlüğü tam olmalı. */
    @Test fun butunDiller() {
        val mlkit = "af ar be bg bn ca cs cy da de el en eo es et fa fi fr ga gl gu he hi hr ht hu id is it ja ka kn ko lt lv mk mr ms mt nl no pl pt ro ru sk sl sq sv sw ta te th tl tr uk ur vi zh".split(" ")
        assertEquals(mlkit.toSet(), langs.keys)
        for (code in mlkit) {
            val l = langs.getValue(code)
            assertTrue(code, l.data.rows.all { it.size in 6..13 })
            if (code == "zh" || code == "ja") continue
            val d = Dict(asset("dict/$code.bin"))
            // Sözlüğün en sık kelimelerinin harfleri tuşlarda ya da uzun basışta bulunmalı.
            val have = (l.data.rows.flatten().flatMap { it.split('|') } + l.data.more.values.flatten()).joinToString("").toSet() + l.data.rows.flatten().flatMap { it.split('|') }.flatMap { l.lower(it).toList() }
            val top = d.top(400)
            val missing = top.flatMap { w -> w.toList() }.filter { it !in have && it.isLetter() && code != "ko" && !(code == "vi" && c0(it) in 'a'..'z') }.groupingBy { it }.eachCount()
            if (missing.isNotEmpty()) println("$code eksik harf: $missing")
            assertTrue("$code: $missing", missing.values.sum() < 25)
            val word = top.first { it.length >= 3 }
            val s = Engine(code, d, UserWords(null)).suggest(word.dropLast(1), null, l, keys(code), null)
            assertTrue("$code $word ${s.words}", s.words.isNotEmpty())
        }
    }

    /** Kısık ses susturulur, yüksek ses başı kesilmeden geçer. */
    @Test fun kisikSes() {
        fun tone(db: Double) = ShortArray(320) { i -> (Math.pow(10.0, db / 20) * 32767 * 1.414 * Math.sin(i * .3)).toInt().toShort() }
        fun peak(l: List<ShortArray>) = l.maxOfOrNull { f -> f.maxOf { kotlin.math.abs(it.toInt()) } } ?: 0
        val sent = ArrayList<ShortArray>()
        val g = Gate(2) { sent += it.copyOf() }
        repeat(50) { g.push(tone(-52.0)) }
        assertTrue(peak(sent) < 5)
        val before = sent.size
        repeat(2) { g.push(tone(-25.0)) }
        assertEquals("bekleyen 400 ms birlikte gitmeli", before + 22, sent.size)
        assertTrue(peak(sent) > 1000)
        repeat(40) { g.push(tone(-52.0)) }
        assertEquals(false, g.open)
        val high = Gate(3) { }
        repeat(10) { high.push(tone(-15.0)) }
        repeat(60) { high.push(tone(-36.0)) }
        assertEquals("az önce konuşandan çok daha kısık", false, high.open)
        // Arka planda -30 dB'lik video, konuşan -20 dB: sınır ikisinin arasına düşmeli.
        val video = List(150) { if (it % 3 == 0) -30f else -42f }
        val talk = List(200) { if (it % 2 == 0) -20f else -45f }
        val limit = voiceLimit(video, talk)
        assertTrue("sınır $limit", limit in -28..-23)
        assertEquals("ayrılmayan ses", 0, voiceLimit(video, video))
        val mine = Gate(2, limit = limit) { }
        repeat(50) { mine.push(tone(-29.0)) }
        assertEquals(false, mine.open)
        repeat(3) { mine.push(tone(-22.0)) }
        assertTrue(mine.open)
        val sound = ArrayList<ShortArray>()
        val deaf = Gate(2, 17) { sound += it.copyOf() }
        repeat(17) { deaf.push(tone(-21.0)) }
        assertEquals("açılış tınısı kapıyı açmamalı", false, deaf.open)
        val all = ArrayList<ShortArray>()
        val off = Gate(0) { all += it }
        repeat(5) { off.push(tone(-60.0)) }
        assertEquals(5, all.size)
    }

    /** Küfürler sansürlenmez: olduğu gibi kalır, yarım yazılınca da önerilir. */
    @Test fun sansurYok() {
        val words = listOf("siktir", "sikeyim", "sikerim", "sik", "amk", "aq", "amına", "amınakoyim", "orospu", "piç", "göt", "götveren", "yarrak", "yarak", "taşak", "kaltak", "pezevenk", "ibne", "gavat", "kahpe", "bok", "boktan", "şerefsiz", "salak", "gerizekalı", "mal", "lan", "ulan", "sikik", "sikiş", "amcık", "puşt", "dalyarak", "siktirgit", "hassiktir", "ananı", "sıçtı", "sıçayım", "osur", "mk", "oç")
        assertEquals(emptyList<String>(), words.mapNotNull { w -> hints(w).fix?.let { "$w->$it" } })
        val missing = words.filter { w -> w.length > 3 && hints(w.dropLast(1)).words.none { it.equals(w, true) } }
        println("önerilmeyen: " + missing.map { it to hints(it.dropLast(1)).let { h -> h.fix to h.words } })
        assertTrue("$missing", missing.size <= 8)
        for ((typed, want) in listOf("yarım" to "yarım", "sıkı" to "sıkı", "götür" to "götür", "sıcak" to "sıcak", "ama" to "ama", "malzeme" to "malzeme")) assertEquals(typed, null, hints(typed).fix.takeIf { it != want })
        println("en: " + listOf("fuck", "fucking", "shit", "bitch", "asshole", "cunt").map { w -> w to hints(w, e = Engine("en", Dict(asset("dict/en.bin")), UserWords(null))).let { it.fix to it.words } })
    }

    @Test fun tenRengi() {
        val all = File("src/main/assets/emoji.txt").readLines().filter { '\t' in it }.map { it.split('\t').let { p -> Emo(p[0], p[2], p[3].split(' ').filter(String::isNotEmpty), emptyList()) } }
        val by = all.associateBy { it.text }
        assertEquals("👋🏽", EmojiData.inTone(by.getValue("👋"), 3))
        assertEquals("🤝🏿", EmojiData.inTone(by.getValue("🤝"), 5))
        assertEquals(null, EmojiData.inTone(by.getValue("👋"), 0))
        val without = all.filter { it.variants.isNotEmpty() && (1..5).any { t -> EmojiData.inTone(it, t) == null } }.map { it.text }
        assertTrue("$without", without.isEmpty())
        assertTrue(EmojiData.COLOURS.flatten().all { it in by })
    }

    @Test fun imlec() {
        assertEquals(3, moveCursor("merhaba", 7, -4))
        assertEquals(0, moveCursor("merhaba", 2, -9))
        assertEquals(7, moveCursor("merhaba", 5, 9))
        assertEquals(1, moveCursor("a👍", 3, -1))
    }

    @Test fun gboardSozlugu() {
        val m = Regex("(?m)^\\u200e?\\[?\\d").containsMatchIn("[12.05.2026, 14:03:11] Orkun: selam")
        assertTrue(m)
        assertTrue(isNewer("v0.2.0", "0.1.9"))
    }
}
