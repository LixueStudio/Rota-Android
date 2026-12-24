package com.rota.browser

import android.net.Uri
import android.os.Build
import android.webkit.WebView
import org.chromium.support_lib_boundary.JsReplyProxyBoundaryInterface
import org.chromium.support_lib_boundary.ProxyControllerBoundaryInterface
import org.chromium.support_lib_boundary.ScriptHandlerBoundaryInterface
import org.chromium.support_lib_boundary.WebMessageBoundaryInterface
import org.chromium.support_lib_boundary.WebViewProviderBoundaryInterface
import org.chromium.support_lib_boundary.WebViewProviderFactoryBoundaryInterface
import org.json.JSONArray
import org.json.JSONObject
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import java.security.SecureRandom

/** Answers go to the exact document that asked; when that page is gone they go nowhere. */
class Reply(private val to: JsReplyProxyBoundaryInterface) {
    fun send(o: JSONObject) = try { to.postMessage(o.toString()) } catch (e: Exception) { android.util.Log.i("Rota", "reply: $e") }
}

/**
 * Two things WebView can do but Android's own classes don't offer: scripts that run before the page's
 * own scripts, and messages from a page that carry the sender's real origin. (addJavascriptInterface
 * is not used anywhere: every frame of a page could call it.)
 */
object Bridge {
    private const val NAME = "__rotaKopru"
    private val ALL = arrayOf("*")

    private inline fun <reified T> cast(h: InvocationHandler): T = Proxy.newProxyInstance(Bridge::class.java.classLoader, arrayOf(T::class.java), h) as T

    private val factory: WebViewProviderFactoryBoundaryInterface? by lazy {
        try {
            val loader = if (Build.VERSION.SDK_INT >= 28) WebView.getWebViewClassLoader()
            else WebView::class.java.getDeclaredMethod("getFactory").apply { isAccessible = true }.invoke(null)!!.javaClass.classLoader
            cast(Class.forName("org.chromium.support_lib_glue.SupportLibReflectionUtil", false, loader).getDeclaredMethod("createWebViewProviderFactory").invoke(null) as InvocationHandler)
        } catch (e: Throwable) {
            android.util.Log.w("Rota", "no support glue in this WebView", e)
            null
        }
    }

    private val features: Set<String> by lazy { try { factory?.getSupportedFeatures()?.toSet() } catch (e: Throwable) { null } ?: emptySet() }
    // Some names carry a revision ("DOCUMENT_START_SCRIPT:1").
    private fun has(f: String) = features.any { it == f || it.startsWith("$f:") }

    /** Without it (a WebView older than 2021) passwords can't be filled in, only copied. */
    val messages get() = has("WEB_MESSAGE_LISTENER")
    val early get() = has("DOCUMENT_START_SCRIPT")

    /** Sends all pages through a proxy server ("" = none). False when this WebView can't. */
    fun proxy(rule: String, only: Array<String>? = null, then: () -> Unit = {}): Boolean {
        if (!has("PROXY_OVERRIDE")) return false
        return try {
            val c = cast<ProxyControllerBoundaryInterface>(factory!!.getProxyController())
            val way = arrayOf(arrayOf("*", rule))
            if (rule.isEmpty()) c.clearProxyOverride(then, { it.run() })
            else if (only != null) c.setProxyOverride(way, only, then, { it.run() }, true)
            else c.setProxyOverride(way, emptyArray(), then, { it.run() })
            true
        } catch (e: Throwable) {
            android.util.Log.w("Rota", "proxy", e)
            false
        }
    }
    /** Can send just some addresses another way. */
    val canSplit get() = has("PROXY_OVERRIDE") && has("PROXY_OVERRIDE_REVERSE_BYPASS")
    val canProxy get() = has("PROXY_OVERRIDE")

    class Link(private val web: WebView, private val p: WebViewProviderBoundaryInterface) {
        private var script: ScriptHandlerBoundaryInterface? = null
        private var text = ""

        /** Swaps the script that runs at the start of every document. */
        fun start(code: String) {
            if (code == text || !early) return
            text = code
            script?.remove()
            script = cast(p.addDocumentStartJavaScript(code, ALL))
        }
    }

    fun link(web: WebView, on: (String, Uri, Boolean, Reply) -> Unit): Link? {
        val f = factory ?: return null
        return try {
            val p = cast<WebViewProviderBoundaryInterface>(f.createWebView(web))
            if (messages) p.addWebMessageListener(NAME, ALL) { _, m, a ->
                when (m.name) {
                    "getSupportedFeatures" -> arrayOf("WEB_MESSAGE_LISTENER")
                    "onPostMessage" -> {
                        val text = cast<WebMessageBoundaryInterface>(a[1] as InvocationHandler).getData()
                        if (text != null && text.length < 20000) on(text, a[2] as Uri, a[3] as Boolean, Reply(cast(a[4] as InvocationHandler)))
                        null
                    }
                    else -> null
                }
            }
            Link(web, p)
        } catch (e: Throwable) {
            android.util.Log.w("Rota", "bridge", e)
            null
        }
    }

    // ---------------------------------------------------------------- what runs in every page
    private val code by lazy { App.it.assets.open("page.js").bufferedReader().use { it.readText() } }
    private val salt = SecureRandom().nextInt()

    fun script(tab: Tab): String {
        val o = JSONObject()
            .put("gpc", Prefs.gpc).put("finger", Prefs.fingerprint).put("salt", salt).put("lan", Prefs.lanGuard)
            .put("youtube", Prefs.shields).put("off", JSONArray(Prefs.sites("shieldsOffSites").toList()))
            .put("video", Prefs.videoResume && !tab.act.isPrivate).put("login", true).put("desktop", tab.desktop)
            .put("resume", t("Kaldığın yerden devam et"))
        return "$code($o)"
    }
}
