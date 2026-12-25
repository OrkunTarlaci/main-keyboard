package io.github.orkuntarlaci.klavye

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Kısık arka plan sesini ayıklar. Ses iki ölçüye bakılarak geçer: yeterince yüksek mi ve az önce konuşan kişiden
 * çok daha kısık mı. Kapı açılınca son 400 ms de gönderilir, kelimenin başı kesilmez.
 * [deaf]: açılış tınısı sürerken kapıyı kapalı tutan parça sayısı; o arada söylenen de bekletilip gönderilir.
 * [limit]: kişiye göre ölçülmüş sınır (dBFS); 0 ise ölçülmemiştir ve sabit sınır kullanılır.
 */
class Gate(private val strength: Int, private var deaf: Int = 0, limit: Int = 0, private val emit: (ShortArray) -> Unit) {
    private val floor = if (limit < 0 && strength > 0) limit + floatArrayOf(0f, -4f, 0f, 3f)[strength] else floatArrayOf(-200f, -46f, -34f, -27f)[strength]
    private val range = floatArrayOf(300f, 22f, 15f, 10f)[strength]
    private val waiting = ArrayDeque<ShortArray>()
    private var peak = -100f
    private var hits = 0
    private var hang = 0
    val open get() = strength == 0 || hang > 0

    /** 20 ms'lik parça; dönen değer ses düzeyi (dBFS). */
    fun push(frame: ShortArray): Float {
        val db = loudness(frame)
        if (strength == 0) { emit(frame); return db }
        if (db > max(floor, peak - range)) hits++ else hits = 0
        if (deaf > 0) { deaf--; hits = 0 }
        if (hits >= 2) {
            hang = HANG
            peak = max(peak, db)
        } else if (hang > 0) hang--
        peak -= .03f
        waiting += frame
        if (hang > 0) { while (waiting.isNotEmpty()) emit(waiting.removeFirst()) }
        else while (waiting.size > KEEP) emit(waiting.removeFirst().also { f -> for (i in f.indices) f[i] = (f[i] / 64).toShort() })
        return db
    }

    private companion object { const val HANG = 18; const val KEEP = 20 }
}

fun loudness(frame: ShortArray): Float {
    var sum = 0.0
    for (s in frame) sum += s.toDouble() * s
    return (20 * log10(sqrt(sum / frame.size) / 32768 + 1e-6)).toFloat()
}

/**
 * Arka plan ile konuşanın arasına sınır koyar (dBFS). Ses arka plandan ayrılmıyorsa 0.
 * İkisinin de yüksek anlarına bakılır: arka planın en yükseğinin üstünde, konuşmanın gövdesinin altında kalmalı.
 */
fun voiceLimit(background: List<Float>, speech: List<Float>): Int {
    if (background.size < 50 || speech.size < 50) return 0
    val low = background.sorted()[background.size * 98 / 100]
    val voice = speech.sorted()[speech.size * 9 / 10]
    if (voice < -50f || voice - low < 4f) return 0
    return (low + min((voice - low) * .4f, 6f)).coerceAtLeast(voice - 14f).toInt()
}

/** Kısa süre dinleyip 20 ms'lik parçaların ses düzeyini verir; ses hiçbir yere yazılmaz. Arka planda çağrılmalı. */
@SuppressLint("MissingPermission")
fun listenLevels(ms: Int): List<Float> = runCatching {
    val frame = ShortArray(Mic.FRAME)
    val record = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Mic.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Mic.FRAME * 20)
    val levels = ArrayList<Float>()
    try {
        record.startRecording()
        repeat(ms / 20) { if (record.read(frame, 0, frame.size) == frame.size) levels += loudness(frame) }
        record.stop()
    } finally { record.release() }
    levels.drop(5)
}.onFailure { Log.w(TAG, "Ses ölçülemedi", it) }.getOrDefault(emptyList())

/** Mikrofonu klavye dinler, ayıklanmış sesi tanıyıcıya boru hattıyla verir. */
class Mic(strength: Int, chime: Boolean, private val level: (Float) -> Unit, private val silent: () -> Unit) {
    private val pipe = ParcelFileDescriptor.createPipe()
    val source: ParcelFileDescriptor get() = pipe[0]
    @Volatile private var running = true
    /** Kapının son açıldığı an; gecikme ölçümü için. */
    @Volatile var spokeAt = 0L
        private set
    private val out = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
    private val bytes = ByteArray(FRAME * 2)
    private val gate = Gate(strength, if (chime) 17 else 0, Prefs.voiceLimit) { f ->
        for (i in f.indices) { bytes[2 * i] = f[i].toByte(); bytes[2 * i + 1] = (f[i].toInt() shr 8).toByte() }
        out.write(bytes)
    }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val size = max(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), FRAME * 2 * 10)
        val record = runCatching { AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size) }.getOrNull()
        if (record == null || record.state != AudioRecord.STATE_INITIALIZED) { record?.release(); stop(); return false }
        record.startRecording()
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
            var quiet = SystemClock.elapsedRealtime()
            var was = false
            var n = 0
            var loudest = -100f
            runCatching {
                while (running) {
                    val frame = ShortArray(FRAME)
                    var got = 0
                    while (got < FRAME && running) { val r = record.read(frame, got, FRAME - got); if (r <= 0) return@runCatching; got += r }
                    val db = gate.push(frame)
                    loudest = max(loudest, db)
                    val now = SystemClock.elapsedRealtime()
                    if (gate.open && !was) { spokeAt = now; Log.i(TAG, "Mikrofon: konuşma, ${db.toInt()} dB") }
                    was = gate.open
                    if (gate.open) quiet = now else if (now - quiet > 15_000) { silent(); return@runCatching }
                    if (++n % 4 == 0) level(if (gate.open) ((db + 55) / 40).coerceIn(0f, 1f) else 0f)
                }
            }
            Log.i(TAG, "Mikrofon kapandı, en yüksek ${loudest.toInt()} dB")
            runCatching { record.stop() }
            record.release()
            runCatching { out.close() }
        }, "mikrofon").start()
        return true
    }

    fun stop() {
        running = false
        runCatching { pipe[0].close() }
    }

    companion object { const val RATE = 16_000; const val FRAME = RATE / 50 }
}

/** Mikrofon açılış tınısı; düzeyi ayarlardan gelir, 0 ise hiç çalmaz. */
object Chime {
    fun play(volume: Int) {
        if (volume <= 0) return
        runCatching {
            val rate = 22_050
            val n = rate * 11 / 100
            val data = ShortArray(n) { i ->
                val t = i / rate.toDouble()
                val fade = min(1.0, min(i / 220.0, (n - i) / 1400.0))
                (sin(2 * PI * (if (i < n / 2) 587.0 else 880.0) * t) * fade * 9000).toInt().toShort()
            }
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(n * 2).build()
            track.write(data, 0, n)
            track.setVolume(volume / 100f)
            track.notificationMarkerPosition = n - 1
            track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                override fun onMarkerReached(t: AudioTrack) = t.release()
                override fun onPeriodicNotification(t: AudioTrack) {}
            })
            track.play()
        }
    }
}
