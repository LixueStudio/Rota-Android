package com.rota.browser

import android.annotation.SuppressLint
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

object Voice {
    private fun intent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH).putExtra(RecognizerIntent.EXTRA_LANGUAGE, Tr.locale.toLanguageTag())
    fun available(act: BrowserActivity) = intent().resolveActivity(act.packageManager) != null
    fun ask(act: BrowserActivity, f: (String) -> Unit) {
        act.forResult(intent()) { _, d -> d?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(f) }
    }
}

/** Typing an address or a search: suggestions grow from the box, the best one next to it. */
@SuppressLint("ViewConstructor")
class OmniLayer(act: BrowserActivity, private val start: String?) : Layer(act) {
    override val view: LinearLayout = column(act)
    private val low = Prefs.barBottom
    private val box = act.input("Ara veya adres yaz", start ?: "")
    private val list = column(act)
    private val scroll = ScrollView(act)
    private val clear: ImageView
    private var version = 0

    private class Hit(val icon: String, val title: String, val sub: String?, val go: String, val fill: String? = null, val action: (() -> Unit)? = null)

    init {
        view.setBackgroundColor(Theme.bg)
        box.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        box.imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI or if (act.isPrivate) EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else 0
        box.background = null
        box.setPadding(act.dp(16), 0, act.dp(4), 0)
        box.setSelectAllOnFocus(true)
        box.setOnEditorActionListener { _, _, _ -> go(box.text.toString()); true }
        clear = act.iconButton("close", "Temizle", Theme.muted, 12) { box.setText("") }
        val bar = row(act) {
            background = rounded(Theme.bar, dp(25).toFloat(), Theme.accent, dp(1.5f))
            addView(box, lp(0, MATCH, 1f))
            addView(clear, lp(dp(44), dp(48)))
        }
        scroll.addView(column(act) {
            gravity = if (low) Gravity.BOTTOM else Gravity.TOP
            addView(list, lp(MATCH, WRAP))
        })
        scroll.isFillViewport = true
        scroll.isVerticalScrollBarEnabled = false
        list.setPadding(act.dp(8), act.dp(8), act.dp(8), act.dp(8))
        val barLp = lp(MATCH, act.dp(50), l = act.dp(10), r = act.dp(10), t = act.dp(4), b = act.dp(8))
        if (!low) view.addView(bar, barLp)
        view.addView(scroll, lp(MATCH, 0, 1f))
        if (low) view.addView(bar, barLp)
        scroll.setOnTouchListener { _, _ -> false }
        list.setOnClickListener { back() }
        box.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable) = update()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
        })
        update()
    }

    override fun enter() {
        view.alpha = 0f
        view.animate().alpha(1f).setDuration(130).start()
    }

    override fun leave(end: () -> Unit) {
        view.animate().alpha(0f).setDuration(110).withEndAction(end).start()
    }

    override fun shown() {
        box.showKeyboard()
        box.selectAll()
    }

    private fun go(text: String) {
        if (text.isBlank()) return
        close()
        act.go(text)
    }

    private fun update() {
        val v = ++version
        val q = box.text.toString().trim()
        clear.visibility = if (box.text.isEmpty()) View.INVISIBLE else View.VISIBLE
        val untouched = q.isEmpty() || q == start
        if (untouched) return show(idle())
        val first = ArrayList<Hit>()
        Urls.calc(q)?.let { r -> first += Hit("check", "= $r", t("Kopyalamak için dokun"), "", action = { close(); act.copy(r) }) }
        val rates = if (Convert.money(q)) Rates.now { if (v == version && open) update() } else null
        Convert.of(q, rates)?.let { r -> first += Hit("check", r.title, t("Kopyalamak için dokun"), "", action = { close(); act.copy(r.value) }) }
        act.tabs.firstOrNull { it != act.current && !it.home && (it.name.contains(q, true) || Urls.stripScheme(it.url).startsWith(q, true)) && q.length > 1 }?.let { x ->
            first += Hit("layers", x.name, t("Açık sekmeye geç"), "", action = { close(); act.select(x) })
        }
        val isUrl = Urls.isWeb(q) || Urls.looksLikeUrl(q)
        first += if (isUrl) Hit("globe", q, t("Adrese git"), q) else Hit("search", q, t("%s ile ara", Urls.engine.name), q)
        io {
            val marks = Db.it.bookmarks(q).take(3).map { Hit("star", it.title, Urls.stripScheme(it.url), it.url) }
            val hist = if (act.isPrivate) emptyList() else Db.it.match(q, 5).map { Hit("history", it.title, Urls.stripScheme(it.url), it.url) }
            val local = (marks + hist).distinctBy { it.go.trimEnd('/') }.take(5)
            ui {
                if (v != version) return@ui
                show(first + local)
                if (!isUrl && Prefs.suggestions && !act.isPrivate) ui(120) { if (v == version) io { remote(q, v, first, local) } }
            }
        }
    }

    private fun remote(q: String, v: Int, first: List<Hit>, local: List<Hit>) {
        val duck = Prefs.searchEngine == "duckduckgo"
        val u = if (duck) "https://duckduckgo.com/ac/?type=list&q=${Urls.enc(q)}" else "https://suggestqueries.google.com/complete/search?client=firefox&ie=utf-8&oe=utf-8&hl=${Tr.locale.language}&q=${Urls.enc(q)}"
        val c = Route.open(u)
        c.connectTimeout = 4000
        c.readTimeout = 4000
        val a = JSONArray(c.inputStream.bufferedReader().use { it.readText() }).getJSONArray(1)
        val hits = (0 until minOf(a.length(), 6)).map { a.getString(it) }.filter { !it.equals(q, true) }.map { Hit("search", it, null, it, fill = it) }
        ui { if (v == version) show(first + local.take(3) + hits) }
    }

    private fun idle(): List<Hit> {
        val out = ArrayList<Hit>()
        val t = act.current
        if (start != null && t != null && Urls.isWeb(t.url)) {
            out += Hit("copy", t("Adresi kopyala"), Urls.stripScheme(t.url), "", action = { close(); act.copy(Urls.clean(t.url) ?: t.url) })
            out += Hit("share", t("Paylaş"), null, "", action = { close(); act.share(Urls.clean(t.url) ?: t.url, t.name) })
        }
        // Only looks at whether there is text; the text itself is read when you tap the row.
        val cm = act.getSystemService(ClipboardManager::class.java)
        if (cm.hasPrimaryClip() && cm.primaryClipDescription?.let { it.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) || it.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML) } == true) {
            out += Hit("fill", t("Yapıştır ve git"), null, "", action = {
                val s = cm.primaryClip?.getItemAt(0)?.coerceToText(act)?.toString().orEmpty()
                go(Urls.findLink(s) ?: s.take(2000))
            })
        }
        if (!act.isPrivate) {
            val v = version
            io {
                val top = Db.it.top(5).map { Hit("history", it.title, Urls.stripScheme(it.url), it.url) }
                if (top.isNotEmpty()) ui { if (v == version) show(out + top) }
            }
        }
        return out
    }

    private fun show(hits: List<Hit>) {
        list.removeAllViews()
        for (h in if (low) hits.reversed() else hits) {
            val fill = h.fill?.let { f -> act.iconButton("fill", "Kutuya yaz", Theme.muted, 13) { box.setText(f); box.setSelection(f.length) } }
            val r = act.listRow(h.icon, h.title, h.sub, trailing = fill)
            fill?.layoutParams = lp(act.dp(46), act.dp(46))
            r.minimumHeight = act.dp(50)
            r.setOnClickListener { h.action?.invoke() ?: go(h.go) }
            list.addView(r, lp(MATCH, WRAP))
        }
        if (low) scroll.post { scroll.fullScroll(View.FOCUS_DOWN); box.requestFocus() }
    }
}
