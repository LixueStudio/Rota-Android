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
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

// ---------------------------------------------------------------- text rescue (src/main/drafts.js)
class Draft(val page: String, val field: String, val title: String, val text: String, val at: Long)

/** Longer texts typed into pages are kept for a week, encrypted, so a closed tab or an expired form doesn't lose them. */
object Drafts {
    private const val KEEP = 7 * 86400000L
    private val locker by lazy { Locker("taslak.bin", "rota-taslak", "ROTATASLAK1") }
    private var cache: List<Draft>? = null

    private fun key(url: String) = Urls.quiet(url).substringBefore('#').take(1000)

    @Synchronized
    fun all(): List<Draft> {
        cache?.let { return it }
        val a = try { JSONArray(String(locker.read() ?: return emptyList())) } catch (e: Exception) { return emptyList() }
        return (0 until a.length()).map { i -> a.getJSONObject(i).let { Draft(it.getString("p"), it.getString("f"), it.optString("n"), it.getString("t"), it.getLong("a")) } }
            .filter { it.at > System.currentTimeMillis() - KEEP }.also { cache = it }
    }

    private fun write(l: List<Draft>) {
        cache = l
        if (l.isEmpty()) return locker.shred()
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("p", it.page).put("f", it.field).put("n", it.title).put("t", it.text).put("a", it.at)) }
        locker.write(a.toString().toByteArray())
    }

    @Synchronized
    fun put(url: String, field: String, title: String, text: String) {
        val p = key(url)
        write((listOf(Draft(p, field.take(200), title.take(200), text.take(15000), System.currentTimeMillis())) + all().filter { it.page != p || it.field != field.take(200) }).take(40))
    }

    @Synchronized fun find(url: String, field: String) = key(url).let { p -> all().firstOrNull { it.page == p && it.field == field.take(200) } }
    @Synchronized fun remove(d: Draft?) = write(if (d == null) emptyList() else all().filter { it !== d })
    @Synchronized fun forget() { cache = null }

    /** True when the message was one of ours. */
    fun message(act: BrowserActivity, tab: Tab, m: JSONObject, main: Boolean, reply: Reply): Boolean {
        when (m.optString("t")) {
            "draft" -> if (main && !act.isPrivate && Prefs.drafts) { val u = tab.web?.url ?: return true; val n = tab.name; val f = m.optString("f"); val x = m.optString("x"); io { put(u, f, n, x) } }
            "wantdraft" -> if (main && !act.isPrivate && Prefs.drafts && tab == act.current) {
                val u = tab.web?.url ?: return true
                val f = m.optString("f")
                io { find(u, f)?.let { d -> ui { act.logins.offerBar { b -> b.chip("history", t("Yazını geri getir")) { reply.send(JSONObject().put("t", "drafttext").put("f", f).put("x", d.text)); act.logins.hide(now = true) } } } } }
            }
            else -> return false
        }
        return true
    }
}

class DraftsScreen(act: BrowserActivity) : ListScreen(act, "Yazı kurtarma", "note", "Sitelerde yazdığın uzun yazılar bir hafta burada durur; sekme kapansa da kaybolmaz. Şifre ve kart kutuları hiç alınmaz.") {
    override val secret = true
    init { action("trash", "Hepsini sil") { act.confirm(t("Kurtarılan yazılar silinsin mi?"), null, "Hepsini sil") { io { Drafts.remove(null); ui { reload() } } } } }

    override fun query(q: String): List<Any> = Drafts.all().filter { q.isEmpty() || it.text.contains(q, true) || it.page.contains(q, true) }

    override fun line(r: Any): View? {
        val d = r as? Draft ?: return null
        return act.listRow("note", d.text.trim().replace(Regex("\\s+"), " ").take(140), Urls.shortHost(d.page) + " · " + ago(d.at)).apply {
            setOnClickListener {
                object : Sheet(act, Urls.shortHost(d.page), build = {
                    note(d.text.take(3000))
                    item("copy", t("Kopyala")) { act.copy(d.text) }
                    item("globe", t("Sayfayı aç")) { this@DraftsScreen.close(); act.newTab(d.page, true) }
                    item("trash", t("Sil"), color = Theme.danger) { io { Drafts.remove(d); ui { reload() } } }
                }) { override val secret = true }.show()
            }
        }
    }

    override fun options(e: Entry) = Unit
}

// ---------------------------------------------------------------- tabs for later (src/main/snooze.js)
class Snoozed(val id: Int, val url: String, val title: String, val at: Long)

/** "Remind me later": the tab closes now and a notification brings it back. */
object Snooze {
    fun all(): List<Snoozed> = try {
        val a = JSONArray(Prefs.snoozed)
        (0 until a.length()).map { i -> a.getJSONObject(i).let { Snoozed(it.getInt("id"), it.getString("u"), it.optString("t"), it.getLong("a")) } }.sortedBy { it.at }
    } catch (e: org.json.JSONException) { emptyList() }

    private fun write(l: List<Snoozed>) {
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("id", it.id).put("u", it.url).put("t", it.title).put("a", it.at)) }
        Prefs.snoozed = a.toString()
    }

    /** 1h, 3h, evening, morning, week: the same moments as on the desktop. */
    fun time(whenIt: String, now: Long = System.currentTimeMillis()): Long {
        val c = Calendar.getInstance().apply { timeInMillis = now }
        fun at(h: Int, days: Int) = c.apply { add(Calendar.DAY_OF_YEAR, days); set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        return when (whenIt) {
            "1h" -> now + 3600000L
            "3h" -> now + 3 * 3600000L
            "evening" -> at(19, if (c.get(Calendar.HOUR_OF_DAY) >= 19) 1 else 0)
            "morning" -> at(9, 1)
            else -> at(9, 7)
        }
    }

    fun ask(act: BrowserActivity) {
        val tab = act.current ?: return
        if (!Urls.isWeb(tab.url)) return
        Sheet(act, t("Ne zaman hatırlatayım?")) {
            note(t("Sekme şimdi kapanır; zamanı gelince bildirim çıkar, dokununca geri açılır."))
            for ((id, name) in listOf("1h" to "1 saat sonra", "3h" to "3 saat sonra", "evening" to "Bu akşam", "morning" to "Yarın sabah", "week" to "Haftaya")) {
                val at = time(id)
                item("clock", t(name), SimpleDateFormat("d MMMM EEEE HH:mm", Tr.locale).format(at)) {
                    val s = Snoozed((System.currentTimeMillis() % 1000000).toInt() + 100000, Urls.quiet(tab.url), tab.name, at)
                    val go = {
                        write(all() + s)
                        plan(act, s)
                        act.closeTab(tab, undo = false)
                        act.toast(t("Hatırlatacağım"), t("Geri al")) { cancel(act, s); act.newTab(s.url, true) }
                    }
                    if (Build.VERSION.SDK_INT >= 33) act.withPermissions(Manifest.permission.POST_NOTIFICATIONS) { ok -> if (ok) go() else act.toast(t("Bildirim izni olmadan hatırlatamam")) } else go()
                }
            }
        }.show()
    }

    private fun plan(c: Context, s: Snoozed) = c.getSystemService(JobScheduler::class.java).schedule(
        JobInfo.Builder(s.id, ComponentName(c, SnoozeJob::class.java)).setMinimumLatency((s.at - System.currentTimeMillis()).coerceAtLeast(0)).setOverrideDeadline((s.at - System.currentTimeMillis()).coerceAtLeast(0) + 300000).setPersisted(true).build())

    fun cancel(c: Context, s: Snoozed) {
        c.getSystemService(JobScheduler::class.java).cancel(s.id)
        write(all().filter { it.id != s.id })
    }

    /** Also for those whose job was lost (Rota was force-stopped). */
    fun due(c: Context, id: Int? = null) {
        for (s in all().filter { it.id == id || it.at <= System.currentTimeMillis() }) {
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("sonra", t("Sonraya bıraktıkların"), NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(c, s.id, Intent(Intent.ACTION_VIEW, Uri.parse(s.url), c, BrowserActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            nm.notify(s.id, Notification.Builder(c, "sonra").setSmallIcon(R.drawable.ic_clock).setColor(0xff7c3aed.toInt()).setContentTitle(s.title.ifEmpty { Urls.shortHost(s.url) }).setContentText(t("Bunu şimdi hatırlatmamı istemiştin"))
                .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build())
            write(all().filter { it.id != s.id })
        }
    }
}

class SnoozeJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean { Snooze.due(this, p.jobId); return false }
    override fun onStopJob(p: JobParameters) = true
}

/**
 * If the system or a swipe ends the private window without warning, it can't clean up after itself. This looks a quarter
 * of an hour later (and again while it is open), so its cache doesn't lie there until Rota is opened the next time.
 */
class SweepJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        io {
            val open = App.privateRunning()
            if (!open) App.wipePrivateFiles()
            ui { if (open) plan(this); jobFinished(p, false) }
        }
        return true
    }
    override fun onStopJob(p: JobParameters) = true

    companion object {
        fun plan(c: Context) { c.getSystemService(JobScheduler::class.java).schedule(JobInfo.Builder(72, ComponentName(c, SweepJob::class.java)).setMinimumLatency(15 * 60000L).setOverrideDeadline(30 * 60000L).setPersisted(true).build()) }
    }
}

class SnoozeScreen(act: BrowserActivity) : ListScreen(act, "Sonraya bıraktıkların", "clock", "Bir sayfadayken Menü → Araçlar → Sonra hatırlat.") {
    override fun query(q: String): List<Any> = Snooze.all().filter { q.isEmpty() || it.title.contains(q, true) || it.url.contains(q, true) }
    override fun line(r: Any): View? {
        val s = r as? Snoozed ?: return null
        val v = act.listRow("clock", s.title.ifEmpty { s.url }, SimpleDateFormat("d MMMM EEEE HH:mm", Tr.locale).format(s.at), trailing = act.iconButton("close", "Sil", Theme.muted, 13) { Snooze.cancel(act, s); reload() })
        v.setOnClickListener { Snooze.cancel(act, s); close(); act.newTab(s.url, true) }
        return v
    }
    override fun options(e: Entry) = Unit
}

// ---------------------------------------------------------------- focus (src/main/prod.js)
/** For a while the sites that eat your time don't open. */
object Focus {
    val on get() = Prefs.number("n:focusEnd") > System.currentTimeMillis()
    val left get() = ((Prefs.number("n:focusEnd") - System.currentTimeMillis()) / 60000 + 1).toInt()
    val sites get() = Prefs.focusSites.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    fun blocks(host: String) = on && host.lowercase().removePrefix("www.").let { h -> sites.any { h == it || h.endsWith(".$it") } }

    fun start(act: BrowserActivity, minutes: Int) {
        Prefs.setNumber("n:focusEnd", System.currentTimeMillis() + minutes * 60000L)
        act.tabs.filter { it.web != null && blocks(Urls.host(it.url)) }.forEach { it.web?.reload() }
        act.toast(t("Odak modu %s dakika açık", minutes))
    }

    fun stop() = Prefs.setNumber("n:focusEnd", 0)
}

class FocusScreen(act: BrowserActivity) : FormScreen(act, "Odak modu") {
    init { refresh() }

    override fun draw() {
        group(null) {
            if (Focus.on) go("focus", "Odak modu açık", t("%s dakika kaldı. Bitirmek için dokun", Focus.left)) {
                act.confirm(t("Odak modu bitsin mi?"), t("%s dakika daha dayanabilirsin.", Focus.left), "Bitir", "Devam et") { Focus.stop(); refresh() }
            } else {
                for ((m, n) in listOf(25 to "25 dakika", 50 to "50 dakika", 90 to "1,5 saat", 180 to "3 saat")) go("focus", n, if (m == 25) t("Kısa bir çalışma turu") else null) { Focus.start(act, m); refresh() }
            }
        }
        group("Bu sırada açılmayacak siteler") {
            for (s in Focus.sites) addView(act.listRow("globe", s, plate = true, trailing = act.iconButton("close", "Listeden çıkar", Theme.muted, 13) { if (!Focus.on) { Prefs.focusSites = Focus.sites.filter { it != s }.joinToString(","); refresh() } else act.toast(t("Odak modu açıkken liste değişmez")) }))
            go("plus", "Site ekle", null) {
                val b = act.input("Site (örn. instagram.com)").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }
                Sheet(act, t("Site ekle")) {
                    add(b)
                    buttons("Ekle", "Vazgeç") {
                        val h = Urls.host(b.text.toString().trim().let { if (it.contains("://")) it else "https://$it" }).removePrefix("www.").lowercase()
                        if (h.contains('.')) { Prefs.focusSites = (Focus.sites + h).distinct().joinToString(","); refresh() } else act.toast(t("Geçerli bir adres yaz"))
                    }
                }.show()
                b.showKeyboard()
            }
        }
    }
}

// ---------------------------------------------------------------- news (src/main/rss)
class NewsItem(val title: String, val url: String, val from: String, val time: Long)

object News {
    private val DATES = listOf("EEE, d MMM yyyy HH:mm:ss Z", "EEE, d MMM yyyy HH:mm:ss zzz", "yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "d MMM yyyy HH:mm:ss Z")

    fun date(s: String): Long {
        for (f in DATES) try { return SimpleDateFormat(f, Locale.US).apply { isLenient = false }.parse(s.trim())!!.time } catch (e: java.text.ParseException) { }
        return 0
    }

    /** RSS and Atom. The reader knows no outside entities, so a feed can't make the phone open files or addresses. */
    fun parse(x: XmlPullParser, base: String): Pair<String, List<NewsItem>> {
        var name = ""
        val out = ArrayList<NewsItem>()
        var title = ""
        var link = ""
        var time = 0L
        var inside = false
        while (out.size < 60) {
            val e = x.next()
            if (e == XmlPullParser.END_DOCUMENT) break
            if (e == XmlPullParser.START_TAG) when (x.name.substringAfter(':').lowercase()) {
                "item", "entry" -> { inside = true; title = ""; link = ""; time = 0 }
                "title" -> x.nextText().trim().let { if (inside) { if (title.isEmpty()) title = it } else if (name.isEmpty()) name = it }
                "link" -> {
                    val href = x.getAttributeValue(null, "href")
                    if (href != null) { if (inside && (link.isEmpty() || x.getAttributeValue(null, "rel") == "alternate")) link = href }
                    else x.nextText().trim().let { if (inside && it.isNotEmpty()) link = it }
                }
                "pubdate", "published", "updated", "date" -> if (inside) date(x.nextText()).let { if (it > 0 && time == 0L) time = it }
            } else if (e == XmlPullParser.END_TAG && x.name.substringAfter(':').lowercase() in setOf("item", "entry")) {
                inside = false
                val u = try { java.net.URI(base).resolve(link).toString() } catch (z: Exception) { link }
                if (title.isNotEmpty() && Urls.isWeb(u)) out += NewsItem(title.replace(Regex("<[^>]+>"), "").take(300), u, name, time)
            }
        }
        return name to out
    }

    fun load(url: String): Pair<String, List<NewsItem>> {
        val c = Route.open(url)
        c.connectTimeout = 8000
        c.readTimeout = 8000
        c.setRequestProperty("Accept", "application/rss+xml, application/atom+xml, application/xml, text/xml")
        c.inputStream.use { s ->
            val x = android.util.Xml.newPullParser()
            x.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            x.setInput(s.readNBytesOrLess(4_000_000).inputStream(), null)
            return parse(x, url)
        }
    }

    var feeds: List<String>
        get() = Prefs.feeds.split('\n').filter { it.isNotEmpty() }
        set(v) { Prefs.feeds = v.distinct().take(30).joinToString("\n") }

    val IDEAS = listOf("NTV" to "https://www.ntv.com.tr/son-dakika.rss", "TRT Haber" to "https://www.trthaber.com/sondakika.rss", "BBC Türkçe" to "https://feeds.bbci.co.uk/turkce/rss.xml", "Webtekno" to "https://www.webtekno.com/rss.xml", "ShiftDelete" to "https://shiftdelete.net/feed")
}

class NewsScreen(act: BrowserActivity) : ListScreen(act, "Haber akışı", "book", "Artıya dokun, sevdiğin haber sitelerini ekle: yeni yazıları tek listede gör. Reklamsız, algoritmasız.") {
    @Volatile private var items: List<Any>? = null
    private val wait = android.widget.ProgressBar(act).apply { visibility = View.GONE; indeterminateTintList = android.content.res.ColorStateList.valueOf(Theme.accent) }

    init {
        content.addView(wait, flp(act.dp(40), act.dp(40), Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = act.dp(120) })
        action("reload", "Yenile") { items = null; reload() }
        action("plus", "Site ekle") { add() }
        action("more", "Seçenekler") { Sheet(act, t("Haber kaynakları")) { News.feeds.forEach { f -> item("close", Urls.shortHost(f), t("Listeden çıkar")) { News.feeds = News.feeds - f; items = null; reload() } } }.show() }
    }

    override fun query(q: String): List<Any> {
        val all = items ?: run {
            if (News.feeds.isNotEmpty()) ui { wait.visibility = View.VISIBLE; content.findViewWithTag<View>("empty")?.visibility = View.GONE }
            val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
            try {
                val l = News.feeds.map { f -> pool.submit<List<NewsItem>> { try { News.load(f).second.map { NewsItem(it.title, it.url, Urls.shortHost(f), it.time) } } catch (e: Exception) { listOf(NewsItem(t("Açılamadı: %s", Urls.shortHost(f)), "", "", 0)) } } }.flatMap { it.get() }
                l.sortedByDescending { it.time }.also { items = it }
            } finally { pool.shutdown(); ui { wait.visibility = View.GONE } }
        }
        return all.filter { q.isEmpty() || (it as NewsItem).title.contains(q, true) }
    }

    override fun line(r: Any): View? {
        val n = r as? NewsItem ?: return null
        val v = act.listRow(if (n.url.isEmpty()) "warn" else "book", n.title, listOfNotNull(n.from.ifEmpty { null }, if (n.time > 0) ago(n.time) else null).joinToString(" · ").ifEmpty { null })
        if (n.url.isNotEmpty()) {
            Icons.get(n.url, false) { b -> (v.getChildAt(0) as android.widget.ImageView).site(b) }
            v.setOnClickListener { close(); act.newTab(n.url, true) }
        }
        return v
    }

    override fun options(e: Entry) = Unit

    private fun add() {
        val b = act.input("Sitenin RSS adresi").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }
        Sheet(act, t("Haber kaynağı ekle")) {
            for ((n, u) in News.IDEAS) if (u !in News.feeds) item("plus", n) { News.feeds = News.feeds + u; items = null; reload() }
            add(b, t = 8)
            buttons("Ekle", "Vazgeç") {
                val u = b.text.toString().trim().let { if (it.contains("://")) it else "https://$it" }
                io {
                    val ok = try { News.load(u).second.isNotEmpty() } catch (e: Exception) { false }
                    ui { if (ok) { News.feeds = News.feeds + u; items = null; reload() } else act.toast(t("Bu adreste haber akışı bulunamadı")) }
                }
            }
        }.show()
    }
}

// ---------------------------------------------------------------- video speed
object VideoSpeed {
    fun ask(act: BrowserActivity) {
        val tab = act.current ?: return
        Sheet(act, t("Video hızı")) {
            for (v in listOf("0.5", "0.75", "1", "1.25", "1.5", "1.75", "2", "2.5", "3")) item("speed", if (v == "1") t("Normal") else v.replace('.', if (Tr.turkish) ',' else '.') + "×") {
                tab.js("(()=>{const l=[...document.querySelectorAll('video,audio')];l.forEach(m=>{m.defaultPlaybackRate=$v;m.playbackRate=$v});return l.length})()") { n -> act.toast(t(if (n == "0" || n == "null") "Bu sayfada video bulamadım" else "Video hızı değişti")) }
            }
        }.show()
    }
}

// ---------------------------------------------------------------- security centre
/** How many protections are on, as a ring. */
@SuppressLint("ViewConstructor")
class Ring(act: BrowserActivity, private val part: Float, private val text: String) : View(act) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var shown = 0f

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        android.animation.ValueAnimator.ofFloat(0f, part).apply { duration = 900; interpolator = EASE; addUpdateListener { shown = it.animatedValue as Float; this@Ring.invalidate() }; start() }
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val b = dp(12).toFloat()
        p.style = Paint.Style.STROKE
        p.strokeWidth = b
        p.strokeCap = Paint.Cap.ROUND
        p.shader = null
        p.color = Theme.line
        c.drawArc(b, b, w - b, w - b, 0f, 360f, false, p)
        val good = part >= .99f
        p.color = -1
        p.shader = LinearGradient(0f, 0f, w, w, if (good) 0xff22c55e.toInt() else 0xfff59e0b.toInt(), if (good) 0xff14b8a6.toInt() else 0xfff97316.toInt(), Shader.TileMode.CLAMP)
        c.drawArc(b, b, w - b, w - b, -90f, 360 * shown, false, p)
        p.shader = null
        p.style = Paint.Style.FILL
        p.color = Theme.text
        p.typeface = MEDIUM
        p.textAlign = Paint.Align.CENTER
        p.textSize = w * .24f
        c.drawText(text, w / 2, w / 2 + w * .085f, p)
    }
}

/** Every protection in one place: what is on, what isn't, and a tap to put it right. */
class SecurityScreen(act: BrowserActivity) : FormScreen(act, "Güvenlik merkezi") {
    private class Check(val icon: String, val name: String, val good: Boolean, val text: String, val fix: () -> Unit)

    private var weak = -1
    private var leaked: Int? = null

    init {
        refresh()
        io {
            val l = try { Vault.all() } catch (e: Exception) { emptyList() }
            val twice = l.groupingBy { it.pass }.eachCount()
            val n = l.count { Secrets.weak(it.pass) || twice[it.pass]!! > 1 }
            ui { weak = n; refresh() }
        }
    }

    private fun checks(): List<Check> {
        val old = PageEngine.old
        return listOf(
            Check("lock", "Telefonun ekran kilidi", Gate.locked(act), if (Gate.locked(act)) "Şifre ve kartların bununla korunuyor" else "Yok: şifre ve kart saklamak için bir kilit kur") { act.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) },
            Check("key", "Kayıtlı şifreler", weak <= 0, if (weak < 0) "Bakılıyor…" else if (weak == 0) "Zayıf ya da tekrar eden şifre yok" else t("%s şifre zayıf ya da birden çok yerde kullanılmış", weak)) { VaultScreen(act).open() },
            Check("eye", "Doldurmadan önce kilidi sor", Prefs.fillLock, if (Prefs.fillLock) "Şifre yazılmadan parmak izi istenir" else "Kapalı: telefonu eline alan şifre doldurabilir") { Prefs.fillLock = true },
            Check("shield", "Reklam ve izleyici engelleme", Prefs.shields, if (Prefs.shields) "Zararlı reklam siteleri de engellenir" else "Kapalı") { Prefs.shields = true; act.tabs.forEach { it.applySettings() } },
            Check("lock", "Her zaman güvenli bağlantı", Prefs.httpsOnly, if (Prefs.httpsOnly) "Siteler önce https ile açılır" else "Kapalı: açık Wi-Fi’da yazdıkların okunabilir") { Prefs.httpsOnly = true },
            Check("home", "Ev ağını koru", Prefs.lanGuard, if (Prefs.lanGuard) "Siteler modemine ulaşamaz" else "Kapalı") { Prefs.lanGuard = true; Route.update() },
            Check("globe", "Üçüncü taraf çerezleri", Prefs.blockThirdPartyCookies, if (Prefs.blockThirdPartyCookies) "Engelleniyor" else "İzin veriliyor: siteler seni başka sitelerde de tanır") { Prefs.blockThirdPartyCookies = true; act.tabs.forEach { it.applySettings() } },
            Check("reload", "Sayfa motoru (WebView)", !old, if (!old) "Güncel" else "Uzun süredir güncellenmemiş: Play Store’dan güncelle") { PageEngine.update(act) },
        )
    }

    override fun draw() {
        val l = checks()
        val n = l.count { it.good }
        col.addView(column(act) {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(Ring(act, n / l.size.toFloat(), "$n/${l.size}"), lp(dp(136), dp(136), t = dp(8), b = dp(12)))
            addView(act.label(t(if (n == l.size) "Her şey yolunda" else "Bakman gereken yerler var"), 20, bold = true).apply { gravity = Gravity.CENTER })
        }, lp(MATCH, WRAP, b = act.dp(6)))
        group("Korumalar") {
            for (c in l) addView(act.listRow(c.icon, t(c.name), t(c.text), plate = true, trailing = act.iconView(if (c.good) "check" else "warn", if (c.good) 0xff22c55e.toInt() else Theme.warn).apply { layoutParams = lp(dp(22), dp(22), l = dp(10)) }).apply {
                contentDescription = t(c.name) + ", " + t(c.text)
                setOnClickListener { if (!c.good || c.icon == "key") { c.fix(); refresh() } else act.toast(t("Bu koruma açık")) }
            })
        }
        group("Denetle") {
            go("search", "Şifrelerim sızdırılmış mı?", when (leaked) { null -> t("Şifren gönderilmez: yalnız karışık özetinin 5 harfi sorulur (Have I Been Pwned)"); -1 -> t("Bakılıyor…"); -2 -> t("Bakılamadı: internet yok"); 0 -> t("Hiçbiri bilinen sızıntılarda yok"); else -> t("%s şifre sızıntılarda bulundu: hemen değiştir", leaked!!) }) { leaks() }
            go("vpn", "VPN", if (Route.vpn) t("Açık") else t("Kapalı")) { VpnScreen(act).show() }
        }
    }

    /** Asks with the first five of forty hash letters; the answer lists hundreds of possible endings, compared here (src/main/passwords). */
    private fun leaks() = Gate.ask(act, t("Şifrelerini denetle")) {
        leaked = -1
        refresh()
        io {
            val r = try {
                Vault.all().map { it.pass }.distinct().count { p ->
                    val h = MessageDigest.getInstance("SHA-1").digest(p.toByteArray()).joinToString("") { "%02X".format(it) }
                    Web.get("https://api.pwnedpasswords.com/range/" + h.take(5), mapOf("Add-Padding" to "true")).lineSequence().any { it.startsWith(h.drop(5)) && it.substringAfter(':').trim() != "0" }
                }
            } catch (e: Exception) { -2 }
            ui { leaked = r; if (open) refresh() }
        }
    }
}

// ---------------------------------------------------------------- first start, what's new
/** A short hello for new people: three cards, nothing to register. */
@SuppressLint("ViewConstructor")
class Welcome(act: BrowserActivity) : Layer(act) {
    override val view = FrameLayout(act)
    private var step = 0

    init { view.background = Aurora("tema"); draw() }

    override fun back() { if (step > 0) { step--; draw() } }

    private fun draw() {
        view.removeAllViews()
        val v = column(act) {
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
            setPadding(dp(28), dp(24), dp(28), dp(28))
            when (step) {
                0 -> page("route", "Rota’ya hoş geldin", "Hızlı, reklamsız ve sana ait bir tarayıcı. Hesap açman gerekmez; yazdıkların, gezdiklerin ve şifrelerin bu telefonda kalır.")
                1 -> { page("brush", "Rengini seç", "Sonra Ayarlar → Görünüm’den değiştirebilirsin."); colours() }
                else -> {
                    page("shield", "Korumaların hazır", "Reklam ve izleyiciler engelleniyor, siteler güvenli bağlantıyla açılıyor. Şifre ve kartların parmak izinle kilitlenir.")
                    addView(line("star", "Varsayılan tarayıcım olsun") { act.askDefaultBrowser() }, lp(MATCH, WRAP, t = dp(10)))
                    addView(line("vpn", "VPN’i kur") { end(); VpnScreen(act).show() }, lp(MATCH, WRAP, t = dp(8)))
                }
            }
            addView(row(act) { gravity = Gravity.CENTER; for (i in 0..2) addView(View(act).apply { background = rounded(if (i == step) -1 else 0x55ffffff, 99f) }, lp(dp(if (i == step) 22 else 7), dp(7), l = dp(3), r = dp(3))) }, lp(MATCH, WRAP, t = dp(26), b = dp(18)))
            addView(act.label(t(if (step < 2) "Devam" else "Başla"), 17, 0xff17151f.toInt(), true).apply { gravity = Gravity.CENTER; background = act.pressable(-1, 28); setOnClickListener { if (step < 2) { step++; draw() } else end() } }, lp(MATCH, dp(56)))
        }
        view.addView(v, flp(MATCH, MATCH))
        v.alpha = 0f
        v.translationX = view.dp(30).toFloat()
        v.animate().alpha(1f).translationX(0f).setDuration(280).setInterpolator(EASE).start()
    }

    private fun LinearLayout.page(icon: String, title: String, text: String) {
        if (step == 0) addView(android.widget.ImageView(act).apply { setImageResource(R.mipmap.ic_launcher) }, lp(dp(96), dp(96), b = dp(24)))
        else addView(act.plate(icon, 17, 22), lp(dp(76), dp(76), b = dp(22)))
        addView(act.label(t(title), 29, -1, true).apply { gravity = Gravity.CENTER })
        addView(act.label(t(text), 16, 0xd9ffffff.toInt()).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.25f) }, lp(MATCH, WRAP, t = dp(12), b = dp(12)))
    }

    private fun LinearLayout.colours() = addView(row(act) {
        gravity = Gravity.CENTER
        for (s in Theme.SKINS) addView(View(act).apply {
            background = gradient(intArrayOf(s.accent, s.accent2), 99f).apply { if (Prefs.skin == s.id) setStroke(dp(3), -1) }
            contentDescription = t(s.name)
            setOnClickListener { Prefs.skin = s.id; Theme.load(act, false); view.background = Aurora("tema"); draw() }
        }, lp(0, dp(44), 1f, l = dp(5), r = dp(5)))
    }, lp(MATCH, WRAP, t = dp(8)))

    private fun line(icon: String, text: String, f: () -> Unit) = row(act) {
        background = act.pressable(0x24ffffff, 18)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        addView(act.plate(icon), lp(dp(36), dp(36), r = dp(14)))
        addView(act.label(t(text), 16, -1), lp(0, WRAP, 1f))
        addView(act.iconView("forward", 0xb3ffffff.toInt()), lp(dp(18), dp(18)))
        setOnClickListener { f() }
    }

    private fun end() {
        Prefs.welcomed = true
        Prefs.seenVersion = act.version
        close()
        act.rebuild()
    }
}

fun whatsNew(act: BrowserActivity) = Sheet(act, t("Rota %s: neler yeni", act.version)) {
    for ((i, n, s) in listOf(
        Triple("sparkle", "LixueStudio açılış ekranı", "İstemezsen Ayarlar → Genel’den kapat"),
        Triple("search", "Ana ekranda arama çubuğu", "Rota’yı açmadan yaz ya da konuş: Ayarlar → Genel"),
        Triple("child", "Çocuk modu", "Yanlış PIN beklemesi, telefonun saati değiştirilse de kısalmıyor"),
        Triple("incognito", "Gizli sekme", "Rota zorla kapansa da kalan izler kendiliğinden silinir"),
        Triple("warn", "Uyarılar", "Güvenli düğme önde; indirilen dosyanın gerçek adı görünür"),
    )) body.addView(act.listRow(i, t(n), t(s), plate = true).apply { isClickable = false; background = null }, lp(MATCH, WRAP))
    buttons("Güzel") { }
}.show()
