package com.rota.browser

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/** Address bar with shield, tab count and menu. On the new-tab page it is a row of shortcuts instead. */
@SuppressLint("ViewConstructor")
class BarView(private val act: BrowserActivity) : FrameLayout(act) {
    private val pageRow = row(act)
    private val homeRow = row(act)
    private val shield: ImageView
    private val address: TextView
    private val reload: ImageView
    private val counts = ArrayList<TextView>()
    private val line = View(act)
    private val slop = ViewConfiguration.get(act).scaledTouchSlop
    private var x0 = 0f
    private var y0 = 0f

    /** Shown while the VPN carries the page. */
    private val vpnMark = act.label("VPN", 10.5, Theme.onAccent, true).apply { gravity = Gravity.CENTER; setPadding(dp(6), 0, dp(6), 0); setOnClickListener { VpnScreen(act).show() } }

    init {
        isClickable = true
        val pill = row(act).apply {
            background = act.pressable(Theme.field, 22)
            setOnClickListener { act.omnibox(act.current?.url) }
            onHold { addressMenu() }
        }
        shield = act.iconButton("shield", "Site ve koruma", pad = 11) { act.current?.let { siteSheet(act, it) } }
        // The end of a long name is what counts: "accounts.google.com.evil.example" must not look like Google.
        address = act.label("", 15.5, lines = 1).apply { ellipsize = android.text.TextUtils.TruncateAt.START }
        reload = act.iconButton("reload", "Yenile", Theme.muted, 12) { act.reload() }
        pill.addView(shield, lp(dp(42), dp(44)))
        pill.addView(vpnMark, lp(WRAP, dp(20), r = dp(2)))
        pill.addView(address, lp(0, WRAP, 1f, l = dp(2)))
        pill.addView(reload, lp(dp(42), dp(44)))
        pageRow.setPadding(dp(8), 0, dp(4), 0)
        pageRow.addView(pill, lp(0, dp(44), 1f, r = dp(2)))
        pageRow.addView(tabsButton(false), lp(dp(46), dp(46)))
        pageRow.addView(act.iconButton("more", "Menü") { mainMenu(act) }, lp(dp(42), dp(46)))

        val w = Color.WHITE
        homeRow.setPadding(dp(10), 0, dp(10), 0)
        fun spot(v: View) = homeRow.addView(FrameLayout(act).apply { addView(v, flp(dp(48), dp(48), Gravity.CENTER)) }, lp(0, MATCH, 1f))
        if (act.isPrivate) spot(act.iconButton("plus", "Yeni gizli sekme", w) { act.newTab(null, true) })
        else spot(act.iconButton("incognito", "Gizli sekme", w) { act.openPrivate() })
        spot(act.iconButton("star", "Yer imleri", w) { BookmarksScreen(act).show() })
        spot(act.iconButton("search", "Ara veya adres yaz", w) { act.omnibox() })
        spot(tabsButton(true))
        spot(act.iconButton("more", "Menü", w) { mainMenu(act) })

        addView(homeRow, flp(MATCH, dp(56)))
        addView(pageRow, flp(MATCH, dp(56)))
        line.setBackgroundColor(Theme.line)
        addView(line, flp(MATCH, 1, if (Prefs.barBottom) Gravity.TOP else Gravity.BOTTOM))
    }

    private fun tabsButton(home: Boolean): View {
        val c = if (home) Color.WHITE else Theme.text
        val n = act.label("1", 12.5, c, true).apply {
            gravity = Gravity.CENTER
            background = rounded(Color.TRANSPARENT, dp(6).toFloat(), c, Math.round(resources.displayMetrics.density * 1.8f))
        }
        counts.add(n)
        return FrameLayout(act).apply {
            background = act.pressable(radius = 30)
            addView(n, flp(dp(22), dp(22), Gravity.CENTER))
            contentDescription = t("Sekmeler")
            setOnClickListener { act.showTabs() }
            onHold { act.newTab(null, true) }
        }
    }

    private fun addressMenu() {
        val t = act.current ?: return
        Sheet(act) {
            item("copy", t("Adresi kopyala")) { act.copy(Urls.clean(t.url) ?: t.url) }
            item("share", t("Paylaş")) { act.share(Urls.clean(t.url) ?: t.url, t.name) }
            item("edit", t("Adresi düzenle")) { act.omnibox(t.url) }
        }.show()
    }

    fun loading(on: Boolean) {
        reload.icon(if (on) "close" else "reload", Theme.muted)
        reload.contentDescription = t(if (on) "Durdur" else "Yenile")
    }

    fun update(t: Tab, count: Int) {
        homeRow.visibility = if (t.home) VISIBLE else GONE
        pageRow.visibility = if (t.home) GONE else VISIBLE
        line.visibility = if (t.home) GONE else VISIBLE
        if (t.home) background = GradientDrawable(if (Prefs.barBottom) GradientDrawable.Orientation.TOP_BOTTOM else GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0, 0x66000000))
        else setBackgroundColor(Theme.bar)
        counts.forEach { it.text = if (count > 99) ":)" else count.toString() }
        address.text = Urls.shortHost(t.url).ifEmpty { if (t.opening) t("Açılıyor…") else t.url }
        vpnMark.visibility = if (Route.vpn || Route.held) VISIBLE else GONE
        vpnMark.background = rounded(if (Route.held) Theme.warn else Theme.accent, dp(6).toFloat())
        val off = !Shields.active(t.url)
        val bad = Urls.isWeb(t.url) && (!t.url.startsWith("https://") || !t.secure) && !Urls.isPrivateHost(Urls.host(t.url))
        shield.icon(if (bad) "warn" else "shield", if (bad) Theme.warn else if (off) Theme.muted else Theme.ink)
        val n = t.blocked.get()
        shield.contentDescription = if (n > 0) t("Koruma: %s engellendi", n) else t("Site ve koruma")
        loading(t.progress < 100)
    }

    // Swipe along the bar: previous / next tab. Swipe away from the edge: tab grid.
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y }
            MotionEvent.ACTION_MOVE -> return abs(e.x - x0) > slop * 2 || abs(e.y - y0) > slop * 2
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            val dx = e.x - x0
            val dy = e.y - y0
            if (abs(dx) > dp(50) && abs(dx) > abs(dy) * 1.5f) act.step(if (dx < 0) 1 else -1)
            else if (abs(dy) > dp(36) && (dy < 0) == Prefs.barBottom) act.showTabs()
        }
        return true
    }
}

/** Find in page. */
@SuppressLint("ViewConstructor")
class FindBar(private val act: BrowserActivity, private val end: () -> Unit) : LinearLayout(act) {
    private val box = act.input("Sayfada bul")
    private val count = act.label("", 13, Theme.muted)

    init {
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Theme.bar)
        elevation = dp(4).toFloat()
        isClickable = true
        setPadding(dp(10), 0, dp(2), 0)
        box.setPadding(dp(12), 0, dp(12), 0)
        box.imeOptions = EditorInfo.IME_ACTION_SEARCH
        box.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable) {
                if (s.isEmpty()) { act.current?.web?.clearMatches(); count.text = "" } else act.current?.web?.findAllAsync(s.toString())
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
        })
        box.setOnEditorActionListener { _, _, _ -> act.current?.web?.findNext(true); box.hideKeyboard(); true }
        addView(box, lp(0, dp(42), 1f))
        addView(count, lp(WRAP, WRAP, l = dp(10), r = dp(4)))
        addView(act.iconButton("up", "Önceki") { act.current?.web?.findNext(false) }, lp(dp(42), dp(46)))
        addView(act.iconButton("down", "Sonraki") { act.current?.web?.findNext(true) }, lp(dp(42), dp(46)))
        addView(act.iconButton("close", "Kapat") { close() }, lp(dp(42), dp(46)))
    }

    fun start() = box.showKeyboard()
    fun result(i: Int, n: Int) { count.text = if (box.text.isEmpty()) "" else if (n == 0) t("Yok") else "${i + 1}/$n" }

    fun place(top: Int, low: Int) {
        (layoutParams as LayoutParams2).let {
            it.gravity = Gravity.TOP
            it.topMargin = top
        }
        requestLayout()
    }

    fun close() {
        box.hideKeyboard()
        (parent as? FrameLayout)?.removeView(this)
        end()
    }
}

typealias LayoutParams2 = FrameLayout.LayoutParams

/** Shown instead of WebView's own error page. */
@SuppressLint("ViewConstructor")
class ErrorView(act: BrowserActivity, tab: Tab, e: PageError) : LinearLayout(act) {
    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        isClickable = true
        setBackgroundColor(Theme.bg)
        setPadding(dp(36), dp(20), dp(36), dp(40))
        addView(act.iconView(if (e.network) "globe" else "warn", Theme.ink), lp(dp(60), dp(60), b = dp(18)))
        addView(act.label(e.title, 21, bold = true).apply { gravity = Gravity.CENTER })
        addView(act.label(e.text, 15, Theme.muted).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }, lp(WRAP, WRAP, t = dp(8), b = dp(22)))
        if (e.http == null) addView(act.button("Yeniden dene") { tab.load(e.url) }, lp(WRAP, dp(46)))
        else {
            addView(act.button("Geri dön") { act.back() }, lp(WRAP, dp(46)))
            addView(act.button("Yine de aç", false) { Net.allowHttp(e.url); tab.load(e.http) }, lp(WRAP, dp(46), t = dp(12)))
        }
        addView(act.label(Urls.stripScheme(e.url).take(80), 12.5, Theme.fade(Theme.muted, .8f)).apply { gravity = Gravity.CENTER }, lp(WRAP, WRAP, t = dp(22)))
    }
}

// ---------------------------------------------------------------- menus
fun mainMenu(act: BrowserActivity) {
    val tab = act.current ?: return
    val web = tab.web
    val page = !tab.home
    lateinit var s: Sheet
    s = Sheet(act) {
        // One row for the page itself
        if (page) {
            val r = row(act)
            fun btn(icon: String, label: String, on: Boolean = true, tint: Int = Theme.text, f: () -> Unit): ImageView {
                val b = act.iconButton(icon, label, tint, 13) { s.done(f) }
                b.isEnabled = on
                if (!on) b.alpha = .3f
                r.addView(FrameLayout(act).apply { addView(b, flp(act.dp(50), act.dp(50), Gravity.CENTER)) }, lp(0, act.dp(54), 1f))
                return b
            }
            btn("back", "Geri", web?.canGoBack() == true || tab.parent != null) { act.back() }
            btn("forward", "İleri", web?.canGoForward() == true) { tab.step(1) }
            val star = btn("star", "Yer imi") { act.toggleBookmark() }
            io { if (Db.it.isBookmarked(tab.url)) ui { star.icon("star_full", Theme.ink) } }
            btn("share", "Paylaş") { act.share(Urls.clean(tab.url) ?: tab.url, tab.name) }
            btn("reload", "Yenile") { act.reload() }
            body.addView(r, lp(MATCH, WRAP))
            add(View(act).apply { setBackgroundColor(Theme.line) }, h = 1, t = 4, b = 8)
        }
        class Tile(val icon: String, val name: String, val on: Boolean = false, val f: () -> Unit)
        val tiles = ArrayList<Tile>()
        tiles += Tile("plus", "Yeni sekme") { act.newTab(null, true) }
        if (!act.isPrivate) tiles += Tile("incognito", "Gizli sekme") { act.openPrivate() }
        tiles += Tile("star", "Yer imleri") { BookmarksScreen(act).show() }
        if (!act.isPrivate) tiles += Tile("history", "Geçmiş") { HistoryScreen(act).show() }
        tiles += Tile("download", "İndirilenler") { DownloadsScreen(act).show() }
        if (page) {
            tiles += Tile("home", "Ana sayfa") { act.newTab(null, true) }
            tiles += Tile("reader", "Okuma modu") { Reader.open(act) }
            tiles += Tile("find", "Sayfada bul") { act.startFind() }
            tiles += Tile("desktop", "Masaüstü sitesi", tab.desktop) { act.toggleDesktop() }
            tiles += Tile("translate", "Çevir") { act.translate() }
            tiles += Tile("gemini", "Gemini’ye sor") { act.gemini.menu() }
        }
        if (!act.isPrivate) tiles += Tile("vpn", "VPN", Route.vpn) { VpnScreen(act).show() }
        tiles += Tile("moon", "Gece modu", Prefs.nightMode) { act.toggleNight() }
        tiles += Tile("book", "Okuma listesi") { LaterScreen(act).show() }
        tiles += Tile("note", "Notlar") { NotesScreen(act).show() }
        tiles += Tile("key", "Şifreler") { Kid.ask(act) { VaultScreen(act).open() } }
        tiles += Tile("card", "Kartlar") { Kid.ask(act) { WalletScreen(act).open() } }
        tiles += Tile("tools", "Araçlar") { toolsSheet(act) }
        if (!act.isPrivate) tiles += Tile("settings", "Ayarlar") { SettingsScreen.open(act) }
        else tiles += Tile("close", "Gizliyi kapat") { act.closePrivate() }
        // "Home" and "new tab" are the same thing on a phone: keep one.
        tiles.removeAll { it.name == "Ana sayfa" }
        val cols = 4
        tiles.chunked(cols).forEach { chunk ->
            val r = row(act).apply { gravity = Gravity.TOP }
            for (i in 0 until cols) {
                val x = chunk.getOrNull(i)
                if (x == null) { r.addView(View(act), lp(0, 1, 1f)); continue }
                r.addView(column(act) {
                    gravity = Gravity.CENTER_HORIZONTAL
                    background = act.pressable(radius = 16)
                    setPadding(dp(2), dp(8), dp(2), dp(8))
                    addView(FrameLayout(act).apply {
                        addView(act.plate(x.icon, 12, 16), flp(dp(48), dp(48), Gravity.CENTER))
                        // What is switched on carries a green light.
                        if (x.on) addView(View(act).apply { background = rounded(0xff22c55e.toInt(), 99f, Theme.bar, dp(2.5f)) }, flp(dp(17), dp(17), Gravity.TOP or Gravity.END))
                    }, lp(dp(54), dp(52)))
                    addView(act.label(t(x.name), 12, Theme.text, lines = 2).apply { gravity = Gravity.CENTER }, lp(MATCH, WRAP, t = dp(6)))
                    contentDescription = t(x.name) + if (x.on) ", " + t("açık") else ""
                    setOnClickListener { s.done(x.f) }
                }, lp(0, WRAP, 1f))
            }
            body.addView(r, lp(MATCH, WRAP))
        }
    }
    s.show()
}

/** What the shield shows: connection, blocked count, protection switch, permissions, site data. */
fun siteSheet(act: BrowserActivity, tab: Tab) {
    val host = Urls.host(tab.url)
    if (host.isEmpty()) return
    lateinit var s: Sheet
    s = Sheet(act, Urls.shortHost(tab.url)) {
        val https = tab.url.startsWith("https://") && tab.secure
        note(if (https) t("Bağlantı şifreli.") else t("Bağlantı şifreli değil: burada şifre ya da kart bilgisi yazma."))
        val on = !Prefs.shieldsOff(host)
        if (Prefs.shields) {
            val n = tab.blocked.get()
            if (Kid.on) note(t("Koruma çocuk modunda kapatılamaz.")) else switch("shield", t("Reklam ve izleyici koruması"), if (!on) t("Bu sitede kapalı") else if (n > 0) t("Bu sayfada %s istek engellendi", n) else t("Bu sitede açık"), on) {
                Prefs.toggleShields(host)
                s.done { tab.web?.reload(); act.refreshBar() }
            }
        } else item("shield", t("Koruma ayarlardan kapatılmış"), t("Açmak için dokun")) { Prefs.shields = true; tab.web?.reload() }
        val names = mapOf("cam" to "Kamera", "mic" to "Mikrofon", "cam+mic" to "Kamera ve mikrofon", "place" to "Konum", "drm" to "Korumalı video")
        for ((k, name) in names) Prefs.permission(host, k)?.let { allowed ->
            switch(if (k == "place") "place" else if (k == "mic") "mic" else if (k == "drm") "play" else "camera", t(name), null, allowed) { Prefs.setPermission(host, k, it) }
        }
        val site = Urls.shortHost(tab.url)
        val zoom = Prefs.siteNumber("zoom", site)
        item("textsize", t("Bu sitede yazı boyu"), "%" + if (zoom > 0) zoom else Prefs.textZoom) {
            Sheet(act, t("Bu sitede yazı boyu")) {
                for (z in listOf(0, 85, 100, 115, 130, 160, 200)) item(if (z == zoom) "check" else "textsize", if (z == 0) t("Ayarlardaki gibi") else "%$z", color = if (z == zoom) Theme.ink else Theme.text) { Prefs.setSiteNumber("zoom", site, z); act.tabs.forEach { it.applySettings() } }
            }.show()
        }
        if (Prefs.nightMode) switch("moon", t("Gece modu bu sitede açık"), null, !Prefs.siteIn("nightOff", site)) { Prefs.setSiteIn("nightOff", site, !it); act.tabs.forEach { x -> x.applySettings() }; tab.web?.reload() }
        switch("desktop", t("Hep masaüstü sitesini aç"), null, Prefs.siteIn("desktopSites", site)) { Prefs.setSiteIn("desktopSites", site, it); if (tab.desktop != it) act.toggleDesktop() }
        if (!act.isPrivate) switch("history", t("Kapatınca bu siteyi unut"), t("Son sekmesi kapanınca çerezleri silinir, çıkış yaparsın"), Prefs.siteIn("forgetSites", site)) { Prefs.setSiteIn("forgetSites", site, it) }
        val back = item("wand", t("Gizlediğin öğeleri geri getir")) { io { Db.it.unhide(host); ui { tab.web?.reload() } } }
        back.visibility = View.GONE
        io { if (Db.it.hidden(host).isNotEmpty()) ui { back.visibility = View.VISIBLE } }
        item("trash", t("Bu sitenin verilerini sil"), t("Çerezler ve kayıtlı veriler; siteden çıkış yapmış olursun")) {
            clearSite(tab)
            act.toast(t("Site verileri silindi"))
        }
    }
    s.show()
}

private fun clearSite(tab: Tab) {
    wipeSite(tab.url)
    tab.js("(()=>{try{localStorage.clear();sessionStorage.clear()}catch(e){}})()") { tab.web?.reload() }
}

/** Cookies and stored data of the site this address belongs to. */
fun wipeSite(u: String) {
    val cm = android.webkit.CookieManager.getInstance()
    val host = Urls.host(u)
    val site = Urls.site(host)
    // Cookies can sit on the exact host or on any parent domain.
    val domains = generateSequence(host) { h -> h.substringAfter('.', "").takeIf { it.endsWith(site) && it.isNotEmpty() } }.toList()
    cm.getCookie(u)?.split(';')?.map { it.substringBefore('=').trim() }?.forEach { n ->
        cm.setCookie(u, "$n=; Max-Age=0; Path=/")
        cm.setCookie(u, "$n=; Max-Age=0; Path=/; Secure")
        domains.forEach { d -> cm.setCookie(u, "$n=; Max-Age=0; Path=/; Domain=$d; Secure") }
    }
    cm.flush()
    android.webkit.WebStorage.getInstance().deleteOrigin(Regex("^https?://[^/]+").find(u)?.value ?: u)
}
