package com.rota.browser

import java.util.regex.Pattern

/**
 * Ad / tracker filter engine for EasyList-style lists (the desktop uses @ghostery/adblocker, which is
 * JavaScript). Plain "||host^" rules sit in hash sets of 64-bit host hashes, the rest is indexed by one
 * word of the pattern, so an address is compared with a handful of rules instead of a hundred thousand.
 * No Android classes here: the unit tests run it on the PC.
 */
class Filters {
    companion object {
        const val SCRIPT = 1
        const val IMAGE = 2
        const val STYLE = 4
        const val XHR = 8
        const val FRAME = 16
        const val MEDIA = 32
        const val FONT = 64
        const val OTHER = 128
        const val POPUP = 256
        const val DOC = 512
        private const val NETWORK = SCRIPT or IMAGE or STYLE or XHR or FRAME or MEDIA or FONT or OTHER

        private val TYPES = mapOf(
            "script" to SCRIPT, "image" to IMAGE, "stylesheet" to STYLE, "css" to STYLE, "xmlhttprequest" to XHR, "xhr" to XHR,
            "subdocument" to FRAME, "frame" to FRAME, "media" to MEDIA, "font" to FONT, "object" to OTHER, "other" to OTHER,
            "ping" to OTHER, "beacon" to OTHER, "websocket" to OTHER, "popup" to POPUP, "document" to DOC, "doc" to DOC,
        )

        fun hash(s: CharSequence, from: Int = 0, to: Int = s.length): Long {
            var h = -0x340d631b7bdddcdbL
            for (i in from until to) h = (h xor s[i].code.toLong()) * 0x100000001b3L
            return if (h == 0L) 1L else h
        }

        private fun word(c: Char) = c in 'a'..'z' || c in '0'..'9' || c == '%'
        // What "^" stands for: anything but a letter, digit, or one of _ - . %
        private fun separator(c: Char) = !(c in 'a'..'z' || c in '0'..'9' || c == '_' || c == '-' || c == '.' || c == '%')
    }

    /** Open-addressing set of longs: 8 bytes a host instead of a String each. */
    class LongSet {
        private var a = LongArray(1024)
        var size = 0
            private set

        fun add(v: Long) {
            if (size * 2 >= a.size) {
                val old = a
                a = LongArray(old.size * 2)
                size = 0
                for (x in old) if (x != 0L) add(x)
            }
            var i = slot(v)
            while (a[i] != 0L) {
                if (a[i] == v) return
                i = (i + 1) and (a.size - 1)
            }
            a[i] = v
            size++
        }

        private fun slot(v: Long) = ((v xor (v ushr 29)) and (a.size - 1).toLong()).toInt()

        operator fun contains(v: Long): Boolean {
            var i = slot(v)
            while (a[i] != 0L) {
                if (a[i] == v) return true
                i = (i + 1) and (a.size - 1)
            }
            return false
        }
    }

    private class Rule(
        val pattern: String, // lower case, without anchors
        val hostAnchor: Boolean, val start: Boolean, val end: Boolean,
        val types: Int, val party: Int, // party: 0 any, 1 third only, 2 first only
        val yes: LongArray?, val no: LongArray?, val regex: Pattern?,
    )

    private val blockHosts = LongSet()
    private val blockHosts3p = LongSet()
    private val allowHosts = LongSet()
    private class Index {
        val byWord = HashMap<Int, Any>() // Rule or ArrayList<Rule>
        val rest = ArrayList<Rule>()

        fun add(r: Rule) {
            val w = if (r.regex != null) 0 else wordOf(r)
            if (w == 0) {
                rest.add(r)
                return
            }
            when (val old = byWord[w]) {
                null -> byWord[w] = r
                is Rule -> byWord[w] = arrayListOf(old, r)
                else -> @Suppress("UNCHECKED_CAST") (old as ArrayList<Rule>).add(r)
            }
        }

        // The longest word of the pattern that must appear as a whole word in the address.
        private fun wordOf(r: Rule): Int {
            val p = r.pattern
            var best = 0
            var bestLen = 1
            var i = 0
            while (i < p.length) {
                if (!word(p[i])) { i++; continue }
                val a = i
                while (i < p.length && word(p[i])) i++
                val openLeft = (a == 0 && !r.hostAnchor && !r.start) || (a > 0 && p[a - 1] == '*')
                val openRight = (i == p.length && !r.end) || (i < p.length && p[i] == '*')
                if (!openLeft && !openRight && i - a > bestLen) {
                    val s = p.substring(a, i)
                    if (s != "http" && s != "https" && s != "www" && s != "com") {
                        bestLen = i - a
                        best = s.hashCode().let { h -> if (h == 0) 1 else h }
                    }
                }
            }
            return best
        }
    }

    private val block = Index()
    private val important = Index()
    private val allow = Index()

    // element hiding
    private val genericByKey = HashMap<String, Any>() // ".ad" / "#ad" -> selector(s)
    private val genericOther = ArrayList<String>()
    private val hideFor = HashMap<String, ArrayList<String>>()
    private val unhideFor = HashMap<String, ArrayList<String>>()
    private val unhideAll = HashSet<String>()
    private val noHide = LongSet() // $elemhide exceptions
    private val noGeneric = LongSet() // $generichide exceptions
    var count = 0
        private set

    // ---------------------------------------------------------------- reading lists
    fun addList(lines: Sequence<String>) = lines.forEach { addLine(it.trim()) }

    fun addLine(l: String) {
        if (l.length < 3 || l[0] == '!' || (l[0] == '[' && l.endsWith("]"))) return
        val h = l.indexOf('#')
        if (h >= 0 && h + 1 < l.length) {
            when {
                l.startsWith("##", h) -> return hideRule(l.substring(0, h), l.substring(h + 2), false)
                l.startsWith("#@#", h) -> return hideRule(l.substring(0, h), l.substring(h + 3), true)
                l.startsWith("#?#", h) || l.startsWith("#$", h) || l.startsWith("#%#", h) || l.startsWith("#@", h) -> return
                h == 0 -> return // comment in hosts files
            }
        }
        networkRule(l)
    }

    private fun networkRule(line: String) {
        var s = line
        val exception = s.startsWith("@@")
        if (exception) s = s.substring(2)
        var types = 0
        var notTypes = 0
        var party = 0
        var yes: LongArray? = null
        var no: LongArray? = null
        var strong = false
        var pageOption = 0 // 1 elemhide, 2 generichide

        val isRegex = s.length > 2 && s[0] == '/' && (s.endsWith("/") || s.contains("/$"))
        val d = if (isRegex) s.lastIndexOf("/$").let { if (it < 0) -1 else it + 1 } else s.lastIndexOf('$')
        if (d >= 0 && d < s.length - 1) {
            for (o0 in s.substring(d + 1).split(',')) {
                val o = o0.trim().lowercase()
                val neg = o.startsWith("~")
                val name = o.removePrefix("~").substringBefore('=')
                val type = TYPES[name]
                when {
                    type != null -> if (neg) notTypes = notTypes or type else types = types or type
                    name == "third-party" || name == "3p" -> party = if (neg) 2 else 1
                    name == "first-party" || name == "1p" -> party = if (neg) 1 else 2
                    name == "domain" || name == "from" -> {
                        val y = ArrayList<Long>()
                        val n = ArrayList<Long>()
                        for (x in o.substringAfter('=').split('|')) {
                            if (x.endsWith(".*") || x.startsWith("/")) return // not supported: leave the rule out
                            if (x.startsWith("~")) n.add(hash(x, 1)) else if (x.isNotEmpty()) y.add(hash(x))
                        }
                        if (y.isNotEmpty()) yes = y.toLongArray()
                        if (n.isNotEmpty()) no = n.toLongArray()
                    }
                    name == "important" -> strong = true
                    name == "match-case" || name == "all" || name == "_" -> Unit
                    name == "elemhide" || name == "ehide" -> pageOption = 1
                    name == "generichide" || name == "ghide" || name == "specifichide" || name == "shide" -> pageOption = 2
                    name == "redirect" || name == "rewrite" -> Unit // block instead of replacing
                    else -> return // csp, removeparam, redirect-rule, badfilter… would do harm if read as "block"
                }
            }
            s = s.substring(0, d)
        }
        // "0.0.0.0 host" lines
        if (s.contains(' ')) return

        if (pageOption != 0 && exception) {
            val host = s.removePrefix("||").removeSuffix("^").lowercase()
            if (host.any { !word(it) && it != '.' && it != '-' }) return
            (if (pageOption == 1) noHide else noGeneric).add(hash(host))
            if (types == 0) return
        }
        val mask = when {
            types != 0 -> types
            notTypes != 0 -> NETWORK and notTypes.inv()
            else -> NETWORK
        }

        if (isRegex) {
            if (yes == null) return // unrestricted regular expressions would run on every request
            val rx = try { Pattern.compile(s.substring(1, s.length - 1), Pattern.CASE_INSENSITIVE) } catch (e: Exception) { return }
            (if (exception) allow else block).add(Rule("", false, false, false, mask, party, yes, no, rx))
            count++
            return
        }
        s = s.lowercase()
        val hostAnchor = s.startsWith("||")
        if (hostAnchor) s = s.substring(2)
        val start = !hostAnchor && s.startsWith("|")
        if (start) s = s.substring(1)
        val end = s.endsWith("|")
        if (end) s = s.dropLast(1)
        s = s.trimStart('*').let { if (end) it else it.trimEnd('*') }
        if (s.isEmpty() && yes == null) return
        count++

        // By far the most common shape: ||host^ with at most $third-party
        if (hostAnchor && !end && s.endsWith("^") && yes == null && no == null && mask == NETWORK && party != 2) {
            val host = s.dropLast(1)
            if (host.all { word(it) || it == '.' || it == '-' || it == '_' }) {
                if (exception && party == 0) return allowHosts.add(hash(host))
                if (!exception && !strong) return (if (party == 1) blockHosts3p else blockHosts).add(hash(host))
            }
        }
        (if (exception) allow else if (strong) important else block).add(Rule(s, hostAnchor, start, end, mask, party, yes, no, null))
    }

    private val simpleKey = Regex("^[.#][A-Za-z0-9_-]+")

    private fun hideRule(domains: String, sel: String, exception: Boolean) {
        if (sel.isEmpty() || sel.startsWith("+js") || sel.startsWith("^") || sel.contains('{')) return
        if (sel.contains(":-abp-") || sel.contains(":has-text") || sel.contains(":matches-") || sel.contains(":upward") || sel.contains(":xpath") ||
            sel.contains(":style(") || sel.contains(":remove(") || sel.contains(":min-text") || sel.contains(":contains(") || sel.contains(":others(") || sel.contains(":watch-")) return
        count++
        if (domains.isEmpty()) {
            if (exception) {
                unhideAll.add(sel)
                return
            }
            val key = simpleKey.find(sel)?.value
            if (key == null) genericOther.add(sel)
            else when (val old = genericByKey[key]) {
                null -> genericByKey[key] = sel
                is String -> genericByKey[key] = arrayListOf(old, sel)
                else -> @Suppress("UNCHECKED_CAST") (old as ArrayList<String>).add(sel)
            }
            return
        }
        var any = false
        for (d0 in domains.split(',')) {
            val d = d0.trim().lowercase()
            if (d.isEmpty() || d.endsWith(".*")) continue
            if (d.startsWith("~")) (if (exception) hideFor else unhideFor).getOrPut(d.substring(1)) { ArrayList(1) }.add(sel)
            else {
                any = true
                (if (exception) unhideFor else hideFor).getOrPut(d) { ArrayList(1) }.add(sel)
            }
        }
        // "~a.com,~b.com##x" hides everywhere except there
        if (!any && !exception) hideRule("", sel, false).also { count-- }
    }

    // ---------------------------------------------------------------- network matching
    private inline fun suffixes(host: String, f: (Long) -> Boolean): Boolean {
        var from = 0
        while (true) {
            if (f(hash(host, from))) return true
            from = host.indexOf('.', from) + 1
            if (from == 0) return false
        }
    }

    fun blocked(url0: String, host: String, pageHost: String, type: Int): Boolean {
        val url = (if (url0.length > 2048) url0.substring(0, 2048) else url0).lowercase()
        val third = Urls.site(host) != Urls.site(pageHost)
        val words = IntArray(128)
        var n = 0
        var i = 0
        while (i < url.length && n < words.size) {
            if (!word(url[i])) { i++; continue }
            var h = 0
            while (i < url.length && word(url[i])) h = h * 31 + url[i++].code
            words[n++] = if (h == 0) 1 else h
        }
        val hostAt = url.indexOf("://") + 3
        val hostEnd = hostAt + host.length
        fun hit(ix: Index) = ixMatch(ix, url, hostAt, hostEnd, pageHost, third, type, words, n)

        if (hit(important)) return true
        val hostBlocked = type and DOC == 0 && suffixes(host) { it in blockHosts || (third && it in blockHosts3p) }
        if (!hostBlocked && !hit(block)) return false
        if (suffixes(host) { it in allowHosts }) return false
        return !hit(allow)
    }

    /** Pages the lists ask to leave alone entirely (@@||site^$document). */
    fun pageAllowed(url: String, host: String) = blockedBy(allow, url.lowercase(), host, DOC)

    private fun blockedBy(ix: Index, url: String, host: String, type: Int): Boolean {
        val words = Regex("[a-z0-9%]+").findAll(url).map { it.value.hashCode().let { h -> if (h == 0) 1 else h } }.toList().toIntArray()
        val at = url.indexOf("://") + 3
        return ixMatch(ix, url, at, at + host.length, host, false, type, words, words.size)
    }

    private fun ixMatch(ix: Index, url: String, hostAt: Int, hostEnd: Int, page: String, third: Boolean, type: Int, words: IntArray, n: Int): Boolean {
        for (i in 0 until n) {
            when (val r = ix.byWord[words[i]]) {
                null -> Unit
                is Rule -> if (test(r, url, hostAt, hostEnd, page, third, type)) return true
                else -> @Suppress("UNCHECKED_CAST") for (x in r as ArrayList<Rule>) if (test(x, url, hostAt, hostEnd, page, third, type)) return true
            }
        }
        for (r in ix.rest) if (test(r, url, hostAt, hostEnd, page, third, type)) return true
        return false
    }

    private fun test(r: Rule, url: String, hostAt: Int, hostEnd: Int, page: String, third: Boolean, type: Int): Boolean {
        if (r.types and type == 0) return false
        if (r.party == 1 && !third || r.party == 2 && third) return false
        if (r.yes != null && !suffixes(page) { it in r.yes }) return false
        if (r.no != null && suffixes(page) { it in r.no }) return false
        if (r.regex != null) return r.regex.matcher(url).find()
        val p = r.pattern
        if (r.start) return matchAt(p, 0, url, 0, r.end)
        if (r.hostAnchor) {
            var at = hostAt
            while (at in hostAt until hostEnd) {
                if (matchAt(p, 0, url, at, r.end)) return true
                val dot = url.indexOf('.', at)
                if (dot < 0) return false
                at = dot + 1
            }
            return false
        }
        val c = p.firstOrNull() ?: return true
        for (at in 0..url.length) {
            if (c != '^' && c != '*' && (at == url.length || url[at] != c)) continue
            if (matchAt(p, 0, url, at, r.end)) return true
        }
        return false
    }

    private fun matchAt(p: String, p0: Int, url: String, u0: Int, end: Boolean): Boolean {
        var i = p0
        var u = u0
        while (i < p.length) {
            val c = p[i]
            if (c == '*') {
                if (i + 1 == p.length) return true
                val next = p[i + 1]
                for (k in u..url.length) {
                    if (next != '^' && next != '*' && (k == url.length || url[k] != next)) continue
                    if (matchAt(p, i + 1, url, k, end)) return true
                }
                return false
            }
            if (u == url.length) return c == '^' && i == p.length - 1 // "^" also matches the end
            if (c == '^') { if (!separator(url[u])) return false } else if (url[u] != c) return false
            i++
            u++
        }
        return !end || u == url.length
    }

    // ---------------------------------------------------------------- element hiding
    private fun unhidden(host: String): Set<String> {
        val out = HashSet(unhideAll)
        eachSuffix(host) { d -> unhideFor[d]?.let { out.addAll(it) } }
        return out
    }

    private inline fun eachSuffix(host: String, f: (String) -> Unit) {
        var h = host
        while (true) {
            f(h)
            val dot = h.indexOf('.')
            if (dot < 0) return
            h = h.substring(dot + 1)
        }
    }

    fun hidingAllowed(host: String) = !suffixes(host) { it in noHide }

    /** Selectors for this site plus the generic ones that can't be looked up by class or id. */
    fun siteSelectors(host: String): List<String> {
        if (!hidingAllowed(host)) return emptyList()
        val un = unhidden(host)
        val out = LinkedHashSet<String>()
        eachSuffix(host) { d -> hideFor[d]?.let { out.addAll(it) } }
        if (!suffixes(host) { it in noGeneric }) out.addAll(genericOther)
        out.removeAll(un)
        return out.toList()
    }

    /** Generic selectors for the classes (".x") and ids ("#x") that are really on the page. */
    fun genericSelectors(host: String, keys: Iterable<String>): List<String> {
        if (!hidingAllowed(host) || suffixes(host) { it in noGeneric }) return emptyList()
        val un = unhidden(host)
        val out = ArrayList<String>()
        for (k in keys) when (val s = genericByKey[k]) {
            null -> Unit
            is String -> if (s !in un) out.add(s)
            else -> @Suppress("UNCHECKED_CAST") (s as ArrayList<String>).filterTo(out) { it !in un }
        }
        return out
    }
}
