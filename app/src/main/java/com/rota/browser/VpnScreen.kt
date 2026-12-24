package com.rota.browser

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.net.Uri
import android.provider.Settings
import android.text.InputType
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.TextView
import java.util.Locale
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** The big round switch: grey when off, a running arc while connecting, glowing in the theme's colours when on. */
@SuppressLint("ViewConstructor")
class PowerButton(act: BrowserActivity) : View(act) {
    var state = Vpn.State.OFF
        set(s) {
            if (field == s) return
            field = s
            move()
            invalidate()
        }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val icon = context.getDrawable(R.drawable.ic_power)!!.mutate()
    private var phase = 0f
    private var anim: ValueAnimator? = null

    init {
        isClickable = true
        isFocusable = true
    }

    private fun move() {
        anim?.cancel()
        anim = null
        if (!isAttachedToWindow || state == Vpn.State.OFF || !ValueAnimator.areAnimatorsEnabled()) return
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (state == Vpn.State.ON) 3600 else 1200
            repeatCount = if (state == Vpn.State.ON) 3 else ValueAnimator.INFINITE // it settles: nothing moves for ever
            interpolator = LinearInterpolator()
            addUpdateListener { phase = it.animatedValue as Float; this@PowerButton.invalidate() }
            start()
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); move() }
    override fun onDetachedFromWindow() { anim?.cancel(); super.onDetachedFromWindow() }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        animate().scaleX(if (isPressed) .95f else 1f).scaleY(if (isPressed) .95f else 1f).setDuration(120).start()
    }

    override fun onDraw(c: Canvas) {
        val x = width / 2f
        val y = height / 2f
        val r = min(width, height) * .33f
        val on = state == Vpn.State.ON
        val a = if (state == Vpn.State.PROBLEM) Theme.warn else Theme.accent
        val b = if (state == Vpn.State.PROBLEM) 0xffea580c.toInt() else Theme.accent2
        if (state != Vpn.State.OFF) {
            val k = if (on) .5f + .5f * sin(phase * 2 * PI).toFloat() else .3f
            p.style = Paint.Style.FILL
            p.shader = RadialGradient(x, y, r * 1.5f, intArrayOf(Theme.fade(a, .42f + .12f * k), Theme.fade(b, .16f), Theme.fade(b, 0f)), floatArrayOf(.45f, .75f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(x, y, r * 1.5f, p)
        }
        p.style = Paint.Style.FILL
        p.shader = if (on) LinearGradient(x - r, y - r, x + r, y + r, a, b, Shader.TileMode.CLAMP) else null
        p.color = Theme.card
        c.drawCircle(x, y, r, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(5).toFloat()
        p.strokeCap = Paint.Cap.ROUND
        p.shader = null
        p.color = if (on) 0x33ffffff else Theme.line
        val q = r + dp(9)
        c.drawCircle(x, y, q, p)
        if (state != Vpn.State.OFF) {
            p.shader = LinearGradient(x - q, y - q, x + q, y + q, a, b, Shader.TileMode.CLAMP)
            p.color = -1
            if (on) c.drawCircle(x, y, q, p) else c.drawArc(x - q, y - q, x + q, y + q, phase * 360 - 90, 100f, false, p)
        }
        val s = (r * .46f).toInt()
        icon.setTint(if (on) Theme.onAccent else if (state == Vpn.State.OFF) Theme.muted else a)
        icon.setBounds((x - s).toInt(), (y - s).toInt(), (x + s).toInt(), (y + s).toInt())
        icon.draw(c)
    }
}

/** VPN and connection: the switch, your servers, the proxy. */
class VpnScreen(act: BrowserActivity) : FormScreen(act, "VPN ve bağlantı") {
    private var servers: List<VpnServer>? = null
    private var broken = false
    private val power = PowerButton(act)
    private val head = act.label("", 21, bold = true).apply { gravity = Gravity.CENTER }
    private val sub = act.label("", 14, Theme.muted).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }
    private var where: String? = null
    private val changed: () -> Unit = { live() }
    private val beat = object : Runnable { override fun run() { live(); view.postDelayed(this, 1000) } }

    init {
        power.setOnClickListener { flip() }
        refresh()
        load()
    }

    override fun shown() {
        Vpn.listeners.add(changed)
        Route.listeners.add(changed)
        beat.run()
    }

    override fun closed() {
        Vpn.listeners.remove(changed)
        Route.listeners.remove(changed)
        view.removeCallbacks(beat)
    }

    override fun uncovered() { super.uncovered(); load() }

    private fun load() = io {
        val l = try { VpnServers.all().also { broken = false } } catch (e: Exception) { broken = true; emptyList() }
        ui { servers = l; refresh() }
    }

    private fun flip() {
        power.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
        if (Vpn.state != Vpn.State.OFF || Prefs.vpnOn) return Kid.ask(act) { Vpn.off(act); where = null }
        if (Route.other) return act.confirm(t("Başka bir VPN açık"), t("Telefonda aynı anda tek VPN çalışır. Rota’nınkini açarsan öbürü kapanır."), "Rota’nınkini aç") { start() }
        start()
    }

    private fun start() {
        if (!WgCrypto.available) return act.toast(t(Vpn.TOO_OLD))
        if (servers.isNullOrEmpty()) return add()
        where = null
        Vpn.on(act)
    }

    /** Only the moving parts, once a second. */
    private fun live() {
        // "Protected" is only said when Android itself shows the VPN too.
        val ghost = Vpn.state == Vpn.State.ON && !Route.vpn && System.currentTimeMillis() - Vpn.since > 4000
        val s = if (ghost) Vpn.State.PROBLEM else Vpn.state
        val other = s == Vpn.State.OFF && Route.other
        power.state = if (other) Vpn.State.ON else s
        val name = t(if (s != Vpn.State.OFF) "VPN’i kapat" else "VPN’i aç")
        if (power.contentDescription != name) power.contentDescription = name
        put(head, when {
            other -> t("Bağlantın korunuyor")
            s == Vpn.State.ON -> t("Bağlantın korunuyor")
            s == Vpn.State.CONNECTING -> t("Bağlanıyor…")
            s == Vpn.State.PROBLEM -> t("Bağlantı bekleniyor")
            else -> t("VPN kapalı")
        })
        put(sub, when {
            !WgCrypto.available -> t(Vpn.TOO_OLD)
            other -> t("Telefonundaki başka bir VPN uygulaması açık (örneğin Cloudflare 1.1.1.1)")
            s == Vpn.State.ON -> {
                val m = (System.currentTimeMillis() - Vpn.since) / 1000
                Vpn.detail + " · " + (if (m >= 3600) "%d:%02d:%02d".format(m / 3600, m / 60 % 60, m % 60) else "%02d:%02d".format(m / 60, m % 60)) + "\n↓ " + Formatter.formatShortFileSize(act, Vpn.rx) + "   ↑ " + Formatter.formatShortFileSize(act, Vpn.tx)
            }
            ghost -> t("Telefon VPN’i göstermiyor: kapatıp yeniden aç")
            s == Vpn.State.PROBLEM -> t(Vpn.detail) + if (Prefs.vpnKill) "\n" + t("O zamana kadar Rota’dan dışarı hiçbir şey çıkmaz") else ""
            s == Vpn.State.CONNECTING -> Vpn.detail
            Vpn.detail.isNotEmpty() -> t(Vpn.detail)
            servers?.isEmpty() == true -> t("Açmak için önce bir sunucu ekle; ücretsizi de var")
            else -> t("Açmak için düğmeye dokun")
        })
    }

    private fun put(v: TextView, s: String) { if (v.text.toString() != s) v.text = s }

    override fun draw() {
        (power.parent as? android.view.ViewGroup)?.removeAllViews()
        col.addView(column(act) {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(power, lp(dp(230), dp(214)))
            addView(head, lp(MATCH, WRAP))
            addView(sub, lp(MATCH, WRAP, t = dp(4), l = dp(16), r = dp(16)))
        }, lp(MATCH, WRAP, b = act.dp(8)))
        live()
        val list = servers ?: return
        if (broken) group(null) { go("warn", "Kayıtlı sunucular açılamıyor", t("Dokun: liste boşaltılır, dosyayı yeniden eklersin")) { io { VpnServers.restart(); ui { load() } } } }
        group("Sunucu") {
            val cur = list.firstOrNull { it.id == Prefs.vpnServer } ?: list.firstOrNull()
            for (s in list) {
                val r = act.listRow(if (s === cur) "check" else "globe", s.name, address(s), plate = true, trailing = act.iconButton("more", "Seçenekler", Theme.muted) { options(s) })
                r.setOnClickListener { if (s !== cur) { Prefs.vpnServer = s.id; refresh(); if (Vpn.state != Vpn.State.OFF) Vpn.on(act) } }
                addView(r)
            }
            go("plus", "Sunucu ekle", t("WireGuard dosyası ya da karekodu")) { add() }
        }
        if (list.isEmpty()) free()
        group("Nasıl çalışsın") {
            val again = { if (Vpn.state != Vpn.State.OFF) Vpn.on(act) }
            pick("layers", "Neyi korusun", listOf("rota" to "Yalnız Rota", "telefon" to "Bütün telefon"), Prefs.vpnScope) { Prefs.vpnScope = it; again() }
            sw("lock", "VPN kesilirse interneti durdur", "Gerçek adresin bir an bile görünmez; Rota bağlantı dönene kadar bekler", Prefs.vpnKill) { Prefs.vpnKill = it; Route.update() }
            sw("power", "Rota açılınca bağlan", null, Prefs.vpnAuto) { Prefs.vpnAuto = it }
        }
        group("Denetle") {
            go("search", "Siteler beni nereden görüyor?", where ?: t("IP adresine ve ülkene Cloudflare’in deneme sayfasından bakar")) { check() }
            go("speed", "Hız testi", t("Yaklaşık 40 MB harcar")) { SpeedScreen(act).show() }
        }
        if (list.isNotEmpty()) free()
        group("Gelişmiş") {
            go("route", "Vekil sunucu (proxy)", if (!Bridge.canProxy) t("Telefonunun WebView sürümü desteklemiyor") else Prefs.proxy.ifEmpty { t("Kapalı") }) { proxy() }
            go("globe", "Site adı sorgularını şifrele (Özel DNS)", t(if (Route.privateDns()) "Açık" else "Telefonun ayarı: Ağ ve internet → Özel DNS. “dns.google” ya da “one.one.one.one” yazabilirsin")) {
                try { act.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) } catch (e: Exception) { act.toast(t("Telefonun ayarlarından Ağ ve internet bölümüne gir")) }
            }
        }
        col.addView(act.label(t("VPN, sitelerin ve internet sağlayıcının gerçek adresini görmesini önler. Trafiğini bu kez VPN sunucusunun sahibi taşır: yalnız güvendiğin bir sunucuyu ekle. VPN seni hesabınla girdiğin sitelere karşı gizlemez."), 13, Theme.muted).apply { setLineSpacing(0f, 1.2f) }, lp(MATCH, WRAP, l = act.dp(14), r = act.dp(14), t = act.dp(18)))
    }

    private fun address(s: VpnServer) = try { WgConfig.parse(s.text).let { it.host + if (it.full) "" else " · " + t("yalnız kendi ağı için") } } catch (e: WgConfig.Wrong) { t(e.message!!) }

    private fun free() = group("Ücretsiz VPN") {
        val there = act.packageManager.getLaunchIntentForPackage(CLOUDFLARE)
        go("cloud", "Cloudflare 1.1.1.1 (WARP)", t(if (there != null) "Yüklü. Dokun, kendi uygulamasından aç; Rota da onu kullanır" else "Bilgisayardaki Rota’nın kullandığı VPN. Kendi uygulaması var: kur, orada aç; Rota da onu kullanır")) {
            try { act.startActivity(there ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$CLOUDFLARE"))) } catch (e: Exception) { close(); act.newTab("https://one.one.one.one/", true) }
        }
        go("vpn", "Proton VPN’in ücretsiz hesabı", t("Hesabından bir WireGuard dosyası indir, buraya ekle: düğme Rota’nın içinde olur")) { act.closeLayers(); act.newTab("https://protonvpn.com/support/wireguard-configurations/", true) }
    }

    // ---------------------------------------------------------------- servers
    private fun add() = Sheet(act, t("Sunucu ekle")) {
        note(t("VPN sağlayıcının ya da kendi sunucunun verdiği WireGuard dosyası (.conf). İçindeki anahtar telefonda şifreli saklanır."))
        item("folder", t("Dosya seç")) { file() }
        item("qr", t("Karekod okut")) { QrLayer(act) { s -> take(s, "VPN") }.show() }
        item("copy", t("Panodan yapıştır")) {
            val c = act.getSystemService(android.content.ClipboardManager::class.java)
            take(c.primaryClip?.getItemAt(0)?.coerceToText(act)?.toString().orEmpty(), "VPN")
        }
    }.show()

    private fun file() {
        act.forResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")) { r, d ->
            val u = d?.data
            if (r != Activity.RESULT_OK || u == null) return@forResult
            io {
                val text = try { act.contentResolver.openInputStream(u)!!.use { String(it.readNBytesOrLess(60000)) } } catch (e: Exception) { "" }
                val name = act.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
                ui { take(text, name.orEmpty().substringBeforeLast('.')) }
            }
        }
    }

    /** Shows what the file is before it is kept. */
    private fun take(text: String, name: String) {
        val c = try { WgConfig.parse(text) } catch (e: WgConfig.Wrong) { return act.toast(t(e.message!!)) }
        val box = act.input("Ad (örn. Hollanda)", name)
        Sheet(act, t("Sunucuyu ekle")) {
            note(t("Sunucu: %s", c.host + ":" + c.port) + "\n" + t(if (c.full) "Bütün internet trafiği bu sunucudan geçer." else "Yalnız bir iç ağa ulaşmak için; internetin geri kalanı korunmaz.") + "\n" + t("Bu dosyayı sana güvendiğin biri vermediyse ekleme: sunucunun sahibi hangi sitelere girdiğini görebilir."))
            add(box)
            buttons("Ekle", "Vazgeç") {
                io {
                    val s = try { VpnServers.add(box.text.toString(), text) } catch (e: Exception) { null }
                    ui {
                        if (s == null) return@ui act.toast(t("Sunucu kaydedilemedi"))
                        Prefs.vpnServer = s.id
                        load()
                        act.toast(t("%s eklendi", s.name))
                    }
                }
            }
        }.show()
    }

    private fun options(s: VpnServer) = Sheet(act, s.name) {
        item("edit", t("Adını değiştir")) {
            val box = act.input("Ad (örn. Hollanda)", s.name)
            Sheet(act, t("Adını değiştir")) { add(box); buttons("Kaydet", "Vazgeç") { io { VpnServers.rename(s.id, box.text.toString()); ui { load() } } } }.show()
        }
        item("trash", t("Sil"), color = Theme.danger) {
            act.confirm(t("Sunucu silinsin mi?"), t("%s bir daha kullanılamaz; dosyası sende duruyorsa yeniden ekleyebilirsin.", s.name), "Sil") {
                if (Vpn.state != Vpn.State.OFF && (Prefs.vpnServer == s.id || servers?.size == 1)) Vpn.off(act)
                io { VpnServers.remove(s.id); ui { load() } }
            }
        }
    }.show()

    // ---------------------------------------------------------------- where am I, proxy
    private fun check() {
        where = t("Bakılıyor…")
        refresh()
        io {
            val r = try {
                val m = Web.get("https://www.cloudflare.com/cdn-cgi/trace").lines().associate { it.substringBefore('=') to it.substringAfter('=', "") }
                m["ip"]!! + " · " + Locale("", m["loc"].orEmpty()).getDisplayCountry(Tr.locale)
            } catch (e: Exception) { null }
            ui { where = r ?: t("Bakılamadı: internet yok ya da bağlantı bekleniyor"); if (open) refresh() }
        }
    }

    private fun proxy() {
        if (!Bridge.canProxy) return act.toast(t("Telefonunun WebView sürümü desteklemiyor"))
        val box = act.input("socks5://adres:kapı", Prefs.proxy).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }
        lateinit var s: Sheet
        s = Sheet(act, t("Vekil sunucu (proxy)")) {
            note(t("Rota’nın bütün sayfaları bu sunucudan geçer; indirdiğin dosyalar geçmez. Tanımadığın ücretsiz listelerden alma: sahibi trafiğini izleyebilir. Kapatmak için kutuyu boşalt."))
            add(box)
            add(act.button("Kaydet") {
                val x = box.text.toString().trim()
                val r = if (x.isEmpty()) "" else ProxyRule.clean(x)
                if (r == null) { box.error = t("Örnek: socks5://127.0.0.1:1080"); return@button }
                Prefs.proxy = r
                Route.update()
                s.done { act.tabs.forEach { it.web?.reload() }; refresh() }
            }, t = 14, b = 4)
        }
        s.show()
    }

    private companion object { const val CLOUDFLARE = "com.cloudflare.onedotonedotonedotone" }
}

/** How fast the connection is, measured with Cloudflare's public test server (like the desktop's). */
class SpeedScreen(act: BrowserActivity) : Screen(act, "Hız testi") {
    private val num = act.label("0", 62, bold = true).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum"; includeFontPadding = false }
    private val what = act.label(t("Hazır"), 15, Theme.muted).apply { gravity = Gravity.CENTER }
    private val out = column(act)
    private lateinit var go: TextView
    @Volatile private var running = false

    init {
        content.addView(column(act) {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(40), dp(24), 0)
            addView(num, lp(MATCH, WRAP))
            addView(act.label("Mbit/s", 15, Theme.muted).apply { gravity = Gravity.CENTER }, lp(MATCH, WRAP))
            addView(what, lp(MATCH, WRAP, t = dp(12), b = dp(20)))
            go = act.button("Başlat") { start() }
            addView(go, lp(dp(180), dp(50)))
            addView(out, lp(MATCH, WRAP, t = dp(26)))
            addView(act.label(t("Cloudflare’in deneme sunucusuyla ölçülür; yaklaşık 40 MB harcar."), 12.5, Theme.muted).apply { gravity = Gravity.CENTER }, lp(MATCH, WRAP, t = dp(18)))
        })
    }

    /** Starts by itself, but not where every megabyte may cost money. */
    override fun shown() { if (!act.getSystemService(android.net.ConnectivityManager::class.java).isActiveNetworkMetered) start() }
    override fun closed() { running = false }

    private fun show(v: Double) = ui { num.text = if (v < 10) String.format(Tr.locale, "%.1f", v) else v.toInt().toString() }

    private fun start() {
        if (running) return
        running = true
        go.visibility = View.INVISIBLE
        out.removeAllViews()
        io {
            try {
                ui { what.text = t("Tepki süresi ölçülüyor…") }
                val ping = (0 until 6).map { val a = System.nanoTime(); load("__down?bytes=0") { true }; (System.nanoTime() - a) / 1000000 }.drop(1).min()
                ui { what.text = t("İndirme ölçülüyor…") }
                val down = measure { live -> load("__down?bytes=25000000") { live(it) } }
                ui { what.text = t("Yükleme ölçülüyor…") }
                val up = measure { live -> push(live) }
                if (running) ui {
                    show(down)
                    what.text = t("Bitti")
                    out.addView(row(act) {
                        for ((n, v) in listOf("İndirme" to String.format(Tr.locale, "%.1f", down), "Yükleme" to String.format(Tr.locale, "%.1f", up), "Tepki" to "$ping ms")) addView(column(act) {
                            gravity = Gravity.CENTER
                            background = rounded(Theme.bar, dp(18).toFloat())
                            setPadding(0, dp(12), 0, dp(12))
                            addView(act.label(v, 19, bold = true))
                            addView(act.label(t(n), 12.5, Theme.muted))
                        }, lp(0, WRAP, 1f, l = dp(4), r = dp(4)))
                    })
                }
            } catch (e: Exception) {
                ui { what.text = t("Ölçülemedi: internet yok ya da bağlantı bekleniyor") }
            }
            running = false
            ui { go.text = t("Yeniden ölç"); go.visibility = View.VISIBLE }
        }
    }

    private fun measure(f: ((Int) -> Boolean) -> Unit): Double {
        val a = System.nanoTime()
        var n = 0L
        var said = 0L
        f { k ->
            n += k
            val now = System.nanoTime()
            if (now - said > 120_000_000L) { said = now; show(n * 8 / ((now - a) / 1000.0)) }
            running && now - a < 9_000_000_000L
        }
        return n * 8 / ((System.nanoTime() - a) / 1000.0)
    }

    private fun load(path: String, live: (Int) -> Boolean) {
        val c = Route.open("https://speed.cloudflare.com/$path")
        c.connectTimeout = 6000
        c.readTimeout = 6000
        try {
            val b = ByteArray(65536)
            c.inputStream.use { while (true) { val n = it.read(b); if (n < 0 || !live(n)) break } }
        } finally { c.disconnect() }
    }

    private fun push(live: (Int) -> Boolean) {
        val c = Route.open("https://speed.cloudflare.com/__up")
        c.connectTimeout = 6000
        c.readTimeout = 9000
        c.doOutput = true
        c.setFixedLengthStreamingMode(10_000_000)
        try {
            val b = ByteArray(50000)
            c.outputStream.use { o -> repeat(200) { o.write(b); if (!live(b.size)) throw java.io.InterruptedIOException() } }
            c.responseCode
        } catch (e: java.io.InterruptedIOException) { // nine seconds are enough
        } finally { c.disconnect() }
    }
}
