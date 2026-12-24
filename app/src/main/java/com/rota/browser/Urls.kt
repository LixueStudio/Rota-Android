package com.rota.browser

import android.net.Uri
import java.net.URLEncoder

class Engine(val id: String, val name: String, val url: String)

/** Address handling: what you typed -> address, tracking parameters, local hosts, small calculator. */
object Urls {
    val ENGINES = listOf(
        Engine("google", "Google", "https://www.google.com/search?q=%s"),
        Engine("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q=%s"),
        Engine("brave", "Brave Search", "https://search.brave.com/search?q=%s"),
        Engine("bing", "Bing", "https://www.bing.com/search?q=%s"),
        Engine("yandex", "Yandex", "https://yandex.com.tr/search/?text=%s"),
        Engine("ecosia", "Ecosia", "https://www.ecosia.org/search?q=%s"),
    )
    // Quick searches: "!y kedi" searches YouTube (same list as the desktop's data.js).
    val BANGS = mapOf(
        "g" to "https://www.google.com/search?q=%s", "y" to "https://m.youtube.com/results?search_query=%s",
        "w" to "https://tr.m.wikipedia.org/w/index.php?search=%s", "we" to "https://en.m.wikipedia.org/w/index.php?search=%s",
        "i" to "https://www.google.com/search?tbm=isch&q=%s", "m" to "https://www.google.com/maps/search/%s",
        "t" to "https://translate.google.com/?sl=auto&tl=tr&text=%s", "d" to "https://duckduckgo.com/?q=%s", "b" to "https://www.bing.com/search?q=%s",
        "gh" to "https://github.com/search?q=%s", "r" to "https://www.reddit.com/search/?q=%s", "x" to "https://x.com/search?q=%s",
        "e" to "https://eksisozluk.com/?q=%s", "a" to "https://www.amazon.com.tr/s?k=%s", "ty" to "https://www.trendyol.com/sr?q=%s",
        "hb" to "https://www.hepsiburada.com/ara?q=%s", "s" to "https://open.spotify.com/search/%s",
    )

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
    val engine: Engine get() = ENGINES.firstOrNull { it.id == Prefs.searchEngine } ?: ENGINES[0]
    fun search(q: String) = engine.url.replace("%s", enc(q))

    private val LOCAL = Regex("^(localhost|\\d{1,3}(\\.\\d{1,3}){3})(:\\d+)?([/?#].*)?$", RegexOption.IGNORE_CASE)
    private val HOSTLIKE = Regex("^[\\p{L}\\p{N}-]+(\\.[\\p{L}\\p{N}-]+)*\\.(\\p{L}{2,24}|xn--[a-z0-9-]+)(:\\d+)?([/?#].*)?$", RegexOption.IGNORE_CASE)

    fun looksLikeUrl(s: String) = !s.contains(Regex("\\s")) && (LOCAL.matches(s) || HOSTLIKE.matches(s))

    fun fromInput(raw: String): String? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        if (s.startsWith("!")) {
            val sp = s.indexOf(' ')
            val b = BANGS[(if (sp < 0) s.substring(1) else s.substring(1, sp)).lowercase()]
            if (b != null) return if (sp < 0) "https://" + (Uri.parse(b).host ?: "") + "/" else b.replace("%s", enc(s.substring(sp + 1).trim()))
        }
        if (Regex("^https?://\\S+$", RegexOption.IGNORE_CASE).matches(s)) return s
        if (s.equals("about:blank", true)) return "about:blank"
        if (looksLikeUrl(s)) return (if (LOCAL.matches(s)) "http://" else "https://") + s
        return search(s)
    }

    /** A link inside shared text ("Look at this https://…"), or null. */
    fun findLink(text: String): String? = Regex("https?://[^\\s<>\"]+").find(text)?.value?.trimEnd('.', ',', ')', '!', '…')

    fun isWeb(url: String?) = url != null && (url.startsWith("https://", true) || url.startsWith("http://", true))

    fun host(url: String?): String {
        if (url == null) return ""
        val a = url.indexOf("://")
        if (a < 0) return ""
        var i = a + 3
        while (i < url.length && url[i] !in "/?#\\") i++ // browsers read \\ as /
        var h = url.substring(a + 3, i)
        h = h.substring(h.lastIndexOf('@') + 1)
        if (h.startsWith("[")) return h.substringBefore(']') + "]"
        return h.substringBefore(':').lowercase()
    }

    /**
     * A file name from a page, safe to show and to save. Invisible characters go away: one of them turns
     * the letters after it around, so a program could call itself "holiday_kpa.png".
     */
    fun fileName(s: String) = s.replace(Regex("[\\p{Cf}\\u2028\\u2029]"), "").replace(Regex("[\\\\/:*?\"<>|\\p{Cc}]"), "_")
        .replace(Regex("[\\s\\u00a0\\u2000-\\u200a\\u202f\\u205f\\u2800\\u3000\\u3164]+"), " ").trim('.', ' ').takeLast(120)

    fun shortHost(url: String?) = host(url).removePrefix("www.").removePrefix("m.")

    fun stripScheme(url: String) = url.replace(Regex("^https?://(www\\.)?"), "").trimEnd('/')

    // ---- tracking parameters (same list as the desktop's privacy.js)
    private val TRACKING = setOf(
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "mc_cid", "mc_eid", "yclid", "igshid", "igsh",
        "_hsenc", "_hsmi", "mkt_tok", "oly_anon_id", "oly_enc_id", "vero_id", "vero_conv", "twclid", "ttclid",
        "li_fat_id", "s_cid", "ref_src", "wickedid", "srsltid", "_ga", "_gl", "trk", "trkCampaign",
    )
    private val SITE_TRACKING = mapOf(
        "youtube.com" to setOf("si", "pp"), "youtu.be" to setOf("si"), "open.spotify.com" to setOf("si"),
        "x.com" to setOf("s", "t"), "twitter.com" to setOf("s", "t"),
    )

    /** The address without tracking parameters, or null when there is nothing to remove. */
    fun clean(url: String): String? {
        val q = url.indexOf('?')
        if (q < 0 || !isWeb(url)) return null
        val hash = url.indexOf('#', q).let { if (it < 0) url.length else it }
        val host = host(url)
        val site = SITE_TRACKING.entries.filter { host == it.key || host.endsWith("." + it.key) }.flatMap { it.value }
        val parts = url.substring(q + 1, hash).split('&')
        val keep = parts.filter { p ->
            val k = p.substringBefore('=')
            !(k.startsWith("utm_", true) || k in TRACKING || k in site)
        }
        if (keep.size == parts.size) return null
        return url.substring(0, q) + (if (keep.isEmpty()) "" else "?" + keep.joinToString("&")) + url.substring(hash)
    }

    /** This phone, the home network, and other addresses that are not on the open internet. */
    fun isPrivateHost(host: String): Boolean {
        val h = host.trim('[', ']').trimEnd('.').lowercase()
        if (h.isEmpty()) return false
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".home.arpa") || h.endsWith(".lan") || h.endsWith(".internal") || h == "fritz.box") return true
        // A name without a dot ("modem", "router") only means something on the home network.
        if (!h.contains('.') && !h.contains(':')) return true
        if (h.contains(':')) return privateV6(h)
        val n = h.split('.')
        return n.size == 4 && n.all { it.toIntOrNull() != null } && privateV4(n[0].toInt(), n[1].toInt())
    }

    private fun privateV4(a: Int, b: Int) = a == 10 || a == 127 || a == 0 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 169 && b == 254) || (a == 100 && b in 64..127)

    private fun privateV6(h: String): Boolean {
        if (h == "::" || h == "::1" || Regex("^(f[cd][0-9a-f]{2}|fe[89ab][0-9a-f]):").containsMatchIn(h)) return true
        // 192.168.1.1 written as ::ffff:c0a8:101, 64:ff9b::c0a8:101 or with dots at the end
        val m = Regex("^(?:::ffff:(?:0:)?|::|64:ff9b::)([0-9a-f]{1,4}):[0-9a-f]{1,4}$").find(h)
        if (m != null) return m.groupValues[1].toInt(16).let { privateV4(it ushr 8, it and 255) }
        val d = Regex(":(\\d+)\\.(\\d+)\\.\\d+\\.\\d+$").find(h) ?: return false
        return privateV4(d.groupValues[1].toInt(), d.groupValues[2].toInt())
    }

    private val TWO_PART = setOf("com", "co", "org", "net", "gov", "edu", "ac", "gen", "web", "bel", "k12", "av", "dr", "info", "biz", "or", "ne", "go", "gob", "nom", "mil", "pol", "tsk", "name", "tel", "tv")

    /** example.com.tr for a.b.example.com.tr (short list of two-part endings, enough for "same site?"). */
    fun site(host: String): String {
        val p = host.split('.')
        if (p.size <= 2 || host.last().isDigit()) return host
        val n = if (p.last().length == 2 && p[p.size - 2] in TWO_PART) 3 else 2
        return p.takeLast(n).joinToString(".")
    }

    /** "12*(3+4)" -> "84"; null when the text is not a calculation. */
    fun calc(text: String): String? {
        val s = text.replace(" ", "").replace(',', '.').replace('×', '*').replace('÷', '/').replace("^", "**")
        if (!Regex("[0-9.()+\\-*/%]+").matches(s) || !Regex("\\d[)%]*(\\*\\*|[+\\-*/%])").containsMatchIn(s) || Regex("^\\d{1,3}(\\.\\d{1,3}){3}").containsMatchIn(s)) return null
        var i = 0
        fun peek(x: String) = s.startsWith(x, i)
        fun expr(level: Int): Double {
            if (level == 0) {
                var v = expr(1)
                while (peek("+") || peek("-")) v = if (s[i++] == '+') v + expr(1) else v - expr(1)
                return v
            }
            if (level == 1) {
                var v = expr(2)
                while ((peek("*") && !peek("**")) || peek("/") || peek("%")) {
                    val c = s[i++]
                    if (c == '%' && (i == s.length || s[i] in "+-*/)%")) v /= 100
                    else {
                        val r = expr(2)
                        v = when (c) { '*' -> v * r; '/' -> v / r; else -> v % r }
                    }
                }
                return v
            }
            if (peek("-")) { i++; return -expr(2) }
            if (peek("+")) { i++; return expr(2) }
            val base: Double
            if (peek("(")) {
                i++
                base = expr(0)
                require(peek(")"))
                i++
            } else {
                val a = i
                while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
                base = s.substring(a, i).toDouble()
            }
            return if (peek("**")) { i += 2; Math.pow(base, expr(2)) } else base
        }
        return try {
            val v = expr(0)
            if (i != s.length || v.isNaN() || v.isInfinite()) null
            else java.math.BigDecimal(v).round(java.math.MathContext(12)).stripTrailingZeros().toPlainString().replace('.', if (Tr.turkish) ',' else '.')
        } catch (e: Exception) {
            null
        }
    }

    private val SECRET = Regex("[?&#;]([^=&#;]*(?:pass|parola|sifre|%C5%9Fifre|pwd|cvv|cvc|card|kart|pan|ccn)[^=&#;]*)=([^&#;]+)", RegexOption.IGNORE_CASE)

    /** A badly made form has put a password or card number into the address: such an address isn't written down. */
    fun secretive(u: String) = SECRET.findAll(u).any { m ->
        val k = m.groupValues[1].lowercase()
        if ("card" in k || "kart" in k || "pan" in k || "ccn" in k) CardRules.valid(m.groupValues[2].replace(Regex("%[0-9a-fA-F]{2}"), " ").filter { it.isDigit() }.takeIf { it.length >= 13 } ?: "") else true
    }

    fun quiet(u: String) = if (secretive(u)) u.substringBefore('?').substringBefore('#') else u
}

/** Version numbers like 1.4.0. */
object Versions {
    private val NUMBER = Regex("[0-9]{1,4}([.][0-9]{1,4}){1,3}")

    private fun parts(v: String) = if (NUMBER.matches(v)) v.split('.').map { it.toInt() } else null

    fun newer(a: String, b: String): Boolean {
        val x = parts(a) ?: return false
        val y = parts(b) ?: return false
        for (i in 0 until maxOf(x.size, y.size)) (x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }).let { if (it != 0) return it > 0 }
        return false
    }

    /** "…/releases/tag/v1.4.0" of just this project, else empty. */
    fun fromAddress(to: String, releases: String): String {
        val tag = to.removePrefix("$releases/tag/")
        return if (tag == to) "" else tag.removePrefix("v").takeIf { NUMBER.matches(it) } ?: ""
    }
}
