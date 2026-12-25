package io.github.orkuntarlaci.klavye

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt
import kotlin.reflect.KMutableProperty0
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Bg = Color(0xFF16191E)
private val Card = Color(0xFF282C35)
private val Ink = Color(0xFFE0E3EC)
private val Soft = Color(0xFF9A9EA7)
private val Accent = Color(0xFFB3CBEF)
private val OnAccent = Color(0xFF243D5C)

private enum class Page(val title: String, val icon: String) {
    LANGUAGES("Diller", Glyphs.LANGUAGE), PREFERENCES("Tercihler", Glyphs.TUNE), THEME("Tema", Glyphs.PALETTE),
    CORRECTION("Düzeltmeler ve öneriler", Glyphs.SPELLCHECK), GLIDE("Kaydırarak yazma", Glyphs.GESTURE), VOICE("Sesle yazma", Glyphs.MIC), EMOJI("Emojiler", Glyphs.MOOD),
    CLIPBOARD("Pano", Glyphs.CONTENT_PASTE), DICTIONARY("Sözlük", Glyphs.DICTIONARY), TRANSLATE("Çeviri", Glyphs.TRANSLATE), PRIVACY("Gizlilik", Glyphs.SHIELD),
    UPDATE("Güncelleme", Glyphs.SYSTEM_UPDATE), ABOUT("Hakkında", Glyphs.INFO), ADD("Dil ekle", Glyphs.ADD),
}
private val groups = listOf(
    listOf(Page.LANGUAGES, Page.PREFERENCES, Page.THEME), listOf(Page.CORRECTION, Page.GLIDE, Page.VOICE, Page.EMOJI),
    listOf(Page.CLIPBOARD, Page.DICTIONARY, Page.TRANSLATE, Page.PRIVACY), listOf(Page.UPDATE, Page.ABOUT),
)

class SettingsActivity : ComponentActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        setContent { Root() }
    }
}

@Composable
private fun Text(text: String, modifier: Modifier = Modifier, size: Float = 16.5f, color: Color = Ink, lines: Int = Int.MAX_VALUE) =
    BasicText(text, modifier, TextStyle(color = color, fontSize = size.sp, lineHeight = (size * 1.35f).sp), maxLines = lines, overflow = TextOverflow.Ellipsis)

@Composable
private fun Glyph(data: String, size: Dp = 23.dp, color: Color = Soft, name: String? = null) {
    val path = remember(data) { PathParser().parsePathString(data).toPath() }
    Canvas(Modifier.size(size).then(if (name != null) Modifier.semantics { contentDescription = name } else Modifier)) {
        val s = this.size.width / 960f
        scale(s, s, androidx.compose.ui.geometry.Offset.Zero) { translate(0f, 960f) { drawPath(path, color) } }
    }
}

@Composable
private fun Root() {
    val context = LocalContext.current
    var stack by rememberSaveable { mutableStateOf(listOf<String>()) }
    val page = stack.lastOrNull()?.let(Page::valueOf)
    var enabled by remember { mutableStateOf(context.keyboardEnabled()) }
    var chosen by remember { mutableStateOf(context.keyboardChosen()) }
    LifecycleResumeEffect(Unit) {
        enabled = context.keyboardEnabled(); chosen = context.keyboardChosen()
        context.app.updater.checkIfDue()
        onPauseOrDispose {}
    }
    // Klavye seçme penceresi ekranı durdurmaz; seçim ayrıca izlenir.
    LaunchedEffect(enabled, chosen) { while (!chosen) { kotlinx.coroutines.delay(700); enabled = context.keyboardEnabled(); chosen = context.keyboardChosen() } }
    BackHandler(page != null) { stack = stack.dropLast(1) }
    Column(Modifier.fillMaxSize().background(Bg).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 22.dp).height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            if (page != null) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(Color(0xFF22262E)).clickable(role = Role.Button) { stack = stack.dropLast(1) }, Alignment.Center) { Glyph(Glyphs.ARROW_BACK, 24.dp, Ink, "Geri") }
                Spacer(Modifier.width(28.dp))
            }
            Text(page?.title ?: "Klavye ayarları", size = 22f, lines = 1)
        }
        key(page) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth().imePadding(), contentPadding = WindowInsets.navigationBars.asPaddingValues()) {
                if (page == null) home(context, enabled, chosen) { stack = stack + it.name } else item { Column { Content(page, { stack = stack + it.name }, { stack = stack.dropLast(1) }) } }
            }
        }
    }
}

private fun LazyListScope.home(context: Context, enabled: Boolean, chosen: Boolean, go: (Page) -> Unit) {
    if (!enabled || !chosen) item {
        Group {
            if (!enabled) line("Klavyeyi aç", "Listeden Main Keyboard'u aç", Glyphs.KEYBOARD_ARROW_RIGHT) { context.open(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
            else line("Klavyeyi seç", "Main Keyboard'u varsayılan yap", Glyphs.CHECK) { context.getSystemService(InputMethodManager::class.java).showInputMethodPicker() }
        }
    }
    groups.forEach { g ->
        item {
            Group {
                g.forEach { p ->
                    line(p.title, when (p) {
                        Page.LANGUAGES -> Prefs.languageList.joinToString(", ") { context.app.layouts[it].data.turkish }
                        Page.UPDATE -> "Sürüm ${BuildConfig.VERSION_NAME}"
                        else -> null
                    }, p.icon) { go(p) }
                }
            }
        }
    }
    item {
        var text by remember { mutableStateOf("") }
        Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Card).padding(horizontal = 22.dp, vertical = 15.dp)) {
            if (text.isEmpty()) Text("Klavyeyi burada dene", color = Soft)
            BasicTextField(text, { text = it }, Modifier.fillMaxWidth(), textStyle = TextStyle(Ink, 16.5f.sp), cursorBrush = SolidColor(Accent), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences))
        }
        Box(Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 24.dp), Alignment.Center) { Text("Orkun Tarlacı tarafından geliştirildi", color = Soft, size = 13f) }
    }
}

// ------------------------------------------------------------ Yapı taşları

private class GroupScope { val rows = ArrayList<@Composable () -> Unit>() }

@Composable
private inline fun Group(build: @Composable GroupScope.() -> Unit) {
    val scope = GroupScope()
    scope.build()
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 26.dp).clip(RoundedCornerShape(18.dp)), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        scope.rows.forEach { row -> Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(3.dp)).background(Card)) { row() } }
    }
}

private fun GroupScope.line(title: String, note: String? = null, icon: String? = null, end: (@Composable () -> Unit)? = null, click: (() -> Unit)? = null) {
    rows += {
        Row(
            Modifier.fillMaxWidth().then(if (click != null) Modifier.clickable(onClick = click) else Modifier).heightIn(min = if (icon != null) 73.dp else 62.dp).padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) Box(Modifier.width(64.dp).padding(start = 8.dp), Alignment.Center) { Glyph(icon) }
            Column(Modifier.weight(1f).padding(start = if (icon != null) 5.dp else 22.dp, end = 16.dp)) {
                Text(title)
                if (note != null) Text(note, Modifier.padding(top = 1.dp), 14f, Soft)
            }
            if (end != null) Box(Modifier.padding(end = 20.dp)) { end() }
        }
    }
}

private fun GroupScope.toggle(title: String, note: String? = null, flag: KMutableProperty0<Boolean>) {
    rows += {
        var on by remember { mutableStateOf(flag.get()) }
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Switch) { on = !on; flag.set(on) }.semantics { stateDescription = if (on) "Açık" else "Kapalı" }.heightIn(min = 62.dp).padding(horizontal = 22.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 16.dp)) { Text(title); if (note != null) Text(note, Modifier.padding(top = 1.dp), 14f, Soft) }
            Box(Modifier.size(46.dp, 27.dp).clip(CircleShape).background(if (on) Accent else Color(0xFF3B414D)).padding(4.dp), if (on) Alignment.CenterEnd else Alignment.CenterStart) {
                Box(Modifier.size(19.dp).background(if (on) OnAccent else Color(0xFFB9BDC7), CircleShape))
            }
        }
    }
}

private fun GroupScope.slider(title: String, range: IntRange, step: Int, value: KMutableProperty0<Int>, changed: (Int) -> Unit = {}, show: (Int) -> String) {
    rows += {
        var v by remember { mutableIntStateOf(value.get()) }
        Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 12.dp)) {
            Row { Text(title, Modifier.weight(1f)); Text(show(v), color = Soft, size = 14.5f) }
            fun set(f: Float) { val old = v; v = (range.first + (f.coerceIn(0f, 1f) * (range.last - range.first) / step).roundToInt() * step).coerceIn(range); if (v != old) { value.set(v); changed(v) } }
            Canvas(
                Modifier.fillMaxWidth().height(36.dp)
                    .pointerInput(Unit) { detectTapGestures { set(it.x / size.width) } }
                    .pointerInput(Unit) { detectHorizontalDragGestures { c, _ -> set(c.position.x / size.width) } },
            ) {
                val x = size.width * (v - range.first) / (range.last - range.first)
                val y = size.height / 2
                drawLine(Color(0xFF3B414D), androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), 4.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(Accent, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(x, y), 4.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
                drawCircle(Accent, 9.dp.toPx(), androidx.compose.ui.geometry.Offset(x.coerceIn(9.dp.toPx(), size.width - 9.dp.toPx()), y))
            }
        }
    }
}

@Composable
private fun Note(text: String) = Text(text, Modifier.padding(start = 24.dp, end = 24.dp, bottom = 22.dp), 14f, Soft)

@Composable
private fun Small(icon: String, name: String, click: () -> Unit) = Box(Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button, onClick = click), Alignment.Center) { Glyph(icon, 21.dp, Soft, name) }

// ------------------------------------------------------------ Sayfalar

@Composable
private fun Content(page: Page, go: (Page) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    when (page) {
        Page.LANGUAGES -> {
            var list by remember { mutableStateOf(Prefs.languageList) }
            Group {
                list.forEach { code ->
                    val l = app.layouts[code]
                    line(l.data.turkish, l.data.name, end = if (list.size > 1) ({ Small(Glyphs.DELETE, "${l.data.turkish} dilini kaldır") { list = list - code; Prefs.languages = list.joinToString(" "); if (Prefs.language == code) Prefs.language = list.first() } }) else null)
                }
                line("Dil ekle", icon = null, end = { Glyph(Glyphs.ADD) }) { go(Page.ADD) }
            }
            Note("Birden çok dil varken dünya simgesi diller arasında geçer; boşluğa uzun basınca liste açılır.")
        }
        Page.ADD -> Group { app.layouts.sorted.filter { it.code !in Prefs.languageList }.forEach { l -> line(l.data.turkish, l.data.name) { Prefs.languages += " ${l.code}"; back() } } }
        Page.PREFERENCES -> {
            Group {
                toggle("Sayı satırı", "Harflerin üstünde hep görünür", Prefs::numberRow)
                toggle("Tuşlarda ipucu sayılar", null, Prefs::hints)
                toggle("Tuş kenarları", null, Prefs::borders)
                toggle("Basılan harfi büyüt", null, Prefs::preview)
                slider("Klavye yüksekliği", 75..135, 5, Prefs::height) { "%$it" }
            }
            Group {
                toggle("Titreşim", null, Prefs::vibrate)
                toggle("Tuş sesi", null, Prefs::sound)
                slider("Uzun basma süresi", 150..600, 25, Prefs::longPress) { "$it ms" }
                toggle("Boşlukta kaydırarak imleci oynat", null, Prefs::spaceCursor)
            }
        }
        Page.THEME -> {
            var theme by remember { mutableStateOf(Prefs.theme) }
            var accent by remember { mutableStateOf(Prefs.accent) }
            Group { Palette.themes.forEach { (id, name) -> line(name, end = { if (id == theme) Glyph(Glyphs.CHECK, color = Accent, name = "Seçili") }) { theme = id; Prefs.theme = id } } }
            Group {
                Palette.accentNames.forEach { (id, name) ->
                    line(name, end = { Row(verticalAlignment = Alignment.CenterVertically) { if (id == accent) Glyph(Glyphs.CHECK, color = Accent, name = "Seçili"); Spacer(Modifier.width(12.dp)); Box(Modifier.size(22.dp).background(Color(Palette.of(context, "koyu", id).accent), CircleShape)) } }) { accent = id; Prefs.accent = id }
                }
            }
        }
        Page.CORRECTION -> {
            Group {
                toggle("Öneri şeridi", null, Prefs::suggestions)
                toggle("Sonraki kelimeyi öner", "\"nintendo\" yazınca \"switch\" gibi", Prefs::nextWord)
                toggle("Yazarken emoji öner", null, Prefs::emojiHints)
            }
            Group {
                toggle("Otomatik düzeltme", "Hemen silersen yazdığın geri gelir", Prefs::autocorrect)
                toggle("Cümle başında büyük harf", null, Prefs::autoCaps)
                toggle("Çift boşlukla nokta", null, Prefs::doubleSpace)
            }
        }
        Page.GLIDE -> Group {
            toggle("Kaydırarak yaz", "Parmağını kaldırmadan harflerin üstünden geç", Prefs::glide)
            toggle("Parmak izini göster", null, Prefs::glideTrail)
            toggle("Silme tuşundan kaydırarak sil", "Sola çektikçe kelime kelime seçer", Prefs::deleteSwipe)
        }
        Page.VOICE -> {
            val scope = rememberCoroutineScope()
            var level by remember { mutableIntStateOf(Prefs.voiceLimit) }
            var measuring by remember { mutableIntStateOf(0) }
            Group {
                toggle("Sesle yazma", null, Prefs::voice)
                toggle("Telefonda çöz", "En hızlısı budur; sesin internete gitmez", Prefs::voiceOffline)
                toggle("Noktalama ekle", null, Prefs::voicePunctuation)
            }
            Group {
                slider("Arka plandaki kısık sesleri yok say", 0..3, 1, Prefs::voiceGate) { listOf("Kapalı", "Az", "Orta", "Çok")[it] }
                slider("Açılış sesi", 0..100, 5, Prefs::voiceSound, Chime::play) { if (it == 0) "Kapalı" else "%$it" }
            }
            var allowed by remember { mutableStateOf(context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) }
            val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
            if (!allowed) Group { line("Mikrofon izni ver", icon = Glyphs.MIC) { ask.launch(android.Manifest.permission.RECORD_AUDIO) } }
            else Group {
                line(
                    listOf("Sesime göre ayarla", "Şimdi sus, arka planı dinliyorum", "Şimdi konuş")[measuring],
                    if (measuring > 0) null else if (level < 0) "Ayarlandı: $level dB altı yazılmaz" else "Önce 3 saniye sus, sonra 4 saniye konuş",
                    Glyphs.MIC,
                    end = { if (level < 0 && measuring == 0) Small(Glyphs.CLOSE, "Ses ayarını sil") { level = 0; Prefs.voiceLimit = 0 } },
                ) {
                    if (measuring == 0) scope.launch {
                        measuring = 1
                        val background = withContext(Dispatchers.IO) { listenLevels(3000) }
                        measuring = 2
                        val speech = withContext(Dispatchers.IO) { listenLevels(4000) }
                        measuring = 0
                        val v = voiceLimit(background, speech)
                        if (v < 0) { level = v; Prefs.voiceLimit = v } else context.toast("Sesin arka plandan ayrılmadı; telefonu yaklaştırıp tekrar dene")
                    }
                }
            }
        }
        Page.EMOJI -> {
            var tone by remember { mutableIntStateOf(Prefs.toneAll) }
            Group {
                rows += {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp)) {
                        Text("Ten rengi")
                        Text("Bütün el ve insan emojilerine uygulanır", Modifier.padding(top = 1.dp, bottom = 8.dp), 14f, Soft)
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                            listOf("👋", "👋🏻", "👋🏼", "👋🏽", "👋🏾", "👋🏿").forEachIndexed { i, e ->
                                Box(
                                    Modifier.size(46.dp).clip(CircleShape).background(if (i == tone) Accent else Color.Transparent)
                                        .clickable(role = Role.RadioButton) { tone = i; app.emoji.toneForAll(i) },
                                    Alignment.Center,
                                ) { Text(e, size = 25f) }
                            }
                        }
                    }
                }
            }
            Group {
                toggle("Emoji birleştirme", "Emojiye dokununca birleşimleri gösterir; çizimler Google'dan iner", Prefs::kitchen)
                line("Son kullanılanları temizle") { Prefs.recentEmoji = ""; context.toast("Temizlendi") }
            }
        }
        Page.CLIPBOARD -> Group {
            toggle("Pano geçmişi", "Bir saat saklanır; sabitlenenler kalır", Prefs::clipboard)
            toggle("Son kopyalananı şeritte göster", null, Prefs::clipChip)
            line("Geçmişi temizle", "Sabitlenenler dahil") { app.clips.clear(all = true); context.toast("Temizlendi") }
        }
        Page.DICTIONARY -> Dictionary()
        Page.TRANSLATE -> {
            var have by remember { mutableStateOf<Set<String>?>(null) }
            LaunchedEffect(Unit) { app.translating.downloaded { have = it } }
            Note("Yazarken çeviri telefonda yapılır. Çeviri çubuğundaki Google simgesi metni Google Çeviri uygulamasında açar. Her dil ilk kullanımda bir kez iner (yaklaşık 30 MB). İngilizce ortak dildir, hep durur.")
            val shown = have?.filter { it != "en" && it in app.layouts.all }
            if (!shown.isNullOrEmpty()) Group { shown.forEach { code -> line(app.layouts[code].data.turkish, "İndirildi", end = { Small(Glyphs.DELETE, "Sil") { app.translating.remove(code) { app.translating.downloaded { have = it } } } }) } }
        }
        Page.PRIVACY -> {
            var ask by remember { mutableStateOf(false) }
            Group {
                toggle("Yazdıklarımdan öğren", "Kelimeler yalnız bu telefonda durur", Prefs::learn)
                line(if (ask) "Silmek için bir daha dokun" else "Öğrenilenleri sil") {
                    if (!ask) ask = true else {
                        ask = false
                        app.worker.execute { app.layouts.all.keys.filter { java.io.File(app.filesDir, "kelimeler-$it.txt").exists() || app.brain.ready(it) != null }.forEach { app.brain.engine(it).user.clear() }; app.brain.save() }
                        context.toast("Silindi")
                    }
                }
            }
            Note("Parola alanlarında ve gizli sekmelerde hiçbir şey öğrenilmez. İnternet yalnız çeviri ve ses dillerini, birleşik emoji çizimlerini ve güncellemeleri indirmek için kullanılır; yazdıkların gönderilmez. Tek istisna: çeviri çubuğundaki Google simgesine dokunursan o metin Google Çeviri uygulamasına verilir.")
        }
        Page.UPDATE -> Update()
        Page.ABOUT -> {
            Group {
                line("Main Keyboard", "Sürüm ${BuildConfig.VERSION_NAME}")
                line("Kaynak kod", "github.com/${BuildConfig.REPO}") { context.open(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/${BuildConfig.REPO}"))) }
            }
            Note("Kullanılan açık veriler: Noto Color Emoji ve Material Symbols (Google), FrequencyWords (hermitdave, CC BY-SA), OpenSubtitles / OPUS, Vikipedi (CC BY-SA), Tatoeba (CC BY), Unicode CLDR, jieba, pinyin-data, Mozc, PyThaiNLP, FlorisBoard düzenleri (Apache 2.0). Çeviri: Google ML Kit. Birleşik emoji çizimleri Google'a aittir.")
        }
    }
}

@Composable
private fun Dictionary() {
    val context = LocalContext.current
    val app = context.app
    val scope = rememberCoroutineScope()
    var words by remember { mutableStateOf<List<Pair<String, Int>>?>(null) }
    var version by remember { mutableIntStateOf(0) }
    var chat by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    LaunchedEffect(version) { words = withContext(Dispatchers.IO) { app.brain.engine(Prefs.language).user.all().filter { it.second >= 2 }.take(300) } }
    fun learn(text: String, who: String?) { chat = null; scope.launch { val n = withContext(Dispatchers.IO) { app.brain.learnFrom(text, who) }; context.toast("$n kelime öğrenildi"); version++ } }
    val dictionary = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val n = withContext(Dispatchers.IO) {
                runCatching {
                    val head = context.contentResolver.openInputStream(uri)!!.use { it.readNBytesSafe(2) }
                    context.contentResolver.openInputStream(uri)!!.use { app.brain.importDictionary(it, head.contentEquals(byteArrayOf(0x50, 0x4B))) }
                }.getOrDefault(-1)
            }
            context.toast(if (n < 0) "Dosya okunamadı" else "$n kelime alındı")
            version++
        }
    }
    val text = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val t = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)!!.use { it.readNBytesSafe(40_000_000).decodeToString() } }.getOrNull() }
            if (t == null) context.toast("Dosya okunamadı") else { val s = withContext(Dispatchers.IO) { app.brain.senders(t) }; if (s.isEmpty()) learn(t, null) else chat = t to s }
        }
    }
    val picked = chat
    if (picked != null) {
        Note("Bu sohbette sen hangisisin? Yalnız o kişinin yazdıkları öğrenilir.")
        Group { picked.second.take(20).forEach { who -> line(who) { learn(picked.first, who) } } }
        return
    }
    Group {
        line("Gboard sözlüğünü al", "Gboard > Sözlük > Kişisel sözlük > Dışa aktar ile çıkan dosya", Glyphs.DOWNLOAD) { dictionary.launch(arrayOf("application/zip", "text/plain", "application/octet-stream")) }
        line("Sohbet dosyasından öğren", "WhatsApp > Sohbeti dışa aktar > Medya olmadan. Dosya telefondan çıkmaz.", Glyphs.CONTENT_PASTE) { text.launch(arrayOf("text/plain", "application/octet-stream")) }
        line("Telefonun sözlüğünü al", null, Glyphs.DICTIONARY) { scope.launch { val n = withContext(Dispatchers.IO) { app.brain.importSystem() }; context.toast(if (n == 0) "Telefonun sözlüğü boş" else "$n kelime alındı"); version++ } }
    }
    var add by remember { mutableStateOf("") }
    Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 22.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Card).padding(start = 22.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).padding(vertical = 14.dp)) {
            if (add.isEmpty()) Text("Kelime ekle", color = Soft)
            BasicTextField(add, { add = it }, Modifier.fillMaxWidth(), textStyle = TextStyle(Ink, 16.5f.sp), cursorBrush = SolidColor(Accent), singleLine = true)
        }
        Small(Glyphs.ADD, "Ekle") {
            val w = add.trim()
            if (w.isNotEmpty()) { add = ""; scope.launch { withContext(Dispatchers.IO) { app.brain.engine(Prefs.language).user.learn(null, app.layouts[Prefs.language].lower(w), 5); app.brain.save() }; version++ } }
        }
    }
    val list = words.orEmpty()
    if (list.isNotEmpty()) Group { list.forEach { (w, _) -> line(w, end = { Small(Glyphs.CLOSE, "$w kelimesini unut") { scope.launch { withContext(Dispatchers.IO) { app.brain.engine(Prefs.language).user.forget(w); app.brain.save() }; version++ } } }) } }
}

private fun java.io.InputStream.readNBytesSafe(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (out.size() < max) { val n = read(buffer, 0, minOf(buffer.size, max - out.size())); if (n < 0) break; out.write(buffer, 0, n) }
    return out.toByteArray()
}

@Composable
private fun Update() {
    val updater = LocalContext.current.app.updater
    val state by updater.flow.collectAsStateWithLifecycle()
    Group {
        when (val s = state) {
            is UpdateState.Available -> line("${s.release.tag} hazır", s.release.body?.trim()?.ifEmpty { null } ?: "İndirip kurmak için dokun", Glyphs.DOWNLOAD) { updater.download(s.release) }
            is UpdateState.Downloading -> line("İndiriliyor", "%${s.percent}", Glyphs.DOWNLOAD)
            is UpdateState.Installing -> line("Kuruluyor", null, Glyphs.DOWNLOAD)
            else -> line("Güncellemeyi denetle", when (s) { UpdateState.Checking -> "Bakılıyor"; UpdateState.Current -> "En yeni sürüm kurulu"; is UpdateState.Failed -> s.message; else -> "Sürüm ${BuildConfig.VERSION_NAME}" }, Glyphs.SYSTEM_UPDATE) { updater.check() }
        }
        toggle("Kendiliğinden denetle", "Ayarlar açılınca, en çok günde bir", Prefs::autoUpdate)
    }
}
