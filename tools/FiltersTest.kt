import com.rota.browser.*
fun main(args: Array<String>) {
    var bad = 0
    fun ok(name: String, v: Boolean) { if (!v) { bad++; println("FAIL $name") } }
    val f = Filters()
    f.addList(sequenceOf(
        "! c", "||ads.example.com^", "||track.io^\$third-party", "/banner/*/img^", "|https://start.com/x", "swf|",
        "||cdn.net/ad.js\$script,domain=news.com|~sport.news.com", "@@||ads.example.com/ok^", "-ad-300x250.", "||pop.com^\$popup",
        "||csp.com^\$csp=script-src", "##.ad-box", "##.ad-box > a", "news.com##.promo", "news.com#@#.ad-box", "##a[href^=\"https://ad.\"]",
        "@@||quiet.com^\$generichide", "||imp.com^\$important", "@@||imp.com^", "@@||white.com^\$document", "/ad[0-9]+/\$domain=rx.com", "x.com##div:has-text(a)", "&ad_slot="))
    fun b(u: String, p: String, t: Int = Filters.SCRIPT) = f.blocked(u, Urls.host(u), p, t)
    ok("host", b("https://ads.example.com/a.js", "site.com")); ok("sub", b("https://x.ads.example.com/", "site.com"))
    ok("notsub", !b("https://badads.example.com/", "site.com")); ok("exc", !b("https://ads.example.com/ok/1", "site.com"))
    ok("3p", b("https://a.track.io/p", "site.com")); ok("1p", !b("https://a.track.io/p", "www.track.io"))
    ok("wild", b("https://q.com/banner/12/img?x", "q.com")); ok("wild2", b("https://q.com/banner/12/img", "q.com")); ok("wild3", !b("https://q.com/banner/12/imgs", "q.com"))
    ok("start", b("https://start.com/xyz", "a.com")); ok("start2", !b("https://a.com/?u=https://start.com/x", "a.com"))
    ok("end", b("https://a.com/q.swf", "a.com")); ok("end2", !b("https://a.com/q.swf?1", "a.com"))
    ok("dom", b("https://cdn.net/ad.js", "www.news.com")); ok("dom2", !b("https://cdn.net/ad.js", "sport.news.com")); ok("dom3", !b("https://cdn.net/ad.js", "o.com")); ok("type", !b("https://cdn.net/ad.js", "news.com", Filters.IMAGE))
    ok("mid", b("https://a.com/big-ad-300x250.png", "a.com", Filters.IMAGE)); ok("popup", b("https://pop.com/", "a.com", Filters.POPUP)); ok("popup2", !b("https://pop.com/a.js", "a.com"))
    ok("csp", !b("https://csp.com/a.js", "a.com")); ok("imp", b("https://imp.com/a", "a.com")); ok("rx", b("https://z.com/ad12", "rx.com")); ok("rx2", !b("https://z.com/ad12", "r.com"))
    ok("slot", b("https://z.com/a?x=1&ad_slot=3", "r.com")); ok("page", f.pageAllowed("https://white.com/", "white.com")); ok("page2", !f.pageAllowed("https://black.com/", "black.com"))
    ok("gen", f.genericSelectors("a.com", listOf(".ad-box", "#x")) == listOf(".ad-box", ".ad-box > a")); ok("unhide", f.genericSelectors("m.news.com", listOf(".ad-box")) == listOf(".ad-box > a"))
    ok("site", f.siteSelectors("m.news.com").contains(".promo") && !f.siteSelectors("a.com").contains(".promo")); ok("quiet", f.siteSelectors("quiet.com").isEmpty())
    // addresses
    ok("in1", Urls.fromInput("youtube.com") == "https://youtube.com"); ok("in2", Urls.looksLikeUrl("192.168.1.1/a") && Urls.fromInput("192.168.1.1") == "http://192.168.1.1")
    ok("in3", !Urls.looksLikeUrl("hava durumu") && !Urls.looksLikeUrl("kedi")); ok("in4", Urls.looksLikeUrl("türkiye.gov.tr"))
    ok("file1", Urls.fileName("tatil_\u202egnp.apk") == "tatil_gnp.apk"); ok("file2", Urls.fileName("a.apk\u200b") == "a.apk"); ok("file3", Urls.fileName("../../x/k\u0000.exe") == "_.._x_k_.exe")
    ok("file4", Urls.fileName("foto.jpg" + " ".repeat(200) + "\u3000\u00a0.apk") == "foto.jpg .apk"); ok("file5", Urls.fileName("Şubat ödevi (2).pdf") == "Şubat ödevi (2).pdf"); ok("file6", Urls.fileName(" ..\u2066 ") == "")
    ok("clean", Urls.clean("https://a.com/x?utm_source=1&q=2#h") == "https://a.com/x?q=2#h"); ok("clean2", Urls.clean("https://a.com/?fbclid=1") == "https://a.com/"); ok("clean3", Urls.clean("https://a.com/?q=1") == null); ok("clean4", Urls.clean("https://youtu.be/abc?si=x&t=5") == "https://youtu.be/abc?t=5")
    ok("site1", Urls.site("a.b.hurriyet.com.tr") == "hurriyet.com.tr" && Urls.site("m.youtube.com") == "youtube.com"); ok("lan", Urls.isPrivateHost("192.168.1.5") && !Urls.isPrivateHost("172.40.1.1") && !Urls.isPrivateHost("fdic.gov"))
    ok("userinfo", Urls.host("https://google.com@evil.com/x") == "evil.com")
    ok("link", Urls.findLink("bak https://a.com/x. guzel") == "https://a.com/x")
    println("unit: ${if (bad == 0) "all ok" else "$bad failed"}")
    val rel = "https://github.com/LixueStudio/Rota-Android/releases"
    ok("ver1", Versions.newer("1.4.0", "1.3.9") && Versions.newer("1.10.0", "1.9.0") && Versions.newer("2.0", "1.9.9") && Versions.newer("1.3.0.1", "1.3.0"))
    ok("ver2", !Versions.newer("1.3.0", "1.3.0") && !Versions.newer("1.3", "1.3.0") && !Versions.newer("1.2.9", "1.3.0") && !Versions.newer("", "1.3.0") && !Versions.newer("9<b>", "1.3.0") && !Versions.newer("99999.1", "1.3.0"))
    ok("ver3", Versions.fromAddress("$rel/tag/v1.4.0", rel) == "1.4.0" && Versions.fromAddress("$rel/tag/1.4.0", rel) == "1.4.0")
    ok("ver4", listOf("$rel/tag/v1.4.0?x", "https://evil.com/releases/tag/v9.9.9", "$rel/tag/beta", "$rel/tag/v1.4.0/../x", "https://github.com/login", "").all { Versions.fromAddress(it, rel) == "" })
    // real lists: speed and a few well known addresses
    if (args.isNotEmpty()) {
        val g = Filters()
        val t0 = System.nanoTime()
        for (a in args) java.io.File(a).bufferedReader().useLines { g.addList(it) }
        println("${g.count} rules in ${(System.nanoTime() - t0) / 1000000} ms")
        val t = listOf("https://securepubads.g.doubleclick.net/tag/js/gpt.js", "https://www.google-analytics.com/analytics.js", "https://static.criteo.net/js/ld/publishertag.js", "https://www.hurriyet.com.tr/js/app.js", "https://cdn.jsdelivr.net/npm/vue", "https://i.ytimg.com/vi/x/hq.jpg", "https://upload.wikimedia.org/a.png")
        for (u in t) println("${g.blocked(u, Urls.host(u), "www.hurriyet.com.tr", Filters.SCRIPT)} $u")
        val t1 = System.nanoTime()
        repeat(3000) { i -> val u = t[i % t.size]; g.blocked(u, Urls.host(u), "www.hurriyet.com.tr", Filters.SCRIPT) }
        println("${(System.nanoTime() - t1) / 3000 / 1000} us per request")
        val rt = Runtime.getRuntime(); System.gc(); println("heap ${(rt.totalMemory() - rt.freeMemory()) / 1048576} MB")
    }
    if (bad > 0) kotlin.system.exitProcess(1)
}
