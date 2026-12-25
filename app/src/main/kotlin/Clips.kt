package io.github.orkuntarlaci.klavye

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

@Serializable
data class Clip(val text: String, val time: Long, val pinned: Boolean = false)

/** Pano geçmişi. Yalnız telefonda durur; sabitlenmeyenler bir saat sonra silinir, gizli işaretli olanlar hiç alınmaz. */
class Clips(private val app: App) {
    private val file = File(app.filesDir, "pano.json")
    private val manager = app.getSystemService(ClipboardManager::class.java)
    private var list: List<Clip> = emptyList()
    private var loaded = false
    /** Az önce kopyalanan: şeritte tek dokunuşla yapıştırılır. */
    var fresh: String? = null
        private set
    private var freshAt = 0L
    var changed: (() -> Unit)? = null

    private val listener = ClipboardManager.OnPrimaryClipChangedListener { read() }
    fun listen(on: Boolean) = if (on) manager.addPrimaryClipChangedListener(listener) else manager.removePrimaryClipChangedListener(listener)

    private fun read() {
        val clip = runCatching { manager.primaryClip }.getOrNull() ?: return
        if (clip.itemCount == 0 || clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true) { fresh = null; changed?.invoke(); return }
        val text = clip.getItemAt(0).text?.toString()?.takeIf { it.isNotBlank() } ?: return
        fresh = text
        freshAt = SystemClock.elapsedRealtime()
        if (Prefs.clipboard && app.unlocked && text.length < 20_000) {
            val all = all()
            list = listOf(Clip(text, System.currentTimeMillis(), all.find { it.text == text }?.pinned == true)) + all.filter { it.text != text }
            save()
        }
        changed?.invoke()
    }

    fun chip(): String? = fresh?.takeIf { Prefs.clipChip && SystemClock.elapsedRealtime() - freshAt < 90_000 }
    fun used() { fresh = null }

    fun all(): List<Clip> {
        if (!app.unlocked) return emptyList()
        if (!loaded) {
            loaded = true
            list = runCatching { if (file.exists()) json.decodeFromString(ListSerializer(Clip.serializer()), file.readText()) else emptyList() }
                .onFailure { Log.w(TAG, "Pano okunamadı", it) }.getOrDefault(emptyList())
        }
        val old = System.currentTimeMillis() - 60 * 60 * 1000
        val kept = list.filter { it.pinned || it.time > old }.let { l -> l.filter { it.pinned } + l.filter { !it.pinned }.take(40) }
        if (kept.size != list.size) { list = kept; save() }
        return list.sortedWith(compareByDescending<Clip> { it.pinned }.thenByDescending { it.time })
    }

    fun pin(clip: Clip) { list = list.map { if (it.text == clip.text) it.copy(pinned = !it.pinned, time = System.currentTimeMillis()) else it }; save() }
    fun remove(clip: Clip) { list = list.filter { it.text != clip.text }; save() }
    fun clear(all: Boolean = false) { all(); list = if (all) emptyList() else list.filter { it.pinned }; fresh = null; save() }

    private fun save() {
        val now = list
        app.slow.execute { runCatching { file.writeText(json.encodeToString(ListSerializer(Clip.serializer()), now)) }.onFailure { Log.w(TAG, "Pano yazılamadı", it) } }
    }
}
