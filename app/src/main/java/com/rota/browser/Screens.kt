package com.rota.browser

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Intent
import android.net.Uri
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/** List with a search box: rows are either a heading (String) or an Entry. */
abstract class ListScreen(act: BrowserActivity, title: String, private val emptyIcon: String, private val emptyText: String) : Screen(act, title) {
    protected var rows: List<Any> = emptyList()
    private val box = act.input("Ara")
    protected val list = ListView(act).apply {
        divider = null
        selector = android.graphics.drawable.ColorDrawable(0)
        setPadding(dp(8), 0, dp(8), dp(20))
        clipToPadding = false
        isVerticalScrollBarEnabled = false
    }
    private val adapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(i: Int) = rows[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, p: ViewGroup): View = when (val r = rows[i]) {
            is Entry -> entry(r)
            else -> line(r) ?: act.label(r.toString(), 13.5, Theme.ink, true).apply { setPadding(dp(12), dp(18), dp(12), dp(6)) }
        }
    }
    private var version = 0

    init {
        box.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable) = reload()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
        })
        list.adapter = adapter
        content.addView(column(act) {
            addView(box, lp(MATCH, WRAP, l = dp(16), r = dp(16), b = dp(8), t = dp(2)))
            addView(list, lp(MATCH, 0, 1f))
        }, flp(MATCH, MATCH))
    }

    abstract fun query(q: String): List<Any>
    /** The row for a list's own kind of item; null = a heading. */
    open fun line(r: Any): View? = null
    abstract fun options(e: Entry)

    fun reload() {
        val v = ++version
        val q = box.text.toString().trim()
        io {
            val r = query(q)
            ui {
                if (v != version) return@ui
                rows = r
                adapter.notifyDataSetChanged()
                content.findViewWithTag<View>("empty")?.let { content.removeView(it) }
                if (r.isEmpty()) content.addView(empty(emptyIcon, if (q.isEmpty()) emptyText else "Sonuç yok").apply { tag = "empty" }, flp(MATCH, WRAP, Gravity.CENTER))
            }
        }
    }

    override fun shown() = reload()

    private fun entry(e: Entry): View {
        val more = act.iconButton("more", "Seçenekler", Theme.muted, 13) { options(e) }
        val r = act.listRow("globe", e.title, Urls.stripScheme(e.url), trailing = more)
        more.layoutParams = lp(act.dp(44), act.dp(44))
        ((r.getChildAt(1) as LinearLayout).getChildAt(0) as android.widget.TextView).maxLines = 1
        ((r.getChildAt(1) as LinearLayout).getChildAt(1) as android.widget.TextView).maxLines = 1
        Icons.get(e.url, false) { b -> (r.getChildAt(0) as ImageView).site(b) }
        r.setOnClickListener { close(); act.go(e.url) }
        r.onHold { options(e) }
        return r
    }

    protected fun Sheet.common(e: Entry) {
        item("plus", t("Yeni sekmede aç")) { this@ListScreen.close(); act.newTab(e.url, true) }
        if (!act.isPrivate && App.canPrivate) item("incognito", t("Gizli sekmede aç")) { act.openPrivate(e.url) }
        item("copy", t("Bağlantıyı kopyala")) { act.copy(e.url) }
        item("share", t("Paylaş")) { act.share(e.url, e.title) }
    }
}

class HistoryScreen(act: BrowserActivity) : ListScreen(act, "Geçmiş", "history", "Gezdiğin sayfalar burada görünür") {
    init {
        action("trash", "Geçmişi temizle") { clearDialog(act) { reload() } }
    }

    override fun query(q: String): List<Any> {
        val out = ArrayList<Any>()
        var day = ""
        for (e in Db.it.history(q)) {
            val d = if (DateUtils.isToday(e.time)) t("Bugün") else if (DateUtils.isToday(e.time + 86400000)) t("Dün") else DateFormat.getDateInstance(DateFormat.LONG, Tr.locale).format(Date(e.time))
            if (d != day) { out.add(d); day = d }
            out.add(e)
        }
        return out
    }

    override fun options(e: Entry) = Sheet(act, e.title) {
        common(e)
        if (!Kid.on) item("trash", t("Geçmişten sil")) { io { Db.it.deleteHistory(e.id); ui { reload() } } }
    }.show()
}

class BookmarksScreen(act: BrowserActivity) : ListScreen(act, "Yer imleri", "star", "Menüdeki yıldıza dokunarak sayfaları buraya ekle") {
    override fun query(q: String): List<Any> {
        val out = ArrayList<Any>()
        var folder: String? = null
        for (e in Db.it.bookmarks(q)) {
            if (e.folder != folder) { out.add(e.folder ?: ""); folder = e.folder }
            out.add(e)
        }
        return out
    }

    override fun options(e: Entry) = Sheet(act, e.title) {
        common(e)
        item("edit", t("Düzenle")) {
            val name = act.input("Ad", e.title)
            val url = act.input("Adres", e.url)
            Sheet(act, t("Yer imini düzenle")) {
                add(name, t = 6)
                add(url, t = 10)
                buttons("Kaydet", "Vazgeç") {
                    val u = Urls.fromInput(url.text.toString())
                    if (u != null) io { Db.it.editBookmark(e.id, name.text.toString().ifBlank { e.title }, u); ui { reload() } }
                }
            }.show()
        }
        item("trash", t("Yer imini sil")) {
            io {
                Db.it.removeBookmark(e.url)
                ui { reload(); act.toast(t("Yer imi kaldırıldı"), t("Geri al")) { io { Db.it.addBookmark(e.url, e.title, e.folder); ui { reload() } } } }
            }
        }
    }.show()
}

class DownloadsScreen(act: BrowserActivity) : Screen(act, "İndirilenler") {
    private val box = column(act).apply { setPadding(dp(8), 0, dp(8), dp(20)) }
    private val dm = act.getSystemService(DownloadManager::class.java)

    init {
        action("folder", "İndirilenler klasörü") { act.downloads.openFolder() }
        content.addView(ScrollView(act).apply { addView(box) }, flp(MATCH, MATCH))
    }

    override fun shown() = draw()

    private class Item(val id: Long, val name: String, val status: Int, val done: Long, val total: Long, val mime: String?, val time: Long)

    private fun draw() {
        if (!open) return
        io {
            val items = ArrayList<Item>()
            dm.query(DownloadManager.Query())?.use { c ->
                fun col(n: String) = c.getColumnIndexOrThrow(n)
                while (c.moveToNext()) items += Item(c.getLong(col(DownloadManager.COLUMN_ID)), c.getString(col(DownloadManager.COLUMN_TITLE)) ?: "", c.getInt(col(DownloadManager.COLUMN_STATUS)), c.getLong(col(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)), c.getLong(col(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)), c.getString(col(DownloadManager.COLUMN_MEDIA_TYPE)), c.getLong(col(DownloadManager.COLUMN_LAST_MODIFIED_TIMESTAMP)))
            }
            items.sortByDescending { it.id }
            ui {
                box.removeAllViews()
                if (items.isEmpty()) box.addView(empty("download", "İndirdiğin dosyalar burada görünür"), lp(MATCH, act.dp(420)))
                items.forEach { box.addView(line(it)) }
                if (items.any { it.status == DownloadManager.STATUS_RUNNING || it.status == DownloadManager.STATUS_PENDING }) ui(1000) { draw() }
            }
        }
    }

    private fun line(d: Item): View {
        val size = if (d.total > 0) Formatter.formatShortFileSize(act, d.total) else ""
        val sub = when (d.status) {
            DownloadManager.STATUS_SUCCESSFUL -> size + " · " + ago(d.time)
            DownloadManager.STATUS_FAILED -> t("İndirilemedi")
            DownloadManager.STATUS_PAUSED -> t("Bağlantı bekleniyor")
            else -> if (d.total > 0) "%" + d.done * 100 / d.total + " · " + size else t("İndiriliyor…")
        }
        val rm = act.iconButton(if (d.status == DownloadManager.STATUS_SUCCESSFUL) "trash" else "close", "Sil", Theme.muted, 13) {
            if (d.status == DownloadManager.STATUS_SUCCESSFUL) act.confirm(t("Dosya silinsin mi?"), t("%s telefondan silinecek.", d.name), "Sil") { dm.remove(d.id); draw() }
            else { dm.remove(d.id); draw() }
        }
        val r = act.listRow(if (d.status == DownloadManager.STATUS_FAILED) "warn" else "download", d.name, sub, trailing = rm)
        rm.layoutParams = lp(act.dp(46), act.dp(46))
        r.setOnClickListener {
            if (d.status != DownloadManager.STATUS_SUCCESSFUL) return@setOnClickListener
            val u = dm.getUriForDownloadedFile(d.id) ?: return@setOnClickListener act.toast(t("Dosya artık yok"))
            try {
                act.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, dm.getMimeTypeForDownloadedFile(d.id) ?: d.mime ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (e: android.content.ActivityNotFoundException) {
                act.toast(t("Bu dosyayı açacak bir uygulama yok"))
            }
        }
        return r
    }
}

fun clearDialog(act: BrowserActivity, after: () -> Unit = {}): Unit = Kid.ask(act) { clearSheet(act, after) }

private fun clearSheet(act: BrowserActivity, after: () -> Unit) {
    var history = true
    var cookies = false
    var cache = true
    var span = 0L
    val spans = listOf(3600000L to "Son 1 saat", 86400000L to "Son 24 saat", 7 * 86400000L to "Son 7 gün", 0L to "Her şey")
    Sheet(act, t("Gezinme verilerini sil")) {
        val btns = ArrayList<android.widget.TextView>()
        val r = row(act)
        spans.forEachIndexed { i, (ms, name) ->
            val b = act.button(name, i == 3) {
                span = ms
                btns.forEachIndexed { k, x -> x.background = act.pressable(if (k == i) Theme.accent else Theme.line, 21); x.setTextColor(if (k == i) Theme.onAccent else Theme.text) }
            }
            b.textSize = 12.5f
            b.setPadding(0, 0, 0, 0)
            btns += b
            r.addView(b, lp(0, act.dp(42), 1f, l = act.dp(3), r = act.dp(3)))
        }
        add(r, t = 4, b = 6)
        switch("history", t("Geçmiş"), t("Seçtiğin zaman aralığı"), true) { history = it }
        switch("folder", t("Önbellek"), t("Resimler ve dosyalar; hepsi silinir"), true) { cache = it }
        switch("lock", t("Çerezler ve site verileri"), t("Bütün sitelerden çıkış yapmış olursun"), false) { cookies = it }
        buttons("Sil", "Vazgeç") {
            act.clearData(history, cookies, cache, if (span == 0L) 0 else System.currentTimeMillis() - span)
            act.toast(t("Silindi"))
            ui(300) { after() }
        }
    }.show()
}

/** Pairing with Rota on the computer, its open tabs, and sending ours. */
@SuppressLint("ViewConstructor")
class SyncScreen(act: BrowserActivity) : Screen(act, "Bilgisayarım") {
    private val box = column(act).apply { setPadding(dp(16), dp(4), dp(16), dp(30)) }
    private var stop = false
    private var busy = false
    private var again = false // an address was typed while still searching

    init {
        content.addView(ScrollView(act).apply { addView(box) }, flp(MATCH, MATCH))
        if (Sync.paired) { found(null); sync() } else intro()
    }

    override fun closed() { stop = true }

    private fun text(s: String) = act.label(t(s), 15, Theme.muted).apply { setLineSpacing(0f, 1.2f) }

    private fun intro(msg: String? = null) {
        box.removeAllViews()
        box.addView(act.iconView("desktop", Theme.ink), lp(act.dp(56), act.dp(56), t = act.dp(16), b = act.dp(14)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        box.addView(text("Bilgisayarındaki Rota ile bu telefon aynı Wi-Fi’deyken açık sekmeleri görür, yer imlerini birleştirir. Hiçbir sunucu yok; veriler iki cihaz arasında şifreli gider.\n\n1. Bilgisayarda Rota’yı aç: Ayarlar → Cihazlar → eşitleme kodu oluştur.\n2. Çıkan kodu buraya yaz."))
        val code = act.input("XXXX-XXXX").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            textSize = 20f
            gravity = Gravity.CENTER
            letterSpacing = .12f
        }
        box.addView(code, lp(MATCH, WRAP, t = act.dp(18), b = act.dp(12)))
        if (msg != null) box.addView(act.label(msg, 14, Theme.warn), lp(MATCH, WRAP, b = act.dp(10)))
        lateinit var b: View
        b = act.button("Eşleştir") {
            if (busy) return@button
            busy = true
            b.alpha = .5f
            code.hideKeyboard()
            val c = code.text.toString()
            io {
                val ok = Sync.pair(c)
                ui {
                    busy = false
                    if (!ok) intro(t("Kod 8 harf ve rakamdan oluşur.")) else { found(null); sync() }
                }
            }
        }
        box.addView(b, lp(MATCH, act.dp(48)))
    }

    private fun found(pc: Pc?, msg: String? = null) {
        box.removeAllViews()
        val head = pc?.let { t("%s ile eşitlendi", it.name) } ?: msg ?: t("Bilgisayar aranıyor… (en çok yarım dakika)")
        box.addView(act.label(head, 16, bold = true), lp(MATCH, WRAP, l = act.dp(8), t = act.dp(8), b = act.dp(4)))
        if (pc != null && pc.newMarks > 0) box.addView(act.label(t("%s yeni yer imi geldi", pc.newMarks), 14, Theme.muted), lp(MATCH, WRAP, l = act.dp(8)))
        if (pc == null && msg != null) box.addView(text("Bilgisayar açık ve aynı Wi-Fi’de mi? Rota açık olmalı ve eşitleme açık kalmalı. Windows güvenlik duvarı sorarsa izin ver.").apply { setPadding(act.dp(8), 0, act.dp(8), act.dp(8)) })
        pc?.tabs?.let { tabs ->
            box.addView(act.label(t("Bilgisayardaki sekmeler"), 13.5, Theme.ink, true), lp(MATCH, WRAP, l = act.dp(8), t = act.dp(16), b = act.dp(4)))
            if (tabs.isEmpty()) box.addView(act.label(t("Açık sekme yok"), 14.5, Theme.muted), lp(MATCH, WRAP, l = act.dp(8)))
            tabs.forEach { x ->
                val r = act.listRow("globe", x.title, Urls.stripScheme(x.url).take(90))
                Icons.get(x.url, false) { b -> (r.getChildAt(0) as ImageView).site(b) }
                r.setOnClickListener { close(); act.newTab(x.url, true) }
                box.addView(r)
            }
        }
        if (pc == null && msg == null) box.addView(act.button("Bilgisayarın adresini yaz", false) { address() }, lp(MATCH, act.dp(48), t = act.dp(18)))
        else {
            box.addView(act.button("Yeniden eşitle") { sync() }, lp(MATCH, act.dp(48), t = act.dp(18)))
            if (pc == null) box.addView(act.button("Bilgisayarın adresini yaz", false) { address() }, lp(MATCH, act.dp(48), t = act.dp(10)))
            box.addView(act.button("Eşleşmeyi kaldır", false) { Sync.unpair(); intro() }, lp(MATCH, act.dp(48), t = act.dp(10)))
        }
    }

    private fun address() {
        val i = act.input("192.168.1.20", Prefs.syncHost)
        Sheet(act, t("Bilgisayarın adresi")) {
            note(t("Bilgisayardaki Rota’da Ayarlar → Cihazlar bölümünde yazar."))
            add(i)
            buttons("Bağlan", "Vazgeç") {
                Prefs.syncHost = i.text.toString().trim()
                if (busy) { stop = true; again = true } else sync()
            }
        }.show()
    }

    private fun sync() {
        if (busy) return
        busy = true
        found(null)
        val mine = if (act.isPrivate) emptyList() else act.tabs.filter { Urls.isWeb(it.url) }.map { PcTab(it.name, it.url) }
        io {
            var pc: Pc? = null
            var other = false
            fun attempt(a: String) = try { pc = Sync.with(a, mine) } catch (e: SecurityException) { other = true } catch (e: Exception) { android.util.Log.i("Rota", "sync: $e") }
            val known = Prefs.syncHost
            if (Regex("^[0-9a-zA-Z.-]+(:\\d+)?$").matches(known)) attempt(known)
            if (pc == null && !other) try { Sync.find(act) { stop }?.let { attempt(it) } } catch (e: Exception) { android.util.Log.i("Rota", "find: $e") }
            ui {
                busy = false
                if (again && open) { again = false; stop = false; return@ui sync() }
                if (open || pc != null) found(pc, if (pc == null) t(if (other) "Bilgisayardaki kod farklı: yeniden eşleştir" else "Bilgisayar bulunamadı") else null)
            }
        }
    }
}
