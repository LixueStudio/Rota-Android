package com.rota.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONObject

/** Offers to save and to fill in logins. Pages only ever talk to it through [Bridge]. */
class Logins(private val act: BrowserActivity) {
    private class Pending(val tab: Tab, val origin: String, val user: String, val pass: String)

    private var pending: Pending? = null
    private var lastName: Triple<String, String, Long>? = null // origin, name typed in the first step of a login, time
    private var bar: LoginBar? = null
    private var asked = HashMap<String, Long>()

    /** The site this message may speak for: the page in front, over a connection that proved who it is. */
    private fun origin(tab: Tab, from: Uri, main: Boolean): String? {
        if (!main || from.host in Net.sslOk) return null
        val o = Secrets.origin(from.toString()) ?: return null
        return o.takeIf { it == Secrets.origin(tab.web?.url) }
    }

    fun message(tab: Tab, m: JSONObject, from: Uri, main: Boolean, reply: Reply) {
        // A payment form in a window of its own has lost the focus.
        if (!main && m.optString("t") == "gone" && tab == act.current) return hide()
        val o = origin(tab, from, main) ?: return
        when (m.optString("t")) {
            "name" -> lastName = Triple(o, m.optString("user"), System.currentTimeMillis())
            "login" -> submitted(tab, o, m.optString("user"), m.optString("pw"))
            "box" -> if (tab == act.current) box(o, m, reply)
            "gone" -> if (tab == act.current) hide()
        }
    }

    // ---------------------------------------------------------------- saving
    private fun submitted(tab: Tab, o: String, typed: String, pass: String) {
        if (act.isPrivate || !Prefs.savePasswords || pass.isEmpty() || Prefs.siteIn("neverSave", o)) return
        val step = lastName?.takeIf { it.first == o && System.currentTimeMillis() - it.third < 180000 }?.second
        val p = Pending(tab, o, typed.ifEmpty { step ?: "" }, pass)
        pending = p
        ui(3000) { offer(p) }
    }

    /** The page after the login has loaded. */
    fun pageReady(tab: Tab) {
        pending?.takeIf { it.tab == tab }?.let { p -> ui(500) { offer(p) } }
    }

    private fun offer(p: Pending) {
        if (pending !== p) return
        pending = null
        if (act.isFinishing || act.isDestroyed) return
        val k = p.origin + "|" + p.user
        if (System.currentTimeMillis() - (asked[k] ?: 0) < 8000) return
        asked[k] = System.currentTimeMillis()
        io {
            val state = try { Vault.compare(p.origin, p.user, p.pass) } catch (e: Exception) { return@io }
            ui { if (state != "same") ask(p, state == "update") }
        }
    }

    private fun ask(p: Pending, update: Boolean) = object : Sheet(act, t(if (update) "Kayıtlı şifre güncellensin mi?" else "Şifre kaydedilsin mi?"), build = {
        val user = act.input("Kullanıcı adı", p.user)
        note(siteName(p.origin))
        add(user, t = 2)
        add(View(act), h = act.dp(8))
        note(t("Şifre bu telefonda, telefonun kendi anahtarıyla kilitli durur; hiçbir yere gönderilmez."))
        buttons(if (update) "Güncelle" else "Kaydet", "Şimdi değil") { if (Gate.locked(act)) store(p.origin, user.text.toString().trim(), p.pass) else Gate.noLock(act) { } }
        if (!update) item("close", t("Bu site için hiç sorma"), color = Theme.muted) { Prefs.setSiteIn("neverSave", p.origin, true) }
    }) { override val secret = true }.show()

    private fun store(origin: String, user: String, pass: String) = io {
        val ok = try { Vault.save(origin, user, pass); true } catch (e: Exception) { false }
        ui { act.toast(t(if (ok) "Şifre kaydedildi" else "Şifre kaydedilemedi: kasa açılamıyor")) }
    }

    // ---------------------------------------------------------------- filling in
    private fun box(o: String, m: JSONObject, reply: Reply) = io {
        val all = try { Vault.all() } catch (e: Exception) { return@io }
        val mine = all.filter { it.origin == o }.sortedByDescending { it.used }.map { it.id to it.user }
        val fresh = m.optBoolean("fresh")
        val plain = m.optBoolean("plain")
        ui {
            hide(now = true)
            val b = LoginBar(act) { bar = null }
            when {
                plain -> if (mine.isNotEmpty()) b.text(t("Bu sayfa şifreyi korumasız gönderiyor; Rota burada şifre doldurmaz."))
                else -> {
                    if (fresh) b.chip("key", t("Güçlü şifre öner")) { suggest(reply) }
                    mine.take(8).forEach { (id, user) -> b.chip("key", user.ifEmpty { siteName(o) }) { fill(id, o, reply) } }
                    if (mine.isEmpty() && !fresh && all.isNotEmpty()) b.chip("search", t("Kayıtlı şifrelerde ara")) { VaultScreen(act, o) { id -> fill(id, o, reply) }.open() }
                }
            }
            if (b.any) { bar = b; act.showLogins(b) }
        }
    }

    /** A strip with other offers (cards, your details) in the same place. */
    fun offerBar(fill: (LoginBar) -> Unit) {
        hide(now = true)
        val b = LoginBar(act) { bar = null }
        fill(b)
        if (b.any) { bar = b; act.showLogins(b) }
    }

    private var hiding = 0
    fun hide(now: Boolean = false) {
        val n = ++hiding
        val b = bar ?: return
        val f = { if (bar === b) { bar = null; act.hideLogins(b) } }
        if (now) f() else ui(250) { if (n == hiding) f() }
    }

    /** One login for the page that asked. [o] is where it will be typed in; another site's needs an extra yes. */
    private fun fill(id: String, o: String, reply: Reply) {
        val go = {
            io {
                val l = try { Vault.all().firstOrNull { it.id == id } } catch (e: Exception) { null } ?: return@io
                ui {
                    val send = {
                        reply.send(JSONObject().put("t", "fill").put("user", l.user).put("pw", l.pass))
                        hide(now = true)
                        io { Vault.used(l.id) }
                    }
                    if (l.origin == o) send() else act.warn(t("Başka bir sitenin şifresi"), t("Bu şifre %s için kayıtlı, ama sen %s sayfasındasın. Sahte bir site olmadığından eminsen doldur.", siteName(l.origin), siteName(o)), "Yine de doldur") { send() }
                }
            }
        }
        if (Prefs.fillLock && Gate.locked(act)) Gate.ask(act, t("Şifreyi doldur"), then = go) else go()
    }

    private fun suggest(reply: Reply) = maker(act) { p -> reply.send(JSONObject().put("t", "gen").put("pw", p)) }

    companion object {
        fun siteName(origin: String) = origin.substringAfter("://")

        /** Password generator; [use] is null when it is opened from the vault (then it only copies). */
        fun maker(act: BrowserActivity, use: ((String) -> Unit)?) {
            var length = 18
            var signs = true
            var pass = Secrets.make(length, signs)
            object : Sheet(act, t("Güçlü şifre"), build = {
                val show = act.label(pass, 19, bold = true).apply { typeface = android.graphics.Typeface.MONOSPACE; gravity = Gravity.CENTER; setPadding(dp(12), dp(16), dp(12), dp(16)); background = rounded(Theme.field, dp(14).toFloat(), Theme.line, dp(1)) }
                val size = act.label("", 14, Theme.muted)
                fun again() { pass = Secrets.make(length, signs); show.text = pass; size.text = t("%s karakter", length) }
                add(show, t = 4, b = 8)
                add(row(act) {
                    addView(size, lp(0, WRAP, 1f))
                    addView(act.button("−", false) { length = (length - 2).coerceAtLeast(10); again() }, lp(dp(56), dp(44), r = dp(8)))
                    addView(act.button("+", false) { length = (length + 2).coerceAtMost(40); again() }, lp(dp(56), dp(44), r = dp(8)))
                    addView(act.iconButton("reload", "Yenisini üret") { again() }, lp(dp(46), dp(46)))
                })
                switch("edit", t("İşaret kullan"), "- _ . ! * + =", true) { signs = it; again() }
                again()
                if (use != null) buttons("Bunu kullan", "Vazgeç") { use(pass) } else buttons("Kopyala") { act.copySecret(pass) }
            }) { override val secret = true }.show()
        }
    }
}

/** Saved names above the keyboard, for the login box you touched. */
@SuppressLint("ViewConstructor")
class LoginBar(private val act: BrowserActivity, private val end: () -> Unit) : LinearLayout(act) {
    private val list = row(act)
    var any = false
        private set

    init {
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Theme.bar)
        isClickable = true
        filterTouchesWhenObscured = true // no other app may lay something over it
        addView(HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; isFillViewport = true; addView(list) }, lp(0, MATCH, 1f))
        list.setPadding(dp(8), 0, dp(8), 0)
        addView(act.iconButton("close", "Kapat", Theme.muted, 13) { act.hideLogins(this); end() }, lp(dp(46), dp(46)))
    }

    fun chip(icon: String, name: String, f: () -> Unit) {
        any = true
        list.addView(row(act) {
            background = act.pressable(Theme.card, 20)
            setPadding(dp(12), 0, dp(16), 0)
            addView(act.iconView(icon, Theme.ink), lp(dp(18), dp(18), r = dp(9)))
            addView(act.label(name, 14.5, bold = true, lines = 1).apply { maxWidth = dp(220) })
            filterTouchesWhenObscured = true
            contentDescription = name
            setOnClickListener { f() }
        }, lp(WRAP, dp(40), r = dp(8)))
    }

    fun text(s: String) {
        any = true
        list.addView(act.label(s, 13.5, Theme.warn, lines = 2), lp(MATCH, WRAP, l = dp(6)))
    }
}

/** The list of saved logins; behind the phone's lock. With [pick] it gives one back instead of opening it. */
class VaultScreen(act: BrowserActivity, private val site: String? = null, private val pick: ((String) -> Unit)? = null) : ListScreen(act, if (pick == null) "Şifreler" else "Hangi şifre?", "key", "Bir siteye giriş yapınca Rota şifreni kaydetmeyi sorar. Başka tarayıcıdan da aktarabilirsin.") {
    override val secret = true
    private var shared: Map<String, Int> = emptyMap()

    init {
        view.filterTouchesWhenObscured = true
        if (pick == null && !act.isPrivate) {
            action("plus", "Şifre ekle") { edit(null) }
            action("more", "Seçenekler") { menu() }
        }
    }

    fun open() = Gate.ask(act, t("Şifrelerini aç")) { show() }

    override fun query(q: String): List<Any> {
        val all = try { Vault.all() } catch (e: Locker.Broken) {
            ui { broken() }
            return emptyList()
        }
        shared = all.groupingBy { it.pass }.eachCount()
        val hit = all.filter { q.isEmpty() || it.origin.contains(q, true) || it.user.contains(q, true) }.sortedWith(compareBy({ Logins.siteName(it.origin).removePrefix("m.") }, { it.user }))
        val bad = all.count { Secrets.weak(it.pass) || shared[it.pass]!! > 1 }
        return (if (q.isEmpty() && pick == null && bad > 0) listOf(t("%s şifre zayıf ya da birden çok yerde kullanılmış", bad)) else emptyList<Any>()) + hit
    }

    override fun line(r: Any): View? {
        val l = r as? Login ?: return null
        val tag = if (shared[l.pass]?.let { it > 1 } == true) t("%s yerde aynı şifre", shared[l.pass]!!) else if (Secrets.weak(l.pass)) t("Zayıf şifre") else null
        val mark = if (tag == null || pick != null) null else act.label(tag, 12, Theme.warn)
        val v = act.listRow("key", Logins.siteName(l.origin), l.user.ifEmpty { t("(kullanıcı adı yok)") }, trailing = mark)
        Icons.get(l.origin + "/", false) { b -> (v.getChildAt(0) as ImageView).site(b) }
        v.setOnClickListener { if (pick != null) { close(); pick.invoke(l.id) } else Gate.ask(act, t("Şifreyi göster")) { detail(l) } }
        return v
    }

    override fun options(e: Entry) = Unit

    private fun detail(l: Login) = object : Sheet(act, Logins.siteName(l.origin), build = {
        val dots = "••••••••••"
        val pw = act.label(dots, 18, bold = true, lines = 3).apply { typeface = android.graphics.Typeface.MONOSPACE }
        add(act.label(l.user.ifEmpty { t("(kullanıcı adı yok)") }, 16, Theme.muted), t = 2)
        add(row(act) {
            addView(pw, lp(0, WRAP, 1f))
            addView(act.iconButton("eye", "Şifreyi göster") { pw.text = if (pw.text.toString() == dots) l.pass else dots }, lp(dp(46), dp(46)))
        }, b = 6)
        item("copy", t("Şifreyi kopyala")) { act.copySecret(l.pass) }
        if (l.user.isNotEmpty()) item("copy", t("Kullanıcı adını kopyala")) { act.copy(l.user) }
        item("globe", t("Siteyi aç")) { act.closeLayers(); act.newTab(l.origin + "/", true) }
        if (!act.isPrivate) {
            item("edit", t("Düzenle")) { edit(l) }
            item("trash", t("Sil"), color = Theme.danger) {
                act.confirm(t("Şifre silinsin mi?"), Logins.siteName(l.origin) + "\n" + l.user, "Sil") {
                    io { Vault.remove(l.id); ui { reload(); act.toast(t("Şifre silindi"), t("Geri al")) { io { Vault.put(l); ui { reload() } } } } }
                }
            }
        }
    }) { override val secret = true }.show()

    private fun edit(l: Login?) {
        val site = act.input("Site (örn. instagram.com)", l?.origin ?: "").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }
        val user = act.input("Kullanıcı adı ya da e-posta", l?.user ?: "").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS }
        val pass = act.secretInput("Şifre", l?.pass ?: "")
        lateinit var s: Sheet
        s = object : Sheet(act, t(if (l == null) "Şifre ekle" else "Şifreyi düzenle"), build = {
            add(site, t = 6)
            add(user, t = 10)
            add(row(act) {
                addView(pass, lp(0, WRAP, 1f))
                addView(act.iconButton("eye", "Şifreyi göster") { pass.reveal() }, lp(dp(46), dp(46)))
                addView(act.iconButton("sparkle", "Güçlü şifre öner") { Logins.maker(act) { p -> pass.setText(p) } }, lp(dp(46), dp(46)))
            }, t = 10)
            add(act.button("Kaydet") {
                val raw = site.text.toString().trim()
                val o = Secrets.origin(if (raw.contains("://")) raw else "https://$raw")
                if (o == null || !o.contains('.') && !o.contains("localhost")) { site.error = t("https ile açılan bir site yaz"); return@button }
                if (pass.text.isEmpty()) { pass.error = t("Şifre boş olamaz"); return@button }
                val now = System.currentTimeMillis()
                val name = user.text.toString().trim()
                val text = pass.text.toString()
                s.done {
                    io {
                        try { if (l == null) Vault.save(o, name, text) else Vault.put(Login(l.id, o, name, text, l.created, now)) } catch (e: Exception) { ui { act.toast(t("Şifre kaydedilemedi: kasa açılamıyor")) } }
                        ui { reload() }
                    }
                }
            }, t = 14, b = 4)
        }) { override val secret = true }
        s.show()
        if (l == null) site.showKeyboard()
    }

    private fun menu() = Sheet(act, t("Şifreler")) {
        item("sparkle", t("Güçlü şifre üret")) { Logins.maker(act, null) }
        item("download", t("Başka tarayıcıdan aktar"), t("Chrome, Edge, Opera, Firefox ya da Bitwarden’ın verdiği CSV dosyası")) { import() }
        item("cloud", t("Şifreli yedek al"), t("Şifrelerin de içinde olduğu, kendi parolanla kilitli dosya")) { Backup.export(act) }
        switch("star", t("Şifre kaydetmeyi sor"), null, Prefs.savePasswords) { Prefs.savePasswords = it }
        switch("lock", t("Doldurmadan önce kilidi sor"), t("Parmak izi, yüz ya da PIN"), Prefs.fillLock) { Prefs.fillLock = it }
        val never = Prefs.sites("neverSave")
        if (never.isNotEmpty()) item("reload", t("“Hiç sorma” dediğin siteleri unut"), never.joinToString { Logins.siteName(it) }.take(120)) { never.forEach { Prefs.setSiteIn("neverSave", it, false) } }
    }.show()

    private fun import() {
        act.forResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")) { r, d ->
            val u = d?.data
            if (r != Activity.RESULT_OK || u == null) return@forResult
            io {
                val n = try {
                    val text = act.contentResolver.openInputStream(u)!!.use { it.readNBytesOrLess(20_000_000) }
                    val list = Secrets.csv(String(text))
                    if (list.isEmpty()) 0 else Vault.add(list)
                } catch (e: Exception) { -1 }
                ui {
                    reload()
                    if (n <= 0) act.toast(t(if (n == 0) "Bu dosyada şifre bulunamadı" else "Dosya okunamadı"))
                    else act.confirm(t("%s şifre aktarıldı", n), t("Aktardığın CSV dosyası şifresizdir: onu açan herkes bütün şifrelerini görür. Silmek ister misin?"), "Dosyayı sil", "Kalsın") {
                        val gone = try { android.provider.DocumentsContract.deleteDocument(act.contentResolver, u) } catch (e: Exception) { false }
                        act.toast(t(if (gone) "Dosya silindi" else "Dosya silinemedi: İndirilenler klasöründen kendin sil"))
                    }
                }
            }
        }
    }

    private fun broken() = act.confirm(t("Kasa açılamıyor"), t("Şifre dosyası bozulmuş ya da telefonun anahtarı değişmiş. Yedeğin varsa boş bir kasa açıp yedeği geri yükleyebilirsin. Eski dosya silinmez."), "Boş kasa aç") { io { Vault.restart(); ui { reload() } } }
}

fun java.io.InputStream.readNBytesOrLess(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val b = ByteArray(65536)
    while (out.size() <= max) {
        val n = read(b)
        if (n < 0) return out.toByteArray()
        out.write(b, 0, n)
    }
    throw java.io.IOException("too large")
}

private const val HIDDEN = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
private const val SHOWN = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD

/** Box for a password: dots, no suggestions, nothing learned by the keyboard. */
fun BrowserActivity.secretInput(hint: String, value: String = ""): EditText = input(hint, value).apply {
    inputType = HIDDEN
    imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
}

fun EditText.reveal() {
    val at = selectionStart
    inputType = if (inputType == HIDDEN) SHOWN else HIDDEN
    setSelection(at.coerceIn(0, text.length))
}
