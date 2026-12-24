package com.rota.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.view.ActionMode
import android.view.ContextThemeWrapper
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

class PageError(val url: String, val title: String, val text: String, val network: Boolean, val http: String? = null)

/** WebView that reports scrolling and pulling past the top of the page. */
@SuppressLint("ViewConstructor")
class RotaWeb(ctx: Context, private val tab: Tab) : WebView(ctx) {
    private var pullFrom = -1f
    val pageHeight get() = computeVerticalScrollRange()
    private var touching = false

    override fun onScrollChanged(l: Int, t: Int, ol: Int, ot: Int) {
        super.onScrollChanged(l, t, ol, ot)
        if (touching) tab.act.pageScrolled(tab, t, t - ot)
    }

    override fun onOverScrolled(scrollX: Int, scrollY: Int, clampedX: Boolean, clampedY: Boolean) {
        super.onOverScrolled(scrollX, scrollY, clampedX, clampedY)
        // Only reported when the page itself didn't use the movement (maps, inner lists).
        if (touching && clampedY && scrollY == 0 && pullFrom < 0) pullFrom = lastY
    }

    private var lastY = 0f
    private var downY = 0f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { touching = true; pullFrom = -1f; downY = e.y; lastY = e.y }
            MotionEvent.ACTION_POINTER_DOWN -> { pullFrom = -1f; touching = false; tab.act.pull(0f, false) }
            MotionEvent.ACTION_MOVE -> {
                lastY = e.y
                if (pullFrom >= 0 && lastY > downY) tab.act.pull(lastY - pullFrom, false)
            }
            MotionEvent.ACTION_UP -> { if (pullFrom >= 0) tab.act.pull(lastY - pullFrom, true); touching = false; pullFrom = -1f }
            MotionEvent.ACTION_CANCEL -> { tab.act.pull(0f, false); touching = false; pullFrom = -1f }
        }
        return super.onTouchEvent(e)
    }

    override fun onCreateInputConnection(o: EditorInfo): InputConnection? = super.onCreateInputConnection(o).also {
        if (tab.act.isPrivate) o.imeOptions = o.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
    }

    /** Rota's own entries in the menu of selected text. */
    override fun startActionMode(cb: ActionMode.Callback, type: Int): ActionMode? = super.startActionMode(object : ActionMode.Callback2() {
        private val own = listOf("Vurgula", "Çevir", "Not al")
        override fun onCreateActionMode(m: ActionMode, menu: Menu) = cb.onCreateActionMode(m, menu)
        override fun onPrepareActionMode(m: ActionMode, menu: Menu): Boolean {
            val r = cb.onPrepareActionMode(m, menu)
            // WebView fills the menu again each time; an editable box keeps its own menu.
            if (menu.findItem(FIRST) == null && hitTestResult.type != HitTestResult.EDIT_TEXT_TYPE) own.forEachIndexed { i, n -> menu.add(Menu.NONE, FIRST + i, 90 + i, t(n)) }
            return r
        }
        override fun onActionItemClicked(m: ActionMode, i: MenuItem): Boolean {
            if (i.itemId !in FIRST until FIRST + own.size) return cb.onActionItemClicked(m, i)
            tab.js("getSelection().toString()") { raw ->
                m.finish()
                (org.json.JSONTokener(raw).nextValue() as? String)?.trim()?.takeIf { it.isNotEmpty() }?.let { tab.act.selected(tab, i.itemId - FIRST, it) }
            }
            return true
        }
        override fun onDestroyActionMode(m: ActionMode) = cb.onDestroyActionMode(m)
        override fun onGetContentRect(m: ActionMode, v: View, r: android.graphics.Rect) { (cb as? ActionMode.Callback2)?.onGetContentRect(m, v, r) ?: super.onGetContentRect(m, v, r) }
    }, type)

    private companion object { const val FIRST = 0x52000 }
}

class Tab(val act: BrowserActivity, val id: String, var url: String = "", var title: String = "") {
    var web: RotaWeb? = null
        private set
    var icon: Bitmap? = null
    var thumb: Bitmap? = null
    var parent: String? = null // tab that opened this one, or "app" for another app
    var desktop = false
    var group: Group? = null
    var price: Price? = null // what a product page said it costs
    var error: PageError? = null
    var progress = 100
    var opening = false // window made by a page, address not known yet
    var popupOf: String? = null
    var saved: ByteArray? = null // WebView history of a sleeping tab
    var dirty = false // history changed since it was last written to disk
    var lastUsed = System.currentTimeMillis()
    val blocked = AtomicInteger()
    var secure = true

    @Volatile var page = "" // what request checks take as "the page"
    @Volatile private var typed = "" // host you asked for yourself (typed, bookmark…)
    private var link: Bridge.Link? = null
    private var fresh = true // nothing has been shown in this WebView yet
    private val seenKeys = HashSet<String>()
    private var gotIconFor = ""

    val home get() = url.isEmpty() && !opening
    val name: String get() = if (home) t("Yeni sekme") else title.ifEmpty { Urls.shortHost(url).ifEmpty { url } }

    // ---------------------------------------------------------------- the WebView
    @SuppressLint("SetJavaScriptEnabled")
    fun ensureWeb(): RotaWeb {
        web?.let { return it }
        val w = RotaWeb(ContextThemeWrapper(act, if (webDark()) R.style.WebDark else R.style.WebLight), this)
        web = w
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(true)
            if (act.isPrivate) cacheMode = WebSettings.LOAD_DEFAULT
        }
        fresh = true
        link = Bridge.link(w) { text, from, main, reply -> if (web === w) message(text, from, main, reply) }
        // In the background the system may take the page's process first; the tab reloads when you come back.
        w.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)
        applySettings()
        w.isVerticalScrollBarEnabled = true
        w.overScrollMode = View.OVER_SCROLL_NEVER
        w.setBackgroundColor(if (webDark()) Theme.bg else 0xffffffff.toInt())
        w.webViewClient = Client()
        w.webChromeClient = Chrome()
        w.setDownloadListener { u, ua, cd, mime, len -> act.downloads.ask(this, u, ua, cd, mime, len); shown() }
        w.setOnLongClickListener { act.pageMenu(this) }
        w.setFindListener { i, n, done -> if (done) act.findResult(i, n) }
        act.attach(this)
        return w
    }

    private val night get() = Prefs.nightMode && !Prefs.siteIn("nightOff", Urls.shortHost(url))
    private fun webDark() = Theme.dark || night

    /** The address bar goes back to the page that is really there (a download or a stopped load changes nothing). */
    private fun shown() {
        val u = web?.url ?: return
        if (error != null || opening || !Urls.isWeb(u) || u == url) return
        url = u
        page = u
        act.tabChanged(this)
    }

    private fun message(text: String, from: android.net.Uri, main: Boolean, reply: Reply) {
        val m = try { JSONObject(text) } catch (e: org.json.JSONException) { return }
        when (m.optString("t")) {
            "vget" -> if (main && !act.isPrivate) io { val at = Db.it.videoAt(m.getString("k")); if (at > 0) ui { reply.send(JSONObject().put("t", "vpos").put("k", m.getString("k")).put("at", at)) } }
            "vput" -> if (main && !act.isPrivate && Prefs.videoResume) io { Db.it.setVideo(m.getString("k").take(1500), m.getDouble("at")) }
            "card", "cardnew" -> { payment = true; act.forms.message(this, m, from, main, reply) }
            else -> if (!act.forms.message(this, m, from, main, reply) && !Drafts.message(act, this, m, main, reply)) act.logins.message(this, m, from, main, reply)
        }
    }

    /** Settings that can change while the page is open. */
    fun applySettings() {
        val w = web ?: return
        val s = w.settings
        s.userAgentString = userAgent(act, desktop)
        s.textZoom = Prefs.siteNumber("zoom", Urls.shortHost(url)).takeIf { it > 0 } ?: Prefs.textZoom
        link?.start(Bridge.script(this))
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, !Prefs.blockThirdPartyCookies)
        (w.context as ContextThemeWrapper).setTheme(if (webDark()) R.style.WebDark else R.style.WebLight)
        if (Build.VERSION.SDK_INT >= 33) {
            // Flipped once so WebView looks at the theme again.
            s.isAlgorithmicDarkeningAllowed = !night
            s.isAlgorithmicDarkeningAllowed = night
        } else if (Build.VERSION.SDK_INT >= 29) {
            @Suppress("DEPRECATION")
            s.forceDark = if (night) WebSettings.FORCE_DARK_ON else if (Theme.dark) WebSettings.FORCE_DARK_AUTO else WebSettings.FORCE_DARK_OFF
        }
    }

    /**
     * Opens an address. With [byPage] the page itself sent us there (we only corrected the address): then the
     * address bar keeps showing the old page until the new one has really arrived, or a page could put
     * another site's name above its own content.
     */
    fun load(raw: String, referer: String? = null, byPage: Boolean = false) {
        val u = Net.fix(raw)
        siteRules(u)
        if (!byPage || web == null) {
            url = u
            title = ""
            error = null
            opening = false
            saved = null
            page = u
            typed = Urls.host(u)
        }
        val h = HashMap<String, String>()
        if (Prefs.gpc) h["Sec-GPC"] = "1"
        if (referer != null) h["Referer"] = referer
        val w = ensureWeb()
        way(u) { if (web === w) w.loadUrl(u, h) }
        act.tabChanged(this)
    }

    /** Addresses at home are open only while you look at one of them. */
    private fun way(u: String, then: () -> Unit) = Route.house(Urls.isPrivateHost(Urls.host(u)) || act.current !== this && act.current?.let { Urls.isPrivateHost(Urls.host(it.url)) } == true, then)

    fun reload() { val w = web ?: return; way(url) { if (web === w) w.reload() } }

    /** Back (-1) or forward (1). */
    fun step(d: Int) {
        val w = web ?: return
        val l = w.copyBackForwardList()
        way(l.getItemAtIndex(l.currentIndex + d)?.url ?: url) { if (web === w) w.goBackOrForward(d) }
    }

    /** "Always open the desktop version of this site". True when the setting had to change. */
    private fun siteRules(u: String): Boolean {
        val want = Prefs.siteIn("desktopSites", Urls.shortHost(u))
        if (!want || desktop) return false
        desktop = true
        applySettings()
        return true
    }

    /** Brings a sleeping tab back with its history. */
    fun wake() {
        if (web != null || home) return
        val state = saved ?: act.session.readState(this)
        val w = ensureWeb()
        page = url
        saved = null
        way(url) {
            if (web !== w) return@way
            val ok = state != null && w.restoreState(Bundle().apply { putByteArray(STATE, state) }) != null
            if (!ok) load(url)
        }
    }

    /** A payment form or a card number was in this tab: what WebView remembers of its pages stays in memory and is never written to the disk. */
    var payment = false

    fun stateBytes(): ByteArray? {
        val w = web ?: return saved
        val b = Bundle()
        w.saveState(b)
        @Suppress("DEPRECATION")
        return b.getByteArray(STATE) ?: b.keySet().firstNotNullOfOrNull { b.get(it) as? ByteArray }
    }

    fun sleep() {
        if (web == null) return
        saved = stateBytes()
        destroyWeb()
    }

    fun destroyWeb() {
        val w = web ?: return
        web = null
        link = null
        act.detach(w)
        w.stopLoading()
        w.webChromeClient = null
        w.destroy()
        progress = 100
    }

    fun goHome() {
        destroyWeb()
        saved = null
        url = ""
        title = ""
        icon = null
        thumb = null
        error = null
        dirty = true
        blocked.set(0)
        act.tabChanged(this)
    }

    fun js(code: String, cb: ((String) -> Unit)? = null) = web?.evaluateJavascript(code) { r -> cb?.invoke(r ?: "null") }

    // ---------------------------------------------------------------- hiding what blocked ads leave behind
    private fun css(sel: List<String>) {
        if (sel.isEmpty()) return
        val text = JSONObject.quote(sel.joinToString("\n") { "$it{display:none!important}" })
        // A constructed sheet isn't subject to the page's own style rules (CSP).
        js("(()=>{try{const s=new CSSStyleSheet();s.replaceSync($text);document.adoptedStyleSheets=[...document.adoptedStyleSheets,s]}catch(e){}})()")
    }

    private fun hideForSite() {
        seenKeys.clear()
        val u = url
        io { Db.it.hidden(Urls.host(u)).filter { Zap.ok(it) }.let { if (it.isNotEmpty()) ui { if (u == url) css(it) } } }
        if (!Shields.active(url)) return
        Shields.filters?.let { css(it.siteSelectors(Urls.host(url))) }
    }

    fun hideGeneric() {
        val u = url
        if (web == null || !Shields.active(u)) return
        js(COLLECT) { r ->
            val f = Shields.filters
            if (r.length < 3 || f == null || u != url) return@js
            val a = try { JSONArray(r) } catch (e: Exception) { return@js }
            val new = ArrayList<String>()
            for (i in 0 until a.length()) a.optString(i).let { if (seenKeys.add(it)) new.add(it) }
            if (new.isNotEmpty()) css(f.genericSelectors(Urls.host(u), new))
        }
    }

    // ---------------------------------------------------------------- page events
    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
            val u = r.url.toString()
            if (!r.isForMainFrame) return !Urls.isWeb(u) && !u.startsWith("about:") && !u.startsWith("data:") && !u.startsWith("blob:")
            if (Urls.isWeb(u)) {
                popupOf?.let { from ->
                    popupOf = null
                    if (Shields.blocksPopup(u, from)) {
                        ui { act.closeTab(this@Tab, undo = false); act.toast(t("Reklam penceresi engellendi")) }
                        return true
                    }
                }
                val from = Urls.host(v.url)
                if (homeNet(u, from)) {
                    act.warn(t("Ev ağındaki bir cihaz açılsın mı?"), t("%s seni ev ağındaki %s adresine göndermek istiyor. Bunu sen istemediysen açma.", Urls.shortHost(v.url), Urls.host(u)), "Aç") { load(u) }
                    return true
                }
                val fixed = Net.fix(u)
                if (!siteRules(fixed) && fixed == u) return false
                load(fixed, v.url, byPage = true)
                return true
            }
            if (u.startsWith("about:") || u.startsWith("blob:") || u.startsWith("data:") || u.startsWith("javascript:")) return false
            act.external(u, this@Tab, r.hasGesture())
            return true
        }

        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
            if (r.isForMainFrame) {
                val u = r.url.toString()
                // Forms sent to the modem or printer don't pass shouldOverrideUrlLoading.
                if (homeNet(u, Urls.host(page))) return Net.stop(t("Ev ağı korundu"), t("Bir sayfa, ev ağındaki %s cihazına gizlice veri göndermek istedi.", r.url.host ?: ""))
                page = u
                if (Focus.blocks(r.url.host ?: "")) return Net.stop(t("Odak modu açık"), t("%s, %s dakika daha kapalı. İstersen Menü → Araçlar → Odak modu’ndan bitirebilirsin.", r.url.host ?: "", Focus.left))
                if (Kid.adult(r.url.host ?: "")) return Net.stop(t("Bu site kapalı"), t("%s çocuk modunda açılmıyor.", r.url.host ?: ""))
                return null
            }
            if (!Shields.blocks(r, page)) return null
            blocked.incrementAndGet()
            act.countBlocked()
            return Shields.empty(r)
        }

        /** A page from the internet leading to something at home that you didn't ask for. */
        private fun homeNet(u: String, from: String): Boolean {
            val h = Urls.host(u)
            return Prefs.lanGuard && from.isNotEmpty() && h != typed && Urls.isPrivateHost(h) && !Urls.isPrivateHost(from)
        }

        override fun onPageStarted(v: WebView, u: String, favicon: Bitmap?) {
            opening = false
            if (Urls.isWeb(u)) page = u
            val moved = Urls.host(u) != Urls.host(url)
            if (moved) icon = null
            url = u
            error = null
            secure = u.startsWith("https://") && Urls.host(u) !in Net.sslOk
            blocked.set(0)
            price = null
            if (moved || fresh) applySettings()
            fresh = false
            act.logins.hide()
            // An old WebView has no "before the page's own scripts": as early as possible then.
            if (!Bridge.early) js(Bridge.script(this@Tab))
            act.tabChanged(this@Tab)
        }

        override fun onPageCommitVisible(v: WebView, u: String) {
            // Dark only while waiting: pages that set no background expect white paper.
            v.setBackgroundColor(if (night) Theme.bg else 0xffffffff.toInt())
            hideForSite()
            hideGeneric()
            Marks.show(this@Tab)
            Sponsor.check(this@Tab)
            ui(900) { hideGeneric() }
            ui(2600) { hideGeneric() }
        }

        override fun onPageFinished(v: WebView, u: String) {
            hideGeneric()
            dirty = true
            act.tabChanged(this@Tab)
            act.gemini.pageReady(this@Tab)
            act.logins.pageReady(this@Tab)
            Prices.look(this@Tab)
        }

        override fun doUpdateVisitedHistory(v: WebView, u: String, reload: Boolean) {
            if (Urls.isWeb(u)) {
                url = u
                dirty = true
                if (act.current === this@Tab) way(u) {}
                if (!reload && !act.isPrivate) {
                    val ti = v.title ?: ""
                    if (Urls.secretive(u)) { payment = true; ui(3000) { v.clearCache(true) } }
                    io { Db.it.visit(u, if (Urls.isWeb(ti)) "" else ti) }
                }
                act.tabChanged(this@Tab)
                Sponsor.check(this@Tab)
                ui(1200) { hideGeneric() }
            }
        }

        override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
            if (!r.isForMainFrame) return
            val u = r.url.toString()
            val plain = if (act.online()) Net.fallback(u, e.errorCode, e.description?.toString() ?: "") else null
            if (plain != null) return plainOnly(u, plain)
            val offline = !act.online()
            val (title, text) = when (e.errorCode) {
                ERROR_HOST_LOOKUP -> if (offline) t("İnternet yok") to t("Bağlantı gelince sayfa kendiliğinden açılır.")
                else t("Site bulunamadı") to t("“%s” diye bir adres yok gibi görünüyor. Yazımı kontrol et.", Urls.host(u))
                ERROR_CONNECT, ERROR_IO -> t("Siteye bağlanılamadı") to t("%s şu anda yanıt vermiyor.", Urls.host(u))
                ERROR_TIMEOUT -> t("Site çok geç yanıt veriyor") to t("Biraz sonra yeniden dene.")
                ERROR_FAILED_SSL_HANDSHAKE -> t("Güvenli bağlantı kurulamadı") to t("%s ile şifreli bağlantı kurulamadı.", Urls.host(u))
                ERROR_REDIRECT_LOOP -> t("Site seni döndürüp duruyor") to t("Bu sitenin çerezlerini silmek işe yarayabilir.")
                ERROR_UNSAFE_RESOURCE -> t("Tehlikeli site") to t("Google Güvenli Tarama bu siteyi zararlı olarak işaretlemiş.")
                else -> t("Sayfa açılamadı") to (e.description?.toString() ?: "")
            }
            error = PageError(u, title, text, offline || e.errorCode in listOf(ERROR_HOST_LOOKUP, ERROR_CONNECT, ERROR_TIMEOUT, ERROR_IO))
            url = u
            act.tabChanged(this@Tab)
        }

        /** The site has no https. Usually it is opened the old way; with "strict" you decide first. */
        private fun plainOnly(u: String, http: String) {
            if (!Prefs.httpsStrict) { Net.allowHttp(u); return load(http) }
            error = PageError(u, t("Bu site güvenli bağlantı vermiyor"), t("%s yalnız şifresiz açılıyor: aynı ağdakiler yazdıklarını görebilir. Şifre ya da kart bilgisi yazma.", Urls.host(u)), false, http)
            url = u
            act.tabChanged(this@Tab)
        }

        @SuppressLint("WebViewClientOnReceivedSslError")
        override fun onReceivedSslError(v: WebView, h: SslErrorHandler, e: SslError) {
            val u = e.url ?: ""
            if (Urls.host(u) != Urls.host(page)) return h.cancel() // a part of the page, not the page
            if (Net.sslOk.contains(Urls.host(u))) return h.proceed()
            if (act.current != this@Tab) return h.cancel()
            Sheet(act, t("Bu sitenin güvenlik belgesi geçersiz"), onDismiss = { h.cancel(); act.back() }) {
                note(t("%s olduğunu söyleyen site bunu kanıtlayamıyor. Biri bağlantını izliyor olabilir. Burada şifre ya da kart bilgisi yazma.", Urls.host(u)))
                buttons("Geri dön", "Yine de aç", danger = true, onNo = { Net.sslOk.add(Urls.host(u)); secure = false; h.proceed(); act.tabChanged(this@Tab) }) { h.cancel(); act.back() }
            }.show()
        }

        override fun onReceivedHttpAuthRequest(v: WebView, h: HttpAuthHandler, host: String, realm: String) {
            if (act.current != this@Tab) return h.cancel()
            Sheet(act, t("%s kullanıcı adı ve şifre istiyor", host), onDismiss = { h.cancel() }) {
                if (!page.startsWith("https://") || Urls.host(page) in Net.sslOk) note(t("Bağlantı şifreli değil: burada şifre ya da kart bilgisi yazma."))
                val name = act.input("Kullanıcı adı")
                val pass = act.secretInput("Şifre")
                add(name, t = 6)
                add(pass, t = 10)
                buttons("Giriş yap", "Vazgeç", onNo = { h.cancel() }) { h.proceed(name.text.toString(), pass.text.toString()) }
            }.show()
        }

        override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
            // The page's process died (usually memory). Drop the view; the tab reloads when you look at it.
            if (web === v) {
                val seen = act.current == this@Tab
                destroyWeb()
                if (seen && d.didCrash()) error = PageError(url, t("Sayfa çöktü"), t("Bu sayfa belleği doldurmuş ya da bir hataya takılmış olabilir."), false)
                else if (seen) ui { wake(); act.showTab() }
                act.tabChanged(this@Tab)
            }
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(v: WebView, p: Int) {
            progress = p
            if (p == 100) shown()
            act.progress(this@Tab)
        }

        override fun onReceivedTitle(v: WebView, s: String?) {
            if (error != null || s == null) return
            title = s
            val u = v.url ?: return
            if (!act.isPrivate && Urls.isWeb(u) && !Urls.isWeb(s)) io { Db.it.retitle(u, s) }
            act.tabChanged(this@Tab)
        }

        override fun onReceivedIcon(v: WebView, b: Bitmap?) {
            if (b == null || b.width < 8) return
            val h = Urls.host(url)
            if (icon != null && gotIconFor == h && b.width <= icon!!.width) return
            icon = b
            gotIconFor = h
            if (!act.isPrivate) Icons.save(h, b)
            act.tabChanged(this@Tab)
        }

        override fun onShowCustomView(v: View, cb: CustomViewCallback) = act.enterVideo(v, cb)
        override fun onHideCustomView() = act.leaveVideo()
        override fun getDefaultVideoPoster(): Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

        override fun onCreateWindow(v: WebView, dialog: Boolean, gesture: Boolean, msg: Message): Boolean {
            if (!gesture && Prefs.popupBlocker) {
                act.toast(t("Açılır pencere engellendi"))
                return false
            }
            val n = act.newTab(null, select = true, parent = id)
            n.opening = true
            n.popupOf = url
            if (Urls.isPrivateHost(Urls.host(url))) Route.house(true) {}
            (msg.obj as WebView.WebViewTransport).webView = n.ensureWeb()
            msg.sendToTarget()
            act.showTab()
            return true
        }

        override fun onCloseWindow(v: WebView) {
            if (parent != null) act.closeTab(this@Tab, undo = false)
        }

        override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<android.net.Uri>>, p: FileChooserParams) = act.chooseFile(cb, p)
        override fun onPermissionRequest(r: PermissionRequest) = act.sitePermission(this@Tab, r)
        override fun onGeolocationPermissionsShowPrompt(origin: String, cb: GeolocationPermissions.Callback) = if (act.current == this@Tab) act.siteLocation(origin, cb) else cb.invoke(origin, false, false)

        private fun quiet(r: JsResult): Boolean {
            // Background tabs may not interrupt you.
            if (act.current == this@Tab) return false
            r.cancel()
            return true
        }

        override fun onJsAlert(v: WebView, u: String, m: String, r: JsResult): Boolean {
            if (quiet(r)) return true
            Sheet(act, Urls.shortHost(u), onDismiss = { r.confirm() }) {
                note(m)
                buttons("Tamam") { r.confirm() }
            }.show()
            return true
        }

        override fun onJsConfirm(v: WebView, u: String, m: String, r: JsResult): Boolean {
            if (quiet(r)) return true
            act.confirm(Urls.shortHost(u), m, "Tamam", onNo = { r.cancel() }) { r.confirm() }
            return true
        }

        override fun onJsPrompt(v: WebView, u: String, m: String, def: String?, r: JsPromptResult): Boolean {
            if (quiet(r)) return true
            Sheet(act, Urls.shortHost(u), onDismiss = { r.cancel() }) {
                note(m)
                val i = act.input("", def ?: "")
                add(i)
                buttons("Tamam", "Vazgeç", onNo = { r.cancel() }) { r.confirm(i.text.toString()) }
            }.show()
            return true
        }

        override fun onJsBeforeUnload(v: WebView, u: String, m: String, r: JsResult): Boolean {
            if (act.current != this@Tab) { r.confirm(); return true }
            act.confirm(t("Sayfadan çıkılsın mı?"), t("Yazdıkların kaydedilmemiş olabilir."), "Çık", "Kal", onNo = { r.cancel() }) { r.confirm() }
            return true
        }
    }

    companion object {
        const val STATE = "WEBVIEW_CHROMIUM_STATE"
        private var chrome: String? = null

        /** The usual reduced Chrome user agent: no phone model, no WebView mark that breaks sites. */
        fun userAgent(ctx: Context, desktop: Boolean): String {
            val v = chrome ?: (Regex("Chrome/(\\d+)").find(WebSettings.getDefaultUserAgent(ctx))?.groupValues?.get(1) ?: "140").also { chrome = it }
            return if (desktop) "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$v.0.0.0 Safari/537.36"
            else "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$v.0.0.0 Mobile Safari/537.36"
        }

        // Classes and ids in use, as ".class" / "#id".
        private const val COLLECT = "(()=>{const s=new Set();for(const e of document.querySelectorAll('[class],[id]')){if(e.id)s.add('#'+e.id);for(const c of e.classList)s.add('.'+c);if(s.size>12000)break}return [...s]})()"
    }
}

/** Address fixes shared by all tabs: tracking parameters out, http -> https with a way back. */
object Net {
    private val upgraded = HashSet<String>()
    private val httpOk = HashSet<String>()
    private val recent = HashMap<String, Long>()
    val sslOk = HashSet<String>()

    fun typed(url: String) {
        if (url.startsWith("https://")) upgraded.add(Urls.host(url))
    }

    /** Shown in place of a page that may not be opened. */
    fun stop(title: String, text: String): WebResourceResponse {
        fun esc(x: String) = x.replace("&", "&amp;").replace("<", "&lt;")
        val html = "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width'><meta name=color-scheme content='light dark'><body style='font:17px system-ui;display:grid;place-content:center;min-height:90vh;text-align:center;padding:0 9vw'><h2>${esc(title)}</h2><p style='opacity:.75'>${esc(text)}</p>"
        return WebResourceResponse("text/html", "utf-8", 403, "Blocked", mapOf("Content-Security-Policy" to "default-src 'none'; style-src 'unsafe-inline'"), html.byteInputStream())
    }

    fun fix(raw: String): String {
        var u = Kid.safe(raw)
        if (Prefs.urlCleaner) Urls.clean(u)?.let { u = it }
        if (Prefs.httpsOnly && u.startsWith("http://", true)) {
            val h = Urls.host(u)
            if (h.isNotEmpty() && !Urls.isPrivateHost(h) && !allowed(h) && !Regex("^http://[^/]+:\\d+").containsMatchIn(u)) {
                // Sent back to http right after we upgraded it: the site has no https, let it be.
                val now = System.currentTimeMillis()
                if (now - (recent[u] ?: 0) < 8000) httpOk.add(h)
                else {
                    recent[u] = now
                    upgraded.add(h)
                    u = "https://" + u.substring(7)
                }
            }
        }
        return u
    }

    private fun allowed(h: String) = httpOk.any { h == it || h.endsWith(".$it") }

    /** http address to try when a host we moved to https doesn't work there. */
    fun fallback(url: String, code: Int, why: String = ""): String? {
        val h = Urls.host(url)
        if (!url.startsWith("https://") || h !in upgraded || allowed(h)) return null
        if (code !in listOf(WebViewClient.ERROR_CONNECT, WebViewClient.ERROR_TIMEOUT, WebViewClient.ERROR_IO, WebViewClient.ERROR_FAILED_SSL_HANDSHAKE) && "ERR_SSL_" !in why) return null
        return "http://" + url.substring(8)
    }

    fun allowHttp(url: String) = httpOk.add(Urls.host(url))
}
