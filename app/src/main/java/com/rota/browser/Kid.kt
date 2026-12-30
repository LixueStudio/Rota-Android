package com.rota.browser

import android.net.Uri
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun today(back: Int = 0): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(System.currentTimeMillis() - back * 86400000L))

/**
 * Child mode (src/main/childmode.js): safe search, adult sites blocked, a daily limit, and settings,
 * private window and history clearing behind a PIN.
 */
object Kid {
    val on get() = Prefs.kid
    private var unlockedUntil = 0L

    // ---------------------------------------------------------------- PIN
    private fun hash(pin: String, salt: ByteArray) = Sync.scrypt(pin.toByteArray(), salt, 16384, 8, 1, 32)
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    fun enable(pin: String, minutes: Int) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        Prefs.kidPin = hex(salt) + ":" + hex(hash(pin, salt))
        Prefs.kidMinutes = minutes
        Prefs.kid = true
        unlockedUntil = 0
    }

    private fun right(pin: String): Boolean {
        val (salt, h) = Prefs.kidPin.split(':').takeIf { it.size == 2 } ?: return false
        return MessageDigest.isEqual(hex(hash(pin, salt.chunked(2).map { it.toInt(16).toByte() }.toByteArray())).toByteArray(), h.toByteArray())
    }

    /** Runs [then] at once when child mode is off, otherwise after the PIN. Wrong PINs make the wait longer. */
    fun ask(act: BrowserActivity, no: () -> Unit = {}, then: () -> Unit) {
        if (!on || SystemClock.elapsedRealtime() < unlockedUntil) return then()
        val wait = waiting()
        if (wait > 0) { no(); return act.toast(t("Çok fazla yanlış PIN: %s dakika sonra dene", wait / 60000 + 1)) }
        val box = pinBox(act)
        var done = false
        Sheet(act, t("Çocuk modu PIN’i"), onDismiss = { if (!done) no() }) {
            note(t("Bunun için büyüğünün PIN’i gerekiyor."))
            add(box)
            buttons("Tamam", "Vazgeç", onNo = no) {
                done = true
                val p = box.text.toString()
                io {
                    val ok = right(p)
                    ui {
                        if (ok) {
                            Prefs.setNumber("n:kidWrong", 0)
                            unlockedUntil = SystemClock.elapsedRealtime() + 3 * 60000
                            then()
                        } else {
                            val n = Prefs.number("n:kidWrong") + 1
                            Prefs.setNumber("n:kidWrong", n)
                            if (n >= 5) hold(minOf(60L, 1L shl (n - 5).toInt().coerceAtMost(6)) * 60000)
                            act.toast(t("PIN yanlış"))
                            no()
                        }
                    }
                }
            }
        }.show()
        box.showKeyboard()
    }

    // Counted with the time since the phone was switched on: changing the clock doesn't shorten it, a restart begins it anew.
    private val boot get() = android.provider.Settings.Global.getInt(App.it.contentResolver, android.provider.Settings.Global.BOOT_COUNT, 0).toLong()

    private fun hold(ms: Long) {
        Prefs.setNumber("n:kidWaitBoot", boot)
        Prefs.setNumber("n:kidWaitFrom", SystemClock.elapsedRealtime())
        Prefs.setNumber("n:kidWaitMs", ms)
    }

    private fun waiting(): Long = Waits.left(Prefs.number("n:kidWaitMs"), Prefs.number("n:kidWaitFrom"), Prefs.number("n:kidWaitBoot") == boot, SystemClock.elapsedRealtime())

    fun lockAgain() { unlockedUntil = 0 }

    private fun pinBox(act: BrowserActivity): EditText = act.input("PIN (4-8 rakam)").apply {
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        filters = arrayOf(android.text.InputFilter.LengthFilter(8))
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        gravity = Gravity.CENTER
        textSize = 20f
    }

    fun setup(act: BrowserActivity, done: () -> Unit) {
        val a = pinBox(act)
        val b = pinBox(act).apply { hint = t("PIN’i yeniden yaz") }
        var minutes = 120
        lateinit var s: Sheet
        s = Sheet(act, t("Çocuk modu")) {
            note(t("Aramalar güvenli olur, yetişkin siteleri açılmaz, gizli sekme kapanır. Ayarlar, şifreler ve geçmiş silme PIN ister. PIN’i unutursan tek yol Rota’yı silip yeniden kurmaktır."))
            add(a)
            add(b, t = 10)
            val l = act.label("", 15)
            fun show() { l.text = t("Günlük süre: %s dakika", minutes) }
            show()
            add(row(act) {
                addView(l, lp(0, WRAP, 1f))
                addView(act.button("−", false) { minutes = (minutes - 15).coerceAtLeast(15); show() }, lp(dp(56), dp(44), r = dp(8)))
                addView(act.button("+", false) { minutes = (minutes + 15).coerceAtMost(720); show() }, lp(dp(56), dp(44)))
            }, t = 12)
            add(act.button("Çocuk modunu aç") {
                val p = a.text.toString()
                if (p.length < 4) { a.error = t("En az 4 rakam"); return@button }
                if (p != b.text.toString()) { b.error = t("İki PIN aynı değil"); return@button }
                s.done { io { enable(p, minutes); ui { restrictYouTube(); act.closePrivateWindow(); act.toast(t("Çocuk modu açıldı")); done() } } }
            }, t = 16, b = 4)
        }
        s.show()
        a.showKeyboard()
    }

    fun disable() {
        Prefs.kid = false
        Prefs.kidPin = ""
        CookieManager.getInstance().setCookie("https://www.youtube.com/", "PREF=; Max-Age=0; Domain=.youtube.com; Path=/")
    }

    // ---------------------------------------------------------------- what may be opened
    /** YouTube's own "Restricted Mode". */
    fun restrictYouTube() {
        if (on) CookieManager.getInstance().setCookie("https://www.youtube.com/", "PREF=f2=8000000; Domain=.youtube.com; Path=/; Secure; Max-Age=31536000")
    }

    fun safe(url: String): String {
        if (!on) return url
        val h = Urls.host(url)
        val path = url.substringAfter("://").substringAfter('/', "")
        fun set(k: String, v: String): String {
            val u = Uri.parse(url)
            if (u.getQueryParameter(k) == v) return url
            val b = u.buildUpon().clearQuery()
            for (n in u.queryParameterNames) if (n != k) u.getQueryParameters(n).forEach { b.appendQueryParameter(n, it) }
            return b.appendQueryParameter(k, v).build().toString()
        }
        return when {
            Regex("(^|\\.)google\\.[a-z.]+$").containsMatchIn(h) && Regex("^(search|images|imghp)").containsMatchIn(path) -> set("safe", "active")
            Regex("(^|\\.)bing\\.com$").containsMatchIn(h) && Regex("^(search|images|videos)").containsMatchIn(path) -> set("adlt", "strict")
            Regex("(^|\\.)duckduckgo\\.com$").containsMatchIn(h) && url.contains("q=") -> set("kp", "1")
            Regex("(^|\\.)yandex\\.[a-z.]+$").containsMatchIn(h) && path.contains("search") -> set("family", "yes")
            h == "search.brave.com" -> set("safesearch", "strict")
            else -> url
        }
    }

    private val known = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    /** Asks Cloudflare's family filter (1.1.1.3) whether this is an adult or harmful site. Waits; not for the UI thread. */
    fun adult(host: String): Boolean {
        if (!on || host.isEmpty() || Urls.isPrivateHost(host)) return false
        known[host]?.let { return it }
        val bad = try {
            val o = JSONObject(Web.get("https://family.cloudflare-dns.com/dns-query?type=A&name=" + Urls.enc(host), mapOf("Accept" to "application/dns-json")))
            val a = o.optJSONArray("Answer")
            a != null && (0 until a.length()).any { a.getJSONObject(it).optString("data") == "0.0.0.0" }
        } catch (e: Exception) {
            return false
        }
        if (known.size > 2000) known.clear()
        known[host] = bad
        return bad
    }

    // ---------------------------------------------------------------- time
    private const val ALL = "*" // all sites together, in the same table as the site times

    fun left(): Int = Prefs.kidMinutes + (if (Prefs.sites("kidExtraDay").contains(today())) Prefs.number("n:kidExtra").toInt() else 0) - Db.it.spent(today(), ALL) / 60

    fun tick(sec: Int) = Db.it.spend(today(), ALL, sec)

    fun more(minutes: Int) {
        val same = Prefs.sites("kidExtraDay").contains(today())
        Prefs.sites("kidExtraDay").forEach { Prefs.setSiteIn("kidExtraDay", it, false) }
        Prefs.setSiteIn("kidExtraDay", today(), true)
        Prefs.setNumber("n:kidExtra", (if (same) Prefs.number("n:kidExtra") else 0) + minutes)
    }
}

/** Covers the page when the time for today is used up. */
class TimeUp(act: BrowserActivity, private val host: String?) : Layer(act) {
    override val view: LinearLayout = column(act)

    init {
        view.setBackgroundColor(Theme.bg)
        view.gravity = Gravity.CENTER
        val kid = host == null
        view.addView(act.iconView("clock", Theme.ink), lp(act.dp(64), act.dp(64), b = act.dp(18)))
        view.addView(act.label(t("Bugünlük süre doldu"), 22, bold = true))
        view.addView(act.label(if (kid) t("Yarın yine görüşürüz.") else t("%s için koyduğun günlük sınıra ulaştın.", host!!), 15, Theme.muted).apply { gravity = Gravity.CENTER; setPadding(dp(30), dp(8), dp(30), dp(26)) })
        if (kid) view.addView(act.button("30 dakika daha (PIN)") { Kid.ask(act) { Kid.more(30); close() } }, lp(WRAP, act.dp(48)))
        else {
            view.addView(act.button("Ana sayfaya dön") { close(); act.current?.goHome() }, lp(WRAP, act.dp(48)))
            view.addView(act.button("15 dakika daha", false) { act.usage.later(host!!, 15); close() }, lp(WRAP, act.dp(48), t = act.dp(12)))
        }
    }

    override fun back() { if (host == null) act.moveTaskToBack(true) else { close(); act.current?.goHome() } }
}

/** Counts the time a site is in front of you. Off until you switch it on (child mode counts the total by itself). */
class Usage(private val act: BrowserActivity) {
    private var running = false
    private var since = 0L
    private val extra = HashMap<String, Int>() // "15 more minutes", until Rota is closed
    private val step = object : Runnable {
        override fun run() {
            tick()
            if (running) mainHandler.postDelayed(this, 15000)
        }
    }

    fun later(host: String, minutes: Int) { extra[host] = (extra[host] ?: 0) + minutes }

    fun start() {
        if (running || act.isPrivate || !(Prefs.siteTime || Kid.on)) return
        running = true
        since = SystemClock.elapsedRealtime()
        mainHandler.postDelayed(step, 1000)
    }

    fun stop() {
        if (!running) return
        tick()
        running = false
        mainHandler.removeCallbacks(step)
    }

    private fun tick() {
        val now = SystemClock.elapsedRealtime()
        val sec = ((now - since) / 1000).toInt().coerceAtMost(60)
        if (sec < 1) return check()
        since = now
        val host = act.current?.takeIf { !it.home }?.let { Urls.shortHost(it.url) }.orEmpty()
        io {
            if (Kid.on) Kid.tick(sec)
            if (Prefs.siteTime && host.isNotEmpty()) Db.it.spend(today(), host, sec)
            ui { check() }
        }
    }

    private fun check() {
        val host = act.current?.takeIf { !it.home }?.let { Urls.shortHost(it.url) }.orEmpty()
        val limit = if (Prefs.siteTime && host.isNotEmpty()) Prefs.siteNumber("limit", host) else 0
        if (!Kid.on && limit == 0) return
        io {
            val kid = Kid.on && Kid.left() <= 0
            val over = limit > 0 && Db.it.spent(today(), host) / 60 >= limit + (extra[host] ?: 0)
            if (kid || over) ui { act.timeUp(if (kid) null else host) }
        }
    }
}

class UsageScreen(act: BrowserActivity) : Screen(act, "Site süreleri") {
    private val box = column(act).apply { setPadding(dp(14), dp(4), dp(14), dp(30)) }
    private var days = 1

    init {
        action("trash", "Süreleri sil") { act.confirm(t("Süreler silinsin mi?"), null, "Sil") { io { Db.it.clearSpent(); ui { draw() } } } }
        content.addView(ScrollView(act).apply { addView(box) }, flp(MATCH, MATCH))
        draw()
    }

    private fun words(sec: Int) = if (sec < 60) t("1 dakikadan az") else if (sec < 3600) t("%s dk", sec / 60) else t("%s sa %s dk", sec / 3600, sec / 60 % 60)

    private fun draw(): Unit = io {
        val list = Db.it.spentSince(today(days - 1)).filter { it.first != "*" }
        ui {
            box.removeAllViews()
            box.addView(act.switchRow("clock", t("Süreleri tut"), t("Yalnız bu telefonda sayılır; gizli sekmeler sayılmaz"), Prefs.siteTime) { Prefs.siteTime = it; act.usage.stop(); act.usage.start() })
            box.addView(row(act) {
                for ((n, name) in listOf(1 to "Bugün", 7 to "Son 7 gün")) addView(act.button(name, days == n) { days = n; draw() }.apply { textSize = 14f }, lp(0, dp(42), 1f, l = dp(4), r = dp(4)))
            }, lp(MATCH, WRAP, t = act.dp(10), b = act.dp(10)))
            if (list.isEmpty()) box.addView(empty("clock", if (Prefs.siteTime) "Henüz bir şey yok" else "Açınca sitelerde ne kadar kaldığın burada görünür"), lp(MATCH, act.dp(320)))
            val most = list.maxOfOrNull { it.second } ?: 1
            for ((host, sec) in list) {
                val limit = Prefs.siteNumber("limit", host)
                val r = act.listRow("globe", host, words(sec) + if (limit > 0) " · " + t("günde en çok %s dk", limit) else "")
                Icons.get("https://$host/", false) { b -> (r.getChildAt(0) as android.widget.ImageView).site(b) }
                (r.getChildAt(1) as LinearLayout).addView(ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = most
                    progress = sec
                    progressTintList = android.content.res.ColorStateList.valueOf(Theme.accent)
                    progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Theme.line)
                }, lp(MATCH, act.dp(6), t = act.dp(6)))
                r.setOnClickListener { limit(host) }
                box.addView(r)
            }
        }
    }

    private fun limit(host: String) = Sheet(act, host) {
        note(t("Günlük sınır: süre dolunca Rota haber verir."))
        val cur = Prefs.siteNumber("limit", host)
        for (m in listOf(0, 15, 30, 60, 120)) item(if (m == cur) "check" else "clock", if (m == 0) t("Sınır yok") else t("%s dakika", m), color = if (m == cur) Theme.ink else Theme.text) { Prefs.setSiteNumber("limit", host, m); draw() }
    }.show()
}
