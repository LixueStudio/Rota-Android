package com.rota.browser

import android.annotation.SuppressLint
import android.content.res.Configuration
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date

/** New-tab page: clock, greeting, search box, speed dial, sites you visit most. */
@SuppressLint("ViewConstructor")
class HomeView(private val act: BrowserActivity) : ScrollView(act) {
    private val wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val clock = act.label("", if (wide) 48 else 68, Color.WHITE)
    private val greet = act.label("", 15.5, 0xd9ffffff.toInt())
    private val dial = column(act)
    private val top = column(act)
    private val stats = act.label("", 13, 0xb3ffffff.toInt())
    private val offer = FrameLayout(act)
    private val weather = act.label("", 14.5, Color.WHITE)
    private val cards = column(act)
    private val glass = 0x24ffffff
    private val chips = row(act)
    private val tick = object : Runnable {
        override fun run() {
            time()
            if (background is Sky) background.invalidateSelf()
            postDelayed(this, 60000 - System.currentTimeMillis() % 60000 + 50)
        }
    }

    init {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        background = if (act.isPrivate) null else Wallpaper.of(act)
        if (act.isPrivate) setBackgroundColor(Theme.bg)
        val box = column(act) {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(if (wide) 14 else 56), dp(20), dp(24))
        }
        addView(box, flp(MATCH, WRAP))
        if (act.isPrivate) private(box) else normal(box)
    }

    private fun searchBox() = row(act) {
        background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x40ffffff), Rim(dp(29).toFloat(), dp(1.6f).toFloat(), 0x33ffffff), rounded(-1, dp(29).toFloat()))
        setPadding(dp(18), 0, dp(6), 0)
        addView(act.iconView("search", Color.WHITE), lp(dp(21), dp(21), r = dp(12)))
        addView(act.label(t("%s ile ara veya adres yaz", Urls.engine.name), 16, 0xccffffff.toInt(), lines = 1), lp(0, WRAP, 1f))
        if (Voice.available(act)) addView(act.iconButton("mic", "Sesle ara", Color.WHITE, 12) { Voice.ask(act) { act.go(it) } }, lp(dp(46), dp(46)))
        contentDescription = t("Ara veya adres yaz")
        setOnClickListener { act.omnibox() }
    }

    private companion object { var greeted = false }

    private fun wideLp(h: Int, top: Int) = lp(if (wide) dp(560) else MATCH, h, t = dp(top))

    private fun normal(box: LinearLayout) {
        clock.typeface = THIN
        clock.includeFontPadding = false
        clock.fontFeatureSettings = "tnum"
        box.addView(clock, lp(WRAP, WRAP))
        box.addView(greet, lp(WRAP, WRAP, t = dp(4)))
        weather.gravity = Gravity.CENTER
        box.addView(weather, lp(WRAP, WRAP, t = dp(6)))
        box.addView(searchBox(), wideLp(dp(58), if (wide) 16 else 30))
        chips.gravity = Gravity.CENTER
        box.addView(chips, wideLp(WRAP, 14))
        box.addView(dial, wideLp(WRAP, 26))
        box.addView(top, wideLp(WRAP, 10))
        box.addView(cards, wideLp(WRAP, 0))
        box.addView(offer, wideLp(WRAP, 14))
        box.addView(View(act), lp(1, 0, 1f))
        stats.gravity = Gravity.CENTER
        box.addView(stats, lp(WRAP, WRAP, t = dp(22)))
        if (greeted) return
        // Once per start: everything rises into place, one after the other.
        greeted = true
        val all = (0 until box.childCount).map { box.getChildAt(it) }
        all.forEach { it.alpha = 0f; it.translationY = dp(22).toFloat() }
        act.afterIntro { all.forEachIndexed { i, v -> v.animate().alpha(1f).translationY(0f).setStartDelay(i * 35L).setDuration(380).setInterpolator(EASE).start() } }
    }

    private fun chip(icon: String, text: String, light: Int, says: String = text, f: () -> Unit) = chips.addView(row(act) {
        background = act.pressable(glass, 18)
        setPadding(dp(11), 0, dp(13), 0)
        addView(act.iconView(icon, light), lp(dp(16), dp(16), r = dp(7)))
        addView(act.label(text, 13, Color.WHITE, true, lines = 1))
        if (says != text) contentDescription = says
        setOnClickListener { f() }
    }, lp(WRAP, dp(36), l = act.dp(4), r = act.dp(4)))

    /** The state of the guards at a glance; a tap opens what it's about. */
    fun routes() {
        if (act.isPrivate) return
        chips.removeAllViews()
        val on = 0xff4ade80.toInt()
        chip("vpn", if (Route.vpn) t("VPN açık") else if (Prefs.vpnOn) t("VPN bağlanıyor") else t("VPN kapalı"), if (Route.vpn) on else if (Prefs.vpnOn) 0xfffbbf24.toInt() else 0xb3ffffff.toInt()) { VpnScreen(act).show() }
        chip("shield", if (Prefs.shields) t("Koruma açık") else t("Koruma kapalı"), if (Prefs.shields) on else 0xfffbbf24.toInt()) { SecurityScreen(act).show() }
        if (Update.waiting.isNotEmpty()) chip("sparkle", Update.waiting, 0xfffbbf24.toInt(), t("Yeni sürüm var: %s", Update.waiting)) { Update.show(act) }
        if (Focus.on) chip("focus", t("%s dk", Focus.left), on) { FocusScreen(act).show() }
    }

    private fun private(box: LinearLayout) {
        box.addView(act.iconView("incognito", Theme.ink), lp(dp(72), dp(72), t = dp(if (wide) 0 else 40)))
        box.addView(act.label(t("Gizli sekme"), 24, Color.WHITE, true), lp(WRAP, WRAP, t = dp(12), b = dp(8)))
        box.addView(act.label(t("Burada gezdiklerin geçmişe yazılmaz. Pencereyi kapatınca çerezler ve site verileri silinir.\n\nİndirdiğin dosyalar ve eklediğin yer imleri kalır. İnternet sağlayıcın ve gezdiğin siteler seni yine görebilir."), 15, 0xccffffff.toInt()).apply { setLineSpacing(0f, 1.2f) }, wideLp(WRAP, 0))
        box.addView(searchBox(), wideLp(dp(54), 28))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        tick.run()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    private fun time() {
        val now = Date()
        clock.text = SimpleDateFormat(if (android.text.format.DateFormat.is24HourFormat(act)) "HH:mm" else "h:mm", Tr.locale).format(now)
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val hi = if (h < 6) "İyi geceler" else if (h < 12) "Günaydın" else if (h < 18) "İyi günler" else "İyi akşamlar"
        greet.text = t(hi) + " · " + SimpleDateFormat(if (Tr.turkish) "d MMMM EEEE" else "EEEE, d MMMM", Tr.locale).format(now)
    }

    fun refresh() {
        if (act.isPrivate) return
        routes()
        for (v in listOf(clock, greet)) v.visibility = if (Prefs.homeClock) View.VISIBLE else View.GONE
        sky()
        Weather.load { sky() }
        cards.removeAllViews()
        if (Prefs.homeRates) rates()
        if (Prefs.homeTodo) todo()
        val list = if (Prefs.homeDial) Prefs.dial else emptyList()
        dial.removeAllViews()
        if (Prefs.homeDial) grid(dial, list.mapIndexed { i, d -> tile(d.title, d.url, true) { edit(i) } } + listOfNotNull(if (list.size < 24) addTile() else null))
        val n = Prefs.totalBlocked
        stats.text = if (n > 0) t("Rota şimdiye kadar %s reklam ve izleyiciyi engelledi", String.format(Tr.locale, "%,d", n)) else ""
        if (!Prefs.homeTop) top.removeAllViews() else io {
            val have = list.map { Urls.site(Urls.host(it.url)) }.toSet()
            val most = Db.it.top(14).filter { Urls.site(Urls.host(it.url)) !in have }.take(4)
            ui {
                top.removeAllViews()
                if (most.isNotEmpty()) {
                    top.addView(act.label(t("Sık ziyaret ettiklerin"), 13, 0xb3ffffff.toInt()), lp(WRAP, WRAP, l = dp(8), t = dp(10), b = dp(4)))
                    grid(top, most.map { e -> tile(Urls.shortHost(e.url).substringBeforeLast('.').substringAfterLast('.').replaceFirstChar { it.uppercase(Tr.locale) }, e.url, false) { pinTop(e) } })
                }
            }
        }
        offer.removeAllViews()
        if (!Prefs.defaultAsked && n > 40 && !act.isDefaultBrowser()) offer.addView(row(act) {
            background = rounded(glass, dp(18).toFloat())
            setPadding(dp(16), dp(10), dp(6), dp(10))
            addView(act.label(t("Bağlantılar hep Rota’da açılsın mı?"), 14.5, Color.WHITE), lp(0, WRAP, 1f))
            addView(act.label(t("Evet"), 14.5, Color.WHITE, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(16), 0, dp(16), 0)
                background = act.pressable(glass, 20)
                setOnClickListener { act.askDefaultBrowser() }
            }, lp(WRAP, dp(40)))
            addView(act.iconButton("close", "Kapat", Color.WHITE, 12) { Prefs.defaultAsked = true; offer.removeAllViews() }, lp(dp(44), dp(44)))
        }, flp(MATCH, WRAP))
    }

    private fun sky() {
        val w = Weather.last?.takeIf { Prefs.weatherCity.isNotEmpty() }
        weather.visibility = if (w == null) View.GONE else View.VISIBLE
        if (w != null) Weather.words(w.code).let { (icon, words) -> weather.text = "$icon ${w.temp}° ${t(words)} · ${w.city} · ${w.max}° / ${w.min}°" }
        if (background is Sky) background.invalidateSelf()
    }

    private fun card(f: LinearLayout.() -> Unit) = cards.addView(column(act) {
        background = rounded(glass, dp(18).toFloat())
        setPadding(dp(14), dp(10), dp(8), dp(10))
        f()
    }, lp(MATCH, WRAP, t = act.dp(12)))

    private fun rates() {
        val r = Rates.now { if (isAttachedToWindow) refresh() } ?: return
        val lira = r["TRY"] ?: return
        card {
            addView(row(act) {
                for ((code, sign) in listOf("USD" to "$", "EUR" to "€", "GBP" to "£")) r[code]?.let { v ->
                    addView(act.label("$sign  " + String.format(Tr.locale, "%.2f ₺", lira / v), 15, Color.WHITE, true, lines = 1).apply { gravity = Gravity.CENTER }, lp(0, dp(30), 1f))
                }
            })
        }
    }

    private fun todo() = card {
        val list = try { org.json.JSONArray(Prefs.todos) } catch (e: org.json.JSONException) { org.json.JSONArray() }
        fun save() { Prefs.todos = list.toString(); refresh() }
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            val done = o.optBoolean("done")
            addView(row(act) {
                minimumHeight = dp(42)
                background = act.pressable(radius = 12)
                addView(act.iconView(if (done) "check" else "more", if (done) Color.WHITE else 0x00ffffff, 3).apply { background = rounded(if (done) 0x40ffffff else 0, 99f, 0xb3ffffff.toInt(), dp(1.5f)) }, lp(dp(21), dp(21), r = dp(12)))
                addView(act.label(o.optString("text"), 15, if (done) 0x99ffffff.toInt() else Color.WHITE).apply { if (done) paintFlags = paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG }, lp(0, WRAP, 1f))
                addView(act.iconButton("close", "Sil", 0xb3ffffff.toInt(), 14) { list.remove(i); save() }, lp(dp(42), dp(42)))
                contentDescription = o.optString("text") + if (done) ", " + t("yapıldı") else ""
                setOnClickListener { o.put("done", !done); save() }
            })
        }
        addView(act.label("+  " + t("Yapılacak ekle"), 14.5, 0xd9ffffff.toInt()).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = act.pressable(radius = 12)
            setOnClickListener {
                val x = act.input("Ne yapacaksın?")
                Sheet(act, t("Yapılacak ekle")) {
                    add(x)
                    buttons("Ekle", "Vazgeç") { x.text.toString().trim().takeIf { it.isNotEmpty() }?.let { list.put(org.json.JSONObject().put("text", it.take(200)).put("done", false)); save() } }
                }.show()
                x.showKeyboard()
            }
        }, lp(MATCH, dp(40)))
    }

    private fun grid(into: LinearLayout, views: List<View>) {
        val cols = if (wide) 7 else 4
        views.chunked(cols).forEach { c ->
            into.addView(row(act) {
                gravity = Gravity.TOP
                for (i in 0 until cols) addView(c.getOrNull(i) ?: View(act), lp(0, if (i < c.size) WRAP else 1, 1f))
            }, lp(MATCH, WRAP, b = dp(4)))
        }
    }

    private fun cell(name: String, face: View) = column(act) {
        gravity = Gravity.CENTER_HORIZONTAL
        background = act.pressable(radius = 18)
        setPadding(dp(4), dp(9), dp(4), dp(9))
        addView(face, lp(dp(56), dp(56)))
        addView(act.label(name, 12.5, Color.WHITE, lines = 1).apply { gravity = Gravity.CENTER }, lp(MATCH, WRAP, t = dp(7)))
        contentDescription = name
    }

    private fun tile(name: String, url: String, fetch: Boolean, hold: () -> Unit): View {
        val face = FrameLayout(act).apply { background = rounded(0xebffffff.toInt(), dp(17).toFloat()) }
        val letter = act.label(name.take(1).uppercase(Tr.locale), 23, Theme.readable(Theme.accent, 0xffebebeb.toInt()), true).apply { gravity = Gravity.CENTER }
        face.addView(letter, flp(MATCH, MATCH))
        Icons.get(url, fetch) { b ->
            letter.visibility = View.GONE
            if (face.childCount == 1) face.addView(ImageView(act).apply { setImageBitmap(b); scaleType = ImageView.ScaleType.FIT_CENTER }, flp(dp(31), dp(31), Gravity.CENTER))
        }
        return cell(name, face).apply {
            setOnClickListener { act.go(url) }
            onHold(hold)
        }
    }

    private fun addTile() = cell(t("Ekle"), act.iconView("plus", Color.WHITE, 15).apply {
        background = rounded(0x1fffffff, dp(17).toFloat(), 0x66ffffff, dp(1.5f))
    }).apply { setOnClickListener { form(null) } }

    private fun pinTop(e: Entry) = Sheet(act, Urls.shortHost(e.url)) {
        item("star", t("Hızlı erişime ekle")) { Prefs.dial = Prefs.dial + Dial(Urls.shortHost(e.url), e.url); refresh() }
        item("plus", t("Yeni sekmede aç")) { act.newTab(e.url, true) }
    }.show()

    private fun edit(i: Int) {
        val d = Prefs.dial.getOrNull(i) ?: return
        Sheet(act, d.title) {
            item("plus", t("Yeni sekmede aç")) { act.newTab(d.url, true) }
            if (App.canPrivate) item("incognito", t("Gizli sekmede aç")) { act.openPrivate(d.url) }
            item("edit", t("Düzenle")) { form(i) }
            if (i > 0) item("back", t("Öne al")) { move(i, -1) }
            if (i < Prefs.dial.size - 1) item("forward", t("Arkaya al")) { move(i, 1) }
            item("trash", t("Kaldır")) {
                val old = Prefs.dial
                Prefs.dial = old.filterIndexed { k, _ -> k != i }
                refresh()
                act.toast(t("%s kaldırıldı", d.title), t("Geri al")) { Prefs.dial = old; refresh() }
            }
        }.show()
    }

    private fun move(i: Int, d: Int) {
        Prefs.dial = Prefs.dial.toMutableList().apply { add(i + d, removeAt(i)) }
        refresh()
    }

    private fun form(i: Int?) {
        val old = i?.let { Prefs.dial.getOrNull(it) }
        val name = act.input("Ad (örn. YouTube)", old?.title ?: "")
        val url = act.input("Adres (örn. youtube.com)", old?.url ?: "").apply { inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI }
        lateinit var s: Sheet
        s = Sheet(act, t(if (old == null) "Hızlı erişime ekle" else "Düzenle")) {
            add(url, t = 6)
            add(name, t = 10)
            add(act.button("Kaydet") {
                val u = url.text.toString().trim()
                if (!Urls.isWeb(u) && !Urls.looksLikeUrl(u)) {
                    url.error = t("Geçerli bir adres yaz")
                    return@button
                }
                val full = Urls.fromInput(u)!!
                val d = Dial(name.text.toString().trim().ifEmpty { Urls.shortHost(full).substringBefore('.').replaceFirstChar { it.uppercase(Tr.locale) } }, full)
                Prefs.dial = if (i == null) Prefs.dial + d else Prefs.dial.toMutableList().apply { set(i, d) }
                s.done { refresh() }
            }, t = 14, b = 4)
        }
        s.show()
        url.showKeyboard()
    }
}
