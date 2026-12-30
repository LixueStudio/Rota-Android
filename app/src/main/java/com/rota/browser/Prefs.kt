package com.rota.browser

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

class Dial(val title: String, val url: String)

/** Settings. Names and defaults follow the desktop's data.js where both have the option. */
object Prefs {
    private lateinit var p: SharedPreferences
    private val types = HashMap<String, Char>() // known settings and their kind, filled by the declarations below

    fun init(ctx: Context) {
        val main = ctx.getSharedPreferences("rota", Context.MODE_PRIVATE)
        if (!App.isPrivateProcess) { p = main; return }
        // Two processes writing one settings file overwrite each other: the private window works on a copy
        // that goes away with it (App.wipePrivateFiles).
        p = ctx.getSharedPreferences("rota_gizli", Context.MODE_PRIVATE)
        val e = p.edit().clear()
        for ((k, v) in main.all) when {
            k == "syncKey" || k == "todos" || k == "snoozed" || k == "feeds" -> Unit
            v is Boolean -> e.putBoolean(k, v)
            v is Int -> e.putInt(k, v)
            v is Long -> e.putLong(k, v)
            v is String -> e.putString(k, v)
            v is Set<*> -> e.putStringSet(k, v.map { it.toString() }.toSet())
        }
        e.apply()
    }

    var language by StringPref("language", "auto")
    var theme by StringPref("theme", "system") // system | dark | light
    var skin by StringPref("skin", "mor")
    var ownColour by IntPref("ownColour", 0xff06b6d4.toInt()) // for the theme "kendi"
    var trueBlack by BoolPref("trueBlack", false)
    var wallpaper by StringPref("wallpaper", "tema")
    var homeClock by BoolPref("homeClock", true)
    var homeDial by BoolPref("homeDial", true)
    var homeTop by BoolPref("homeTop", true)
    var homeTodo by BoolPref("homeTodo", false)
    var homeRates by BoolPref("homeRates", false)
    var weatherCity by StringPref("weatherCity", "")
    var rates by StringPref("rates", "")
    var todos by StringPref("todos", "[]")
    var barBottom by BoolPref("barBottom", true)
    var hideBar by BoolPref("hideBar", true)
    var searchEngine by StringPref("searchEngine", "google")
    var suggestions by BoolPref("suggestions", true)
    var startup by StringPref("startup", "restore") // restore | newtab
    var shields by BoolPref("shields", true)
    var hideCookieBanners by BoolPref("hideCookieBanners", true)
    var urlCleaner by BoolPref("urlCleaner", true)
    var httpsOnly by BoolPref("httpsOnly", true)
    var httpsStrict by BoolPref("httpsStrict", false)
    var fingerprint by BoolPref("fingerprint", true)
    var gpc by BoolPref("gpc", true)
    var lanGuard by BoolPref("lanGuard", true)
    var blockThirdPartyCookies by BoolPref("blockThirdPartyCookies", true)
    var popupBlocker by BoolPref("popupBlocker", true)
    var clearOnExit by BoolPref("clearOnExit", false)
    var nightMode by BoolPref("nightMode", false)
    var textZoom by IntPref("textZoom", 100)
    var pullRefresh by BoolPref("pullRefresh", true)
    var autoPip by BoolPref("autoPip", true)
    var totalBlocked by IntPref("totalBlocked", 0)
    var geminiOk by BoolPref("geminiOk", false)
    var sponsorBlock by BoolPref("sponsorBlock", true)
    var videoResume by BoolPref("videoResume", true)
    var savePasswords by BoolPref("savePasswords", true)
    var saveCards by BoolPref("saveCards", true)
    var drafts by BoolPref("drafts", true)
    var snoozed by StringPref("snoozed", "[]")
    var focusSites by StringPref("focusSites", "youtube.com,instagram.com,x.com,twitter.com,facebook.com,tiktok.com,reddit.com,twitch.tv")
    var feeds by StringPref("feeds", "")
    var welcomed by BoolPref("welcomed", false)
    var seenVersion by StringPref("seenVersion", "")
    var engineTold by StringPref("engineTold", "")
    var updateCheck by BoolPref("updateCheck", true)
    var updateNew by StringPref("updateNew", "")
    var updateSeen by StringPref("updateSeen", "")
    var updateAt by StringPref("updateAt", "")
    var fillLock by BoolPref("fillLock", true) // fingerprint before filling a password in
    var memorySaver by BoolPref("memorySaver", true)
    var priceTracker by BoolPref("priceTracker", true)
    var siteTime by BoolPref("siteTime", false)
    var kid by BoolPref("kid", false)
    var kidPin by StringPref("kidPin", "")
    var kidMinutes by IntPref("kidMinutes", 120)
    var intro by BoolPref("intro", true) // the studio's name at the start
    var defaultAsked by BoolPref("defaultAsked", false)
    var syncKey by StringPref("syncKey", "")
    var deviceId by StringPref("deviceId", "")
    var syncHost by StringPref("syncHost", "")
    var vpnOn by BoolPref("vpnOn", false) // you switched it on and haven't switched it off
    var vpnAuto by BoolPref("vpnAuto", false)
    var vpnKill by BoolPref("vpnKill", true)
    var vpnScope by StringPref("vpnScope", "rota") // rota | telefon
    var vpnServer by StringPref("vpnServer", "")
    var proxy by StringPref("proxy", "")
    var readerSize by IntPref("readerSize", 115)
    var readerTheme by StringPref("readerTheme", "auto")
    var readerSans by BoolPref("readerSans", false)

    class BoolPref(private val key: String, private val def: Boolean) {
        init { types[key] = 'b' }
        operator fun getValue(o: Any?, k: kotlin.reflect.KProperty<*>) = p.getBoolean(key, def)
        operator fun setValue(o: Any?, k: kotlin.reflect.KProperty<*>, v: Boolean) = p.edit().putBoolean(key, v).apply()
    }

    class IntPref(private val key: String, private val def: Int) {
        init { types[key] = 'i' }
        operator fun getValue(o: Any?, k: kotlin.reflect.KProperty<*>) = p.getInt(key, def)
        operator fun setValue(o: Any?, k: kotlin.reflect.KProperty<*>, v: Int) = p.edit().putInt(key, v).apply()
    }

    class StringPref(private val key: String, private val def: String) {
        init { types[key] = 's' }
        operator fun getValue(o: Any?, k: kotlin.reflect.KProperty<*>): String = p.getString(key, def) ?: def
        operator fun setValue(o: Any?, k: kotlin.reflect.KProperty<*>, v: String) = p.edit().putString(key, v).apply()
    }

    // ---- sites where the shields are off; a private window keeps its own list in memory
    @Volatile private var offSites: Set<String>? = null

    fun shieldsOff(host: String): Boolean {
        val set = offSites ?: HashSet(p.getStringSet("shieldsOffSites", emptySet())!!).also { offSites = it }
        return set.isNotEmpty() && set.any { host == it || host.endsWith(".$it") }
    }

    fun toggleShields(host: String) {
        shieldsOff(host)
        val set = HashSet(offSites!!)
        val hit = set.filter { host == it || host.endsWith(".$it") }
        if (hit.isEmpty()) set.add(host) else set.removeAll(hit.toSet())
        offSites = set
        if (!App.isPrivateProcess) p.edit().putStringSet("shieldsOffSites", set).apply()
    }

    // ---- answers to camera / microphone / location questions: "host|what" -> allowed
    private val privatePerms = HashMap<String, Boolean>()

    /** "Allow for an hour": in memory only, so it also ends with Rota. */
    private val hour = HashMap<String, Long>()
    fun allowHour(host: String, what: String) { hour["$host|$what"] = android.os.SystemClock.elapsedRealtime() + 3600000 }

    fun permission(host: String, what: String): Boolean? {
        if ((hour["$host|$what"] ?: 0) > android.os.SystemClock.elapsedRealtime()) return true
        val k = "perm|$host|$what"
        if (App.isPrivateProcess) return privatePerms[k]
        return if (p.contains(k)) p.getBoolean(k, false) else null
    }

    fun setPermission(host: String, what: String, allow: Boolean?) {
        hour.remove("$host|$what") // the newest answer counts
        val k = "perm|$host|$what"
        if (App.isPrivateProcess) {
            if (allow == null) privatePerms.remove(k) else privatePerms[k] = allow
        } else p.edit().apply { if (allow == null) remove(k) else putBoolean(k, allow) }.apply()
    }

    fun clearPermissions() {
        hour.clear()
        val e = p.edit()
        p.all.keys.filter { it.startsWith("perm|") }.forEach { e.remove(it) }
        e.apply()
    }

    // ---- lists of sites kept under one name ("never save a password here", "forget cookies on close"…)
    fun siteIn(list: String, host: String) = p.getStringSet(list, emptySet())!!.contains(host)
    fun sites(list: String): Set<String> = HashSet(p.getStringSet(list, emptySet())!!)
    fun setSiteIn(list: String, host: String, on: Boolean) {
        val s = sites(list).toMutableSet()
        if (on) s.add(host) else s.remove(host)
        p.edit().putStringSet(list, s).apply()
    }

    /** One site's own number (page zoom); 0 = none. */
    fun siteNumber(what: String, host: String) = p.getInt("$what|$host", 0)
    fun setSiteNumber(what: String, host: String, v: Int) = p.edit().apply { if (v == 0) remove("$what|$host") else putInt("$what|$host", v) }.apply()

    fun number(key: String) = p.getLong(key, 0)
    fun setNumber(key: String, v: Long) = p.edit().putLong(key, v).apply()

    // ---- for the encrypted backup: everything that is a choice, nothing that is a secret or belongs to this phone
    private val PRIVATE_KEYS = setOf("syncKey", "syncHost", "deviceId", "kid", "kidPin", "kidMinutes", "totalBlocked", "defaultAsked", "fillLock", "rates", "vpnOn", "vpnAuto", "vpnKill", "vpnScope", "vpnServer", "proxy", "snoozed", "welcomed", "seenVersion", "engineTold", "updateNew", "updateSeen", "updateAt")
    private val SITE_LISTS = setOf("shieldsOffSites", "neverSave", "nightOff", "desktopSites", "forgetSites")

    fun export() = JSONObject().apply {
        for ((k, v) in p.all) {
            if (k in PRIVATE_KEYS) continue
            if (v is Set<*>) { if (k in SITE_LISTS) put(k, JSONArray(v.toList())) }
            else if (k in types || k == "speedDial" || k.startsWith("perm|") || k.startsWith("zoom|")) put(k, v)
        }
    }

    /** Takes only settings this version knows, and only with the right kind of value. */
    fun import(o: JSONObject) {
        val e = p.edit()
        for (k in o.keys()) {
            if (k in PRIVATE_KEYS) continue
            val v = o.get(k)
            val type = types[k] ?: when {
                k == "speedDial" -> 's'
                k.startsWith("perm|") -> 'b'
                k.startsWith("zoom|") -> 'i'
                k in SITE_LISTS -> 'l'
                else -> continue
            }
            when {
                type == 'b' && v is Boolean -> e.putBoolean(k, v)
                type == 's' && v is String -> e.putString(k, v)
                type == 'i' && v is Number -> e.putInt(k, v.toInt())
                type == 'l' && v is JSONArray -> e.putStringSet(k, (0 until v.length()).map { v.optString(it) }.toSet())
            }
        }
        e.apply()
        offSites = null
    }

    // ---- speed dial
    var dial: List<Dial>
        get() {
            val raw = p.getString("speedDial", null) ?: return DEFAULT_DIAL
            return try {
                val a = JSONArray(raw)
                (0 until a.length()).map { a.getJSONObject(it).let { o -> Dial(o.getString("title"), o.getString("url")) } }
            } catch (e: Exception) {
                DEFAULT_DIAL
            }
        }
        set(v) {
            val a = JSONArray()
            v.forEach { a.put(JSONObject().put("title", it.title).put("url", it.url)) }
            p.edit().putString("speedDial", a.toString()).apply()
        }

    private val DEFAULT_DIAL = listOf(
        Dial("YouTube", "https://m.youtube.com/"), Dial("Google", "https://www.google.com/"),
        Dial("Instagram", "https://www.instagram.com/"), Dial("X", "https://x.com/"),
        Dial("Vikipedi", "https://tr.m.wikipedia.org/"), Dial("Reddit", "https://www.reddit.com/"),
        Dial("GitHub", "https://github.com/"),
    )
}
