@file:Suppress("DEPRECATION")
package io.github.orkuntarlaci.klavye

import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.app.assist.AssistStructure
import android.content.Intent
import android.os.Bundle
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.InlinePresentation
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.util.Log
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.webkit.WebView
import android.widget.RemoteViews
import androidx.autofill.inline.v1.InlineSuggestionUi

/** Yalnız deneme derlemesinde: parola yöneticisi önerilerini gerçek kasa olmadan sınar. */
class FakeVault : AutofillService() {
    @SuppressLint("RestrictedApi")
    override fun onFillRequest(request: FillRequest, cancel: CancellationSignal, callback: FillCallback) {
        val ids = ArrayList<Pair<AutofillId, Boolean>>()
        fun walk(n: AssistStructure.ViewNode) {
            val type = n.htmlInfo?.attributes?.firstOrNull { it.first == "type" }?.second
            if (n.htmlInfo?.tag == "input") n.autofillId?.let { ids += it to (type == "password") }
            for (i in 0 until n.childCount) walk(n.getChildAt(i))
        }
        val s = request.fillContexts.last().structure
        for (i in 0 until s.windowNodeCount) walk(s.getWindowNodeAt(i).rootViewNode)
        val spec = request.inlineSuggestionsRequest?.inlinePresentationSpecs?.firstOrNull()
        Log.i(TAG, "Kasa: ${ids.size} alan, klavye önerisi istendi=${spec != null}")
        if (ids.isEmpty() || spec == null) return callback.onSuccess(null)
        val open = PendingIntent.getActivity(this, 0, Intent(this, LoginActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val out = FillResponse.Builder()
        listOf("Bitwarden" to "deneme@ornek.com", "Kasam" to "Kasaya git").forEach { (a, b) ->
            val slice = InlineSuggestionUi.newContentBuilder(open).setTitle(a).setSubtitle(b).build().slice
            val set = Dataset.Builder(RemoteViews(packageName, android.R.layout.simple_list_item_1).apply { setTextViewText(android.R.id.text1, a) })
                .setInlinePresentation(InlinePresentation(slice, spec, false))
            ids.forEach { (id, secret) -> set.setValue(id, AutofillValue.forText(if (secret) "deneme" else b)) }
            out.addDataset(set.build())
        }
        callback.onSuccess(out.build())
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) = callback.onSuccess()
}

class LoginActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val web = WebView(this)
        setContentView(web)
        web.loadDataWithBaseURL("https://ornek.test/", """<meta name=viewport content="width=device-width"><body style="padding:120px 24px;font-size:20px">
            <form>Kullanıcı adı<br><input name=username type=text autocomplete=username style="font-size:22px;width:90%"><br><br>
            Parola<br><input name=password type=password autocomplete=current-password style="font-size:22px;width:90%"></form>""", "text/html", "utf-8", null)
    }
}

/** Çeviri uygulaması gibi davranır: düğme alanın dilini değiştirip klavyeye bildirir. */
class HintActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val field = android.widget.EditText(this).apply { hint = "Metin çevirin"; setSingleLine(false) }
        setContentView(android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(40, 200, 40, 0)
            addView(field)
            // Mesaj uygulaması gibi: klavyeden gelen resmi gösterir.
            val picture = android.widget.ImageView(context)
            field.setOnReceiveContentListener(arrayOf("image/*")) { _, got ->
                got.clip.getItemAt(0).uri?.let { picture.setImageURI(it); null } ?: got
            }
            addView(picture, android.widget.LinearLayout.LayoutParams(400, 400))
            addView(android.widget.LinearLayout(context).apply {
                for (l in listOf("tr", "en", "zh-CN", "ru", "iw")) addView(android.widget.Button(context).apply {
                    text = l
                    setOnClickListener {
                        field.imeHintLocales = android.os.LocaleList.forLanguageTags(l)
                        getSystemService(android.view.inputmethod.InputMethodManager::class.java).restartInput(field)
                    }
                }, android.widget.LinearLayout.LayoutParams(0, -2, 1f))
            })
        })
        field.requestFocus()
    }
}
