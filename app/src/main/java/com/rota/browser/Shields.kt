package com.rota.browser

import android.content.Context
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Loads the filter lists, keeps them fresh (once a week) and answers "should this request go out?". */
object Shields {
    private class Source(val file: String, val url: String, val cookies: Boolean = false)

    private val SOURCES = listOf(
        Source("easylist.txt", "https://easylist.to/easylist/easylist.txt"),
        Source("easyprivacy.txt", "https://easylist.to/easylist/easyprivacy.txt"),
        Source("turkce.txt", "https://filters.adtidy.org/extension/ublock/filters/13.txt"),
        Source("cerez.txt", "https://secure.fanboy.co.nz/fanboy-cookiemonster_ubo.txt", cookies = true),
    )
    private const val WEEK = 7L * 24 * 3600 * 1000

    @Volatile var filters: Filters? = null
        private set
    @Volatile var updatedAt = 0L
        private set
    @Volatile var updating = false
        private set
    private var ready = CountDownLatch(1)
    private lateinit var dir: File
    var onUpdated: (() -> Unit)? = null

    fun init(ctx: Context) {
        dir = File(ctx.filesDir, "filters").apply { mkdirs() }
        io {
            load()
            ready.countDown()
            if (!App.isPrivateProcess && System.currentTimeMillis() - updatedAt > WEEK) update()
        }
        try {
            ServiceWorkerController.getInstance().setServiceWorkerClient(object : ServiceWorkerClient() {
                override fun shouldInterceptRequest(r: WebResourceRequest): WebResourceResponse? {
                    val h = r.requestHeaders
                    val page = h["Origin"] ?: h["Referer"] ?: return null
                    return if (blocks(r, page)) empty(r) else null
                }
            })
        } catch (e: Exception) {
            android.util.Log.w("Rota", "service workers", e) // WebView is being updated right now
        }
    }

    private fun load() {
        val f = Filters()
        App.it.assets.open("base.txt").bufferedReader().useLines { f.addList(it) }
        var oldest = Long.MAX_VALUE
        for (s in SOURCES) {
            if (s.cookies && !Prefs.hideCookieBanners) continue
            val file = File(dir, s.file)
            if (!file.exists()) {
                oldest = 0
                continue
            }
            oldest = minOf(oldest, file.lastModified())
            file.bufferedReader().useLines { f.addList(it) }
        }
        updatedAt = if (oldest == Long.MAX_VALUE) 0 else oldest
        filters = f
    }

    /** Downloads the lists. One that fails keeps its old copy. */
    fun update(): Boolean {
        if (updating) return false
        updating = true
        var ok = 0
        try {
            for (s in SOURCES) {
                if (s.cookies && !Prefs.hideCookieBanners) continue
                try {
                    val c = Route.open(s.url)
                    c.connectTimeout = 15000
                    c.readTimeout = 30000
                    val tmp = File(dir, s.file + ".tmp")
                    c.inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                    c.disconnect()
                    // A captive-portal page or a cut-off download must not replace a good list.
                    val head = tmp.bufferedReader().use { r -> CharArray(400).let { b -> val n = r.read(b); if (n < 0) "" else String(b, 0, n) } }
                    if (tmp.length() < 2000 || head.trimStart().startsWith("<")) {
                        tmp.delete()
                        continue
                    }
                    val to = File(dir, s.file)
                    to.delete()
                    if (tmp.renameTo(to)) ok++
                } catch (e: Exception) {
                    android.util.Log.w("Rota", "filter list ${s.file}", e)
                }
            }
            if (ok > 0) load()
        } finally {
            updating = false
        }
        ui { onUpdated?.invoke() }
        return ok > 0
    }

    fun reload() = io {
        load()
        if (updatedAt == 0L) update()
    }

    private fun engine(): Filters? {
        // The first page after a cold start waits a moment for the lists instead of loading its ads.
        if (filters == null) ready.await(3, TimeUnit.SECONDS)
        return filters
    }

    private val MINERS = listOf(
        "coinhive.com", "coin-hive.com", "authedmine.com", "cnhv.co", "jsecoin.com", "cryptoloot.pro", "crypto-loot.com",
        "webminepool.com", "minero.cc", "coinimp.com", "coinimp.net", "monerominer.rocks", "ppoi.org", "webmine.pro",
        "cryptonoter.com", "deepminer.net", "mineralt.io", "webmine.cz", "hashing.win", "gridcash.net",
    )

    private fun type(r: WebResourceRequest): Int {
        val h = r.requestHeaders
        when (h["Sec-Fetch-Dest"]) {
            "script", "worker", "serviceworker" -> return Filters.SCRIPT
            "image" -> return Filters.IMAGE
            "style" -> return Filters.STYLE
            "iframe", "frame", "embed", "object" -> return Filters.FRAME
            "video", "audio", "track" -> return Filters.MEDIA
            "font" -> return Filters.FONT
            "empty" -> return Filters.XHR or Filters.OTHER
        }
        val accept = h["Accept"] ?: ""
        if (accept.startsWith("text/css")) return Filters.STYLE
        if (accept.startsWith("image/")) return Filters.IMAGE
        if (accept.contains("text/html")) return Filters.FRAME
        return when ((r.url.lastPathSegment ?: "").substringAfterLast('.', "").lowercase()) {
            "js", "mjs" -> Filters.SCRIPT
            "css" -> Filters.STYLE
            "png", "jpg", "jpeg", "gif", "webp", "avif", "svg", "ico" -> Filters.IMAGE
            "woff", "woff2", "ttf", "otf" -> Filters.FONT
            "mp4", "webm", "m3u8", "mp3", "m4a", "ts" -> Filters.MEDIA
            else -> Filters.SCRIPT or Filters.XHR or Filters.OTHER
        }
    }

    fun active(pageUrl: String?): Boolean = Prefs.shields && Urls.isWeb(pageUrl) && !Prefs.shieldsOff(Urls.host(pageUrl))

    /** Called on WebView's network threads for everything but the page itself. */
    fun blocks(r: WebResourceRequest, pageUrl: String): Boolean {
        val url = r.url.toString()
        if (!Urls.isWeb(url)) return false
        val host = Urls.host(url)
        val page = Urls.host(pageUrl)
        if (Prefs.lanGuard && page.isNotEmpty() && Urls.isPrivateHost(host) && !Urls.isPrivateHost(page)) return true
        if (!active(pageUrl)) return false
        if (MINERS.any { host == it || host.endsWith(".$it") }) return true
        val f = engine() ?: return false
        return f.blocked(url, host, page, type(r))
    }

    /** A new window that goes to an ad address. */
    fun blocksPopup(url: String, opener: String): Boolean {
        if (!active(opener) || !Urls.isWeb(url)) return false
        val f = filters ?: return false
        val h = Urls.host(url)
        return Urls.site(h) != Urls.site(Urls.host(opener)) && f.blocked(url, h, Urls.host(opener), Filters.POPUP or Filters.FRAME)
    }

    fun empty(r: WebResourceRequest): WebResourceResponse {
        val accept = r.requestHeaders["Accept"] ?: ""
        val mime = if (accept.startsWith("image/")) "image/gif" else if (accept.contains("text/html")) "text/html" else "text/plain"
        val body = if (mime == "image/gif") GIF else ByteArray(0)
        return WebResourceResponse(mime, "utf-8", if (mime == "text/plain") 403 else 200, if (mime == "text/plain") "Blocked" else "OK", mapOf("Access-Control-Allow-Origin" to "*"), ByteArrayInputStream(body))
    }

    // 1x1 transparent picture, so blocked images leave no "broken picture" mark
    private val GIF = byteArrayOf(71, 73, 70, 56, 57, 97, 1, 0, 1, 0, -128, 0, 0, 0, 0, 0, -1, -1, -1, 33, -7, 4, 1, 0, 0, 0, 0, 44, 0, 0, 0, 0, 1, 0, 1, 0, 0, 2, 2, 68, 1, 0, 59)
}
