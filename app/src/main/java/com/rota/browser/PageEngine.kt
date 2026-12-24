package com.rota.browser

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.webkit.CookieManager

/** The phone's own page engine (Android System WebView). It can be missing: switched off, or just being updated. */
object PageEngine {
    val there: Boolean get() = try {
        CookieManager.getInstance()
        true
    } catch (e: Throwable) { // a RuntimeException on some phones, a LinkageError on others
        android.util.Log.w("Rota", "no WebView", e)
        false
    }

    private val info get() = android.webkit.WebView.getCurrentWebViewPackage()
    val name get() = info?.packageName ?: "com.google.android.webview"
    val version get() = info?.versionName ?: "?"

    /** Without its yearly dozen of updates known holes stay open. The date alone won't do: one from the factory has none. */
    val old: Boolean get() {
        val i = info ?: return true
        val major = i.versionName?.substringBefore('.')?.toIntOrNull() ?: 0
        return major < 140 || i.lastUpdateTime > 1300000000000L && System.currentTimeMillis() - i.lastUpdateTime > 180L * 86400000
    }

    fun update(act: Activity) = try {
        act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$name")))
    } catch (e: Exception) {
        android.widget.Toast.makeText(act, t("Play Store açılamadı"), android.widget.Toast.LENGTH_LONG).show()
    }

    /** Said once for each version. */
    fun warn(act: BrowserActivity) {
        if (!old || Prefs.engineTold == version || !act.quiet()) return
        Prefs.engineTold = version
        act.confirm(t("Telefonunun sayfa motoru eski"), t("Rota sayfaları “Android System WebView” ile gösterir; seninki %s. Bazı siteler ve özellikler çalışmayabilir, bilinen güvenlik açıkları da kapanmamış olabilir. Play Store’da güncellemesi varsa kur.", version), "Güncelle") { update(act) }
    }
}

/** Shown instead of a crash. */
class NoEngineActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Theme.load(this, false)
        setContentView(column(this) {
            gravity = Gravity.CENTER
            setBackgroundColor(Theme.bg)
            setPadding(dp(28), dp(40), dp(28), dp(40))
            addView(plate("warn", 17, 22), lp(dp(76), dp(76), b = dp(22)))
            addView(label(t("Telefonun sayfa motoru hazır değil"), 24, Theme.text, true).apply { gravity = Gravity.CENTER })
            addView(label(t("Rota sayfaları “Android System WebView” ile gösterir. Şu anda güncelleniyor olabilir: bir dakika sonra yeniden dene. Olmazsa Play Store’dan güncelle ya da telefonun ayarlarından etkinleştir."), 16, Theme.muted).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.2f) }, lp(MATCH, WRAP, t = dp(12), b = dp(24)))
            addView(button("Yeniden dene") { again() }, lp(MATCH, dp(50)))
            addView(button("WebView’i güncelle", false) {
                PageEngine.update(this@NoEngineActivity)
            }, lp(MATCH, dp(50), t = dp(10)))
        })
    }

    /** A process that once failed to load the engine keeps failing: Rota starts afresh. */
    private fun again() {
        startActivity(Intent(this, BrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        finish()
        Runtime.getRuntime().exit(0)
    }
}
