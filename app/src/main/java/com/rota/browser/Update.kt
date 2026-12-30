package com.rota.browser

import java.net.HttpURLConnection

/**
 * Rota comes from outside the Play Store, so nobody else tells people about a new version. Once a day Rota asks GitHub
 * for the name of the newest release: only the address it is sent on to is read, nothing is downloaded or installed.
 */
object Update {
    const val HOME = "https://lixuestudio.netlify.app/"
    const val SITE = "https://lixuestudio.netlify.app/projeler/rota/"
    const val PRIVACY = SITE + "gizlilik.html"
    const val HELP = "https://lixuestudio.netlify.app/destek.html"
    const val RELEASES = "https://github.com/LixueStudio/Rota-Android/releases"
    private const val DAY = 24 * 3600 * 1000L

    /** The newer version, or empty. */
    val waiting get() = Prefs.updateNew.takeIf { Versions.newer(it, BuildConfig.VERSION_NAME) } ?: ""

    fun daily(act: BrowserActivity) {
        val gone = System.currentTimeMillis() - (Prefs.updateAt.toLongOrNull() ?: 0)
        if (!Prefs.updateCheck || gone in 0 until DAY) return offer(act)
        look { if (!act.isDestroyed) offer(act) }
    }

    /** [then] gets false when GitHub couldn't be asked. */
    fun look(then: (Boolean) -> Unit) = io {
        val ok = try {
            val c = Route.open("$RELEASES/latest")
            try {
                c.instanceFollowRedirects = false
                c.requestMethod = "HEAD"
                c.connectTimeout = 8000
                c.readTimeout = 8000
                val code = c.responseCode
                val v = if (code in 301..308) Versions.fromAddress(c.getHeaderField("Location") ?: "", RELEASES) else ""
                if (v.isNotEmpty()) Prefs.updateNew = v
                if (v.isNotEmpty() || code == HttpURLConnection.HTTP_NOT_FOUND) Prefs.updateAt = System.currentTimeMillis().toString()
                v.isNotEmpty()
            } finally {
                c.disconnect()
            }
        } catch (e: java.io.IOException) {
            false
        }
        ui { then(ok) }
    }

    /** Asks once per version; after that a chip on the home page stays. */
    private fun offer(act: BrowserActivity) {
        val v = waiting
        if (v.isEmpty()) return
        act.homeChips()
        if (Prefs.updateSeen == v || !act.quiet()) return
        Prefs.updateSeen = v
        show(act)
    }

    fun show(act: BrowserActivity) = Sheet(act, t("Yeni sürüm var: %s", waiting)) {
        note(t("Güvenlik düzeltmeleri de yeni sürümle gelir. İndirdiğin dosyayı açınca eskisinin üstüne kurulur; sekmelerin, şifrelerin ve kartların yerinde kalır."))
        buttons("İndir", "Sonra") { act.closeLayers(); act.newTab("$SITE#indir", true) }
    }.show()

    /** The button on the About page. */
    fun ask(act: BrowserActivity) {
        act.toast(t("Bakılıyor…"))
        look { ok ->
            if (act.isDestroyed) return@look
            if (waiting.isNotEmpty()) show(act) else act.toast(t(if (ok) "Rota güncel" else "Bakılamadı, sonra yeniden dene"))
        }
    }
}
