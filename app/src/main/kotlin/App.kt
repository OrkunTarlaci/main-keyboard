package io.github.orkuntarlaci.klavye

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.UserManager
import android.util.Log
import android.widget.Toast
import java.util.concurrent.Executors
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json

val json = Json { ignoreUnknownKeys = true }
const val TAG = "MainKeyboard"

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val updater by lazy { Updater(this) }
    val layouts by lazy { Layouts(this) }
    val emoji by lazy { EmojiData(this) }
    val clips by lazy { Clips(this) }
    val brain by lazy { Brain(this) }
    /** Google Çeviri uygulamasından dönen, yazılmayı bekleyen metin. */
    var fromGoogle: String? = null
    /** Çevirinin yazılacağı uygulama. */
    var googleFor: String? = null
    val translating by lazy { Translating(this) }
    val kitchen by lazy { Kitchen(this) }

    /** Öneri hesapları sırayla, ekranı hiç bekletmeden burada yapılır. */
    val worker = Executors.newSingleThreadExecutor { Thread(it, "oneri").apply { priority = Thread.NORM_PRIORITY + 1 } }
    val slow = Executors.newFixedThreadPool(2) { Thread(it, "arka").apply { priority = Thread.MIN_PRIORITY } }

    /** Telefon yeniden başlayıp ilk kez açılana kadar kişisel verilere dokunulmaz. */
    val unlocked get() = getSystemService(UserManager::class.java).isUserUnlocked

    override fun onCreate() {
        super.onCreate()
        Prefs.open(this)
    }
}

val Context.app get() = applicationContext as App

fun Context.open(intent: Intent, failure: String = "Bunu açacak uygulama yok") {
    runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure {
        Log.w(TAG, failure, it)
        toast(failure)
    }
}

fun Context.toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

/** Ayarlar. Kilit ekranında da okunabilsin diye cihaz korumalı alanda durur; kişisel veri içermez. */
object Prefs {
    lateinit var store: SharedPreferences
        private set

    fun open(context: Context) {
        store = context.createDeviceProtectedStorageContext().getSharedPreferences("ayarlar", Context.MODE_PRIVATE)
    }

    private class Flag(val key: String, val def: Boolean) : ReadWriteProperty<Any, Boolean> {
        override fun getValue(thisRef: Any, property: KProperty<*>) = store.getBoolean(key, def)
        override fun setValue(thisRef: Any, property: KProperty<*>, value: Boolean) = store.edit().putBoolean(key, value).apply()
    }
    private class Num(val key: String, val def: Int) : ReadWriteProperty<Any, Int> {
        override fun getValue(thisRef: Any, property: KProperty<*>) = store.getInt(key, def)
        override fun setValue(thisRef: Any, property: KProperty<*>, value: Int) = store.edit().putInt(key, value).apply()
    }
    private class Text(val key: String, val def: String) : ReadWriteProperty<Any, String> {
        override fun getValue(thisRef: Any, property: KProperty<*>) = store.getString(key, def)!!
        override fun setValue(thisRef: Any, property: KProperty<*>, value: String) = store.edit().putString(key, value).apply()
    }

    var languages by Text("diller", "tr")
    var language by Text("dil", "tr")
    var theme by Text("tema", "koyu")
    var accent by Text("vurgu", "mavi")

    var numberRow by Flag("sayi_satiri", false)
    var hints by Flag("ipuclari", true)
    var preview by Flag("tus_onizleme", true)
    var vibrate by Flag("titresim", true)
    var sound by Flag("ses", false)
    var borders by Flag("tus_kenari", true)
    var spaceCursor by Flag("bosluk_imlec", true)
    var longPress by Num("uzun_basma", 300)

    var suggestions by Flag("oneriler", true)
    var nextWord by Flag("sonraki_kelime", true)
    var autocorrect by Flag("otomatik_duzelt", true)
    var autoCaps by Flag("buyuk_harf", true)
    var doubleSpace by Flag("cift_bosluk", true)
    var emojiHints by Flag("emoji_onerisi", true)
    var learn by Flag("ogren", true)

    var glide by Flag("kaydirma", true)
    var glideTrail by Flag("kaydirma_izi", true)
    var deleteSwipe by Flag("silme_kaydirma", true)

    var voice by Flag("sesle_yazma", true)
    var voiceOffline by Flag("ses_cevrimdisi", true)
    /** Kısık sesleri yok sayma: 0 kapalı, 1 düşük, 2 orta, 3 yüksek. */
    var voiceGate by Num("ses_kapisi", 2)
    /** Arka planla kullanıcının sesi arasında ölçülmüş sınır, dBFS; 0 ölçülmedi. */
    var voiceLimit by Num("ses_siniri", 0)
    /** Açılış tınısının düzeyi, yüzde. */
    var voiceSound by Num("ses_tini", 15)
    var voicePunctuation by Flag("ses_noktalama", false)

    var kitchen by Flag("emoji_birlestirme", true)
    var tone by Text("ten", "")
    var toneAll by Num("ten_hepsi", 0)
    var recentEmoji by Text("son_emojiler", "")

    var clipboard by Flag("pano", true)
    var clipChip by Flag("pano_onerisi", true)

    var height by Num("yukseklik", 100)
    var hand by Num("tek_el", 0)
    var floating by Flag("kayan", false)
    var floatX by Num("kayan_x", 50)
    var floatY by Num("kayan_y", 60)

    var tools by Text("araclar", "")
    var pinned by Text("sabit_araclar", "")

    var from by Text("ceviri_kaynak", "tr")
    var to by Text("ceviri_hedef", "en")
    var recentTranslate by Text("ceviri_son", "tr en zh")
    var autoUpdate by Flag("guncelleme_denetle", true)

    val languageList get() = languages.split(' ').filter { it.isNotEmpty() }
}
