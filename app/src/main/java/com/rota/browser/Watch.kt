package com.rota.browser

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale

class Price(val url: String, val title: String, val currency: String, val points: List<Pair<String, Double>>, val seen: Long) {
    val now get() = points.last().second
    val low get() = points.minOf { it.second }
    val high get() = points.maxOf { it.second }
}

/** kind: "price" (tells you when it got cheaper) or "page" (tells you when the text changed). [last] = the price or text it is compared with. */
class Watched(val id: Long, val url: String, val title: String, val kind: String, val every: Int, val checked: Long, val last: String, val news: String, val unseen: Boolean, val fails: Int)

/** The parts that need no phone (tools/AppTest.kt). Same rules as the desktop's watch.js. */
object Compare {
    private val CLOCK = Regex("\\b\\d{1,2}:\\d{2}(:\\d{2})?\\b")
    private val AGO = Regex("\\b\\d+\\s*(sn|saniye|dk|dakika|sa|saat|gün|sec|seconds?|min|minutes?|hours?|days?)\\s*(önce|ago)\\b", RegexOption.IGNORE_CASE)
    private val SPACE = Regex("\\s+")

    /** Clocks and "5 minutes ago" change by themselves: they are dropped before comparing. */
    fun clean(text: String) = text.split('\n').map { it.replace(SPACE, " ").trim().replace(CLOCK, "").replace(AGO, "").trim() }.filter { it.length > 2 }.joinToString("\n").take(60000)

    fun news(old: String, new: String): List<String> = old.split('\n').toHashSet().let { o -> new.split('\n').filter { it !in o }.distinct().take(8) }

    /** Half a percent of rounding or exchange rate isn't a sale. */
    fun cheaper(old: Double, new: Double) = new > 0 && new < old * .995

    fun money(v: Double, currency: String, l: Locale): String {
        val n = NumberFormat.getNumberInstance(l).apply { maximumFractionDigits = 2; minimumFractionDigits = if (v % 1.0 == 0.0) 0 else 2 }.format(v)
        return when (currency.uppercase(Locale.ROOT)) { "TRY", "TL" -> "$n ₺"; "USD" -> "$n $"; "EUR" -> "$n €"; "GBP" -> "$n £"; else -> "$n $currency".trim() }
    }
}

/** Price history of products you looked at. Stays on this phone. */
object Prices {
    private val code by lazy { App.it.assets.open("price.js").bufferedReader().use { it.readText() } }
    fun script(text: Boolean) = "$code($text)"
    fun money(v: Double, c: String) = Compare.money(v, c, Tr.locale)

    /** One product, one row: the page's own address for it, if that is on the same site. */
    fun key(url: String, canonical: String): String {
        if (Urls.isWeb(canonical) && Urls.host(canonical) == Urls.host(url)) return canonical.substringBefore('#').take(1500)
        return (Urls.clean(url) ?: url).substringBefore('#').take(1500)
    }

    fun look(tab: Tab) {
        if (!Prefs.priceTracker || tab.act.isPrivate) return
        val u = tab.url
        ui(1500) {
            if (tab.url != u || tab.web == null || tab.error != null) return@ui
            tab.js(script(false)) { r ->
                val o = try { JSONObject(r) } catch (e: org.json.JSONException) { return@js }
                if (tab.url != u) return@js
                io { val p = record(u, o); ui { if (tab.url == u) tab.price = p } }
            }
        }
    }

    /** What the page said, checked: it is a stranger's data. */
    fun record(url: String, o: JSONObject): Price? {
        val v = o.optDouble("price", 0.0)
        if (!(v > 0) || v > 1e9) return null
        val cur = o.optString("currency").trim().uppercase(Locale.ROOT).takeIf { it.length == 3 && it.all { c -> c in 'A'..'Z' } } ?: ""
        return Db.it.addPrice(key(url, o.optString("canonical")), o.optString("title").replace(Regex("\\p{Cf}"), "").replace(Regex("\\s+"), " ").trim().take(200), cur, v)
    }
}

/** One page opened out of sight to read it: no pictures, no windows, no permissions, no link to Rota. */
@SuppressLint("SetJavaScriptEnabled")
class Look(ctx: Context, private val url: String, private val done: (JSONObject?) -> Unit) {
    private var web: WebView? = WebView(ctx)
    @Volatile private var page = url
    private var reading = false

    init {
        val w = web!!
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            blockNetworkImage = true
            allowFileAccess = false
            allowContentAccess = false
            useWideViewPort = true
            userAgentString = Tab.userAgent(ctx, false)
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, !Prefs.blockThirdPartyCookies)
        w.webViewClient = Client()
        w.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.EXACTLY))
        w.layout(0, 0, 1080, 2000)
        w.loadUrl(Net.fix(url), mapOf("Cache-Control" to "no-cache")) // what the site says now, not what was kept
        ui(30000) { end(null) }
    }

    fun end(o: JSONObject?) {
        val w = web ?: return
        web = null
        w.stopLoading()
        w.destroy()
        done(o)
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = r.url.toString().let { !Urls.isWeb(it) || r.isForMainFrame && home(it) }

        // Sent on to the modem or printer: not from here, whatever the page wants.
        private fun home(u: String) = Urls.isPrivateHost(Urls.host(u)) && Urls.host(u) != Urls.host(url)

        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
            val u = r.url.toString()
            if (r.isForMainFrame) {
                if (home(u)) return Net.stop("Rota", "")
                page = u
                return null
            }
            return if (Shields.blocks(r, page)) Shields.empty(r) else null
        }

        override fun onPageFinished(v: WebView, u: String) {
            if (reading || web !== v) return
            reading = true
            // The page's scripts get a moment to fill it in.
            ui(3500) {
                web?.evaluateJavascript(Prices.script(true)) { r -> end(try { JSONObject(r) } catch (e: org.json.JSONException) { null }) }
            }
        }

        override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) { if (r.isForMainFrame) ui { end(null) } }
        override fun onReceivedHttpError(v: WebView, r: WebResourceRequest, e: WebResourceResponse) { if (r.isForMainFrame) ui { end(null) } }
        override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean { end(null); return true }
    }
}

/** Pages and prices you asked to be told about (src/main/watch.js). */
object Watch {
    private const val JOB = 71
    private const val CHANNEL = "takip"
    const val MAX = 30
    val EVERY = listOf(60 to "Saatte bir", 360 to "6 saatte bir", 1440 to "Günde bir")
    private var busy = false

    /** Runs only while something is watched; Android picks the moment (and saves the battery). */
    fun plan(ctx: Context) = io {
        val js = ctx.getSystemService(JobScheduler::class.java)
        val list = Db.it.watched()
        if (list.isEmpty()) { js.cancel(JOB); return@io }
        val gap = list.minOf { it.every } * 60000L
        if (js.getPendingJob(JOB)?.intervalMillis == gap) return@io
        js.schedule(JobInfo.Builder(JOB, ComponentName(ctx, WatchJob::class.java)).setPeriodic(gap).setPersisted(true)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setRequiresBatteryNotLow(true).build())
    }

    fun start(act: BrowserActivity, tab: Tab, kind: String) {
        val p = tab.price
        val url = if (kind == "price") p?.url ?: return else tab.url.substringBefore('#')
        io {
            if (Db.it.watched().size >= MAX) return@io ui { act.toast(t("En çok %s sayfa izlenebilir", MAX)) }
            val id = Db.it.watch(url, if (kind == "price") p!!.title else tab.name, kind, if (kind == "price") 360 else 60, if (kind == "price") p!!.now.toString() else "")
            plan(act)
            ui {
                val told = { ok: Boolean -> act.toast(t(if (!ok) "İzleniyor. Bildirim izni kapalı: haberi yalnız Rota’da görürsün" else if (kind == "price") "Fiyatı düşünce haber veririm" else "Sayfa değişince haber veririm"), t("Göster")) { WatchScreen(act).show() } }
                if (Build.VERSION.SDK_INT >= 33) act.withPermissions(Manifest.permission.POST_NOTIFICATIONS, f = told) else told(true)
                // The first look is what later ones are compared with.
                if (kind == "page") Db.it.watched().firstOrNull { it.id == id }?.let { one(act, it) {} }
            }
        }
    }

    /** Looks at one page now. [then] gets true when there is news. */
    fun one(ctx: Context, w: Watched, then: (Boolean) -> Unit) {
        Look(ctx.applicationContext, w.url) { o ->
            io {
                val news = try { judge(w, o) } catch (e: org.json.JSONException) { null }
                if (news != null) tell(ctx, w, news)
                ui { then(news != null) }
            }
        }
    }

    private fun judge(w: Watched, o: JSONObject?): String? {
        if (w.kind == "price") {
            val p = o?.let { Prices.record(w.url, it) }
            if (p == null) { Db.it.looked(w.id, w.last, null, w.fails + 1); return null }
            val old = w.last.toDoubleOrNull() ?: p.now
            val less = Compare.cheaper(old, p.now)
            val news = if (less) "${Prices.money(old, p.currency)} → ${Prices.money(p.now, p.currency)}" else null
            Db.it.looked(w.id, if (less || p.now > old) p.now.toString() else w.last, news, 0)
            return news
        }
        val text = Compare.clean(o?.optString("text") ?: "")
        if (text.isEmpty()) { Db.it.looked(w.id, w.last, null, w.fails + 1); return null }
        val news = if (w.last.isEmpty()) emptyList() else Compare.news(w.last, text)
        val s = news.joinToString("\n") { it.take(200) }.ifEmpty { null }
        Db.it.looked(w.id, text, s, 0)
        return s
    }

    /** Everything whose time has come, one after the other. */
    fun due(ctx: Context, alive: () -> Boolean = { true }, end: () -> Unit) {
        if (busy) return end()
        busy = true
        io {
            val now = System.currentTimeMillis()
            // A page that keeps failing is asked less and less often. The ten minutes: Android's timing isn't exact.
            val list = Db.it.watched().filter { now - it.checked >= it.every * 60000L * minOf(8, 1 shl it.fails.coerceIn(0, 3)) - 600000 }.sortedBy { it.checked }.take(10)
            fun next(i: Int) {
                if (i >= list.size || !alive()) { busy = false; end() } else one(ctx, list[i]) { next(i + 1) }
            }
            ui { next(0) }
        }
    }

    private fun tell(ctx: Context, w: Watched, news: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, t("Takip ettiklerim"), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(ctx, w.id.toInt(), Intent(Intent.ACTION_VIEW, Uri.parse(w.url), ctx, BrowserActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(w.id.toInt(), Notification.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_bell).setColor(0xff7c3aed.toInt())
            .setContentTitle(t(if (w.kind == "price") "Fiyatı düştü" else "Sayfa değişti") + ": " + w.title).setContentText(news.lineSequence().first())
            .setStyle(Notification.BigTextStyle().bigText(news)).setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build())
    }
}

class WatchJob : JobService() {
    private var stopped = false

    override fun onStartJob(p: JobParameters): Boolean {
        if (!PageEngine.there) return false
        Watch.due(this, { !stopped }) { if (!stopped) jobFinished(p, false) }
        return true
    }

    override fun onStopJob(p: JobParameters): Boolean { stopped = true; return false }
}

/** What you follow, and the prices of products you looked at. */
class WatchScreen(act: BrowserActivity) : ListScreen(act, "Fiyatlar ve takip", "bell", "Bir ürün sayfasında Menü → Araçlar → Fiyatı düşünce haber ver. Baktığın ürünlerin fiyatı da burada birikir; yalnız bu telefonda durur.") {
    init {
        action("trash", "Fiyat geçmişini sil") { act.confirm(t("Fiyat geçmişi silinsin mi?"), t("Takip ettiklerin kalır."), "Sil") { io { Db.it.clearPrices(); ui { reload() } } } }
    }

    override fun query(q: String): List<Any> {
        val a = Db.it.watched().filter { q.isEmpty() || it.title.contains(q, true) || it.url.contains(q, true) }
        val b = Db.it.prices(q)
        return (if (a.isEmpty()) emptyList() else listOf<Any>(t("Takip ettiklerim")) + a) + (if (b.isEmpty()) emptyList() else listOf<Any>(t("Fiyat geçmişi")) + b)
    }

    override fun line(r: Any): View? = when (r) {
        is Watched -> watched(r)
        is Price -> price(r)
        else -> null
    }

    private fun open(url: String) { close(); act.newTab(url, true) }

    private fun watched(w: Watched): View {
        val more = act.iconButton("more", "Seçenekler", Theme.muted, 13) { menu(w) }
        val state = when {
            w.checked == 0L -> t("Birazdan bakılacak")
            w.fails > 0 -> t("Sayfa okunamadı") + " · " + ago(w.checked)
            else -> t("Son bakış: %s", ago(w.checked))
        }
        val v = act.listRow("bell", w.title.ifEmpty { Urls.stripScheme(w.url) }, t(if (w.kind == "price") "Fiyatı düşünce" else "Sayfa değişince") + " · " + state + if (w.news.isNotEmpty()) "\n" + w.news.lineSequence().take(2).joinToString("\n") else "", if (w.unseen) Theme.ink else Theme.text, trailing = more)
        more.layoutParams = lp(act.dp(44), act.dp(44))
        v.setOnClickListener { io { Db.it.seen(w.id) }; open(w.url) }
        v.onHold { menu(w) }
        return v
    }

    private fun menu(w: Watched) = Sheet(act, w.title) {
        if (w.news.isNotEmpty()) note(w.news)
        item("reload", t("Şimdi bak")) {
            act.toast(t("Bakılıyor…"))
            Watch.one(act, w) { news -> if (!act.isDestroyed) { act.toast(t(if (news) "Yeni bir şey var" else "Değişen bir şey yok")); reload() } }
        }
        Watch.EVERY.forEach { (min, name) -> item(if (w.every == min) "check" else "clock", t(name)) { io { Db.it.watchEvery(w.id, min); Watch.plan(act); ui { reload() } } } }
        item("trash", t("Takibi bırak"), color = Theme.danger) { io { Db.it.unwatch(w.id); Watch.plan(act); ui { reload() } } }
    }.show()

    private fun price(p: Price): View {
        val d = p.now - p.points.first().second
        val right = column(act) {
            gravity = Gravity.END
            addView(act.label(Prices.money(p.now, p.currency), 14.5, if (d < 0) GREEN else if (d > 0) Theme.danger else Theme.text, true))
            if (p.points.size > 1) addView(Spark(act, p.points.map { it.second }), lp(act.dp(76), act.dp(26), t = act.dp(3)))
        }
        val sub = if (p.points.size > 1) t("En düşük %s · en yüksek %s", Prices.money(p.low, p.currency), Prices.money(p.high, p.currency)) else ago(p.seen)
        val v = act.listRow("globe", p.title.ifEmpty { Urls.stripScheme(p.url) }, Urls.shortHost(p.url) + " · " + sub, trailing = right)
        Icons.get(p.url, false) { b -> (v.getChildAt(0) as ImageView).site(b) }
        v.setOnClickListener { open(p.url) }
        v.onHold { Sheet(act, p.title) { item("trash", t("Listeden sil"), color = Theme.danger) { io { Db.it.clearPrices(p.url); ui { reload() } } } }.show() }
        return v
    }

    override fun options(e: Entry) = Unit

    private companion object { const val GREEN = 0xff22a35a.toInt() }
}

/** Small line of past prices. */
@SuppressLint("ViewConstructor")
class Spark(ctx: Context, private val v: List<Double>) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Theme.ink; strokeWidth = ctx.dp(2).toFloat(); strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(c: Canvas) {
        val lo = v.min()
        val span = (v.max() - lo).takeIf { it > 0 } ?: return
        val m = p.strokeWidth * 1.5f
        val path = Path()
        v.forEachIndexed { i, x ->
            val px = m + (width - 2 * m) * i / (v.size - 1)
            val py = height - m - ((x - lo) / span).toFloat() * (height - 2 * m)
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        c.drawPath(path, p)
    }
}
