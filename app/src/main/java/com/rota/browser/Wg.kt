package com.rota.browser

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.ArrayDeque
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The arithmetic WireGuard is made of (www.wireguard.com/protocol). ChaCha20-Poly1305 is the phone's own;
 * BLAKE2s and Curve25519 aren't offered by every Android version, so they are written out here and checked
 * against the published test values, the JDK and the Linux kernel (tools/WgTest.kt).
 */
object WgCrypto {
    private val IV = intArrayOf(0x6A09E667, 0xBB67AE85.toInt(), 0x3C6EF372, 0xA54FF53A.toInt(), 0x510E527F, 0x9B05688C.toInt(), 0x1F83D9AB, 0x5BE0CD19)
    private val SIGMA = arrayOf(
        intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15), intArrayOf(14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3),
        intArrayOf(11, 8, 12, 0, 5, 2, 15, 13, 10, 14, 3, 6, 7, 1, 9, 4), intArrayOf(7, 9, 3, 1, 13, 12, 11, 14, 2, 6, 5, 10, 4, 0, 15, 8),
        intArrayOf(9, 0, 5, 7, 2, 4, 10, 15, 14, 1, 11, 12, 6, 8, 3, 13), intArrayOf(2, 12, 6, 10, 0, 11, 8, 3, 4, 13, 7, 5, 15, 14, 1, 9),
        intArrayOf(12, 5, 1, 15, 14, 13, 4, 10, 0, 7, 6, 3, 9, 2, 8, 11), intArrayOf(13, 11, 7, 14, 12, 1, 3, 9, 5, 0, 15, 4, 8, 6, 2, 10),
        intArrayOf(6, 15, 14, 9, 11, 3, 0, 8, 12, 2, 13, 7, 1, 4, 10, 5), intArrayOf(10, 2, 8, 4, 7, 6, 1, 5, 15, 11, 9, 14, 3, 12, 13, 0),
    )

    /** BLAKE2s (RFC 7693) over the parts one after the other. */
    fun blake2s(size: Int, key: ByteArray?, vararg parts: ByteArray): ByteArray {
        val h = IV.copyOf()
        h[0] = h[0] xor 0x01010000 xor ((key?.size ?: 0) shl 8) xor size
        val data = ByteArray((if (key != null) 64 else 0) + parts.sumOf { it.size })
        var p = 0
        if (key != null) { key.copyInto(data); p = 64 }
        for (x in parts) { x.copyInto(data, p); p += x.size }
        val m = IntArray(16)
        val v = IntArray(16)
        val block = ByteArray(64)
        var at = 0
        do {
            val n = minOf(64, data.size - at)
            block.fill(0)
            data.copyInto(block, 0, at, at + n)
            at += n
            val bb = ByteBuffer.wrap(block).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0..15) m[i] = bb.getInt(i * 4)
            for (i in 0..7) { v[i] = h[i]; v[i + 8] = IV[i] }
            v[12] = v[12] xor at
            if (at >= data.size) v[14] = v[14].inv()
            for (s in SIGMA) {
                fun g(a: Int, b: Int, c: Int, d: Int, x: Int, y: Int) {
                    v[a] = v[a] + v[b] + m[s[x]]; v[d] = Integer.rotateRight(v[d] xor v[a], 16)
                    v[c] = v[c] + v[d]; v[b] = Integer.rotateRight(v[b] xor v[c], 12)
                    v[a] = v[a] + v[b] + m[s[y]]; v[d] = Integer.rotateRight(v[d] xor v[a], 8)
                    v[c] = v[c] + v[d]; v[b] = Integer.rotateRight(v[b] xor v[c], 7)
                }
                g(0, 4, 8, 12, 0, 1); g(1, 5, 9, 13, 2, 3); g(2, 6, 10, 14, 4, 5); g(3, 7, 11, 15, 6, 7)
                g(0, 5, 10, 15, 8, 9); g(1, 6, 11, 12, 10, 11); g(2, 7, 8, 13, 12, 13); g(3, 4, 9, 14, 14, 15)
            }
            for (i in 0..7) h[i] = h[i] xor v[i] xor v[i + 8]
        } while (at < data.size)
        val out = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        h.forEach { out.putInt(it) }
        return out.array().copyOf(size)
    }

    fun hash(vararg p: ByteArray) = blake2s(32, null, *p)
    fun mac(key: ByteArray, data: ByteArray) = blake2s(16, key, data)

    fun hmac(key: ByteArray, vararg data: ByteArray): ByteArray {
        val a = ByteArray(64) { (if (it < key.size) key[it].toInt() else 0).xor(0x36).toByte() }
        val b = ByteArray(64) { (if (it < key.size) key[it].toInt() else 0).xor(0x5c).toByte() }
        return hash(b, hash(a, *data))
    }

    fun kdf(n: Int, key: ByteArray, input: ByteArray): List<ByteArray> {
        val t0 = hmac(key, input)
        val out = ArrayList<ByteArray>()
        var last = ByteArray(0)
        for (i in 1..n) { last = hmac(t0, last, byteArrayOf(i.toByte())); out.add(last) }
        return out
    }

    // ---- Curve25519 after TweetNaCl: the same steps whatever the key is
    private fun carry(o: LongArray) {
        for (i in 0..15) {
            o[i] += 1L shl 16
            val c = o[i] shr 16
            if (i < 15) o[i + 1] += c - 1 else o[0] += 38 * (c - 1)
            o[i] -= c shl 16
        }
    }

    private fun swap(p: LongArray, q: LongArray, b: Long) {
        val c = (b - 1).inv()
        for (i in 0..15) { val t = c and (p[i] xor q[i]); p[i] = p[i] xor t; q[i] = q[i] xor t }
    }

    private fun mul(o: LongArray, a: LongArray, b: LongArray) {
        val t = LongArray(31)
        for (i in 0..15) for (j in 0..15) t[i + j] += a[i] * b[j]
        for (i in 0..14) t[i] += 38 * t[i + 16]
        t.copyInto(o, 0, 0, 16)
        carry(o); carry(o)
    }

    private fun add(o: LongArray, a: LongArray, b: LongArray) { for (i in 0..15) o[i] = a[i] + b[i] }
    private fun sub(o: LongArray, a: LongArray, b: LongArray) { for (i in 0..15) o[i] = a[i] - b[i] }

    fun x25519(scalar: ByteArray, point: ByteArray): ByteArray {
        val z = scalar.copyOf(32)
        z[0] = (z[0].toInt() and 248).toByte()
        z[31] = (z[31].toInt() and 127 or 64).toByte()
        val x = LongArray(16) { (point[2 * it].toLong() and 255) or ((point[2 * it + 1].toLong() and 255) shl 8) }
        x[15] = x[15] and 0x7fff
        val a = LongArray(16); val b = x.copyOf(); val c = LongArray(16); val d = LongArray(16); val e = LongArray(16); val f = LongArray(16)
        val k = LongArray(16).also { it[0] = 0xDB41; it[1] = 1 }
        a[0] = 1; d[0] = 1
        for (i in 254 downTo 0) {
            val r = (z[i shr 3].toInt() shr (i and 7) and 1).toLong()
            swap(a, b, r); swap(c, d, r)
            add(e, a, c); sub(a, a, c); add(c, b, d); sub(b, b, d)
            mul(d, e, e); mul(f, a, a); mul(a, c, a); mul(c, b, e)
            add(e, a, c); sub(a, a, c); mul(b, a, a); sub(c, d, f)
            mul(a, c, k); add(a, a, d); mul(c, c, a); mul(a, d, f)
            mul(d, b, x); mul(b, e, e)
            swap(a, b, r); swap(c, d, r)
        }
        // a / c
        val inv = c.copyOf()
        for (i in 253 downTo 0) { mul(inv, inv, inv); if (i != 2 && i != 4) mul(inv, inv, c) }
        mul(a, a, inv)
        carry(a); carry(a); carry(a)
        val m = LongArray(16)
        repeat(2) {
            m[0] = a[0] - 0xffed
            for (i in 1..14) { m[i] = a[i] - 0xffff - (m[i - 1] shr 16 and 1); m[i - 1] = m[i - 1] and 0xffff }
            m[15] = a[15] - 0x7fff - (m[14] shr 16 and 1)
            val borrow = m[15] shr 16 and 1
            m[14] = m[14] and 0xffff
            swap(a, m, 1 - borrow)
        }
        return ByteArray(32) { (a[it / 2] shr (8 * (it % 2))).toByte() }
    }

    fun public(private: ByteArray) = x25519(private, ByteArray(32).also { it[0] = 9 })

    // ---- ChaCha20-Poly1305
    private val NAMES = listOf("ChaCha20/Poly1305/NoPadding", "ChaCha20-Poly1305")
    val available: Boolean by lazy { try { cipher(); true } catch (e: Exception) { false } } // Android 9 and later

    fun cipher(): Cipher {
        var bad: Exception? = null
        for (n in NAMES) try { return Cipher.getInstance(n) } catch (e: java.security.GeneralSecurityException) { bad = e }
        throw bad!!
    }

    private fun nonce(counter: Long) = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putInt(0).putLong(counter).array()

    fun seal(key: ByteArray, counter: Long, plain: ByteArray, aad: ByteArray): ByteArray =
        cipher().run { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(nonce(counter))); updateAAD(aad); doFinal(plain) }

    /** Null when the message isn't genuine. */
    fun open(key: ByteArray, counter: Long, sealed: ByteArray, aad: ByteArray): ByteArray? = openWith(key, nonce(counter), sealed, aad)

    private fun openWith(key: ByteArray, nonce: ByteArray, sealed: ByteArray, aad: ByteArray): ByteArray? = try {
        cipher().run { init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(nonce)); updateAAD(aad); doFinal(sealed) }
    } catch (e: java.security.GeneralSecurityException) {
        null
    }

    /** XChaCha20-Poly1305, used by "cookie" answers of a busy server. */
    fun openX(key: ByteArray, nonce24: ByteArray, sealed: ByteArray, aad: ByteArray): ByteArray? {
        val s = IntArray(16)
        val k = ByteBuffer.wrap(key).order(ByteOrder.LITTLE_ENDIAN)
        val n = ByteBuffer.wrap(nonce24).order(ByteOrder.LITTLE_ENDIAN)
        s[0] = 0x61707865; s[1] = 0x3320646e; s[2] = 0x79622d32; s[3] = 0x6b206574
        for (i in 0..7) s[4 + i] = k.getInt(i * 4)
        for (i in 0..3) s[12 + i] = n.getInt(i * 4)
        fun q(a: Int, b: Int, c: Int, d: Int) {
            s[a] += s[b]; s[d] = Integer.rotateLeft(s[d] xor s[a], 16); s[c] += s[d]; s[b] = Integer.rotateLeft(s[b] xor s[c], 12)
            s[a] += s[b]; s[d] = Integer.rotateLeft(s[d] xor s[a], 8); s[c] += s[d]; s[b] = Integer.rotateLeft(s[b] xor s[c], 7)
        }
        repeat(10) { q(0, 4, 8, 12); q(1, 5, 9, 13); q(2, 6, 10, 14); q(3, 7, 11, 15); q(0, 5, 10, 15); q(1, 6, 11, 12); q(2, 7, 8, 13); q(3, 4, 9, 14) }
        val sub = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0..3) sub.putInt(s[i])
        for (i in 12..15) sub.putInt(s[i])
        return openWith(sub.array(), ByteArray(4) + nonce24.copyOfRange(16, 24), sealed, aad)
    }
}

/** An address range like 10.0.0.0/8 or ::/0. */
class Cidr(val ip: ByteArray, val bits: Int) {
    val text: String get() = java.net.InetAddress.getByAddress(ip).hostAddress!! + "/" + bits

    fun has(a: ByteArray): Boolean {
        if (a.size != ip.size) return false
        for (i in 0 until bits) if ((a[i / 8].toInt() xor ip[i / 8].toInt()) shr (7 - i % 8) and 1 != 0) return false
        return true
    }

    /** The range's first address: Android refuses routes with more bits set. */
    fun start() = Cidr(ByteArray(ip.size) { i -> val keep = (bits - i * 8).coerceIn(0, 8); (ip[i].toInt() and (0xff00 shr keep)).toByte() }, bits)

    companion object {
        /** Only written-out addresses: a name here must never cause a question to the network. */
        fun of(s: String): Cidr? {
            val host = s.substringBefore('/').trim()
            if (!Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}|[0-9a-fA-F:.]*:[0-9a-fA-F:.]*").matches(host)) return null
            val ip = try { java.net.InetAddress.getByName(host).address } catch (e: Exception) { return null }
            val max = ip.size * 8
            val bits = if ('/' in s) s.substringAfter('/').trim().toIntOrNull() ?: return null else max
            return if (bits in 0..max) Cidr(ip, bits) else null
        }
    }
}

/** A WireGuard file (.conf), as every WireGuard program and provider writes it. */
class WgConfig(
    val privateKey: ByteArray, val addresses: List<Cidr>, val dns: List<String>, val mtu: Int,
    val serverKey: ByteArray, val shared: ByteArray, val allowed: List<Cidr>, val host: String, val port: Int, val keepalive: Int,
) {
    /** Everything goes through the VPN (some files are only for reaching an office network). */
    val full get() = allowed.any { it.bits == 0 && it.ip.size == 4 }

    class Wrong(message: String) : Exception(message)

    companion object {
        private fun key(s: String?): ByteArray? = try { java.util.Base64.getDecoder().decode(s?.trim() ?: return null).takeIf { it.size == 32 } } catch (e: IllegalArgumentException) { null }

        /** Throws [Wrong] with a sentence for the person. */
        fun parse(text: String): WgConfig {
            if (text.length > 60000) throw Wrong("Bu bir WireGuard dosyası değil")
            val me = HashMap<String, String>()
            val peers = ArrayList<HashMap<String, String>>()
            var into: HashMap<String, String>? = null
            for (raw in text.removePrefix("\uFEFF").lines()) {
                val l = raw.substringBefore('#').trim()
                if (l.equals("[Interface]", true)) into = me
                else if (l.equals("[Peer]", true)) into = HashMap<String, String>().also { peers.add(it) }
                else if ('=' in l) {
                    val k = l.substringBefore('=').trim().lowercase()
                    val v = l.substringAfter('=').trim()
                    into?.let { it[k] = if (k in setOf("address", "dns", "allowedips") && it[k] != null) it[k] + "," + v else v }
                }
            }
            if (me.isEmpty() || peers.isEmpty()) throw Wrong("Bu bir WireGuard dosyası değil")
            val p = peers[0]
            fun list(s: String?) = s.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val priv = key(me["privatekey"]) ?: throw Wrong("Dosyada özel anahtar (PrivateKey) yok ya da bozuk")
            val pub = key(p["publickey"]) ?: throw Wrong("Dosyada sunucu anahtarı (PublicKey) yok ya da bozuk")
            val shared = if (p["presharedkey"].isNullOrEmpty()) ByteArray(32) else key(p["presharedkey"]) ?: throw Wrong("Dosyadaki PresharedKey bozuk")
            val addr = list(me["address"]).map { Cidr.of(it) ?: throw Wrong("Dosyadaki adres (Address) okunamadı") }
            if (addr.isEmpty()) throw Wrong("Dosyada adres (Address) yok")
            val allowed = list(p["allowedips"]).map { Cidr.of(it) ?: throw Wrong("Dosyadaki AllowedIPs okunamadı") }
            if (allowed.isEmpty()) throw Wrong("Dosyada AllowedIPs yok")
            val m = Regex("^(?:\\[([0-9a-fA-F:.]+)]|([A-Za-z0-9._-]+)):(\\d{1,5})$").find(p["endpoint"].orEmpty()) ?: throw Wrong("Dosyada sunucu adresi (Endpoint) yok ya da bozuk")
            val port = m.groupValues[3].toInt()
            if (port !in 1..65535) throw Wrong("Dosyada sunucu adresi (Endpoint) yok ya da bozuk")
            return WgConfig(priv, addr, list(me["dns"]).filter { Cidr.of(it) != null && '/' !in it }, me["mtu"]?.toIntOrNull()?.coerceIn(1280, 1500) ?: 1280,
                pub, shared, allowed, m.groupValues[1].ifEmpty { m.groupValues[2] }, port, p["persistentkeepalive"]?.toIntOrNull()?.coerceIn(0, 600) ?: 0)
        }
    }
}

/**
 * One WireGuard connection as its client: makes the keys, renews them every two minutes, encrypts what comes
 * from the phone and checks what comes from the server. Knows nothing about Android or sockets.
 * [send] puts a packet on the wire, [deliver] hands a decrypted one to the phone. Times are in milliseconds.
 */
class WgTunnel(private val c: WgConfig, private val send: (ByteArray, Int) -> Unit, private val deliver: (ByteArray, Int, Int) -> Unit, private val now: () -> Long = { System.nanoTime() / 1000000 }) {
    /** Keys of one two-minute stretch. */
    private class Keys(val mine: Int, val theirs: Int, val out: SecretKeySpec, val inn: SecretKeySpec, val born: Long) {
        var counter = 0L
        private var top = -1L
        private val seen = LongArray(32) // the last 2048 numbers

        /** Every number counts once: a recorded packet that is played again is thrown away. */
        fun fresh(n: Long): Boolean = n >= 0 && (n > top || (top - n < 1984 && seen[(n shr 6 and 31).toInt()] shr (n and 63).toInt() and 1L == 0L))

        fun mark(n: Long) {
            if (n > top) {
                val from = top shr 6
                for (i in 1..minOf(32, (n shr 6) - from)) seen[(from + i and 31).toInt()] = 0
                top = n
            }
            val w = (n shr 6 and 31).toInt()
            seen[w] = seen[w] or (1L shl (n and 63).toInt())
        }
    }

    private class Hello(val index: Int, val priv: ByteArray, val chain: ByteArray, val hash: ByteArray, val mac1: ByteArray)

    private val rnd = SecureRandom()
    private val myPublic = WgCrypto.public(c.privateKey)
    private val sharedStatic = WgCrypto.x25519(c.privateKey, c.serverKey)
    private val macKey = WgCrypto.hash("mac1----".toByteArray(), c.serverKey)
    private val myMacKey = WgCrypto.hash("mac1----".toByteArray(), myPublic)
    private val cookieKey = WgCrypto.hash("cookie--".toByteArray(), c.serverKey)
    private var cookie: ByteArray? = null
    private var cookieAt = 0L
    private var hello: Hello? = null
    private var helloAt = 0L
    @Volatile private var trying = 0L // since when we have been asking without an answer; 0 = not asking
    private var cur: Keys? = null
    private var old: Keys? = null
    private val waiting = ArrayDeque<ByteArray>()
    private var lastSent = 0L // anything
    private var lastData = 0L // data that wants an answer, 0 = answered
    private var owe = 0L // data came in and we have said nothing since
    private val enc = WgCrypto.cipher()
    private val dec = WgCrypto.cipher()

    @Volatile var rx = 0L
        private set
    @Volatile var tx = 0L
        private set

    /** When the keys were last agreed; 0 = never. */
    @Volatile var agreed = 0L
        private set
    val asking: Long get() = trying
    fun quiet(ms: Long) = trying > 0 && now() - trying > ms

    /** True while the server answers. */
    @get:Synchronized val alive: Boolean get() = cur?.let { now() - it.born < REJECT } == true

    @Synchronized fun start() = greet(true)

    /** New way to the internet (Wi-Fi to mobile): say hello at once so the server learns our new address. */
    @Synchronized fun moved() { if (cur != null || trying > 0) greet(true) }

    private fun greet(force: Boolean = false) {
        val t = now()
        if (!force && helloAt > 0 && t - helloAt < RETRY) return
        if (trying == 0L) trying = t
        val e = ByteArray(32).also { rnd.nextBytes(it) }
        val ePub = WgCrypto.public(e)
        var ck = WgCrypto.hash("Noise_IKpsk2_25519_ChaChaPoly_BLAKE2s".toByteArray())
        var h = WgCrypto.hash(ck, "WireGuard v1 zx2c4 Jason@zx2c4.com".toByteArray())
        h = WgCrypto.hash(h, c.serverKey)
        ck = WgCrypto.kdf(1, ck, ePub)[0]
        h = WgCrypto.hash(h, ePub)
        var k = WgCrypto.kdf(2, ck, WgCrypto.x25519(e, c.serverKey))
        val who = WgCrypto.seal(k[1], 0, myPublic, h)
        h = WgCrypto.hash(h, who)
        k = WgCrypto.kdf(2, k[0], sharedStatic)
        val ms = System.currentTimeMillis()
        val stamp = ByteBuffer.allocate(12).putLong((1L shl 62) + 10 + ms / 1000).putInt((ms % 1000).toInt() * 1000000).array()
        val time = WgCrypto.seal(k[1], 0, stamp, h)
        h = WgCrypto.hash(h, time)
        val index = rnd.nextInt()
        val m = ByteBuffer.allocate(148).order(ByteOrder.LITTLE_ENDIAN)
        m.putInt(1).putInt(index).put(ePub).put(who).put(time)
        val mac1 = WgCrypto.mac(macKey, m.array().copyOf(116))
        m.put(mac1)
        cookie?.takeIf { t - cookieAt < 120000 }?.let { m.put(WgCrypto.mac(it, m.array().copyOf(132))) }
        hello = Hello(index, e, k[0], h, mac1)
        helloAt = t
        out(m.array(), 148)
    }

    private fun out(b: ByteArray, n: Int) {
        lastSent = now()
        tx += n
        send(b, n)
    }

    /** A packet from the wire. Anything that isn't provably from the server changes nothing. */
    fun fromWire(b: ByteArray, n: Int) {
        if (n < 32) return
        val m = ByteBuffer.wrap(b, 0, n).order(ByteOrder.LITTLE_ENDIAN)
        when (m.getInt(0)) {
            2 -> if (n == 92) answer(b, m)
            3 -> if (n == 64) synchronized(this) {
                val h = hello ?: return
                if (m.getInt(4) != h.index) return
                cookie = WgCrypto.openX(cookieKey, b.copyOfRange(8, 32), b.copyOfRange(32, 64), h.mac1) ?: return
                cookieAt = now()
            }
            4 -> data(b, n, m)
        }
    }

    @Synchronized
    private fun answer(b: ByteArray, m: ByteBuffer) {
        val s = hello ?: return
        if (m.getInt(8) != s.index || !MessageDigest.isEqual(WgCrypto.mac(myMacKey, b.copyOf(60)), b.copyOfRange(60, 76))) return
        val eR = b.copyOfRange(12, 44)
        val d1 = WgCrypto.x25519(s.priv, eR)
        val d2 = WgCrypto.x25519(c.privateKey, eR)
        if (d1.all { it.toInt() == 0 } || d2.all { it.toInt() == 0 }) return
        var ck = WgCrypto.kdf(1, s.chain, eR)[0]
        var h = WgCrypto.hash(s.hash, eR)
        ck = WgCrypto.kdf(1, ck, d1)[0]
        ck = WgCrypto.kdf(1, ck, d2)[0]
        val k = WgCrypto.kdf(3, ck, c.shared)
        h = WgCrypto.hash(h, k[1])
        WgCrypto.open(k[2], 0, b.copyOfRange(44, 60), h) ?: return
        val t = WgCrypto.kdf(2, k[0], ByteArray(0))
        rx += 92
        hello = null
        s.priv.fill(0)
        trying = 0
        old = cur
        cur = Keys(s.index, m.getInt(4), SecretKeySpec(t[0], "ChaCha20"), SecretKeySpec(t[1], "ChaCha20"), now())
        agreed = System.currentTimeMillis()
        lastData = 0
        // The server may only use the new keys after it has heard from us.
        if (waiting.isEmpty()) encrypt(EMPTY, 0)
        while (waiting.isNotEmpty()) waiting.poll()!!.let { encrypt(it, it.size) }
    }

    private fun data(b: ByteArray, n: Int, m: ByteBuffer) {
        val counter = m.getLong(8)
        val plain: ByteArray
        synchronized(this) {
            val k = listOf(cur, old).firstOrNull { it != null && it.mine == m.getInt(4) } ?: return
            if (now() - k.born > REJECT || !k.fresh(counter)) return
            plain = try {
                dec.init(Cipher.DECRYPT_MODE, k.inn, IvParameterSpec(iv(counter)))
                dec.doFinal(b, 16, n - 16)
            } catch (e: java.security.GeneralSecurityException) {
                return
            }
            k.mark(counter)
            rx += n
            lastData = 0
            if (plain.isNotEmpty() && owe == 0L) owe = now()
            if (k === cur && now() - k.born > REJECT - KEEP - RETRY) greet()
        }
        if (plain.size < 20) return
        // The packet's own length (the rest is padding), and only from addresses this server may speak for.
        val v = plain[0].toInt() shr 4 and 15
        val p = ByteBuffer.wrap(plain)
        val len = if (v == 4) p.getShort(2).toInt() and 0xffff else if (v == 6 && plain.size >= 40) (p.getShort(4).toInt() and 0xffff) + 40 else return
        if (len > plain.size || len < 20) return
        val from = if (v == 4) plain.copyOfRange(12, 16) else plain.copyOfRange(8, 24)
        if (c.allowed.none { it.has(from) }) return
        deliver(plain, 0, len)
    }

    private fun iv(n: Long) = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putInt(0).putLong(n).array()

    /** A packet from the phone. Without a connection it waits for one; it never goes out unencrypted. */
    @Synchronized
    fun fromPhone(b: ByteArray, n: Int) {
        val k = cur
        if (k == null || now() - k.born > REJECT) {
            if (waiting.size >= 128) waiting.poll()
            waiting.add(b.copyOf(n))
            greet()
            return
        }
        encrypt(b, n)
        if (lastData == 0L) lastData = now()
        if (now() - k.born > REKEY) greet()
    }

    private fun encrypt(b: ByteArray, n: Int) {
        val k = cur ?: return
        val pad = (n + 15) / 16 * 16
        val o = ByteArray(16 + pad + 16)
        val m = ByteBuffer.wrap(o).order(ByteOrder.LITTLE_ENDIAN)
        m.putInt(4).putInt(k.theirs).putLong(k.counter)
        b.copyInto(o, 16, 0, n)
        enc.init(Cipher.ENCRYPT_MODE, k.out, IvParameterSpec(iv(k.counter++)))
        enc.doFinal(o, 16, pad, o, 16)
        if (n > 0) owe = 0
        out(o, o.size)
        if (n == 0) owe = 0
    }

    /** To be called about once a second. True while something is going on that needs the next call soon. */
    @Synchronized
    fun tick(): Boolean {
        val t = now()
        if (trying > 0) {
            if (t - trying > GIVE_UP) { trying = 0; hello = null; waiting.clear() }
            else if (t - helloAt >= RETRY) greet(true)
        }
        val k = cur
        if (k != null && t - k.born > REJECT) { cur = null; old = null }
        if (cur != null) {
            if (owe > 0 && t - owe >= KEEP) encrypt(EMPTY, 0)
            if (lastData > 0 && t - lastData >= KEEP + RETRY) { lastData = 0; greet() }
            if (c.keepalive > 0 && t - lastSent >= c.keepalive * 1000L) encrypt(EMPTY, 0)
        } else if (c.keepalive > 0 && trying == 0L) greet()
        old?.let { if (t - it.born > REJECT) old = null }
        return trying > 0 || owe > 0 || lastData > 0
    }

    private companion object {
        val EMPTY = ByteArray(0)
        const val REKEY = 120000L
        const val REJECT = 180000L
        const val RETRY = 5000L
        const val KEEP = 10000L
        const val GIVE_UP = 90000L
    }
}
