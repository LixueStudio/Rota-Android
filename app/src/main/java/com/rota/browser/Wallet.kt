package com.rota.browser

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.UUID

/** What may be shown without unlocking: enough to recognise the card, not enough to use it. */
class CardHint(val id: String, val label: String, val last: String, val brand: String, val month: Int, val year: Int, val used: Long) {
    val expiry get() = "%02d/%02d".format(month, year % 100)
}

class Card(val number: String, val holder: String)

/**
 * Payment cards and your details for forms. The card numbers are locked with a key that the phone's security chip
 * only uses for a minute after somebody unlocked with fingerprint, face or PIN; not even Rota can read them otherwise.
 * The security code on the back is never asked for, read or kept.
 */
object Wallet {
    val FIELDS = listOf(
        "name" to "Ad soyad", "email" to "E-posta", "tel" to "Telefon", "company" to "Firma", "address" to "Adres", "district" to "İlçe",
        "city" to "Şehir", "zip" to "Posta kodu", "country" to "Ülke", "taxno" to "Vergi / TC kimlik no",
    )

    private val numbers by lazy { Locker("kart.bin", "rota-kart", "ROTAKART1", person = true) }
    private val open by lazy { Locker("cuzdan.bin", "rota-cuzdan", "ROTACUZDAN1") }

    private fun book(): JSONObject = try { JSONObject(String(open.read() ?: return JSONObject())) } catch (e: org.json.JSONException) { throw Locker.Broken() }

    private fun hint(o: JSONObject) = CardHint(o.getString("id"), o.optString("l"), o.getString("d"), o.optString("b"), o.getInt("m"), o.getInt("y"), o.optLong("t"))

    @Synchronized
    fun hints(): List<CardHint> = (book().optJSONArray("cards") ?: JSONArray()).let { a -> (0 until a.length()).map { hint(a.getJSONObject(it)) } }.sortedByDescending { it.used }

    private fun put(l: List<CardHint>) {
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("id", it.id).put("l", it.label).put("d", it.last).put("b", it.brand).put("m", it.month).put("y", it.year).put("t", it.used)) }
        open.write(book().put("cards", a).toString().toByteArray())
    }

    private fun secrets(): JSONObject = JSONObject(String(numbers.read() ?: return JSONObject()))

    /** Only right after unlocking; throws [Locker.Locked] otherwise. */
    @Synchronized
    fun card(id: String): Card? = secrets().optJSONObject(id)?.let { Card(it.getString("n"), it.optString("h")) }

    /** Adds or changes a card; the same number is never kept twice. */
    @Synchronized
    fun save(id: String?, number: String, holder: String, month: Int, year: Int, label: String) {
        val s = secrets()
        val n = CardRules.digits(number)
        val key = id ?: s.keys().asSequence().firstOrNull { s.getJSONObject(it).getString("n") == n } ?: UUID.randomUUID().toString()
        s.put(key, JSONObject().put("n", n).put("h", holder.trim().take(80)))
        numbers.write(s.toString().toByteArray())
        val old = hints()
        put(old.filter { it.id != key } + CardHint(key, label.trim().take(40).ifEmpty { old.firstOrNull { it.id == key }?.label.orEmpty() }, n.takeLast(4), CardRules.brand(n), month, year, System.currentTimeMillis()))
    }

    @Synchronized
    fun remove(id: String) {
        val s = secrets()
        s.remove(id)
        val left = hints().filter { it.id != id }
        if (left.isEmpty()) numbers.shred() else numbers.write(s.toString().toByteArray())
        put(left)
    }

    /** All cards away, with their key: also for a phone whose screen lock was taken off (the chip has then thrown the key away). */
    @Synchronized
    fun removeAll() {
        numbers.shred()
        put(emptyList())
    }

    @Synchronized
    fun used(id: String) {
        if (App.isPrivateProcess) return
        put(hints().map { if (it.id == id) CardHint(it.id, it.label, it.last, it.brand, it.month, it.year, System.currentTimeMillis()) else it })
    }

    @Synchronized
    fun profile(): Map<String, String> = book().optJSONObject("me")?.let { o -> FIELDS.mapNotNull { (k, _) -> o.optString(k).takeIf { it.isNotEmpty() }?.let { v -> k to v } }.toMap() } ?: emptyMap()

    @Synchronized
    fun setProfile(m: Map<String, String>) {
        val o = JSONObject()
        for ((k, _) in FIELDS) m[k]?.trim()?.take(300)?.takeIf { it.isNotEmpty() }?.let { o.put(k, it) }
        open.write(book().put("me", o).toString().toByteArray())
    }

    /** First and last name for forms that ask for them apart (src/main/formfill.js). */
    fun forForm(p: Map<String, String>): Map<String, String> {
        val name = p["name"]?.trim()?.split(Regex("\\s+")) ?: return p
        return p + ("given" to name.dropLast(1).joinToString(" ").ifEmpty { name[0] }) + if (name.size > 1) mapOf("family" to name.last()) else emptyMap()
    }

    // ---- for the encrypted backup
    @Synchronized
    fun export(): JSONObject {
        val s = secrets()
        val a = JSONArray()
        for (h in hints()) s.optJSONObject(h.id)?.let { a.put(JSONObject().put("number", it.getString("n")).put("holder", it.optString("h")).put("month", h.month).put("year", h.year).put("label", h.label)) }
        return JSONObject().put("cards", a).put("me", JSONObject(profile() as Map<*, *>))
    }

    /** Adds what isn't here yet; returns how many cards were new. */
    @Synchronized
    fun import(o: JSONObject): Int {
        val me = o.optJSONObject("me")
        if (me != null && profile().isEmpty()) setProfile(FIELDS.associate { (k, _) -> k to me.optString(k) })
        val a = o.optJSONArray("cards") ?: return 0
        if (a.length() == 0) return 0
        val s = secrets()
        val have = s.keys().asSequence().map { s.getJSONObject(it).getString("n") }.toSet()
        var n = 0
        for (i in 0 until minOf(a.length(), 100)) {
            val c = a.optJSONObject(i) ?: continue
            val num = CardRules.digits(c.optString("number"))
            if (!CardRules.valid(num) || num in have || c.optInt("month") !in 1..12 || c.optInt("year") !in 2000..2099) continue
            save(null, num, c.optString("holder"), c.getInt("month"), c.getInt("year"), c.optString("label"))
            n++
        }
        return n
    }

    @Synchronized fun restart() { open.restart(); numbers.shred() }
}

/** Offers cards and details for the form you are in. */
class Forms(private val act: BrowserActivity) {
    private var asked = HashMap<String, Long>()

    /** Where the form really is. A payment form is often a window of the bank's inside the shop's page: both must be safe. */
    private fun place(tab: Tab, from: Uri): Pair<String, String>? {
        if (tab != act.current || from.host in Net.sslOk) return null
        val top = tab.web?.url ?: return null
        val page = Secrets.origin(top) ?: return null
        if (Urls.host(top) in Net.sslOk) return null
        return page to (Secrets.origin(from.toString()) ?: return null)
    }

    /** True when the message was one of ours. */
    fun message(tab: Tab, m: JSONObject, from: Uri, main: Boolean, reply: Reply): Boolean {
        when (m.optString("t")) {
            "card" -> place(tab, from)?.let { (page, form) -> cards(page, form, kinds(m, CARD), reply) }
            "form" -> if (main) place(tab, from)?.let { (page, _) -> details(page, kinds(m, Wallet.FIELDS.map { it.first }.toSet() + "given" + "family"), reply) }
            "cardnew" -> place(tab, from)?.let { (page, _) -> entered(page, m) }
            else -> return false
        }
        return true
    }

    private fun kinds(m: JSONObject, known: Set<String>) = m.optJSONArray("kinds")?.let { a -> (0 until minOf(a.length(), 40)).map { a.optString(it) }.filter { it in known }.toSet() } ?: emptySet()

    private fun cards(page: String, form: String, kinds: Set<String>, reply: Reply) = io {
        val l = try { Wallet.hints() } catch (e: Exception) { return@io }
        if (l.isEmpty() || kinds.isEmpty()) return@io
        ui {
            act.logins.offerBar { b ->
                l.take(6).forEach { h -> b.chip("card", (h.label.ifEmpty { h.brand.ifEmpty { t("Kart") } }) + " •• " + h.last) { fillCard(h, page, form, kinds, reply) } }
            }
        }
    }

    /** Always asks for fingerprint or PIN, and shows in Android's own window where the number would go. */
    private fun fillCard(h: CardHint, page: String, form: String, kinds: Set<String>, reply: Reply) {
        val where = t("%s sitesine yazılacak", Logins.siteName(page)) + if (Urls.site(Urls.host("$page/")) != Urls.site(Urls.host("$form/"))) "\n" + t("Ödeme formunun sahibi: %s", Logins.siteName(form)) else ""
        Gate.strong(act, t("Kartı doldur: •• %s", h.last), where) {
            io {
                val c = try { Wallet.card(h.id) } catch (e: Exception) { null }
                ui {
                    if (c == null) return@ui act.toast(t("Kart açılamadı"))
                    val o = JSONObject().put("t", "cardfill")
                    if ("number" in kinds) o.put("number", c.number)
                    if ("holder" in kinds) o.put("holder", c.holder)
                    if ("expiry" in kinds) o.put("month", h.month).put("year", h.year)
                    reply.send(o)
                    act.logins.hide(now = true)
                    act.toast(t("Kart yazıldı. Arkasındaki güvenlik kodunu sen yaz: Rota onu saklamaz."))
                    io { Wallet.used(h.id) }
                }
            }
        }
    }

    private fun details(page: String, kinds: Set<String>, reply: Reply) = io {
        val all = try { Wallet.forForm(Wallet.profile()) } catch (e: Exception) { return@io }
        val use = all.filterKeys { it in kinds }
        if (use.isEmpty()) return@io
        ui {
            act.logins.offerBar { b ->
                b.chip("person", t("Bilgilerimi doldur")) {
                    val names = Wallet.FIELDS.toMap() + mapOf("given" to "Ad", "family" to "Soyad")
                    object : Sheet(act, t("%s sitesine yazılacaklar", Logins.siteName(page)), build = {
                        note(use.entries.joinToString("\n") { (k, v) -> t(names[k]!!) + ": " + v })
                        buttons("Doldur", "Vazgeç") {
                            val go = { reply.send(JSONObject().put("t", "formfill").put("v", JSONObject(use as Map<*, *>))); act.logins.hide(now = true) }
                            if (Prefs.fillLock && Gate.locked(act)) Gate.ask(act, t("Bilgilerimi doldur"), then = go) else go()
                        }
                    }) { override val secret = true }.show()
                }
            }
        }
    }

    // ---------------------------------------------------------------- a card you typed yourself
    private fun entered(page: String, m: JSONObject) {
        val n = CardRules.digits(m.optString("number"))
        if (act.isPrivate || !Prefs.saveCards || !CardRules.valid(n) || !Gate.locked(act)) return
        if (System.currentTimeMillis() - (asked[n.takeLast(4)] ?: 0) < 600000) return
        asked[n.takeLast(4)] = System.currentTimeMillis()
        io {
            if (try { Wallet.hints() } catch (e: Exception) { return@io }.any { it.last == n.takeLast(4) && it.brand == CardRules.brand(n) }) return@io
            ui(2500) {
                if (act.isFinishing || act.isDestroyed) return@ui
                val e = CardRules.expiry(m.optString("exp"))
                object : Sheet(act, t("Kart kaydedilsin mi?"), build = {
                    note(CardRules.brand(n).ifEmpty { t("Kart") } + " •••• " + n.takeLast(4) + "  ·  " + Logins.siteName(page))
                    note(t("Numara bu telefonun güvenlik çipiyle kilitlenir; yalnız parmak izin, yüzün ya da PIN’inle açılır. Arkasındaki güvenlik kodu kaydedilmez."))
                    buttons("Kaydet", "Şimdi değil") { WalletScreen.edit(act, null, Card(n, m.optString("holder").take(80)), e) {} }
                    item("close", t("Kart kaydetmeyi bir daha sorma"), color = Theme.muted) { Prefs.saveCards = false }
                }) { override val secret = true }.show()
            }
        }
    }

    private companion object { val CARD = setOf("number", "holder", "expiry") }
}

/** A payment card, drawn. Without [card] only what may be shown while locked. */
@SuppressLint("ViewConstructor")
class CardFace(act: BrowserActivity, private val h: CardHint, private val card: Card? = null) : View(act) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val c = COLOURS[(h.last.toIntOrNull() ?: 0) % COLOURS.size]
    private val old = CardRules.expired(h.month, h.year)

    init { contentDescription = (h.label + " " + h.brand + " " + t("son dört rakamı %s", h.last)).trim() + if (old) ", " + t("süresi dolmuş") else "" }

    override fun onMeasure(w: Int, hh: Int) = MeasureSpec.getSize(w).let { setMeasuredDimension(it, (it / 1.72f).toInt()) }

    override fun onDraw(g: Canvas) {
        val w = width.toFloat()
        val hh = height.toFloat()
        val u = w / 340f
        r.set(0f, 0f, w, hh)
        p.style = Paint.Style.FILL
        p.color = Color.WHITE
        p.shader = LinearGradient(0f, 0f, w, hh, c, null, Shader.TileMode.CLAMP)
        g.drawRoundRect(r, 20 * u, 20 * u, p)
        p.shader = null
        g.save()
        g.clipRect(r)
        p.color = 0x16ffffff
        g.drawCircle(w * .92f, hh * .06f, hh * .62f, p)
        g.drawCircle(w * .78f, hh * 1.12f, hh * .55f, p)
        g.restore()
        // chip
        p.color = Color.WHITE
        p.shader = LinearGradient(24 * u, 60 * u, 64 * u, 92 * u, 0xfff5d98b.toInt(), 0xffc79a3b.toInt(), Shader.TileMode.CLAMP)
        r.set(24 * u, 62 * u, 62 * u, 91 * u)
        g.drawRoundRect(r, 6 * u, 6 * u, p)
        p.shader = null
        p.color = 0x55694a10
        p.strokeWidth = u
        g.drawLine(24 * u, 72 * u, 62 * u, 72 * u, p)
        g.drawLine(24 * u, 81 * u, 62 * u, 81 * u, p)
        g.drawLine(43 * u, 62 * u, 43 * u, 91 * u, p)
        p.color = Color.WHITE
        p.typeface = MEDIUM
        p.textSize = 17 * u
        g.drawText(h.label.ifEmpty { t("Kartım") }, 24 * u, 38 * u, p)
        p.typeface = Typeface.create(if (h.brand == "VISA") "sans-serif-black" else "sans-serif-medium", if (h.brand == "VISA") Typeface.ITALIC else Typeface.NORMAL)
        p.textSize = 20 * u
        p.textAlign = Paint.Align.RIGHT
        g.drawText(h.brand, w - 24 * u, hh - 24 * u, p)
        p.textAlign = Paint.Align.LEFT
        p.typeface = Typeface.MONOSPACE
        p.textSize = 20.5f * u
        g.drawText(if (card != null) CardRules.pretty(card.number) else "••••  ••••  ••••  " + h.last, 24 * u, 126 * u, p)
        p.typeface = Typeface.DEFAULT
        p.color = 0xccffffff.toInt()
        p.textSize = 13 * u
        val name = card?.holder?.uppercase(Tr.locale).orEmpty()
        if (name.isNotEmpty()) g.drawText(name.take(26), 24 * u, hh - 44 * u, p)
        g.drawText(h.expiry + if (old) "  ·  " + t("süresi dolmuş") else "", 24 * u, hh - 24 * u, p)
    }

    private companion object {
        val COLOURS = listOf(
            intArrayOf(0xff4c1d95.toInt(), 0xffa21caf.toInt()), intArrayOf(0xff0f172a.toInt(), 0xff334155.toInt()), intArrayOf(0xff1e3a8a.toInt(), 0xff0e7490.toInt()),
            intArrayOf(0xff064e3b.toInt(), 0xff0f766e.toInt()), intArrayOf(0xff7f1d1d.toInt(), 0xffc2410c.toInt()), intArrayOf(0xff312e81.toInt(), 0xff4f46e5.toInt()),
        )
    }
}

/** Cards and your details. Opens behind the phone's lock; the numbers themselves are asked for once more. */
class WalletScreen(act: BrowserActivity) : FormScreen(act, "Kartlar ve bilgilerim") {
    override val secret = true
    private var cards: List<CardHint>? = null
    private var me: Map<String, String> = emptyMap()

    init {
        view.filterTouchesWhenObscured = true
        if (!act.isPrivate) action("plus", "Kart ekle") { edit(act, null, null, null) { load() } }
        refresh()
        load()
    }

    fun open() = Gate.ask(act, t("Kartlarını aç")) { show() }
    override fun uncovered() { super.uncovered(); load() }

    private fun load(): Unit = io {
        val l = try { Wallet.hints().also { me = Wallet.profile() } } catch (e: Exception) {
            ui { act.confirm(t("Kasa açılamıyor"), t("Dosya bozulmuş ya da telefonun anahtarı değişmiş. Boş bir cüzdan açıp kartlarını yeniden ekleyebilirsin."), "Boş cüzdan aç") { io { Wallet.restart(); ui { load() } } } }
            emptyList()
        }
        ui { cards = l; refresh() }
    }

    override fun draw() {
        val l = cards ?: return
        if (l.isEmpty()) col.addView(column(act) {
            gravity = Gravity.CENTER_HORIZONTAL
            background = rounded(Theme.bar, dp(22).toFloat())
            setPadding(dp(24), dp(24), dp(24), dp(20))
            addView(act.plate("card", 16, 18), lp(dp(64), dp(64), b = dp(14)))
            addView(act.label(t("Kartını bir kez ekle, ödeme sayfasında tek dokunuşla doldur"), 16, bold = true).apply { gravity = Gravity.CENTER })
            addView(act.label(t("Numara telefonun güvenlik çipiyle kilitlenir; her kullanımda parmak izi, yüz ya da PIN istenir. Arkasındaki güvenlik kodunu Rota ne sorar ne saklar."), 14, Theme.muted).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }, lp(MATCH, WRAP, t = dp(8), b = dp(16)))
            if (!act.isPrivate) addView(act.button("Kart ekle") { edit(act, null, null, null) { load() } }, lp(WRAP, dp(46)))
        }, lp(MATCH, WRAP, t = act.dp(10)))
        for (h in l) col.addView(CardFace(act, h).apply {
            setOnClickListener { detail(h) }
            foreground = act.pressable(radius = 20)
        }, lp(MATCH, WRAP, t = act.dp(12), l = act.dp(6), r = act.dp(6)))
        group("Formlar için bilgilerim") {
            val some = Wallet.FIELDS.mapNotNull { (k, _) -> me[k] }
            go("person", if (some.isEmpty()) "Ad, telefon ve adresini ekle" else "Bilgilerim", if (some.isEmpty()) t("Kargo ve üyelik formlarını tek dokunuşla doldurur") else some.take(3).joinToString(" · ")) { if (!act.isPrivate) details() }
        }
        if (!act.isPrivate) group("Ayarlar") {
            sw("card", "Kart kaydetmeyi sor", "Bir sitede kart yazınca", Prefs.saveCards) { Prefs.saveCards = it }
            if (l.isNotEmpty()) go("trash", "Bütün kartları sil", t("Anahtarı da yok edilir; geri alınamaz")) { act.confirm(t("Bütün kartlar silinsin mi?"), t("%s kart ve anahtarı bu telefondan silinir. Geri alınamaz.", l.size), "Hepsini sil") { io { Wallet.removeAll(); ui { load() } } } }
        }
        col.addView(act.label(t("Rota kart numarasını yalnız https sayfasında, sen dokunup kilidi açınca yazar ve hangi siteye yazacağını önceden gösterir."), 13, Theme.muted).apply { setLineSpacing(0f, 1.2f) }, lp(MATCH, WRAP, l = act.dp(14), r = act.dp(14), t = act.dp(18)))
    }

    /** The full number, after unlocking once more. */
    private fun detail(h: CardHint) = Gate.strong(act, t("Kartı göster"), "•• " + h.last) {
        io {
            val c = try { Wallet.card(h.id) } catch (e: Exception) { null }
            ui {
                if (c == null) return@ui act.confirm(t("Kart açılamadı"), t("Ekran kilidini kaldırıp yeniden kurduysan telefonun çipi kart anahtarını bilerek yok etmiştir. Kartları silip yeniden ekle."), "Kartları sil") { io { Wallet.removeAll(); ui { load() } } }
                object : Sheet(act, build = {
                    add(CardFace(act, h, c), t = 8, b = 8)
                    item("copy", t("Numarayı kopyala")) { act.copySecret(c.number) }
                    if (!act.isPrivate) {
                        item("edit", t("Düzenle")) { edit(act, h, c, h.month to h.year) { load() } }
                        item("trash", t("Sil"), color = Theme.danger) { act.confirm(t("Kart silinsin mi?"), (h.brand + " •• " + h.last).trim(), "Sil") { Gate.strong(act, t("Kartı sil"), "•• " + h.last) { io { try { Wallet.remove(h.id) } catch (e: Exception) { ui { act.toast(t("Kart silinemedi")) } }; ui { load() } } } } }
                    }
                }) { override val secret = true }.show()
            }
        }
    }

    private fun details() {
        val boxes = Wallet.FIELDS.map { (k, n) ->
            k to act.input(n, me[k] ?: "").apply {
                inputType = InputType.TYPE_CLASS_TEXT or when (k) { "email" -> InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS; "name", "company" -> InputType.TYPE_TEXT_FLAG_CAP_WORDS; else -> InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
                if (k == "tel") inputType = InputType.TYPE_CLASS_PHONE
                quiet()
            }
        }
        object : Sheet(act, t("Bilgilerim"), build = {
            note(t("Yalnız bu telefonda, şifreli durur. İstemediğini boş bırak."))
            boxes.forEach { (_, b) -> add(b, t = 8) }
            buttons("Kaydet", "Vazgeç") { val m = boxes.associate { (k, b) -> k to b.text.toString() }; io { val ok = try { Wallet.setProfile(m); true } catch (e: Exception) { false }; ui { load(); act.toast(t(if (ok) "Bilgilerin kaydedildi" else "Kaydedilemedi")) } } }
        }) { override val secret = true }.show()
    }

    companion object {
        private fun EditText.quiet() {
            imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }

        fun edit(act: BrowserActivity, old: CardHint?, c: Card?, e: Pair<Int, Int>?, done: () -> Unit) {
            if (!Gate.locked(act)) return Gate.noLock(act) {}
            val number = act.input("Kart numarası", CardRules.pretty(c?.number ?: "")).apply { inputType = InputType.TYPE_CLASS_NUMBER; keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789 "); quiet() }
            val exp = act.input("Son kullanma (AA/YY)", e?.let { "%02d/%02d".format(it.first, it.second % 100) } ?: "").apply { inputType = InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE; quiet() }
            val holder = act.input("Kartın üzerindeki ad", c?.holder ?: "").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS; quiet() }
            val label = act.input("Kısa ad (örn. Maaş kartı)", old?.label ?: "").apply { quiet() }
            number.addTextChangedListener(object : Watcher() {
                private var own = false
                override fun afterTextChanged(s: Editable) {
                    if (own) return
                    val want = CardRules.pretty(s.toString())
                    if (want == s.toString() || number.selectionStart < s.length) return
                    own = true
                    s.replace(0, s.length, want)
                    own = false
                }
            })
            exp.addTextChangedListener(object : Watcher() {
                private var was = 0
                override fun afterTextChanged(s: Editable) {
                    val grew = s.length > was
                    was = s.length
                    if (grew && s.length == 2 && !s.contains('/')) s.append('/')
                }
            })
            lateinit var s: Sheet
            s = object : Sheet(act, t(if (old == null) "Kart ekle" else "Kartı düzenle"), build = {
                add(number, t = 6)
                add(row(act) { addView(exp, lp(0, WRAP, 1f, r = dp(10))); addView(label, lp(0, WRAP, 1.3f)) }, t = 10)
                add(holder, t = 10)
                note(t("Kartın arkasındaki güvenlik kodunu buraya yazma: Rota onu bilerek saklamaz."))
                add(act.button("Kaydet") {
                    if (!CardRules.valid(number.text.toString())) { number.error = t("Kart numarası hatalı görünüyor"); return@button }
                    val x = CardRules.expiry(exp.text.toString())
                    if (x == null) { exp.error = t("Örnek: 08/29"); return@button }
                    val n = number.text.toString()
                    val name = holder.text.toString()
                    val nick = label.text.toString()
                    Gate.strong(act, t("Kartı kaydet"), "•• " + CardRules.digits(n).takeLast(4)) {
                        s.done {
                            io {
                                val ok = try { Wallet.save(old?.id, n, name, x.first, x.second, nick); true } catch (e: Exception) { android.util.Log.w("Rota", "card: ${e.javaClass.simpleName}"); false }
                                ui { act.toast(t(if (ok) "Kart kaydedildi" else "Kart kaydedilemedi")); done() }
                            }
                        }
                    }
                }, t = 12, b = 4)
            }) { override val secret = true }
            s.show()
            if (c == null) number.showKeyboard()
        }
    }
}

abstract class Watcher : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
}
