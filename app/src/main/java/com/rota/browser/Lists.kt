package com.rota.browser

import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import org.json.JSONObject

/** Pages kept for later; the text is saved with them, so they open without internet. */
class LaterScreen(act: BrowserActivity) : ListScreen(act, "Okuma listesi", "book", "Menü → Araçlar → Sonra oku ile sayfaları buraya ekle. Yazısı telefona kaydedilir, internetsiz de okunur.") {
    override fun query(q: String): List<Any> {
        val out = ArrayList<Any>()
        var done = false
        for (l in Db.it.later(q)) {
            if (l.read && !done) { out.add(t("Okunanlar")); done = true }
            out.add(l)
        }
        return out
    }

    override fun line(r: Any): View? {
        val l = r as? Later ?: return null
        val more = act.iconButton("more", "Seçenekler", Theme.muted, 13) { menu(l) }
        val v = act.listRow("book", l.title, Urls.shortHost(l.url) + " · " + ago(l.time) + if (l.offline) " · " + t("internetsiz okunur") else "", trailing = more)
        more.layoutParams = lp(act.dp(44), act.dp(44))
        Icons.get(l.url, false) { b -> (v.getChildAt(0) as ImageView).site(b) }
        if (l.read) v.alpha = .6f
        v.setOnClickListener { read(l) }
        v.onHold { menu(l) }
        return v
    }

    private fun read(l: Later) = io {
        val a = if (l.offline) Db.it.article(l.id) else null
        if (!act.isPrivate) Db.it.setRead(l.id, true)
        ui { if (a != null) ReaderLayer(act, l.url, JSONObject(a)).show() else { close(); act.newTab(l.url, true) } }
    }

    private fun menu(l: Later) = Sheet(act, l.title) {
        item("globe", t("Sayfayı aç")) { this@LaterScreen.close(); act.newTab(l.url, true) }
        item("check", t(if (l.read) "Okunmadı yap" else "Okundu yap")) { io { Db.it.setRead(l.id, !l.read); ui { reload() } } }
        item("share", t("Paylaş")) { act.share(l.url, l.title) }
        item("trash", t("Listeden sil"), color = Theme.danger) { io { Db.it.removeLater(l.id); ui { reload() } } }
    }.show()

    override fun options(e: Entry) = Unit

    companion object {
        fun add(act: BrowserActivity) {
            val tab = act.current?.takeIf { it.web != null && !it.home } ?: return
            Reader.parse(tab) { a ->
                io {
                    Db.it.addLater(tab.url, tab.name, a?.toString())
                    ui { act.toast(t(if (a != null) "Okuma listesine eklendi, internetsiz de okunur" else "Okuma listesine eklendi"), t("Göster")) { LaterScreen(act).show() } }
                }
            }
        }
    }
}

class NotesScreen(act: BrowserActivity) : ListScreen(act, "Notlar", "note", "Artıya dokunup not yaz. Sayfada seçtiğin yazıyı da “Not al” ile buraya koyabilirsin.") {
    init {
        action("plus", "Yeni not") { edit(null) }
    }

    override fun query(q: String): List<Any> = Db.it.notes(q)

    override fun line(r: Any): View? {
        val n = r as? Note ?: return null
        val text = n.text.trim()
        val v = act.listRow("note", text.lineSequence().first().take(140), listOfNotNull(text.lineSequence().drop(1).joinToString(" ").trim().take(120).ifEmpty { null }, (n.source?.let { Urls.shortHost(it) + " · " } ?: "") + ago(n.time)).joinToString("\n"))
        v.setOnClickListener { edit(n) }
        return v
    }

    override fun options(e: Entry) = Unit

    private fun edit(n: Note?) {
        val box = act.input("Notun", n?.text ?: "").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            isSingleLine = false
            minLines = 6
            maxLines = 14
            gravity = Gravity.TOP
        }
        var id = n?.id
        var deleted = false
        // Closing the sheet in any way keeps what was written.
        val keep = {
            val s = box.text.toString()
            if (!deleted && s.isNotBlank() && s != n?.text) io { id = Db.it.saveNote(id, s); ui { reload() } }
        }
        Sheet(act, t(if (n == null) "Yeni not" else "Not"), onDismiss = keep) {
            add(box, t = 4, b = 8)
            if (n != null) {
                item("share", t("Paylaş")) { keep(); act.share(box.text.toString(), "") }
                if (n.source != null) item("globe", t("Alındığı sayfayı aç")) { keep(); this@NotesScreen.close(); act.newTab(n.source, true) }
                item("trash", t("Notu sil"), color = Theme.danger) {
                    deleted = true
                    io { Db.it.deleteNote(n.id); ui { reload(); act.toast(t("Not silindi"), t("Geri al")) { io { Db.it.saveNote(null, n.text, n.source); ui { reload() } } } } }
                }
            }
            buttons("Kaydet") { keep() }
        }.show()
        if (n == null) box.showKeyboard()
    }
}

/** Sets of tabs saved under a name, and the tabs closed last. */
class SessionsScreen(act: BrowserActivity) : ListScreen(act, "Kayıtlı oturumlar", "layers", "Açık sekmelerini bir adla sakla, sonra hepsini tek dokunuşla geri aç.") {
    init {
        action("plus", "Açık sekmeleri kaydet") { save(act) { reload() } }
    }

    override fun query(q: String): List<Any> = Db.it.sessions().filter { q.isEmpty() || it.name.contains(q, true) }

    override fun line(r: Any): View? {
        val s = r as? SavedTabs ?: return null
        val v = act.listRow("layers", s.name, t("%s sekme", s.tabs.size) + " · " + ago(s.time) + "\n" + s.tabs.take(3).joinToString(" · ") { Urls.shortHost(it.second) })
        v.setOnClickListener {
            Sheet(act, s.name) {
                item("plus", t("Hepsini aç"), t("Açık sekmelerin kalır")) { this@SessionsScreen.close(); act.openAll(s.tabs) }
                s.tabs.take(40).forEach { (name, url) -> item("globe", name.ifEmpty { url }.take(80)) { this@SessionsScreen.close(); act.newTab(url, true) } }
                item("trash", t("Oturumu sil"), color = Theme.danger) { io { Db.it.deleteSession(s.id); ui { reload() } } }
            }.show()
        }
        return v
    }

    override fun options(e: Entry) = Unit

    companion object {
        fun save(act: BrowserActivity, done: () -> Unit = {}) {
            val tabs = act.tabs.filter { Urls.isWeb(it.url) }.map { it.name to it.url }
            if (tabs.isEmpty()) return act.toast(t("Kaydedilecek açık sayfa yok"))
            val name = act.input("Ad", t("%s sekme", tabs.size) + " · " + java.text.SimpleDateFormat("d MMMM", Tr.locale).format(java.util.Date()))
            Sheet(act, t("Sekmeleri kaydet")) {
                add(name, t = 4)
                buttons("Kaydet", "Vazgeç") { io { Db.it.saveSession(name.text.toString().ifBlank { "Rota" }, tabs); ui { act.toast(t("Oturum kaydedildi")); done() } } }
            }.show()
        }
    }
}
