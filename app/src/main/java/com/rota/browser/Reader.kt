package com.rota.browser

import android.annotation.SuppressLint
import android.graphics.Color
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONObject
import org.json.JSONTokener
import java.util.Locale

/** Reader view. Mozilla's Readability finds the article; it is shown with scripts switched off. */
object Reader {
    /** The article on a page, or null when there is none. */
    fun parse(tab: Tab, f: (JSONObject?) -> Unit) {
        val lib = App.it.assets.open("readability.js").bufferedReader().use { it.readText() }
        tab.js("(()=>{try{$lib\n;const a=new Readability(document.cloneNode(true)).parse();return a?JSON.stringify({title:a.title,byline:a.byline,site:a.siteName,lang:a.lang||document.documentElement.lang,content:a.content,text:a.textContent}):''}catch(e){return ''}})()") { raw ->
            val s = JSONTokener(raw).nextValue() as? String ?: ""
            val o = if (s.isEmpty()) null else try { JSONObject(s) } catch (e: Exception) { null }
            f(o?.takeIf { it.optString("text").trim().length >= 200 })
        }
    }

    fun open(act: BrowserActivity) {
        val tab = act.current ?: return
        if (tab.web == null) return
        parse(tab) { o -> if (o == null) act.toast(t("Bu sayfada okunacak bir yazı bulunamadı")) else ReaderLayer(act, tab.url, o).show() }
    }
}

@SuppressLint("ViewConstructor", "SetJavaScriptEnabled")
class ReaderLayer(act: BrowserActivity, private val url: String, private val a: JSONObject) : Layer(act) {
    override val view: LinearLayout = column(act)
    private val web = WebView(act)
    private val bar = row(act)
    private lateinit var speakBtn: ImageView
    private var tts: TextToSpeech? = null
    private var parts: List<String> = emptyList()
    private var at = 0
    private var speaking = false

    private class Look(val bg: String, val text: String, val muted: String)

    private val look: Look
        get() = when (Prefs.readerTheme) {
            "sepia" -> Look("#f4ecd8", "#5b4636", "#8a7660")
            "dark" -> Look("#1a1a1d", "#dedcd6", "#8e8b84")
            "light" -> Look("#fbf8f1", "#2b2a26", "#7a766b")
            else -> if (Theme.dark) Look("#1a1a1d", "#dedcd6", "#8e8b84") else Look("#fbf8f1", "#2b2a26", "#7a766b")
        }

    init {
        web.settings.apply {
            javaScriptEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            textZoom = Prefs.readerSize
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val u = r.url.toString()
                if (Urls.isWeb(u)) { close(); act.open(u) }
                return true
            }

            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? =
                if (!r.isForMainFrame && Shields.blocks(r, url)) Shields.empty(r) else null
        }
        view.addView(bar, lp(MATCH, act.dp(56)))
        view.addView(web, lp(MATCH, 0, 1f))
        draw()
    }

    override fun back() = close()

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")

    private fun draw() {
        val l = look
        val bg = Color.parseColor(l.bg)
        val ink = Color.parseColor(l.text)
        view.setBackgroundColor(bg)
        web.setBackgroundColor(bg)
        bar.removeAllViews()
        bar.setPadding(act.dp(4), 0, act.dp(4), 0)
        fun b(icon: String, name: String, f: () -> Unit) = act.iconButton(icon, name, ink, 12, f).also { bar.addView(it, lp(act.dp(48), act.dp(48))) }
        b("back", "Geri") { close() }
        bar.addView(View(act), lp(0, 1, 1f))
        speakBtn = b(if (speaking) "pause" else "volume", "Sesli oku") { speak() }
        b("textsize", "Yazı ayarları") { options() }
        b("share", "Paylaş") { act.share(url, a.optString("title")) }

        val words = a.optString("text").trim().split(Regex("\\s+")).size
        val by = listOf(a.optString("byline").takeIf { it != "null" }.orEmpty(), a.optString("site").takeIf { it != "null" }?.ifEmpty { null } ?: Urls.shortHost(url), t("%s dk okuma", maxOf(1, Math.round(words / 220f)))).filter { it.isNotBlank() }
        val font = if (Prefs.readerSans) "system-ui,sans-serif" else "Georgia,'Noto Serif',serif"
        // No scripts run here (JavaScript is off and the policy below forbids them too).
        val html = """<!doctype html><html lang="${esc(a.optString("lang"))}"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src https: http: data:; media-src https: http:; style-src 'unsafe-inline'">
<style>body{margin:0 auto;max-width:44rem;padding:12px 22px 90px;background:${l.bg};color:${l.text};font:17px/1.7 $font;overflow-wrap:break-word}
h1{font:700 1.55em/1.25 system-ui,sans-serif;margin:.2em 0 .35em}h2,h3,h4{font-family:system-ui,sans-serif;line-height:1.3}.by{color:${l.muted};font:14px system-ui,sans-serif;margin-bottom:26px}
img,video,figure,svg{max-width:100%;height:auto;margin-left:0;margin-right:0;border-radius:10px}figcaption{color:${l.muted};font-size:.85em}a{color:#8b5cf6}pre,table{overflow:auto;display:block;max-width:100%}pre{padding:12px;border-radius:10px;background:rgba(128,128,128,.14);font-size:.82em}
blockquote{margin:1em 0;padding-left:1em;border-left:3px solid ${l.muted};color:${l.muted}}iframe,form,input,button{display:none}</style></head>
<body><h1>${esc(a.optString("title"))}</h1><div class="by">${esc(by.joinToString(" · "))}</div>${a.optString("content")}</body></html>"""
        web.loadDataWithBaseURL(url, html, "text/html", "utf-8", null)
    }

    private fun options() = Sheet(act, t("Yazı ayarları")) {
        val size = act.label("%${Prefs.readerSize}", 15).apply { gravity = Gravity.CENTER }
        fun step(d: Int) {
            Prefs.readerSize = (Prefs.readerSize + d).coerceIn(80, 220)
            web.settings.textZoom = Prefs.readerSize
            size.text = "%${Prefs.readerSize}"
        }
        add(row(act) {
            addView(act.button("A−", false) { step(-10) }, lp(0, dp(46), 1f))
            addView(size, lp(dp(84), WRAP))
            addView(act.button("A+", false) { step(10) }, lp(0, dp(46), 1f))
        }, t = 4, b = 12)
        add(row(act) {
            for ((id, name) in listOf("auto" to "Otomatik", "light" to "Açık", "sepia" to "Sepya", "dark" to "Koyu"))
                addView(act.button(name, Prefs.readerTheme == id) { Prefs.readerTheme = id; done { draw() } }.apply { textSize = 13.5f; setPadding(0, 0, 0, 0) }, lp(0, dp(42), 1f, l = dp(3), r = dp(3)))
        }, b = 8)
        switch("textsize", t("Düz yazı tipi"), null, Prefs.readerSans) { Prefs.readerSans = it; draw() }
    }.show()

    // ---------------------------------------------------------------- read aloud with the phone's own voice
    private fun speak() {
        if (speaking) return pause()
        speaking = true
        speakBtn.icon("pause", Color.parseColor(look.text))
        if (tts != null) return say()
        parts = (listOf(a.optString("title")) + a.optString("text").split('\n')).map { it.trim() }.filter { it.isNotEmpty() }.flatMap { p -> if (p.length < 900) listOf(p) else p.split(Regex("(?<=[.!?…])\\s+")).chunked(5).map { it.joinToString(" ") } }
        tts = TextToSpeech(act) { st ->
            ui {
                val e = tts ?: return@ui
                val lang = a.optString("lang").substringBefore('-').ifEmpty { Tr.locale.language }
                if (st != TextToSpeech.SUCCESS || e.setLanguage(Locale.forLanguageTag(lang)) < 0) {
                    pause()
                    act.toast(t("Telefonunda bu dil için ses yok"))
                    return@ui
                }
                e.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String) = Unit
                    override fun onDone(id: String) = ui { if (speaking && id == at.toString()) { at++; say() } }
                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String) = onDone(id)
                })
                say()
            }
        }
    }

    private fun say() {
        if (at >= parts.size) {
            at = 0
            return pause()
        }
        tts?.speak(parts[at].take(TextToSpeech.getMaxSpeechInputLength() - 1), TextToSpeech.QUEUE_FLUSH, null, at.toString())
    }

    private fun pause() {
        speaking = false
        tts?.stop()
        speakBtn.icon("volume", Color.parseColor(look.text))
    }

    override fun closed() {
        tts?.shutdown()
        tts = null
        ui(300) { web.destroy() }
    }
}
