// Checks the parts of the app that need no phone, on the classes of the last debug build (tools/unit.sh).
import com.rota.browser.*
import java.io.File
import java.net.InetAddress

private var bad = 0
private var n = 0
private fun <T> eq(name: String, got: T, want: T) { n++; if (got != want) { bad++; println("FAIL $name: $got  (expected $want)") } }

fun main(a: Array<String>) {
    // ---- which site a login belongs to
    for ((u, o) in listOf(
        "https://www.Site.com/giris?x=1" to "https://site.com", "https://site.com:443/" to "https://site.com", "https://site.com:8443/a" to "https://site.com:8443",
        "https://accounts.google.com/" to "https://accounts.google.com", "http://site.com/" to null, "https://site.com.kotu.net/" to "https://site.com.kotu.net",
        "https://site.com@kotu.net/" to null, "https://kotu.net\\@site.com/" to null, "https://kotu.net#@site.com" to "https://kotu.net", "https://kotu.net?https://site.com" to "https://kotu.net",
        "javascript:alert(1)" to null, "data:text/html,x" to null, "null" to null, "" to null, "about:blank" to null, "http://localhost:8791/x" to "http://localhost:8791",
        "http://localhost.kotu.net/" to null, "http://127.0.0.1.kotu.net/" to null, "file:///sdcard/x.html" to null, "intent://site.com/#Intent;end" to null,
    )) eq("origin $u", Secrets.origin(u), o)
    var l = Secrets.merge(emptyList(), "https://a.com", "u", "1", 5, "x")
    l = Secrets.merge(l, "https://a.com", "u", "2", 9, "y")
    eq("merge updates", l.map { it.id + it.pass + it.created + it.used }, listOf("x259"))
    eq("merge adds", Secrets.merge(l, "https://a.com", "v", "2", 9, "y").size, 2)
    repeat(300) { val p = Secrets.make(14); eq("make", listOf(p.length == 14, p.any { it.isDigit() }, p.any { it.isUpperCase() }, p.any { it.isLowerCase() }, p.any { !it.isLetterOrDigit() }, Secrets.weak(p)), listOf(true, true, true, true, true, false)) }
    eq("weak", listOf("123456", "Sifre123", "aaaaaaaaaaaa", "Galatasaray1", "kedi-masa-bulut-42").map { Secrets.weak(it) }, listOf(true, true, true, false, false))
    eq("csv chrome", Secrets.csv("name,url,username,password,note\nSite,https://www.site.com/login,ali,\"a,b\"\"c\",\nx,android://abc@com.x/,u,p,\n,http://eski.com/,u,p,\n"), listOf(Triple("https://site.com", "ali", "a,b\"c")))
    eq("csv firefox", Secrets.csv("\uFEFF\"url\",\"username\",\"password\",\"httpRealm\"\r\n\"https://b.org\",\"k\",\"satır\nlı\",\"\"\r\n").size, 1)

    // ---- the home network
    for (h in listOf("192.168.1.1", "10.0.0.5", "172.16.0.1", "172.31.9.9", "127.0.0.1", "0.0.0.0", "169.254.1.1", "100.64.0.1", "localhost", "a.localhost", "modem", "yazici.local", "[::1]", "[::]", "[fe80::1]", "[fd12:3456::1]", "[::ffff:c0a8:101]", "[::ffff:192.168.1.1]", "[64:ff9b::c0a8:101]", "192.168.1.1.", "LOCALHOST"))
        eq("home $h", Urls.isPrivateHost(h), true)
    for (h in listOf("8.8.8.8", "172.32.0.1", "100.128.0.1", "example.com", "192.168.1.1.kotu.net", "[2606:4700::1111]", "[::ffff:808:808]", "")) eq("open $h", Urls.isPrivateHost(h), false)
    for ((u, h) in listOf("https://a.com\\@b.com/" to "a.com", "https://u:p@b.com:99/x" to "b.com", "https://[::1]:80/" to "[::1]", "https://A.com?x@y" to "a.com")) eq("host $u", Urls.host(u), h)

    // ---- converters
    val r = mapOf("USD" to 1.0, "TRY" to 40.0, "EUR" to .8)
    for ((q, v) in listOf("100 dolar kaç tl" to "4.000", "100 dolar kac tl" to "4.000", "100 usd to eur" to "80", "80 tl" to "2", "50 km to mil" to "31,0686", "30 c to f" to "86", "1.500 gr in kg" to "1,5", "rgb(255,0,0) to hex" to "#ff0000", "#f80" to "rgb(255, 136, 0)", "2 gb to mb" to "2.048", "kedi" to null, "5 elma" to null))
        eq("convert $q", Convert.of(q, r)?.value, v)
    eq("no rates", Convert.of("5 usd", null)?.value, null)

    // ---- watched pages and prices
    eq("clean", Compare.clean("Haber  bir\n  12:45 Son dakika\nok\n5 dakika önce\nFiyat 10"), "Haber bir\nSon dakika\nFiyat 10")
    eq("same page, other clock", Compare.news(Compare.clean("Ana 10:00\nHaber bir"), Compare.clean("Ana 11:30\nHaber bir")), emptyList<String>())
    eq("news", Compare.news("bir\niki", "iki\nüç\nüç\ndört"), listOf("üç", "dört"))
    eq("line gone is no news", Compare.news("bir\niki", "iki"), emptyList<String>())
    eq("cheaper", listOf(Compare.cheaper(100.0, 90.0), Compare.cheaper(100.0, 99.8), Compare.cheaper(100.0, 120.0), Compare.cheaper(100.0, 0.0)), listOf(true, false, false, false))
    val tr = java.util.Locale.forLanguageTag("tr-TR")
    eq("money", listOf(Compare.money(1299.9, "TRY", tr), Compare.money(1300.0, "usd", tr), Compare.money(5.0, "", tr)), listOf("1.299,90 ₺", "1.300 $", "5"))

    // ---- backups: this file is opened by the desktop's own code afterwards
    val pw = "Çok-gizli parola 1"
    val f = Backup.seal("{\"app\":\"Rota\",\"notes\":[{\"text\":\"şifreli ığüö\"}]}", pw)
    File(a[0], "telefon.rota").writeBytes(f)
    eq("backup opens", Backup.open(f, pw)?.contains("ığüö"), true)
    eq("backup wrong password", runCatching { Backup.open(f, "yanlis") }.isFailure, true)
    for (i in listOf(9, 30, 40, f.size - 1)) eq("backup changed at $i", runCatching { Backup.open(f.clone().also { it[i] = (it[i] + 1).toByte() }, pw) }.isFailure, true)
    eq("not a backup", Backup.open(ByteArray(80), pw), null)
    File(a[0], "pc.rota").takeIf { it.exists() }?.let { eq("desktop backup", Backup.open(it.readBytes(), pw)?.contains("bilgisayar"), true) }

    // ---- QR codes, read back by the desktop's reader afterwards
    val texts = listOf("https://a.co", "https://ornek.com/yol?x=1", "https://ornek.com/" + "abc123".repeat(12), "https://ornek.com/" + "uzunyol/".repeat(24), "https://ornek.com/ş?q=" + "é".repeat(120))
    File(a[0], "qr.txt").writeText(texts.joinToString("\n") { s -> s + "\t" + Qr.make(s.toByteArray())!!.joinToString("/") { row -> row.joinToString("") { if (it) "1" else "0" } } })
    eq("too long", Qr.make(ByteArray(900)), null)

    // ---- cards (only numbers the card companies publish for tests)
    eq("wait", listOf(Waits.left(60000, 5000, true, 5000), Waits.left(60000, 5000, true, 35000), Waits.left(60000, 5000, true, 70000), Waits.left(0, 0, false, 9), Waits.left(60000, 900000, false, 10000), Waits.left(60000, 900000, false, 61000)), listOf(60000L, 30000L, 0L, 0L, 50000L, 0L))
    eq("cards valid", listOf("4242 4242 4242 4242", "5555555555554444", "378282246310005", "9792030394440796").map { CardRules.valid(it) }, List(4) { true })
    eq("cards invalid", listOf("4242424242424241", "0000000000000000", "1234", "", "42424242424242424242424242").map { CardRules.valid(it) }, List(5) { false })
    eq("brands", listOf("4242", "5555555555554444", "378282246310005", "9792030394440796", "2221000000000009", "6011000990139424").map { CardRules.brand(it) }, listOf("VISA", "mastercard", "AMEX", "troy", "mastercard", "Discover"))
    eq("pretty", listOf(CardRules.pretty("4242424242424242"), CardRules.pretty("378282246310005")), listOf("4242 4242 4242 4242", "3782 822463 10005"))
    eq("expiry", listOf("8/27", "08 / 2027", "0827", "13/27", "00/27", "8", "08/1999").map { CardRules.expiry(it) }, listOf(8 to 2027, 8 to 2027, 8 to 2027, null, null, null, null))
    val dec = java.util.Calendar.getInstance().apply { set(2026, 11, 24) }
    eq("expired", listOf(CardRules.expired(11, 2026, dec), CardRules.expired(12, 2026, dec), CardRules.expired(1, 2027, dec)), listOf(true, false, false))

    // ---- addresses that carry a secret are not written down
    eq("secret addresses", listOf("https://a.com/x?cardNumber=4242424242424242", "https://a.com/?kart_no=4242%204242%204242%204242", "https://a.com/?user=a&password=b", "https://a.com/#parola=x", "https://a.com/?cvv=123").map { Urls.secretive(it) }, List(5) { true })
    eq("ordinary addresses", listOf("https://a.com/x?q=4242424242424242", "https://a.com/?card=12", "https://a.com/password", "https://a.com/?company=5", "https://a.com/kartlar?sayfa=2").map { Urls.secretive(it) }, List(5) { false })
    eq("quiet", listOf(Urls.quiet("https://a.com/x?password=b#c"), Urls.quiet("https://a.com/x?q=b#c")), listOf("https://a.com/x", "https://a.com/x?q=b#c"))

    // ---- proxy box
    eq("proxy", listOf("socks5://1.2.3.4:1080", "ornek.com:8080", "socks://a:1", "http://[::1]:80", "ftp://a:1", "a", "a:99999", "a b:80", "http://a:80/@b").map { ProxyRule.clean(it) },
        listOf("socks5://1.2.3.4:1080", "http://ornek.com:8080", "socks5://a:1", "http://[::1]:80", null, null, null, null, null))

    // ---- later: 1 h, evening, morning, a week
    fun at(h: Int, m: Int) = java.util.Calendar.getInstance().apply { set(2026, 11, 24, h, m, 0); set(java.util.Calendar.MILLISECOND, 0) }.timeInMillis
    fun day(ms: Long) = java.text.SimpleDateFormat("dd.MM HH:mm").format(ms)
    eq("later", listOf(Snooze.time("1h", at(10, 5)), Snooze.time("evening", at(10, 5)), Snooze.time("evening", at(19, 30)), Snooze.time("morning", at(23, 50)), Snooze.time("week", at(1, 0))).map { day(it) }, listOf("24.12 11:05", "24.12 19:00", "25.12 19:00", "25.12 09:00", "31.12 09:00"))
    eq("news dates", listOf(News.date("Thu, 24 Dec 2026 11:48:01 +0300"), News.date("2026-12-24T08:48:01Z"), News.date("Thu, 24 Dec 2026 08:48:01 GMT")).toSet().size, 1)
    eq("bad news date", News.date("yesterday"), 0L)

    println("$n checks, $bad failed")
    if (bad > 0) kotlin.system.exitProcess(1)
}
