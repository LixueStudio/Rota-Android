package com.rota.browser

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.Gravity
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** The second page of the menu: things you need now and then. */
fun toolsSheet(act: BrowserActivity) = Sheet(act, t("Araçlar")) {
    val tab = act.current
    val page = tab != null && !tab.home && tab.web != null
    plates = true
    if (page) {
        heading("Bu sayfa")
        item("book", t("Sonra oku"), t("Yazısı kaydedilir, internetsiz de açılır")) { LaterScreen.add(act) }
        item("wand", t("Öğe gizle"), t("Sayfadaki rahatsız eden bir kutuya dokun, bir daha görünmesin")) { Zap.start(act) }
        val p = tab!!.price
        if (!act.isPrivate) {
            if (p != null) item("bell", t("Fiyatı düşünce haber ver"), t("Şimdi %s", Prices.money(p.now, p.currency)) + if (p.points.size > 1) " · " + t("en düşük %s", Prices.money(p.low, p.currency)) else "") { Watch.start(act, tab, "price") }
            else item("bell", t("Sayfa değişince haber ver"), t("Rota ara sıra bakar, yeni bir şey varsa bildirir")) { Watch.start(act, tab, "page") }
        }
        if (!act.isPrivate) item("clock", t("Sonra hatırlat"), t("Sekme kapanır, seçtiğin saatte geri gelir")) { Snooze.ask(act) }
        item("speed", t("Video hızı"), t("Yavaşlat ya da hızlandır")) { VideoSpeed.ask(act) }
        item("camera", t("Tam sayfa ekran görüntüsü"), t("Sayfanın tamamı tek resim olur")) { Shot.take(act) }
        item("print", t("PDF yap / yazdır")) { act.print() }
        item("qr", t("Adresin karekodunu göster"), t("Başka bir telefon okutup açabilir")) { Qr.show(act, tab.url) }
        if (!act.isPrivate) item("external", t("Ana ekrana ekle")) { act.toHomeScreen() }
    }
    if (page) heading("Rota")
    item("qr", t("Karekod oku")) { QrLayer(act).show() }
    item("speed", t("Hız testi"), t("İnternetin ne kadar hızlı")) { SpeedScreen(act).show() }
    if (!act.isPrivate) {
        item("focus", t("Odak modu"), if (Focus.on) t("%s dakika kaldı", Focus.left) else t("Dikkatini dağıtan siteler bir süre açılmasın")) { FocusScreen(act).show() }
        item("book", t("Haber akışı"), t("Sevdiğin sitelerin yeni yazıları tek listede")) { NewsScreen(act).show() }
        item("note", t("Yazı kurtarma"), t("Sitelerde yazdığın uzun yazılar bir hafta saklanır")) { Kid.ask(act) { DraftsScreen(act).show() } }
        if (Snooze.all().isNotEmpty()) item("clock", t("Sonraya bıraktıkların"), t("%s sekme bekliyor", Snooze.all().size)) { SnoozeScreen(act).show() }
        item("layers", t("Kayıtlı oturumlar"), t("Açık sekmeleri bir adla sakla")) { SessionsScreen(act).show() }
        item("bell", t("Fiyatlar ve takip"), t("Haber verilecekler ve baktığın ürünlerin fiyatı")) { WatchScreen(act).show() }
        item("clock", t("Site süreleri"), t("Hangi sitede ne kadar kaldın, günlük sınır")) { UsageScreen(act).show() }
        item("desktop", t("Bilgisayarım"), t("Bilgisayardaki Rota’nın sekmeleri ve yer imleri")) { SyncScreen(act).show() }
    }
}.show()

/** The whole page as one picture: scrolled down screen by screen and put together. */
object Shot {
    var busy = false
        private set
    private const val TALL = 16000 // of the finished picture; about 35 MB while it is being made

    // Bars that stay on screen while scrolling would be repeated on every piece.
    private const val HIDE = "(()=>{const l=[];for(const e of document.querySelectorAll('body *')){const p=getComputedStyle(e).position;if(p==='fixed'||p==='sticky'){l.push([e,e.style.getPropertyValue('visibility'),e.style.getPropertyPriority('visibility')]);e.style.setProperty('visibility','hidden','important')}}window.__rotaShot=l})()"
    private const val BACK = "(()=>{for(const [e,v,p] of window.__rotaShot||[])v?e.style.setProperty('visibility',v,p):e.style.removeProperty('visibility');delete window.__rotaShot})()"

    fun take(act: BrowserActivity) {
        val tab = act.current ?: return
        val w = tab.web ?: return
        if (busy || w.width == 0) return
        busy = true
        val y0 = w.scrollY
        val k = minOf(1f, 1080f / w.width)
        // Nothing may be touched meanwhile; the cover is clear and doesn't show in the picture.
        val cover = android.view.View(act).apply { isClickable = true }
        act.addContentView(cover, android.view.ViewGroup.LayoutParams(MATCH, MATCH))
        w.scrollTo(0, 0)
        ui(500) {
            val total = w.pageHeight.coerceAtLeast(w.height)
            val out = try { Bitmap.createBitmap((w.width * k).toInt(), minOf((total * k).toInt(), TALL), Bitmap.Config.RGB_565) } catch (e: OutOfMemoryError) { null }
            val tile = Bitmap.createBitmap(w.width, w.height, Bitmap.Config.ARGB_8888)
            val at = IntArray(2)
            fun end(ok: Boolean) {
                tab.js(BACK)
                w.scrollTo(0, y0)
                (cover.parent as? android.view.ViewGroup)?.removeView(cover)
                tile.recycle()
                busy = false
                if (!ok || out == null) return act.toast(t("Ekran görüntüsü alınamadı"))
                val name = Urls.shortHost(tab.url).ifEmpty { "sayfa" } + java.text.SimpleDateFormat("-yyyy-MM-dd-HHmmss", java.util.Locale.US).format(java.util.Date()) + ".jpg"
                io {
                    val b = java.io.ByteArrayOutputStream()
                    out.compress(Bitmap.CompressFormat.JPEG, 90, b)
                    out.recycle()
                    act.downloads.write(name, "image/jpeg", b.toByteArray())
                }
            }
            if (out == null) return@ui end(false)
            val cv = android.graphics.Canvas(out)
            fun piece(y: Int) {
                if (tab.web !== w || act.current != tab || act.isDestroyed) return end(false)
                w.scrollTo(0, minOf(y, total - w.height))
                ui(if (y == 0) 120L else 260L) {
                    w.getLocationInWindow(at)
                    try {
                        android.view.PixelCopy.request(act.window, android.graphics.Rect(at[0], at[1], at[0] + w.width, at[1] + w.height), tile, { r ->
                            if (r != android.view.PixelCopy.SUCCESS) return@request end(false)
                            val top = w.scrollY * k
                            cv.drawBitmap(tile, null, android.graphics.RectF(0f, top, w.width * k, top + w.height * k), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                            if (y == 0) tab.js(HIDE)
                            val next = y + w.height
                            if (next >= total || next * k >= TALL) end(true) else piece(next)
                        }, mainHandler)
                    } catch (e: IllegalArgumentException) {
                        end(false)
                    }
                }
            }
            piece(0)
        }
    }
}

/** Hides a part of a page for good: touch it, it's gone on that site from now on (src/main/zapper.js). */
object Zap {
    fun ok(s: String) = s.length in 1..499 && !Regex("[{};@<]|/\\*").containsMatchIn(s)

    fun start(act: BrowserActivity) {
        val tab = act.current ?: return
        val host = Urls.host(tab.url)
        val code = act.assets.open("zap.js").bufferedReader().use { it.readText() }
        val words = JSONObject().put("hint", t("Gizlemek istediğin yere dokun")).put("count", t("%s öğe gizlendi")).put("undo", t("Geri al")).put("done", t("Bitti"))
        tab.js("$code($words)")
        fun poll() {
            if (tab.web == null || Urls.host(tab.url) != host) return
            tab.js("(()=>{const r=window.__rotaZapOut;if(r===undefined)return '';delete window.__rotaZapOut;return JSON.stringify(r)})()") { raw ->
                val s = JSONTokener(raw).nextValue() as? String ?: ""
                if (s.isEmpty()) { ui(400) { poll() }; return@js }
                val a = try { JSONArray(s) } catch (e: Exception) { return@js }
                val list = (0 until minOf(a.length(), 50)).map { a.optString(it) }.filter { ok(it) }
                if (list.isEmpty()) return@js
                if (!act.isPrivate) io { list.forEach { Db.it.hide(host, it) } }
                act.toast(t("%s öğe gizlendi", list.size), t("Geri al")) { io { Db.it.unhide(host); ui { tab.web?.reload() } } }
            }
        }
        ui(600) { poll() }
    }
}

/** Marker pen: passages you marked come back when you open the page again (src/main/pagetools.js). */
object Marks {
    private val code by lazy { App.it.assets.open("marks.js").bufferedReader().use { it.readText() } }

    fun show(tab: Tab) = io {
        val list = Db.it.marks(tab.url)
        if (list.isNotEmpty()) for (d in listOf(200L, 2500L)) ui(d) { tab.js("$code(${JSONArray(list)})") }
    }

    fun add(act: BrowserActivity, tab: Tab, text: String) {
        val s = text.trim()
        if (s.isEmpty()) return
        if (act.isPrivate) { tab.js("$code(${JSONArray(listOf(s))})"); return }
        io {
            Db.it.addMark(tab.url, s)
            val all = Db.it.marks(tab.url)
            ui {
                tab.js("$code(${JSONArray(all)})")
                act.toast(t("Vurgulandı"), t("Hepsini sil")) { io { Db.it.clearMarks(tab.url); ui { tab.js("CSS.highlights.delete('rota-hl')") } } }
            }
        }
    }
}

/** Sponsored parts of YouTube videos (SponsorBlock). Only 4 characters of the video id's hash leave the phone. */
object Sponsor {
    private val cache = HashMap<String, String>()
    private val code by lazy { App.it.assets.open("sponsor.js").bufferedReader().use { it.readText() } }

    fun check(tab: Tab) {
        val u = tab.url
        if (!Prefs.sponsorBlock || Urls.site(Urls.host(u)) != "youtube.com") return
        val id = Regex("[?&]v=([\\w-]{11})").find(u)?.groupValues?.get(1) ?: return
        val words = JSONObject().put("sponsor", t("Sponsor")).put("selfpromo", t("Tanıtım")).put("intro", t("Giriş")).put("outro", t("Bitiş")).put("interaction", t("Abone ol hatırlatması")).put("skipped", t("%s atlandı"))
        fun run(s: String) { if (tab.url.contains(id)) tab.js("$code($s,'$id',$words)") }
        synchronized(cache) { cache[id] }?.let { return run(it) }
        io {
            val hash = java.security.MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }.take(4)
            val out = JSONArray()
            try {
                val a = JSONArray(Web.get("https://sponsor.ajay.app/api/skipSegments/$hash?categories=" + Urls.enc("[\"sponsor\",\"selfpromo\",\"intro\",\"outro\",\"interaction\"]")))
                for (i in 0 until a.length()) a.getJSONObject(i).takeIf { it.optString("videoID") == id }?.getJSONArray("segments")?.let { s ->
                    for (k in 0 until s.length()) s.getJSONObject(k).let { x -> out.put(JSONObject().put("from", x.getJSONArray("segment").getDouble(0)).put("to", x.getJSONArray("segment").getDouble(1)).put("cat", x.optString("category"))) }
                }
            } catch (e: java.io.IOException) {
                if (e.message != "HTTP 404") return@io // 404 = nothing known about these videos
            }
            synchronized(cache) { if (cache.size > 200) cache.clear(); cache[id] = out.toString() }
            if (out.length() > 0) ui { run(out.toString()) }
        }
    }
}

/** QR codes: made here (byte mode, error correction M), read with the desktop's own reader. */
object Qr {
    fun show(act: BrowserActivity, url: String) {
        val m = make((Urls.clean(url) ?: url).toByteArray()) ?: return act.toast(t("Bu adres karekod için çok uzun"))
        val n = m.size + 8
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        b.eraseColor(-1)
        for (y in m.indices) for (x in m.indices) if (m[y][x]) b.setPixel(x + 4, y + 4, 0xff000000.toInt())
        Sheet(act, Urls.shortHost(url)) {
            add(ImageView(act).apply {
                setImageBitmap(Bitmap.createScaledBitmap(b, n * 10, n * 10, false))
                adjustViewBounds = true
                background = rounded(-1, dp(18).toFloat())
                clipToOutline = true
                contentDescription = t("Karekod")
            }, h = act.dp(290), t = 6, b = 10)
            note(t("Öteki telefonun kamerasını buna tut."))
        }.show()
    }

    // Version: total codewords, error correction words per block, blocks (group 1: count, data words; group 2: count)
    private val M = arrayOf(
        intArrayOf(26, 10, 1, 16, 0), intArrayOf(44, 16, 1, 28, 0), intArrayOf(70, 26, 1, 44, 0), intArrayOf(100, 18, 2, 32, 0), intArrayOf(134, 24, 2, 43, 0),
        intArrayOf(172, 16, 4, 27, 0), intArrayOf(196, 18, 4, 31, 0), intArrayOf(242, 22, 2, 38, 2), intArrayOf(292, 22, 3, 36, 2), intArrayOf(346, 26, 4, 43, 1),
        intArrayOf(404, 30, 1, 50, 4), intArrayOf(466, 22, 6, 36, 2), intArrayOf(532, 22, 8, 37, 1), intArrayOf(581, 24, 4, 40, 5), intArrayOf(655, 24, 5, 41, 5),
    )
    private val ALIGN = arrayOf(intArrayOf(), intArrayOf(6, 18), intArrayOf(6, 22), intArrayOf(6, 26), intArrayOf(6, 30), intArrayOf(6, 34), intArrayOf(6, 22, 38), intArrayOf(6, 24, 42), intArrayOf(6, 26, 46), intArrayOf(6, 28, 50), intArrayOf(6, 30, 54), intArrayOf(6, 32, 58), intArrayOf(6, 34, 62), intArrayOf(6, 26, 46, 66), intArrayOf(6, 26, 48, 70))

    private fun mul(a: Int, b: Int): Int {
        var r = 0
        for (i in 7 downTo 0) { r = (r shl 1) xor ((r ushr 7) * 0x11d); r = r xor ((b ushr i and 1) * a) }
        return r
    }

    /** The code as rows of dark (true) and light squares; null when the text doesn't fit. */
    fun make(data: ByteArray): Array<BooleanArray>? {
        val v = M.indices.firstOrNull { i -> val s = M[i]; val room = s[0] - s[1] * (s[2] + s[4]); data.size + (if (i < 9) 2 else 3) <= room } ?: return null
        val s = M[v]
        val ver = v + 1
        val room = s[0] - s[1] * (s[2] + s[4])
        val bits = ArrayList<Boolean>()
        fun push(x: Int, n: Int) { for (i in n - 1 downTo 0) bits.add(x ushr i and 1 == 1) }
        push(4, 4)
        push(data.size, if (ver < 10) 8 else 16)
        data.forEach { push(it.toInt() and 255, 8) }
        repeat(minOf(4, room * 8 - bits.size)) { bits.add(false) }
        while (bits.size % 8 != 0) bits.add(false)
        val words = ArrayList<Int>()
        for (i in bits.indices step 8) words.add((0..7).fold(0) { a, k -> a * 2 + if (bits[i + k]) 1 else 0 })
        var pad = 0xec
        while (words.size < room) { words.add(pad); pad = pad xor 0xec xor 0x11 }
        // error correction
        val gen = IntArray(s[1]).also { it[s[1] - 1] = 1 }
        var root = 1
        repeat(s[1]) {
            for (j in gen.indices) { gen[j] = mul(gen[j], root); if (j + 1 < gen.size) gen[j] = gen[j] xor gen[j + 1] }
            root = mul(root, 2)
        }
        val blocks = ArrayList<List<Int>>()
        val fix = ArrayList<IntArray>()
        var at = 0
        for (b in 0 until s[2] + s[4]) {
            val part = words.subList(at, at + s[3] + if (b < s[2]) 0 else 1)
            at += part.size
            val r = IntArray(s[1])
            for (x in part) {
                val f = x xor r[0]
                System.arraycopy(r, 1, r, 0, r.size - 1)
                r[r.size - 1] = 0
                for (i in r.indices) r[i] = r[i] xor mul(gen[i], f)
            }
            blocks.add(part)
            fix.add(r)
        }
        val all = ArrayList<Int>()
        for (i in 0..s[3]) blocks.forEach { if (i < it.size) all.add(it[i]) }
        for (i in 0 until s[1]) fix.forEach { all.add(it[i]) }
        // the grid
        val n = 17 + 4 * ver
        val g = Array(n) { BooleanArray(n) }
        val used = Array(n) { BooleanArray(n) }
        fun set(x: Int, y: Int, d: Boolean) { if (x in 0 until n && y in 0 until n) { g[y][x] = d; used[y][x] = true } }
        for (i in 0 until n) { set(6, i, i % 2 == 0); set(i, 6, i % 2 == 0) }
        for ((cx, cy) in listOf(3 to 3, n - 4 to 3, 3 to n - 4)) for (dy in -4..4) for (dx in -4..4) maxOf(Math.abs(dx), Math.abs(dy)).let { set(cx + dx, cy + dy, it != 2 && it != 4) }
        val al = ALIGN[v]
        for (y in al) for (x in al) if (!(x == 6 && y == 6 || x == 6 && y == n - 7 || x == n - 7 && y == 6)) for (dy in -2..2) for (dx in -2..2) set(x + dx, y + dy, maxOf(Math.abs(dx), Math.abs(dy)) != 1)
        fun format(mask: Int) {
            val d = mask // level M is 00
            var r = d
            repeat(10) { r = (r shl 1) xor ((r ushr 9) * 0x537) }
            val f = (d shl 10 or r) xor 0x5412
            fun b(i: Int) = f ushr i and 1 == 1
            for (i in 0..5) set(8, i, b(i))
            set(8, 7, b(6)); set(8, 8, b(7)); set(7, 8, b(8))
            for (i in 9..14) set(14 - i, 8, b(i))
            for (i in 0..7) set(n - 1 - i, 8, b(i))
            for (i in 8..14) set(8, n - 15 + i, b(i))
            set(8, n - 8, true)
        }
        format(0)
        if (ver >= 7) {
            var r = ver
            repeat(12) { r = (r shl 1) xor ((r ushr 11) * 0x1f25) }
            val f = ver shl 12 or r
            for (i in 0..17) { val b = f ushr i and 1 == 1; set(n - 11 + i % 3, i / 3, b); set(i / 3, n - 11 + i % 3, b) }
        }
        var i = 0
        var right = n - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (k in 0 until n) for (j in 0..1) {
                val x = right - j
                val y = if ((right + 1) and 2 == 0) n - 1 - k else k
                if (!used[y][x] && i < all.size * 8) { g[y][x] = all[i ushr 3] ushr (7 - (i and 7)) and 1 == 1; i++ }
            }
            right -= 2
        }
        fun flip(m: Int) {
            for (y in 0 until n) for (x in 0 until n) if (!used[y][x]) {
                val f = when (m) { 0 -> (x + y) % 2; 1 -> y % 2; 2 -> x % 3; 3 -> (x + y) % 3; 4 -> (x / 3 + y / 2) % 2; 5 -> x * y % 2 + x * y % 3; 6 -> (x * y % 2 + x * y % 3) % 2; else -> ((x + y) % 2 + x * y % 3) % 2 }
                if (f == 0) g[y][x] = !g[y][x]
            }
        }
        fun cost(): Int {
            var c = 0
            var dark = 0
            for (a in 0..1) for (y in 0 until n) {
                var run = 0
                var last = false
                for (x in 0 until n) {
                    val d = if (a == 0) g[y][x] else g[x][y]
                    if (a == 0 && d) dark++
                    if (x > 0 && d == last) { run++; if (run == 5) c += 3 else if (run > 5) c++ } else { run = 1; last = d }
                }
            }
            for (y in 1 until n) for (x in 1 until n) if (g[y][x] == g[y - 1][x] && g[y][x] == g[y][x - 1] && g[y][x] == g[y - 1][x - 1]) c += 3
            return c + Math.abs(dark * 20 - n * n * 10) / (n * n) * 10
        }
        val best = (0..7).minByOrNull { m -> flip(m); format(m); cost().also { flip(m) } }!!
        flip(best)
        format(best)
        return g
    }
}

/** Camera view that looks for a QR code. The reader is the desktop's (src/main/qrdecode.js), run on a page of our own. */
@SuppressLint("ViewConstructor", "SetJavaScriptEnabled")
class QrLayer(act: BrowserActivity, private val use: ((String) -> Unit)? = null) : Screen(act, "Karekod oku") {
    private val web = WebView(act)
    private var found = false

    init {
        web.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mediaPlaybackRequiresUserGesture = false
        }
        web.setBackgroundColor(0xff000000.toInt())
        // Nothing on this page comes from the network.
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest) = WebResourceResponse("text/plain", "utf-8", "".byteInputStream())
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(r: PermissionRequest) {
                if (r.origin.host == HOST && r.resources.contentEquals(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))) r.grant(r.resources) else r.deny()
            }
        }
        content.addView(web, flp(MATCH, MATCH))
        content.addView(act.label(t("Kamerayı karekoda tut"), 15, -1, true).apply { gravity = Gravity.CENTER; setPadding(dp(18), dp(12), dp(18), dp(12)); background = rounded(0xb0000000.toInt(), dp(24).toFloat()) }, flp(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = act.dp(40) })
    }

    override fun shown() = act.withPermissions(android.Manifest.permission.CAMERA) { ok ->
        if (!ok) { close(); return@withPermissions act.toast(t("Karekod okumak için kamera izni gerekiyor")) }
        io {
            val reader = act.assets.open("qrdecode.js").bufferedReader().use { it.readText() }
            val page = act.assets.open("qr.html").bufferedReader().use { it.readText() }.replace("/*READER*/", reader)
            ui { if (open) { web.loadDataWithBaseURL("https://$HOST/", page, "text/html", "utf-8", null); poll() } }
        }
    }

    private fun poll() {
        if (!open || found) return
        web.evaluateJavascript("window.rotaText||''") { raw ->
            val s = JSONTokener(raw).nextValue() as? String ?: ""
            if (s.isEmpty()) return@evaluateJavascript ui(300) { poll() }
            found = true
            close()
            if (s == "!kamera") return@evaluateJavascript act.toast(t("Kamera açılamadı"))
            use?.invoke(s) ?: result(s)
        }
    }

    /** A code is never opened by itself: you see where it leads first. */
    private fun result(s: String) = Sheet(act, t("Karekodda yazan")) {
        note(s.take(600))
        if (Urls.isWeb(s)) {
            note(t("Gideceği site: %s", Urls.host(s)))
            item("plus", t("Yeni sekmede aç")) { act.newTab(s, true) }
        } else item("search", t("İnternette ara")) { act.newTab(Urls.search(s.take(300)), true) }
        item("copy", t("Kopyala")) { act.copy(s) }
    }.show()

    override fun closed() { ui(300) { web.destroy() } }

    private companion object { const val HOST = "karekod.rota.invalid" }
}
