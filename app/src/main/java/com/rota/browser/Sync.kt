package com.rota.browser

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class PcTab(val title: String, val url: String)
class Pc(val name: String, val address: String, val tabs: List<PcTab>, val newMarks: Int)

/**
 * Talks to Rota on the computer (src/main/lan.js) over the home network. Both sides make the same key
 * from the pairing code; everything is AES-256-GCM encrypted and no server is involved. The phone only
 * asks, it never listens for connections.
 */
object Sync {
    const val HTTP_PORT = 47870
    const val UDP_PORT = 47871

    val paired get() = Prefs.syncKey.isNotEmpty()

    fun pair(code: String): Boolean {
        val clean = code.uppercase(java.util.Locale.ROOT).replace("İ", "I").filter { it in 'A'..'Z' || it in '0'..'9' }
        if (clean.length < 8) return false
        Prefs.syncKey = scrypt(clean.toByteArray(), "rota-lan-sync-v1".toByteArray(), 16384, 8, 1, 32).joinToString("") { "%02x".format(it) }
        return true
    }

    fun unpair() {
        Prefs.syncKey = ""
        Prefs.syncHost = ""
    }

    private fun key() = Prefs.syncKey.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun group(key: ByteArray) = MessageDigest.getInstance("SHA-256").run { update(key); update("rota-group".toByteArray()); digest() }.joinToString("") { "%02x".format(it) }.substring(0, 16)

    // Layout on the wire: 12 byte nonce, 16 byte tag, text. (Java puts the tag last.)
    fun seal(text: String, key: ByteArray): String {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)) }.doFinal(text.toByteArray())
        val n = c.size - 16
        return Base64.encodeToString(iv + c.copyOfRange(n, c.size) + c.copyOf(n), Base64.NO_WRAP)
    }

    fun open(b64: String, key: ByteArray): String {
        val b = Base64.decode(b64, Base64.DEFAULT)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, b, 0, 12)) }
        return String(c.doFinal(b.copyOfRange(28, b.size) + b.copyOfRange(12, 28)))
    }

    private fun deviceId() = Prefs.deviceId.ifEmpty { ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }.also { Prefs.deviceId = it } }

    /** Sends our tabs and bookmarks, takes the computer's. Throws when it can't be reached. */
    fun with(address: String, tabs: List<PcTab>): Pc {
        val key = key()
        val me = JSONObject().put("device", deviceId()).put("name", Build.MODEL ?: "Android").put("port", 0)
            .put("tabs", JSONArray().apply { tabs.take(300).forEach { put(JSONObject().put("title", it.title).put("url", it.url)) } })
            .put("bookmarks", JSONArray().apply { Db.it.bookmarks().take(5000).forEach { put(JSONObject().put("url", it.url).put("title", it.title).put("folder", it.folder ?: JSONObject.NULL)) } })
        val host = if (address.contains(':')) address else "$address:$HTTP_PORT"
        val c = URL("http://$host/sync").openConnection() as HttpURLConnection
        c.connectTimeout = 4000
        c.readTimeout = 9000
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "text/plain")
        c.outputStream.use { it.write(JSONObject().put("g", group(key)).put("p", seal(me.toString(), key)).toString().toByteArray()) }
        if (c.responseCode == 403) throw SecurityException("other code")
        if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
        val o = JSONObject(open(c.inputStream.bufferedReader().use { it.readText() }, key))
        var n = 0
        o.optJSONArray("bookmarks")?.let { a ->
            for (i in 0 until a.length()) {
                val b = a.getJSONObject(i)
                val u = b.optString("url")
                val folder = b.optString("folder").takeIf { it.isNotEmpty() && it != "null" }
                if (Urls.isWeb(u) && Db.it.addBookmark(u, b.optString("title"), folder ?: t("Bilgisayar"))) n++
            }
        }
        val list = o.optJSONArray("tabs") ?: JSONArray()
        Prefs.syncHost = host
        return Pc(o.optString("name", "Rota"), host, (0 until list.length()).map { list.getJSONObject(it) }.map { PcTab(it.optString("title").ifEmpty { it.optString("url") }, it.optString("url")) }.filter { Urls.isWeb(it.url) }, n)
    }

    /** Waits for the computer's call on the network (it calls every 30 seconds). */
    fun find(ctx: Context, stop: () -> Boolean): String? {
        val g = group(key())
        val lock = ctx.applicationContext.getSystemService(WifiManager::class.java).createMulticastLock("rota").apply { setReferenceCounted(false); acquire() }
        try {
            DatagramSocket(null).use { s ->
                s.reuseAddress = true
                s.bind(InetSocketAddress(UDP_PORT))
                s.soTimeout = 1000
                val end = System.currentTimeMillis() + 36000
                val p = DatagramPacket(ByteArray(2048), 2048)
                while (System.currentTimeMillis() < end && !stop()) {
                    try {
                        p.length = 2048
                        s.receive(p)
                        val m = JSONObject(String(p.data, 0, p.length))
                        if (m.optInt("rota") == 1 && m.optString("g") == g) return "${p.address.hostAddress}:${m.optInt("port", HTTP_PORT)}"
                    } catch (e: SocketTimeoutException) {
                        continue
                    } catch (e: org.json.JSONException) {
                        continue
                    }
                }
            }
        } finally {
            lock.release()
        }
        return null
    }

    // ---------------------------------------------------------------- scrypt (RFC 7914), as Node's crypto.scryptSync
    fun scrypt(pass: ByteArray, salt: ByteArray, n: Int, r: Int, p: Int, len: Int): ByteArray {
        val b = pbkdf2(pass, salt, p * 128 * r)
        val x = IntArray(32 * r)
        val v = IntArray(32 * r * n)
        val y = IntArray(32 * r)
        for (i in 0 until p) {
            val o = i * 128 * r
            for (k in x.indices) x[k] = (b[o + k * 4].toInt() and 255) or (b[o + k * 4 + 1].toInt() and 255 shl 8) or (b[o + k * 4 + 2].toInt() and 255 shl 16) or (b[o + k * 4 + 3].toInt() shl 24)
            for (k in 0 until n) {
                System.arraycopy(x, 0, v, k * x.size, x.size)
                blockMix(x, y, r)
            }
            for (k in 0 until n) {
                val j = (x[(2 * r - 1) * 16] and (n - 1)) * x.size
                for (q in x.indices) x[q] = x[q] xor v[j + q]
                blockMix(x, y, r)
            }
            for (k in x.indices) for (q in 0..3) b[o + k * 4 + q] = (x[k] ushr (8 * q)).toByte()
        }
        return pbkdf2(pass, b, len)
    }

    private fun pbkdf2(pass: ByteArray, salt: ByteArray, len: Int): ByteArray { // one round
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(pass, "HmacSHA256")) }
        val out = ByteArray(len)
        var at = 0
        var i = 1
        while (at < len) {
            mac.update(salt)
            val h = mac.doFinal(byteArrayOf((i ushr 24).toByte(), (i ushr 16).toByte(), (i ushr 8).toByte(), i.toByte()))
            val c = minOf(h.size, len - at)
            System.arraycopy(h, 0, out, at, c)
            at += c
            i++
        }
        return out
    }

    private fun blockMix(b: IntArray, y: IntArray, r: Int) {
        val t = b.copyOfRange((2 * r - 1) * 16, 2 * r * 16)
        for (i in 0 until 2 * r) {
            for (k in 0..15) t[k] = t[k] xor b[i * 16 + k]
            salsa(t)
            System.arraycopy(t, 0, y, (if (i % 2 == 0) i / 2 else r + i / 2) * 16, 16)
        }
        System.arraycopy(y, 0, b, 0, b.size)
    }

    private fun salsa(b: IntArray) {
        val x = b.copyOf()
        fun q(a: Int, c: Int, d: Int, s: Int) { x[a] = x[a] xor Integer.rotateLeft(x[c] + x[d], s) }
        repeat(4) {
            q(4, 0, 12, 7); q(8, 4, 0, 9); q(12, 8, 4, 13); q(0, 12, 8, 18)
            q(9, 5, 1, 7); q(13, 9, 5, 9); q(1, 13, 9, 13); q(5, 1, 13, 18)
            q(14, 10, 6, 7); q(2, 14, 10, 9); q(6, 2, 14, 13); q(10, 6, 2, 18)
            q(3, 15, 11, 7); q(7, 3, 15, 9); q(11, 7, 3, 13); q(15, 11, 7, 18)
            q(1, 0, 3, 7); q(2, 1, 0, 9); q(3, 2, 1, 13); q(0, 3, 2, 18)
            q(6, 5, 4, 7); q(7, 6, 5, 9); q(4, 7, 6, 13); q(5, 4, 7, 18)
            q(11, 10, 9, 7); q(8, 11, 10, 9); q(9, 8, 11, 13); q(10, 9, 8, 18)
            q(12, 15, 14, 7); q(13, 12, 15, 9); q(14, 13, 12, 13); q(15, 14, 13, 18)
        }
        for (i in 0..15) b[i] += x[i]
    }
}
