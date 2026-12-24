package com.rota.browser

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class Login(val id: String, val origin: String, val user: String, val pass: String, val created: Long, val used: Long)

/** The rules of the vault that need no phone: comparing, importing, making passwords. */
object Secrets {
    /** "https://www.site.com/login?x" -> "https://site.com". Only https addresses (and this phone) have logins. */
    fun origin(url: String?): String? {
        val m = Regex("^(https?)://([^/?#\\\\@]+)(?:[/?#].*)?$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(url ?: return null) ?: return null
        val scheme = m.groupValues[1].lowercase()
        val host = m.groupValues[2].lowercase()
        val local = Regex("^(localhost|127\\.0\\.0\\.1)(:\\d+)?$").matches(host)
        if (scheme != "https" && !local) return null
        return scheme + "://" + host.removePrefix("www.").removeSuffix(":443")
    }

    fun merge(list: List<Login>, origin: String, user: String, pass: String, now: Long, id: String): List<Login> {
        val hit = list.firstOrNull { it.origin == origin && it.user == user }
        return if (hit == null) list + Login(id, origin, user, pass, now, now)
        else list.map { if (it === hit) Login(it.id, origin, user, pass, it.created, now) else it }
    }

    private const val LOW = "abcdefghjkmnpqrstuvwxyz"
    private const val UP = "ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val NUM = "23456789"
    private const val SIGN = "-_.!*+="

    /** A password with every kind of character and none that look alike. */
    fun make(length: Int = 18, signs: Boolean = true, r: SecureRandom = SecureRandom()): String {
        val sets = listOfNotNull(LOW, UP, NUM, if (signs) SIGN else null)
        val all = LOW + UP + NUM + LOW + UP + if (signs) SIGN else ""
        val c = sets.map { it[r.nextInt(it.length)] }.toMutableList()
        while (c.size < length) c += all[r.nextInt(all.length)]
        for (i in c.indices.reversed()) { val j = r.nextInt(i + 1); val x = c[i]; c[i] = c[j]; c[j] = x }
        return c.joinToString("")
    }

    private val COMMON = setOf("123456", "password", "parola", "sifre", "qwerty", "111111", "abc123", "iloveyou", "galatasaray", "fenerbahce", "besiktas", "istanbul", "turkiye", "welcome", "admin", "letmein", "asdfgh", "1q2w3e", "123123", "000000")

    fun weak(p: String): Boolean {
        val kinds = listOf(p.any { it.isLowerCase() }, p.any { it.isUpperCase() }, p.any { it.isDigit() }, p.any { !it.isLetterOrDigit() }).count { it }
        val low = p.lowercase().replace('ş', 's').replace('ı', 'i').replace('İ', 'i')
        return p.length < 8 || p.toSet().size < 5 || (p.length < 12 && (kinds < 3 || COMMON.any { it in low }))
    }

    /** Password files of Chrome, Edge, Opera, Firefox, Safari and Bitwarden. */
    fun csv(text: String): List<Triple<String, String, String>> {
        val rows = rows(text.removePrefix("\uFEFF"))
        val head = rows.firstOrNull()?.map { it.trim().lowercase() } ?: return emptyList()
        fun col(vararg n: String) = n.map { head.indexOf(it) }.firstOrNull { it >= 0 } ?: -1
        val url = col("url", "login_uri", "website", "web site")
        val user = col("username", "login_username", "user")
        val pass = col("password", "login_password")
        if (url < 0 || pass < 0) return emptyList()
        return rows.drop(1).mapNotNull { r ->
            val o = origin(r.getOrNull(url)?.trim())
            val p = r.getOrNull(pass).orEmpty()
            if (o == null || p.isEmpty() || p.length > 512) null else Triple(o, r.getOrNull(user).orEmpty().trim().take(256), p)
        }
    }

    private fun rows(s: String): List<List<String>> {
        val out = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val c = StringBuilder()
        var quoted = false
        var i = 0
        fun cell() { row.add(c.toString()); c.setLength(0) }
        while (i < s.length) {
            val x = s[i]
            when {
                quoted && x == '"' && s.getOrNull(i + 1) == '"' -> { c.append('"'); i++ }
                x == '"' && (quoted || c.isEmpty()) -> quoted = !quoted
                !quoted && x == ',' -> cell()
                !quoted && (x == '\n' || x == '\r') -> {
                    if (x == '\r' && s.getOrNull(i + 1) == '\n') i++
                    cell()
                    if (row.size > 1 || row[0].isNotEmpty()) out.add(row)
                    row = ArrayList()
                }
                else -> c.append(x)
            }
            i++
        }
        if (c.isNotEmpty() || row.isNotEmpty()) { cell(); out.add(row) }
        return out
    }
}

/**
 * One encrypted file. Its AES-256 key is made inside Android's Keystore and can't be read out of the
 * phone, not even by Rota itself. With [person] the phone's security chip only works with that key
 * for a minute after somebody unlocked with fingerprint, face or PIN.
 */
class Locker(name: String, private val alias: String, head: String, private val person: Boolean = false) {
    /** The file is there but can't be opened. */
    class Broken : Exception()

    /** The chip wants to see the owner first. */
    class Locked : Exception()

    private val head = head.toByteArray()
    val file = File(App.it.filesDir, name)

    private fun key(make: Boolean): SecretKey? {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!make) return null
        val b = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256)
        if (person) {
            b.setUserAuthenticationRequired(true)
            if (android.os.Build.VERSION.SDK_INT >= 30) b.setUserAuthenticationParameters(SECONDS, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
            else @Suppress("DEPRECATION") b.setUserAuthenticationValidityDurationSeconds(SECONDS)
        }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(b.build()) }.generateKey()
    }

    /** Null when nothing was saved yet. */
    @Synchronized
    fun read(): ByteArray? {
        if (!file.exists()) return null
        try {
            val b = file.readBytes()
            require(b.size >= head.size + 28 && b.copyOf(head.size).contentEquals(head))
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(false) ?: throw Broken(), GCMParameterSpec(128, b, head.size, 12))
            c.updateAAD(head)
            return c.doFinal(b, head.size + 12, b.size - head.size - 12)
        } catch (e: UserNotAuthenticatedException) {
            throw Locked()
        } catch (e: Exception) {
            // The reason only: never anything from inside the file.
            android.util.Log.w("Rota", "${file.name} can't be opened: ${e.javaClass.simpleName}")
            throw Broken()
        }
    }

    @Synchronized
    fun write(plain: ByteArray) {
        check(!App.isPrivateProcess)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        try { c.init(Cipher.ENCRYPT_MODE, key(true)) } catch (e: UserNotAuthenticatedException) { throw Locked() }
        c.updateAAD(head)
        val body = c.doFinal(plain)
        // Written beside the old file and swapped in, so a power cut can't lose anything.
        val tmp = File(file.path + ".yeni")
        FileOutputStream(tmp).use { o ->
            o.write(head)
            o.write(c.iv)
            o.write(body)
            o.fd.sync()
        }
        if (!tmp.renameTo(file)) throw java.io.IOException("rename")
    }

    /** Starts empty; the file that can't be opened is kept beside it. */
    @Synchronized
    fun restart() {
        file.renameTo(File(file.path + ".bozuk" + System.currentTimeMillis()))
        // The key stays when it still works: the old file might be readable again one day.
        try {
            Cipher.getInstance("AES/GCM/NoPadding").init(Cipher.ENCRYPT_MODE, key(true))
        } catch (e: UserNotAuthenticatedException) {
            return
        } catch (e: Exception) {
            dropKey()
        }
    }

    private fun dropKey() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)

    /** Gone for good, key included: what an old copy of the file holds can't be read by anybody any more. */
    @Synchronized
    fun shred() {
        file.delete()
        dropKey()
    }

    private companion object { const val SECONDS = 60 }
}

/**
 * Saved logins, encrypted as a whole (names of sites included).
 * The private window can read them, but never writes.
 */
object Vault {
    private val locker by lazy { Locker("kasa.bin", "rota-kasa", "ROTAKASA1") }
    private var cache: List<Login>? = null
    private var stamp = 0L

    /** Everything in the vault. Throws [Locker.Broken] when the file is there but can't be opened. */
    @Synchronized
    fun all(): List<Login> {
        cache?.let { if (stamp == locker.file.lastModified()) return it }
        val at = locker.file.lastModified()
        val b = locker.read() ?: return emptyList()
        val list = try {
            val a = JSONArray(String(b))
            (0 until a.length()).map { i -> a.getJSONObject(i).let { Login(it.getString("id"), it.getString("o"), it.getString("u"), it.getString("p"), it.optLong("c"), it.optLong("t")) } }
        } catch (e: org.json.JSONException) {
            throw Locker.Broken()
        }
        cache = list
        stamp = at
        return list
    }

    @Synchronized
    private fun write(list: List<Login>) {
        val a = JSONArray()
        for (l in list) a.put(JSONObject().put("id", l.id).put("o", l.origin).put("u", l.user).put("p", l.pass).put("c", l.created).put("t", l.used))
        locker.write(a.toString().toByteArray())
        cache = list
        stamp = locker.file.lastModified()
    }

    private fun id() = java.util.UUID.randomUUID().toString()

    fun of(origin: String): List<Login> = all().filter { it.origin == origin }.sortedByDescending { it.used }

    /** "same", "update" (known name, other password) or "new". */
    fun compare(origin: String, user: String, pass: String): String {
        val hit = all().firstOrNull { it.origin == origin && it.user == user } ?: return "new"
        return if (hit.pass == pass) "same" else "update"
    }

    @Synchronized fun save(origin: String, user: String, pass: String) = write(Secrets.merge(all(), origin, user, pass, System.currentTimeMillis(), id()))
    @Synchronized fun remove(id: String) = write(all().filter { it.id != id })
    @Synchronized fun put(l: Login) = write(all().filter { it.id != l.id } + l)

    @Synchronized
    fun used(id: String) {
        if (App.isPrivateProcess) return
        write(all().map { if (it.id == id) Login(it.id, it.origin, it.user, it.pass, it.created, System.currentTimeMillis()) else it })
    }

    @Synchronized
    fun add(list: List<Triple<String, String, String>>): Int {
        var all = all()
        val now = System.currentTimeMillis()
        for ((o, u, p) in list) all = Secrets.merge(all, o, u, p, now, id())
        write(all)
        return list.size
    }

    @Synchronized
    fun restart() {
        locker.restart()
        cache = null
    }

    /** Nothing readable stays in memory while Rota is in the background. */
    @Synchronized
    fun forget() { cache = null }
}
