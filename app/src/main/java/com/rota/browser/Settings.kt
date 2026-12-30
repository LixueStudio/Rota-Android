package com.rota.browser

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import java.text.DateFormat
import java.util.Date

/** A page made of groups of rows: settings, VPN, focus… [draw] writes it, [refresh] writes it again in place. */
abstract class FormScreen(act: BrowserActivity, title: String) : Screen(act, title) {
    private val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
    protected lateinit var col: LinearLayout
    var at: Int
        get() = scroll.scrollY
        set(y) { scroll.post { scroll.scrollTo(0, y) } }

    init { content.addView(scroll, flp(MATCH, MATCH)) }

    protected abstract fun draw()

    fun refresh() {
        val y = at
        scroll.removeAllViews()
        col = column(act).apply { setPadding(dp(14), 0, dp(14), dp(40)) }
        scroll.addView(col)
        draw()
        at = y
    }

    /** Coming back from a sub-page: the lines may say something new. */
    override fun uncovered() = refresh()

    protected fun group(name: String?, f: LinearLayout.() -> Unit) {
        if (name != null) col.addView(act.label(t(name), 13.5, Theme.ink, true), lp(MATCH, WRAP, l = act.dp(12), t = act.dp(18), b = act.dp(8)))
        col.addView(column(act) {
            background = rounded(Theme.bar, dp(22).toFloat())
            setPadding(dp(4), dp(4), dp(4), dp(4))
            f()
        }, lp(MATCH, WRAP, t = if (name == null) act.dp(10) else 0))
    }

    protected fun LinearLayout.sw(icon: String, name: String, sub: String?, on: Boolean, f: (Boolean) -> Unit) = addView(act.switchRow(icon, t(name), sub?.let { t(it) }, on, plate = true, change = f))

    protected fun LinearLayout.pick(icon: String, name: String, options: List<Pair<String, String>>, cur: String, f: (String) -> Unit) {
        val r = act.listRow(icon, t(name), t(options.firstOrNull { it.first == cur }?.second ?: ""), plate = true)
        r.setOnClickListener {
            Sheet(act, t(name)) { options.forEach { (id, label) -> item(if (id == cur) "check" else "more", t(label), color = if (id == cur) Theme.ink else Theme.text) { f(id); refresh() } } }.show()
        }
        addView(r)
    }

    protected fun LinearLayout.go(icon: String, name: String, sub: String?, f: () -> Unit) = addView(act.listRow(icon, t(name), sub, plate = true).apply { setOnClickListener { f() } })
}

/** Settings: a short list of pages. [page] is empty for that list. */
@SuppressLint("ViewConstructor")
class SettingsScreen(act: BrowserActivity, val page: String = "") : FormScreen(act, PAGES.firstOrNull { it.id == page }?.name ?: "Ayarlar") {
    class Page(val id: String, val icon: String, val name: String, val sub: String)

    init { refresh() }

    private fun repaint() = ui { act.rebuild() }

    override fun draw() {
        when (page) {
            "gorunum" -> look()
            "yenisekme" -> newTab()
            "arama" -> search()
            "gizlilik" -> privacy()
            "video" -> video()
            "yedek" -> backup()
            "genel" -> general()
            else -> group(null) {
                for (p in PAGES) go(p.icon, p.name, t(p.sub)) {
                    when (p.id) {
                        "guvenlik" -> SecurityScreen(act).show()
                        "vpn" -> VpnScreen(act).show()
                        "sifre" -> VaultScreen(act).open()
                        "kart" -> WalletScreen(act).open()
                        "cocuk" -> kid()
                        "hakkinda" -> about()
                        else -> SettingsScreen(act, p.id).show()
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- looks
    private fun look() {
        group("Tema") {
            pick("moon", "Koyu ya da açık", listOf("system" to "Telefona uy", "dark" to "Koyu", "light" to "Açık"), Prefs.theme) { Prefs.theme = it; repaint() }
            val skins = Theme.skins(act)
            skins.chunked(3).forEach { r ->
                addView(row(act) {
                    gravity = Gravity.TOP
                    for (i in 0 until 3) addView(r.getOrNull(i)?.let { themeCard(it) } ?: View(act), lp(0, WRAP, 1f, l = dp(5), r = dp(5)))
                }, lp(MATCH, WRAP, t = act.dp(6), l = act.dp(5), r = act.dp(5), b = act.dp(6)))
            }
            sw("eye", "Tam siyah", "Koyu temada arka plan simsiyah olur; OLED ekranda pil harcamaz", Prefs.trueBlack) { Prefs.trueBlack = it; repaint() }
        }
        group("Sayfalar") {
            pick("textsize", "Sayfalardaki yazı boyu", listOf("85" to "Küçük", "100" to "Normal", "115" to "Büyük", "130" to "Daha büyük", "160" to "En büyük"), Prefs.textZoom.toString()) { Prefs.textZoom = it.toInt(); act.tabs.forEach { x -> x.applySettings() } }
            sw("moon", "Gece modu", "Açık renkli siteleri de koyu gösterir", Prefs.nightMode) { act.toggleNight() }
        }
        group("Adres çubuğu") {
            sw("down", "Adres çubuğu altta", "Tek elle kullanmak kolay olur", Prefs.barBottom) { Prefs.barBottom = it; ui(180) { act.rebuild() } }
            sw("up", "Kaydırınca çubuğu gizle", null, Prefs.hideBar) { Prefs.hideBar = it }
        }
    }

    /** A little window in the theme's own colours. */
    private fun themeCard(s: Skin) = column(act) {
        val on = Prefs.skin == s.id || s.id == "mor" && Theme.skin.id == "mor"
        val c = if (Theme.dark) s.dark else s.light
        val accent = if (!Theme.dark && s.id == "grafit") 0xff52525b.toInt() else s.accent
        gravity = Gravity.CENTER_HORIZONTAL
        addView(FrameLayout(act).apply {
            background = rounded(c[0], dp(14).toFloat(), if (on) Theme.text else Theme.line, if (on) dp(2) else 1)
            addView(View(act).apply { background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(accent, s.accent2)).apply { cornerRadius = dp(9).toFloat() } }, flp(MATCH, dp(30)).apply { setMargins(dp(7), dp(7), dp(7), 0) })
            addView(View(act).apply { background = rounded(c[2], dp(5).toFloat()) }, flp(MATCH, dp(10)).apply { setMargins(dp(7), dp(42), dp(24), 0) })
            addView(row(act) {
                background = rounded(c[1], dp(8).toFloat())
                setPadding(dp(5), 0, dp(5), 0)
                addView(View(act).apply { background = rounded(c[3], dp(5).toFloat()) }, lp(0, dp(8), 1f, r = dp(5)))
                addView(View(act).apply { background = rounded(accent, 99f) }, lp(dp(8), dp(8)))
            }, flp(MATCH, dp(16), Gravity.BOTTOM).apply { setMargins(dp(7), 0, dp(7), dp(7)) })
        }, lp(MATCH, dp(84)))
        addView(act.label(t(s.name), 12.5, if (on) Theme.ink else Theme.text, on, lines = 1).apply { gravity = Gravity.CENTER }, lp(MATCH, WRAP, t = dp(5), b = dp(4)))
        contentDescription = t(s.name) + if (on) ", " + t("seçili") else ""
        setOnClickListener {
            if (s.id == "kendi") ownColour() else if (!on) { Prefs.skin = s.id; repaint() }
        }
    }

    private fun ownColour() {
        var hue = FloatArray(3).also { Color.colorToHSV(Prefs.ownColour, it) }
        val show = View(act)
        fun now() = Color.HSVToColor(hue)
        fun paint() { show.background = rounded(now(), act.dp(16).toFloat()) }
        paint()
        Sheet(act, t("Kendi rengin")) {
            add(show, h = act.dp(64), t = 4, b = 10)
            fun slide(name: String, max: Int, value: Int, f: (Int) -> Unit) {
                add(act.label(t(name), 13.5, Theme.muted), t = 6)
                add(SeekBar(act).apply {
                    this.max = max
                    progress = value
                    contentDescription = t(name)
                    progressTintList = android.content.res.ColorStateList.valueOf(Theme.accent)
                    thumbTintList = progressTintList
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(b: SeekBar, p: Int, user: Boolean) { if (user) { f(p); paint() } }
                        override fun onStartTrackingTouch(b: SeekBar) = Unit
                        override fun onStopTrackingTouch(b: SeekBar) = Unit
                    })
                }, h = act.dp(40))
            }
            slide("Renk", 359, hue[0].toInt()) { hue = floatArrayOf(it.toFloat(), hue[1].coerceAtLeast(.35f), hue[2].coerceAtLeast(.45f)) }
            slide("Canlılık", 100, (hue[1] * 100).toInt()) { hue = floatArrayOf(hue[0], it / 100f, hue[2]) }
            slide("Parlaklık", 100, (hue[2] * 100).toInt()) { hue = floatArrayOf(hue[0], hue[1], it / 100f) }
            buttons("Kullan", "Vazgeç") { Prefs.ownColour = now(); Prefs.skin = "kendi"; repaint() }
        }.show()
    }

    // ---------------------------------------------------------------- new tab
    private fun newTab() {
        group("Arka plan") {
            val r = row(act)
            for ((id, name) in Theme.WALL_NAMES) r.addView(column(act) {
                val on = Prefs.wallpaper == id
                addView(FrameLayout(act).apply {
                    addView(View(act).apply {
                        background = if (id == "resim" && !Picture.file(act).exists()) rounded(Theme.card, 0f) else Wallpaper.of(act, id)
                        outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, v.dp(12).toFloat()) }
                        clipToOutline = true
                    }, flp(MATCH, MATCH).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
                    if (id == "resim") addView(act.iconView("plus", Color.WHITE, 24), flp(MATCH, MATCH))
                    if (on) background = rounded(0, dp(14).toFloat(), Theme.text, dp(2))
                }, lp(dp(76), dp(126)))
                addView(act.label(t(name), 12, if (on) Theme.ink else Theme.text, on, lines = 1).apply { gravity = Gravity.CENTER }, lp(dp(76), WRAP, t = dp(5)))
                contentDescription = t(name) + if (on) ", " + t("seçili") else ""
                setOnClickListener { if (id == "resim") Picture.choose(act) { Prefs.wallpaper = "resim"; repaint() } else { Prefs.wallpaper = id; repaint() } }
            }, lp(WRAP, WRAP, r = act.dp(8)))
            addView(HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; setPadding(dp(8), dp(8), dp(8), dp(8)); clipToPadding = false; addView(r) })
        }
        group("Neler görünsün") {
            sw("clock", "Saat ve tarih", null, Prefs.homeClock) { Prefs.homeClock = it }
            sw("star", "Hızlı erişim", null, Prefs.homeDial) { Prefs.homeDial = it }
            sw("history", "Sık ziyaret ettiklerin", null, Prefs.homeTop) { Prefs.homeTop = it }
            sw("check", "Yapılacaklar", "Küçük bir liste; yalnız bu telefonda durur", Prefs.homeTodo) { Prefs.homeTodo = it }
            sw("cloud", "Döviz kurları", "Dolar, avro ve sterlin kaç lira", Prefs.homeRates) { Prefs.homeRates = it }
            go("place", "Hava durumu", Prefs.weatherCity.ifEmpty { t("Şehir yazınca görünür") }) {
                val city = act.input("Şehir (örn. Ankara)", Prefs.weatherCity)
                Sheet(act, t("Hava durumu")) {
                    note(t("Yalnız yazdığın şehrin adı hava durumu servisine (Open-Meteo) gider; konumun okunmaz. Kapatmak için kutuyu boşalt."))
                    add(city)
                    buttons("Kaydet", "Vazgeç") { Prefs.weatherCity = city.text.toString().trim(); Weather.forget(); refresh() }
                }.show()
            }
        }
    }

    private fun search() = group(null) {
        pick("search", "Arama motoru", Urls.ENGINES.map { it.id to it.name }, Prefs.searchEngine) { Prefs.searchEngine = it }
        sw("sparkle", "Arama önerileri", "Yazdıkların öneri için arama motoruna gider", Prefs.suggestions) { Prefs.suggestions = it }
        go("info", "Kısa yollar", t("Adres çubuğuna yaz: !y YouTube’da, !w Vikipedi’de, !m haritada arar")) {
            Sheet(act, t("Kısa yollar")) {
                note(t("Aramanın başına yaz. Örnek: !y kedi videoları"))
                note(Urls.BANGS.entries.joinToString("\n") { "!${it.key}  ·  ${Urls.shortHost(it.value)}" })
                note(t("Adres çubuğu hesap da yapar: 12*8, 100 dolar kaç tl, 5 km to mil, 30 c to f, #ff8800"))
            }.show()
        }
    }

    // ---------------------------------------------------------------- privacy
    private fun privacy() {
        group("Engelleme") {
            sw("shield", "Reklam ve izleyici engelleme", null, Prefs.shields) { Prefs.shields = it; act.refreshBar(); act.tabs.forEach { x -> x.applySettings() } }
            sw("check", "Çerez uyarılarını gizle", null, Prefs.hideCookieBanners) { Prefs.hideCookieBanners = it; Shields.reload() }
            sw("fill", "Açılır pencereleri engelle", null, Prefs.popupBlocker) { Prefs.popupBlocker = it }
            val at = Shields.updatedAt
            go("reload", "Engelleme listelerini güncelle", when {
                Shields.updating -> t("Güncelleniyor…")
                at == 0L -> t("Listeler henüz indirilmedi")
                else -> t("Son güncelleme: %s", DateFormat.getDateInstance(DateFormat.MEDIUM, Tr.locale).format(Date(at))) + " · " + t("%s kural", String.format(Tr.locale, "%,d", Shields.filters?.count ?: 0))
            }) {
                act.toast(t("Güncelleniyor…"))
                io { val ok = Shields.update(); ui { act.toast(t(if (ok) "Listeler güncellendi" else "Listeler indirilemedi")) } }
            }
        }
        group("Bağlantı") {
            sw("lock", "Her zaman güvenli bağlantı", "Siteleri önce https ile açar", Prefs.httpsOnly) { Prefs.httpsOnly = it }
            sw("warn", "Güvensiz siteden önce sor", "Sitenin https’i yoksa açmadan önce uyarır", Prefs.httpsStrict) { Prefs.httpsStrict = it }
            sw("home", "Ev ağını koru", "Siteler modem ve yazıcı gibi cihazlarına ulaşamaz", Prefs.lanGuard) { Prefs.lanGuard = it; Route.update() }
        }
        group("İzlenme") {
            sw("globe", "Üçüncü taraf çerezlerini engelle", "Bir sitede giriş yapamazsan kapatmayı dene", Prefs.blockThirdPartyCookies) { Prefs.blockThirdPartyCookies = it; act.tabs.forEach { x -> x.applySettings() } }
            sw("eye", "Parmak izi koruması", "Sitelerin telefonunu tanımak için ölçtüğü değerleri değiştirir", Prefs.fingerprint) { Prefs.fingerprint = it; act.tabs.forEach { x -> x.applySettings() } }
            sw("edit", "Takip eklerini temizle", "Bağlantılardaki utm, fbclid gibi ekleri siler", Prefs.urlCleaner) { Prefs.urlCleaner = it }
            sw("note", "Yazı kurtarma", "Sitelerde yazdığın uzun yazıları bir hafta şifreli saklar", Prefs.drafts) { Prefs.drafts = it; if (!it) io { Drafts.remove(null) } }
            sw("info", "“Beni izleme” isteği gönder", null, Prefs.gpc) { Prefs.gpc = it }
        }
        group("Temizlik") {
            sw("history", "Açılışta her şeyi sil", "Rota her açıldığında geçmiş, çerez ve sekmeler temizlenir", Prefs.clearOnExit) { Prefs.clearOnExit = it }
            val sites = Prefs.sites("forgetSites")
            if (sites.isNotEmpty()) go("trash", "Kapatınca unutulan siteler", sites.joinToString()) {
                Sheet(act, t("Kapatınca unutulan siteler")) { sites.forEach { h -> item("close", h, t("Listeden çıkar")) { Prefs.setSiteIn("forgetSites", h, false); refresh() } } }.show()
            }
            go("place", "Site izinlerini sıfırla", t("Kamera, mikrofon ve konum yanıtların")) { Prefs.clearPermissions(); act.toast(t("Site izinleri sıfırlandı")) }
            go("trash", "Gezinme verilerini sil", null) { clearDialog(act) }
        }
    }

    private fun video() = group(null) {
        sw("play", "Video küçük pencerede sürsün", "Tam ekran video izlerken ana ekrana dönünce", Prefs.autoPip) { Prefs.autoPip = it }
        sw("clock", "Videoda kaldığın yeri hatırla", "Uzun videoyu yeniden açınca sorar; yalnız bu telefonda durur", Prefs.videoResume) { Prefs.videoResume = it; act.tabs.forEach { x -> x.applySettings() } }
        sw("forward", "YouTube’da sponsorları atla", "SponsorBlock topluluğunun işaretlediği yerleri geçer. Servise videonun adı değil, 4 harflik bir parçası gider", Prefs.sponsorBlock) { Prefs.sponsorBlock = it }
    }

    private fun backup() {
        group(null) {
            go("cloud", "Şifreli yedek al", t("Yer imleri, geçmiş, notlar, ayarlar, şifreler ve kartlar tek dosyada; kendi parolanla kilitli")) { Backup.export(act) }
            go("history", "Yedeği geri yükle", t("Telefonun ya da bilgisayardaki Rota’nın .rota dosyası")) { Backup.import(act) }
        }
        group("Bilgisayar") { go("desktop", "Bilgisayarla eşitle", t(if (Sync.paired) "Eşleştirildi" else "Bilgisayardaki Rota’nın sekmeleri ve yer imleri")) { SyncScreen(act).show() } }
    }

    private fun general() = group(null) {
        go("star", "Varsayılan tarayıcı", t(if (act.isDefaultBrowser()) "Rota varsayılan tarayıcın" else "Bağlantılar Rota’da açılsın")) { act.askDefaultBrowser() }
        pick("home", "Açılışta", listOf("restore" to "Kaldığım yerden devam et", "newtab" to "Yeni sekme aç"), Prefs.startup) { Prefs.startup = it }
        sw("reload", "Aşağı çekince yenile", null, Prefs.pullRefresh) { Prefs.pullRefresh = it }
        sw("bell", "Fiyat geçmişi tut", "Baktığın ürünlerin fiyatını yazar; yalnız bu telefonda durur", Prefs.priceTracker) { Prefs.priceTracker = it }
        sw("layers", "Bellek tasarrufu", "Uzun süre bakmadığın sekmeler uyur, dokununca geri gelir", Prefs.memorySaver) { Prefs.memorySaver = it }
        sw("bell", "Yeni sürümü haber ver", "Günde bir kez GitHub’a sorar; hiçbir şeyi kendiliğinden kurmaz", Prefs.updateCheck) { Prefs.updateCheck = it }
        sw("sparkle", "LixueStudio açılış ekranı", "Rota’yı simgesinden açınca kısaca görünür; dokununca geçer", Prefs.intro) { Prefs.intro = it }
        if (SearchWidget.possible(act)) go("search", "Ana ekrana arama çubuğu koy", t("Yazarak ya da sesle ara, gizli sekme aç")) { SearchWidget.add(act) }
        pick("translate", "Dil", listOf("auto" to "Telefona uy", "tr" to "Türkçe", "en" to "English"), Prefs.language) { Prefs.language = it; Tr.init(act); repaint() }
    }

    // ---------------------------------------------------------------- child mode, about
    private fun kid() {
        if (!Kid.on) return Kid.setup(act) { refresh() }
        Sheet(act, t("Çocuk modu açık")) {
            note(t("Bugün kalan süre: %s dakika", Kid.left().coerceAtLeast(0)))
            item("plus", t("Bugün 30 dakika daha ver")) { Kid.more(30); act.toast(t("30 dakika eklendi")) }
            item("lock", t("Şimdi kilitle"), t("PIN yeniden sorulur")) { Kid.lockAgain(); act.closeLayers() }
            item("close", t("Çocuk modunu kapat"), color = Theme.danger) { Kid.disable(); act.toast(t("Çocuk modu kapandı")); refresh() }
        }.show()
    }

    private fun about() = Sheet(act, "Rota " + act.version) {
        body.addView(row(act) {
            setPadding(dp(18), dp(4), dp(18), dp(10))
            addView(android.widget.ImageView(act).apply { setImageResource(R.drawable.lixue_mark); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, lp(dp(46), dp(46), r = dp(14)))
            addView(column(act) {
                addView(act.label("LixueStudio", 18, Theme.text, true))
                addView(act.label(t("Android sürümü") + " · " + Update.HOME.removePrefix("https://").trimEnd('/'), 13.5, Theme.muted))
            }, lp(0, WRAP, 1f))
            background = act.pressable(0, 16)
            setOnClickListener { act.closeLayers(); act.newTab(Update.HOME, true) }
        }, lp(MATCH, WRAP))
        item("sparkle", t("Bu sürümde neler yeni")) { whatsNew(act) }
        item("reload", t("Yeni sürüm var mı bak")) { Update.ask(act) }
        item("shield", t("Gizlilik politikası")) { act.closeLayers(); act.newTab(Update.PRIVACY, true) }
        item("edit", t("Sorun bildir")) { act.closeLayers(); act.newTab(Update.HELP, true) }
        item("external", t("Kaynak kodu ve bütün sürümler")) { act.closeLayers(); act.newTab(Update.RELEASES, true) }
        note(t("Rota özgür bir yazılımdır (GPL-3.0). Sayfaları telefonundaki Android System WebView (Chromium) çizer; güvenlik güncellemeleri Play Store’dan gelir."))
        note(t("Engelleme listeleri: EasyList, EasyPrivacy, AdGuard Türkçe, Fanboy. Okuma modu: Mozilla Readability (Apache 2.0). Sponsor atlama: SponsorBlock. Hava durumu: Open-Meteo."))
        val w = android.webkit.WebView.getCurrentWebViewPackage()?.versionName
        if (w != null) note("WebView $w")
    }.show()

    companion object {
        val PAGES = listOf(
            Page("gorunum", "brush", "Görünüm", "Tema, renk, yazı boyu, adres çubuğu"),
            Page("yenisekme", "home", "Yeni sekme", "Arka plan, saat, hava, yapılacaklar, döviz"),
            Page("arama", "search", "Arama", "Arama motoru, öneriler, kısa yollar"),
            Page("guvenlik", "check", "Güvenlik merkezi", "Bütün korumaların durumu tek yerde"),
            Page("gizlilik", "shield", "Gizlilik ve koruma", "Engelleme, güvenli bağlantı, izlenme, temizlik"),
            Page("vpn", "vpn", "VPN ve bağlantı", "Bağlantını gizle, vekil sunucu, özel DNS"),
            Page("sifre", "key", "Şifreler", "Kayıtlı şifrelerin; telefonun kilidiyle açılır"),
            Page("kart", "card", "Kartlar ve bilgilerim", "Ödeme kartların, adresin; her kullanımda kilit sorulur"),
            Page("video", "play", "Video", "Küçük pencere, kaldığın yer, sponsor atlama"),
            Page("cocuk", "child", "Çocuk modu", "Güvenli arama, yetişkin siteleri kapalı, günlük süre"),
            Page("yedek", "cloud", "Yedekleme ve eşitleme", "Şifreli yedek, bilgisayardaki Rota"),
            Page("genel", "settings", "Genel", "Varsayılan tarayıcı, açılış, bellek, dil"),
            Page("hakkinda", "info", "Rota hakkında", "Sürüm ve lisans"),
        )

        /** Settings are behind the PIN in child mode. */
        fun open(act: BrowserActivity) = Kid.ask(act) { SettingsScreen(act).show() }
    }
}
