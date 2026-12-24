package com.rota.browser

import android.Manifest
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.format.Formatter
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import org.json.JSONTokener
import java.io.File

/** Downloads go through Android's own download service, so they continue when Rota is closed. */
class Downloads(private val act: BrowserActivity) {
    private val risky = setOf("apk", "apks", "xapk", "exe", "msi", "bat", "cmd", "scr", "vbs", "jar", "ps1")

    fun ask(tab: Tab, url: String, ua: String?, disposition: String?, mime: String?, size: Long) {
        if (!url.startsWith("blob:")) return ask(tab, url, ua, disposition, mime, size, null)
        tab.js("((window.__rotaNames||{})[${org.json.JSONObject.quote(url)}]||{}).n||''") { n -> ask(tab, url, ua, null, mime, size, (JSONTokener(n).nextValue() as? String)?.ifEmpty { null }) }
    }

    private fun ask(tab: Tab, url: String, ua: String?, disposition: String?, mime: String?, size: Long, given: String?) {
        // A window that was opened only to start this download closes again.
        if (tab.opening || (tab.web?.url == null && tab.parent != null)) ui { act.closeTab(tab, undo = false) }
        // "octet-stream" only means "some file": older Androids would turn every ending into .bin because of it.
        val data = url.startsWith("data:")
        val blob = url.startsWith("blob:")
        if (!data && !blob && !Urls.isWeb(url)) return act.toast(t("Bu dosya indirilemiyor"))
        val name = act.input("Dosya adı", safe(given ?: if (data || blob) guess(url, mime) else URLUtil.guessFileName(url, disposition, mime?.takeIf { !it.contains('*') && it != "application/octet-stream" })))
        lateinit var s: Sheet
        s = Sheet(act, t("Dosya indirilsin mi?")) {
            val from = Urls.shortHost(if (Urls.isWeb(url)) url else tab.url)
            note(listOfNotNull(from.ifEmpty { null }, if (size > 0) Formatter.formatShortFileSize(act, size) else null).joinToString(" · "))
            add(name)
            if (name.text.toString().substringAfterLast('.', "").lowercase() in risky)
                add(act.label(t("Bu dosya bir program. Yalnızca güvendiğin bir siteden geliyorsa indir."), 14, 0xfff59e0b.toInt()), t = 10)
            buttons("İndir", "Vazgeç") {
                val n = safe(name.text.toString())
                when {
                    data -> saveData(url, n)
                    blob -> saveBlob(tab, url, n)
                    else -> allowed { start(url, ua ?: Tab.userAgent(act, tab.desktop), n, mime?.takeIf { !it.contains('*') }, tab.url) }
                }
            }
        }
        s.show()
    }

    private fun safe(s: String) = Urls.fileName(s).ifEmpty { "indirilen" }

    private fun guess(url: String, mime: String?): String {
        val m = (if (url.startsWith("data:")) url.substring(5).substringBefore(',').substringBefore(';') else mime) ?: ""
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(m) ?: "bin"
        return "rota-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date()) + ".$ext"
    }

    /** Android 8 and 9 need the storage permission for the Download folder. */
    private fun allowed(f: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 29) return f()
        act.withPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE) { ok -> if (ok) f() else act.toast(t("İndirmek için depolama izni gerekiyor")) }
    }

    private fun start(url: String, ua: String, name: String, mime: String?, page: String) {
        try {
            val r = DownloadManager.Request(Uri.parse(url))
                .setTitle(name)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                .addRequestHeader("User-Agent", ua)
            CookieManager.getInstance().getCookie(url)?.let { r.addRequestHeader("Cookie", it) }
            if (Urls.isWeb(page)) r.addRequestHeader("Referer", page)
            val type = mime?.takeIf { it != "application/octet-stream" } ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            if (type != null) r.setMimeType(type)
            act.getSystemService(DownloadManager::class.java).enqueue(r)
            act.toast(t("İndiriliyor: %s", name), t("Göster")) { DownloadsScreen(act).show() }
        } catch (e: Exception) {
            android.util.Log.w("Rota", "download", e)
            act.toast(t("İndirme başlatılamadı"))
        }
    }

    private fun saveData(url: String, name: String) = io {
        val head = url.substring(5).substringBefore(',')
        val body = url.substring(url.indexOf(',') + 1)
        val bytes = if (head.endsWith(";base64")) Base64.decode(Uri.decode(body), Base64.DEFAULT) else Uri.decode(body).toByteArray()
        write(name, head.substringBefore(';').ifEmpty { "text/plain" }, bytes)
    }

    // A "blob:" address only exists inside the page: it is read there and handed over in pieces.
    private fun saveBlob(tab: Tab, url: String, name: String) {
        val key = "__rota" + System.nanoTime()
        tab.js("(()=>{const u=${org.json.JSONObject.quote(url)},o=window['$key']={},k=(window.__rotaNames||{})[u];(k?k.b:Promise.resolve()).then(b=>b||fetch(u).then(r=>r.blob())).then(b=>{const f=new FileReader();f.onload=()=>{o.t=b.type;o.d=f.result.split(',')[1]||''};f.onerror=()=>o.e=1;f.readAsDataURL(b)}).catch(()=>o.e=1)})()")
        val out = StringBuilder()
        var mime = ""
        var tries = 0
        fun next() {
            tab.js("(()=>{const o=window['$key'];if(!o||o.e)return '!';if(o.d===undefined)return '?';const s=o.d.slice(${out.length},${out.length}+1500000);return (o.t||'')+','+(s||'.')})()") { raw ->
                val r = JSONTokener(raw).nextValue() as? String ?: "!"
                when {
                    r == "!" -> act.toast(t("Bu dosya indirilemiyor"))
                    r == "?" -> if (++tries < 150) ui(300) { next() } else act.toast(t("Bu dosya indirilemiyor"))
                    r.endsWith(",.") -> {
                        tab.js("delete window['$key']")
                        io { write(name, mime.ifEmpty { "application/octet-stream" }, Base64.decode(out.toString(), Base64.DEFAULT)) }
                    }
                    else -> {
                        mime = r.substringBefore(',').substringBefore(';')
                        out.append(r, r.indexOf(',') + 1, r.length)
                        next()
                    }
                }
            }
        }
        next()
    }

    fun write(name: String, mime: String, bytes: ByteArray) {
        val ok = try {
            if (Build.VERSION.SDK_INT >= 29) {
                val v = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                }
                val u = act.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
                act.contentResolver.openOutputStream(u)!!.use { it.write(bytes) }
            } else {
                File(act.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), name).writeBytes(bytes)
            }
            true
        } catch (e: Exception) {
            android.util.Log.w("Rota", "save", e)
            false
        }
        ui {
            if (ok) act.toast(t("Kaydedildi: %s", name), if (Build.VERSION.SDK_INT >= 29) t("Aç") else null) { openFolder() } else act.toast(t("Dosya kaydedilemedi"))
        }
    }

    fun openFolder() {
        try {
            act.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            act.toast(t("Dosya yöneticisi bulunamadı"))
        }
    }
}

/** Google Gemini, like the desktop: your question or the page's text is typed into Gemini's own site. */
class Gemini(private val act: BrowserActivity) {
    private var waiting: Pair<Tab, String>? = null

    fun menu() {
        val page = current() ?: return
        Sheet(act, "Gemini") {
            fun ask(icon: String, name: String, prompt: String) = item(icon, t(name)) { withText(page) { text -> send("$prompt\n\n${page.name}\n${page.url}\n\n$text") } }
            val lang = if (Tr.turkish) "Türkçe" else Tr.locale.getDisplayLanguage(java.util.Locale.ENGLISH)
            ask("reader", "Sayfayı özetle", if (Tr.turkish) "Bu sayfayı kısa ve anlaşılır biçimde Türkçe özetle." else "Summarise this page briefly in $lang.")
            ask("sparkle", "Basitçe anlat", if (Tr.turkish) "Bu sayfayı 12 yaşındaki birine anlatır gibi basitçe açıkla." else "Explain this page simply, as if to a 12-year-old, in $lang.")
            ask("translate", "Çevir", if (Tr.turkish) "Bu metni Türkçeye çevir." else "Translate this text into $lang.")
            item("gemini", t("Gemini’yi aç")) { act.newTab(URL, true, page.id) }
        }.show()
    }

    private fun current() = act.current?.takeIf { it.web != null && !it.home }

    private fun withText(tab: Tab, f: (String) -> Unit) = tab.js("(()=>{const a=document.querySelector('article,main,[role=main]');const x=a&&a.innerText.length>400?a.innerText:document.body.innerText;return x.replace(/\\n{3,}/g,'\\n\\n').slice(0,12000)})()") { raw ->
        val text = JSONTokener(raw).nextValue() as? String ?: ""
        if (text.isBlank()) act.toast(t("Bu sayfada okunabilir bir yazı yok")) else f(text)
    }

    private fun send(message: String) {
        val go = {
            val tab = act.newTab(URL, true, act.current?.id)
            waiting = tab to message
        }
        if (Prefs.geminiOk) return go()
        act.confirm(t("Bu metin Google Gemini’ye gönderilsin mi?"), t("Sayfanın yazısı Google’a gider. Banka ya da özel yazışma gibi sayfalarda kullanma. Bu soru bir kez sorulur."), "Gönder") {
            Prefs.geminiOk = true
            go()
        }
    }

    fun pageReady(tab: Tab) {
        val (w, text) = waiting ?: return
        if (w == tab && Urls.host(tab.url) == "gemini.google.com") type(tab, text, 0)
    }

    private fun type(tab: Tab, text: String, n: Int) {
        if (waiting?.first != tab || tab.web == null) return
        val q = org.json.JSONObject.quote(text)
        tab.js("(()=>{const b=document.querySelector('rich-textarea [contenteditable=\"true\"],.ql-editor[contenteditable=\"true\"],[role=\"textbox\"][contenteditable=\"true\"]');if(!b)return 0;if(b.innerText.trim().length<5){b.focus();document.execCommand('selectAll');document.execCommand('insertText',false,$q);return 1}const s=document.querySelector('button.send-button:not([aria-disabled=\"true\"]),button[aria-label*=\"mesaj gönder\" i]:not([aria-disabled=\"true\"]),button[aria-label*=\"send message\" i]:not([aria-disabled=\"true\"])');if(!s)return 1;s.click();return 2})()") { r ->
            when {
                r == "2" -> waiting = null
                n < 45 -> ui(450) { type(tab, text, n + 1) }
                else -> {
                    waiting = null
                    act.copy(text)
                    act.toast(t("Metin kopyalandı: Gemini hazır olunca kutuya yapıştır"))
                }
            }
        }
    }

    companion object {
        const val URL = "https://gemini.google.com/app"
    }
}
