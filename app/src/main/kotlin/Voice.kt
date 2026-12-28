package io.github.orkuntarlaci.klavye

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.media.AudioFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log

/**
 * Sesle yazma. Gecikmeyi düşüren üç şey: tanıyıcı klavye açılırken önceden bağlanır, konuşma telefonda çözülür
 * ve kelimeler cümle bitmeden, tanındıkça yazıya geçer.
 */
class Voice(private val context: Context, private val out: Out) {
    interface Out {
        fun onVoiceText(text: String, final: Boolean)
        fun onVoiceState(on: Boolean, message: String?)
        fun onVoiceLevel(level: Float)
    }

    private var recognizer: SpeechRecognizer? = null
    private var local = false
    private var tag = ""
    var on = false
        private set
    private var asked = 0L
    private var retries = 0
    private var heard = false
    private var mic: Mic? = null
    /** Tanıyıcı sesi bizden almayı reddederse mikrofonu kendisi açar. */
    private var ours = Build.VERSION.SDK_INT >= 33
    private val main = Handler(Looper.getMainLooper())

    val allowed get() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun intent(tag: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, Prefs.voiceOffline)
        // Varsayılanı açıktır ve küfürleri yıldızlar; söylenen olduğu gibi yazılsın.
        if (Build.VERSION.SDK_INT >= 33) putExtra(RecognizerIntent.EXTRA_MASK_OFFENSIVE_WORDS, false)
        val m = mic
        if (m != null && Build.VERSION.SDK_INT >= 33) {
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, m.source)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, Mic.RATE)
            putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
            if (Prefs.voicePunctuation) putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_LATENCY)
            return@apply
        }
        // Kısa duraksamada oturum kapanmasın: konuşma parça parça ama kesintisiz yazılır.
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 6000)
        putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS)
        if (Prefs.voicePunctuation) putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_LATENCY)
    }

    private fun create(): SpeechRecognizer? {
        recognizer?.let { return it }
        local = Prefs.voiceOffline && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        val google = ComponentName("com.google.android.tts", "com.google.android.apps.speech.tts.googletts.service.GoogleTTSRecognitionService")
        val hasGoogle = runCatching { context.packageManager.getServiceInfo(google, 0) }.isSuccess
        val r = when {
            hasGoogle -> SpeechRecognizer.createSpeechRecognizer(context, google)
            local -> SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            SpeechRecognizer.isRecognitionAvailable(context) -> SpeechRecognizer.createSpeechRecognizer(context)
            else -> return null
        }
        r.setRecognitionListener(Listener().also { listener = it })
        recognizer = r
        return r
    }

    /** Mikrofona basılmadan önce tanıyıcıyı ayağa kaldırır; dinleme başlatmaz. */
    fun warm(tag: String) {
        if (!Prefs.voice || !allowed || on || Build.VERSION.SDK_INT < 33) return
        val r = create() ?: return
        if (this.tag == tag) return
        this.tag = tag
        runCatching {
            r.checkRecognitionSupport(intent(tag), context.mainExecutor, object : RecognitionSupportCallback {
                override fun onSupportResult(support: RecognitionSupport) {
                    val base = tag.substringBefore('-')
                    fun has(l: List<String>) = l.any { it.equals(tag, true) || it.substringBefore('-') == base }
                    Log.i(TAG, "Ses: $tag telefonda=${has(support.installedOnDeviceLanguages)} indirilebilir=${has(support.supportedOnDeviceLanguages)}")
                    if (Prefs.voiceOffline && !has(support.installedOnDeviceLanguages) && !has(support.pendingOnDeviceLanguages) && has(support.supportedOnDeviceLanguages)) download(tag)
                }
                override fun onError(error: Int) { Log.w(TAG, "Ses desteği sorulamadı: $error") }
            })
        }.onFailure { Log.w(TAG, "Ses desteği sorulamadı", it) }
    }

    private fun download(tag: String) {
        if (Build.VERSION.SDK_INT >= 34) recognizer?.triggerModelDownload(intent(tag), context.mainExecutor, object : ModelDownloadListener {
            override fun onProgress(completedPercent: Int) {}
            override fun onSuccess() { Log.i(TAG, "Ses modeli indi: $tag") }
            override fun onScheduled() {}
            override fun onError(error: Int) { Log.w(TAG, "Ses modeli inmedi: $error") }
        }) else if (Build.VERSION.SDK_INT >= 33) recognizer?.triggerModelDownload(intent(tag))
    }

    fun start(tag: String) {
        if (!allowed) {
            context.open(Intent(context, MicActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS))
            return
        }
        val r = create() ?: return out.onVoiceState(false, "Telefonda konuşma tanıma hizmeti yok")
        this.tag = tag
        on = true
        retries = 0
        Chime.play(Prefs.voiceSound)
        listen(r)
        out.onVoiceState(true, null)
    }

    private fun listen(r: SpeechRecognizer) {
        asked = SystemClock.elapsedRealtime()
        heard = false
        mic?.stop()
        mic = null
        if (ours) {
            val m = Mic(Prefs.voiceGate, Prefs.voiceSound > 0, { l -> main.post { if (on) out.onVoiceLevel(l) } }, { main.post { stop() } })
            if (m.start()) mic = m else ours = false
        }
        runCatching { r.startListening(intent(tag)) }.onFailure { Log.w(TAG, "Dinleme başlamadı", it); stop("Dinleme başlatılamadı") }
    }

    /** Süren cümleyi bırakıp yeniden dinler. Tanıyıcı baştan kurulur ki eski cümlenin geciken sonucu gelmesin. */
    fun again() {
        if (!on) return
        listener = null
        recognizer?.destroy()
        recognizer = null
        retries = 0
        create()?.let(::listen) ?: stop()
    }

    fun stop(message: String? = null) {
        if (!on) return
        on = false
        mic?.stop()
        mic = null
        recognizer?.cancel()
        out.onVoiceState(false, message)
    }

    fun close() {
        on = false
        mic?.stop()
        mic = null
        recognizer?.destroy()
        recognizer = null
        tag = ""
    }

    private fun Bundle.text() = getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    private var listener: Listener? = null

    private inner class Listener : RecognitionListener {
        private val on get() = this@Voice.on && listener === this
        override fun onReadyForSpeech(params: Bundle?) { Log.i(TAG, "Ses: dinliyor, ${SystemClock.elapsedRealtime() - asked} ms") }
        override fun onBeginningOfSpeech() { Log.i(TAG, "Ses: konuşma başladı, ${SystemClock.elapsedRealtime() - asked} ms") }
        override fun onRmsChanged(rms: Float) { if (on && mic == null) out.onVoiceLevel(((rms + 2) / 12).coerceIn(0f, 1f)) }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(type: Int, params: Bundle?) {}
        override fun onPartialResults(results: Bundle) {
            if (!on) return
            val t = results.text()
            if (t.isEmpty()) return
            if (!heard) { heard = true; Log.i(TAG, "Ses: ilk yazı, ${SystemClock.elapsedRealtime() - asked} ms, konuşmadan ${mic?.let { SystemClock.elapsedRealtime() - it.spokeAt } ?: -1} ms sonra") }
            retries = 0
            out.onVoiceText(t, false)
        }
        override fun onSegmentResults(results: Bundle) { if (on) { out.onVoiceText(results.text(), true); heard = false } }
        override fun onEndOfSegmentedSession() { if (on) recognizer?.let(::listen) }
        override fun onResults(results: Bundle?) {
            if (!on) return
            out.onVoiceText(results?.text().orEmpty(), true)
            recognizer?.let(::listen)
        }
        override fun onError(error: Int) {
            if (!on) return
            Log.i(TAG, "Ses hatası $error")
            if (mic != null && (error == SpeechRecognizer.ERROR_AUDIO || error == SpeechRecognizer.ERROR_CLIENT)) {
                ours = false
                recognizer?.destroy(); recognizer = null
                create()?.let(::listen)
                return
            }
            when (error) {
                // Sessizlik: iki kez daha dinler, sonra mikrofonu kapatır.
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> if (retries++ < 2) recognizer?.let(::listen) else stop()
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> if (retries++ < 2) {
                    recognizer?.destroy(); recognizer = null
                    create()?.let(::listen)
                } else stop("Ses hizmeti yanıt vermiyor")
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> stop("Mikrofon izni gerekli")
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> stop("Bu dilde sesle yazma yok")
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> { download(tag); stop("Ses dili indiriliyor") }
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> stop("Bağlantı yok")
                else -> stop("Ses alınamadı")
            }
        }
    }
}

/** Klavye hizmeti izin soramadığı için mikrofon iznini bu saydam ekran sorar. */
class MicActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (state == null) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
    }
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        if (results.firstOrNull() == PackageManager.PERMISSION_DENIED && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO))
            open(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)))
        finish()
    }
}
