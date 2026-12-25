package io.github.orkuntarlaci.klavye

import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import java.util.Locale
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class Do { TEXT, SHIFT, DELETE, SYMBOLS, MORE, LETTERS, NUMPAD, EMOJI, LANGUAGE, SPACE, ENTER }
enum class Look { LETTER, FUNCTION, PILL }

/** Bir tuş. [width] satır genişliğinin oranıdır. */
class Key(
    val act: Do, val width: Float, val low: String = "", val up: String = low, val hint: String? = null,
    val more: List<String> = emptyList(), val look: Look = Look.LETTER,
) {
    var x = 0f; var y = 0f; var w = 0f; var h = 0f
    fun text(shift: Boolean) = if (shift) up else low
    val letter get() = act == Do.TEXT && low.length == 1 && low[0].isLetter()
}

class Row(val keys: List<Key>)

@Serializable
class LangData(@SerialName("ad") val name: String, @SerialName("tr") val turkish: String, @SerialName("sira") val rows: List<List<String>>, @SerialName("uzun") val more: Map<String, List<String>> = emptyMap())

class Lang(val code: String, val data: LangData) {
    /** Konuşma tanıma ve sistem için tam etiket. */
    val tag = when (code) {
        "tr" -> "tr-TR"; "en" -> "en-US"; "zh" -> "cmn-Hans-CN"; "ja" -> "ja-JP"; "ko" -> "ko-KR"; "ar" -> "ar-EG"; "pt" -> "pt-BR"; "no" -> "nb-NO"
        "he" -> "iw-IL"; "tl" -> "fil-PH"; "uk" -> "uk-UA"; "cs" -> "cs-CZ"; "da" -> "da-DK"; "sv" -> "sv-SE"; "el" -> "el-GR"; "hi" -> "hi-IN"
        "vi" -> "vi-VN"; "fa" -> "fa-IR"; "ur" -> "ur-PK"; "bn" -> "bn-BD"; "ga" -> "ga-IE"; "cy" -> "cy-GB"; "et" -> "et-EE"; "sl" -> "sl-SI"
        "sq" -> "sq-AL"; "ca" -> "ca-ES"; "gl" -> "gl-ES"; "ka" -> "ka-GE"; "be" -> "be-BY"; "af" -> "af-ZA"; "sw" -> "sw-KE"; "ms" -> "ms-MY"
        "gu", "mr", "ta", "te", "kn" -> "$code-IN"
        else -> "$code-${code.uppercase()}"
    }
    val locale: Locale = Locale.forLanguageTag(code)
    val rtl = code == "ar" || code == "fa" || code == "ur" || code == "he"
    /** Harfleri birleştirilerek, aday seçilerek yazılan diller. */
    val converts = code == "zh" || code == "ja"
    val hasCase = data.rows.flatten().any { '|' !in it && it.uppercase(locale) != it }
    val hasShift = hasCase || data.rows.flatten().any { '|' in it }
    val spaces = code != "zh" && code != "ja" && code != "th"
    val comma = when (code) { "ar", "fa", "ur" -> "،"; "zh" -> "，"; "ja" -> "、"; else -> "," }
    val period = when (code) { "zh", "ja" -> "。"; "hi", "mr", "bn" -> "।"; "ur" -> "۔"; else -> "." }
    val question = when (code) { "ar", "fa", "ur" -> "؟"; "zh", "ja" -> "？"; else -> "?" }
    val currency = when (code) {
        "tr" -> "₺"; "en", "id", "ms", "vi", "tl", "sw", "af", "ht" -> "$"; "zh", "ja" -> "¥"; "ko" -> "₩"; "ru", "be" -> "₽"; "uk" -> "₴"; "he" -> "₪"
        "hi", "mr", "gu", "ta", "te", "kn" -> "₹"; "bn" -> "৳"; "th" -> "฿"; "ka" -> "₾"; "cy" -> "£"; "ar", "fa", "ur" -> "﷼"
        else -> "€"
    }
    fun upper(s: String) = s.uppercase(locale)
    fun lower(s: String) = s.lowercase(locale)
}

enum class Board { LETTERS, SYMBOLS, MORE, NUMPAD }
enum class Field { TEXT, URL, EMAIL, NUMBER, PASSWORD, RAW }

fun EditorInfo.field(): Field {
    val kind = inputType and InputType.TYPE_MASK_CLASS
    val variation = inputType and InputType.TYPE_MASK_VARIATION
    return when (kind) {
        InputType.TYPE_NULL -> Field.RAW
        InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE, InputType.TYPE_CLASS_DATETIME -> Field.NUMBER
        else -> when (variation) {
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD -> Field.PASSWORD
            InputType.TYPE_TEXT_VARIATION_URI -> Field.URL
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> Field.EMAIL
            else -> Field.TEXT
        }
    }
}

class Layouts(context: Context) {
    val all: Map<String, Lang> = context.assets.open("duzen.json").bufferedReader().use { it.readText() }
        .let { json.decodeFromString<Map<String, LangData>>(it) }.mapValues { Lang(it.key, it.value) }

    /** Türkçe alfabeye göre sıralı dil listesi. */
    val sorted: List<Lang> = all.values.sortedWith(compareBy(java.text.Collator.getInstance(Locale.forLanguageTag("tr"))) { it.data.turkish })
    /** Android'in dil bilgisinden klavye dili; eski ve bölgesel kodlar eşlenir. */
    fun code(l: Locale): String? = when (val c = l.toLanguageTag().substringBefore('-').lowercase()) {
        "iw" -> "he"; "in" -> "id"; "nb", "nn" -> "no"; "fil" -> "tl"; "yue", "cmn" -> "zh"; else -> c
    }.takeIf { it in all }
    operator fun get(code: String): Lang = all[code] ?: all.getValue("tr")

    fun build(board: Board, lang: Lang, field: Field, languageKey: Boolean): List<Row> = when (board) {
        Board.LETTERS -> letters(lang, field, languageKey)
        Board.SYMBOLS -> symbols(lang)
        Board.MORE -> more(lang)
        Board.NUMPAD -> numpad(field)
    }

    private fun letters(lang: Lang, field: Field, languageKey: Boolean): List<Row> {
        val rows = ArrayList<Row>()
        val source = lang.data.rows
        val columns = source.maxOf { it.size }
        val unit = 1f / columns
        if (Prefs.numberRow || field == Field.PASSWORD) rows += Row("1234567890".map { Key(Do.TEXT, .1f, "$it", more = NUMBERS[it].orEmpty()) })
        val shown = rows.isEmpty()
        source.forEachIndexed { r, line ->
            val hintFrom = (line.size - 10) / 2
            fun key(cell: String, i: Int, width: Float): Key {
                val low = cell.substringBefore('|')
                val up = if ('|' in cell) cell.substringAfter('|') else lang.upper(low)
                val digit = if (r == 0 && shown && i - hintFrom in 0..9) "${(i - hintFrom + 1) % 10}" else null
                return Key(Do.TEXT, width, low, up, digit, listOfNotNull(digit) + lang.data.more[low].orEmpty())
            }
            if (r < source.lastIndex) rows += Row(line.mapIndexed { i, c -> key(c, i, unit) }) else {
                val sides = if (lang.hasShift) 2 else 1
                // On iki sütunlu düzenlerde yan tuşlar biraz daralır (Türkçe Q'daki ölçü).
                val side = if (columns >= 12 && sides == 2 && line.size == 9) .1117f else ((1f - line.size * unit) / sides).coerceIn(.085f, .15f)
                val width = if (columns >= 11) (1f - side * sides) / line.size else unit
                val keys = ArrayList<Key>()
                if (lang.hasShift) keys += Key(Do.SHIFT, side, look = Look.FUNCTION)
                line.forEachIndexed { i, c -> keys += key(c, i, width) }
                keys += Key(Do.DELETE, side, look = Look.FUNCTION)
                rows += Row(keys)
            }
        }
        val left = when (field) { Field.URL -> "/"; Field.EMAIL -> "@"; else -> lang.comma }
        val end = when (field) {
            Field.URL -> listOf(".com", ".com.tr", ".org", ".net", ":", "-", "_", "?")
            Field.EMAIL -> listOf(".com", "@gmail.com", "@hotmail.com", "@outlook.com", "_", "-")
            else -> listOf(lang.question, "!", "'", "\"", ":", ";", "-", "(", ")", "@")
        }
        rows += Row(listOfNotNull(
            Key(Do.SYMBOLS, .15f, "?123", look = Look.PILL),
            Key(Do.TEXT, .1f, left, more = if (field == Field.TEXT) listOf("ayar", "tekel", "kayan") else emptyList(), look = Look.FUNCTION),
            Key(Do.EMOJI, .1f),
            if (languageKey) Key(Do.LANGUAGE, .1f) else null,
            Key(Do.SPACE, if (languageKey) .3f else .4f, " "),
            Key(Do.TEXT, .1f, lang.period, more = end, look = Look.FUNCTION),
            Key(Do.ENTER, .15f, look = Look.PILL),
        ))
        return rows
    }

    private fun line(cells: String, width: Float = .1f) = cells.split(' ').map { Key(Do.TEXT, width, it, more = SYMBOLS[it].orEmpty().split(' ').filter(String::isNotEmpty)) }

    private fun symbols(lang: Lang) = listOf(
        Row("1234567890".map { Key(Do.TEXT, .1f, "$it", more = NUMBERS[it].orEmpty()) }),
        Row(line("@ # ${lang.currency} _ & - + ( ) /")),
        Row(listOf(Key(Do.MORE, .15f, "=\\<", look = Look.FUNCTION)) + line("* \" ' : ; ! ${lang.question}") + Key(Do.DELETE, .15f, look = Look.FUNCTION)),
        Row(listOf(
            Key(Do.LETTERS, .15f, "ABC", look = Look.PILL), Key(Do.TEXT, .1f, lang.comma, look = Look.FUNCTION), Key(Do.NUMPAD, .1f),
            Key(Do.SPACE, .4f, " "), Key(Do.TEXT, .1f, lang.period, more = listOf("…", "·"), look = Look.FUNCTION), Key(Do.ENTER, .15f, look = Look.PILL),
        )),
    )

    private fun more(lang: Lang) = listOf(
        Row(line("~ ` | • √ π ÷ × § Δ")),
        Row(line("£ € ${if (lang.currency == "$") "₺" else "$"} ¢ ^ ° = { } \\")),
        Row(listOf(Key(Do.SYMBOLS, .15f, "?123", look = Look.FUNCTION)) + line("% © ® ™ ✓ [ ]") + Key(Do.DELETE, .15f, look = Look.FUNCTION)),
        Row(listOf(
            Key(Do.LETTERS, .15f, "ABC", look = Look.PILL), Key(Do.TEXT, .1f, "<", more = listOf("‹", "≤", "«"), look = Look.FUNCTION), Key(Do.NUMPAD, .1f),
            Key(Do.SPACE, .4f, " "), Key(Do.TEXT, .1f, ">", more = listOf("›", "≥", "»"), look = Look.FUNCTION), Key(Do.ENTER, .15f, look = Look.PILL),
        )),
    )

    private fun numpad(field: Field): List<Row> {
        fun side(s: String, vararg more: String) = Key(Do.TEXT, .17f, s, more = more.toList(), look = Look.FUNCTION)
        fun digit(s: String) = Key(Do.TEXT, .22f, s)
        return listOf(
            Row(listOf(side("+", "*", "#"), digit("1"), digit("2"), digit("3"), side("%"))),
            Row(listOf(side("-", "–", "_"), digit("4"), digit("5"), digit("6"), Key(Do.SPACE, .17f, " ", look = Look.FUNCTION))),
            Row(listOf(side("*", "×"), digit("7"), digit("8"), digit("9"), Key(Do.DELETE, .17f, look = Look.FUNCTION))),
            Row(listOf(
                Key(if (field == Field.NUMBER) Do.SYMBOLS else Do.LETTERS, .17f, if (field == Field.NUMBER) "?123" else "ABC", look = Look.PILL),
                Key(Do.TEXT, .11f, ",", look = Look.FUNCTION), Key(Do.TEXT, .11f, "/", more = listOf("÷", ":", "(", ")"), look = Look.FUNCTION), digit("0"),
                Key(Do.TEXT, .11f, "=", look = Look.FUNCTION), Key(Do.TEXT, .11f, ".", look = Look.FUNCTION), Key(Do.ENTER, .17f, look = Look.PILL),
            )),
        )
    }

    private companion object {
        val NUMBERS = mapOf('1' to listOf("¹", "½", "⅓", "¼"), '2' to listOf("²", "⅔"), '3' to listOf("³", "¾"), '4' to listOf("⁴"), '5' to listOf("⅝"), '7' to listOf("⅞"), '0' to listOf("∅", "ⁿ"))
        val SYMBOLS = mapOf(
            "#" to "№", "₺" to "€ $ £ ¥ ₽", "$" to "₺ € £ ¥ ¢", "€" to "₺ $ £ ¥", "-" to "– — ·", "+" to "±", "(" to "< { [", ")" to "> } ]", "*" to "★ † ‡",
            "\"" to "“ ” „ « »", "'" to "‘ ’ ‚ ‹ ›", "!" to "¡", "?" to "¿ ‽", "•" to "♪ ♥ ♠ ♦ ♣", "√" to "∛", "π" to "Π Ω μ", "§" to "¶", "^" to "← ↑ ↓ →", "°" to "′ ″",
            "=" to "≠ ≈ ∞", "%" to "‰ ℅", "✓" to "✗ ☐ ☑", "/" to "÷", "&" to "§",
        )
    }
}
