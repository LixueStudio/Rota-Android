// WireGuard arithmetic against published values and the JDK; with "SERVER PORT keys.json" also against a real server.
import com.rota.browser.*
import java.net.*
import java.nio.ByteBuffer
import java.util.Base64

private var bad = 0
private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
private fun eq(n: String, a: Any?, b: Any?) { if (a != b) { bad++; println("FAIL $n: $a (expected $b)") } }

private fun jdk(priv: ByteArray, pub: ByteArray): ByteArray {
    val f = java.security.KeyFactory.getInstance("XDH")
    val s = java.security.spec.NamedParameterSpec.X25519
    val u = java.math.BigInteger(1, pub.copyOf().also { it[31] = (it[31].toInt() and 127).toByte() }.reversedArray())
    return javax.crypto.KeyAgreement.getInstance("XDH").run { init(f.generatePrivate(java.security.spec.XECPrivateKeySpec(s, priv))); doPhase(f.generatePublic(java.security.spec.XECPublicKeySpec(s, u)), true); generateSecret() }
}

private fun sum(b: ByteArray, from: Int, n: Int, seed: Int = 0): Int {
    var s = seed
    for (i in 0 until n) s += (b[from + i].toInt() and 255) shl (if (i % 2 == 0) 8 else 0)
    while (s > 0xffff) s = (s and 0xffff) + (s shr 16)
    return s.inv() and 0xffff
}

private fun ping(seq: Int, size: Int): ByteArray {
    val b = ByteBuffer.allocate(28 + size)
    b.put(0x45).put(0).putShort((28 + size).toShort()).putInt(0).put(64).put(1).putShort(0).put(byteArrayOf(10, 66, 0, 2)).put(byteArrayOf(10, 66, 0, 1))
    b.put(8).put(0).putShort(0).putShort(77).putShort(seq.toShort())
    repeat(size) { b.put(it.toByte()) }
    b.putShort(10, sum(b.array(), 0, 20).toShort())
    b.putShort(22, sum(b.array(), 20, 8 + size).toShort())
    return b.array()
}

fun main(a: Array<String>) {
    eq("blake2s", hex(WgCrypto.blake2s(32, null, "abc".toByteArray())), "508c5e8c327c14e2e1a72ba34eeb452f37458b209ed63a294d999b4c86675982")
    eq("blake2s empty", hex(WgCrypto.blake2s(32, null, ByteArray(0))), "69217a3079908094e11121d042354a7c1f55b6482ca1a51e1b250dfd1ed0eef9")
    eq("blake2s key", hex(WgCrypto.blake2s(32, ByteArray(32) { it.toByte() }, ByteArray(0))), "48a8997da407876b3d79c0d92325ad3b89cbb754d86ab71aee047ad345fd2c49")
    eq("blake2s key 255", hex(WgCrypto.blake2s(32, ByteArray(32) { it.toByte() }, ByteArray(255) { it.toByte() })), "3fb735061abc519dfe979e54c1ee5bfad0a9d858b3315bad34bde999efd724dd")
    eq("x25519 rfc", hex(WgCrypto.x25519(hex("a546e36bf0527c9d3b16154b82465edd62144c0ac1fc5a18506a2244ba449ac4"), hex("e6db6867583030db3594c1a424b15f7c726624ec26b3353b10a903a6d0ab1c4c"))), "c3da55379de9c6908e94ea4df28d084f32eccf03491c71f754b4075577a28552")
    val r = java.util.Random(5)
    repeat(300) { val x = ByteArray(32).also { r.nextBytes(it) }; val y = WgCrypto.public(ByteArray(32).also { r.nextBytes(it) }); eq("x25519 jdk", hex(WgCrypto.x25519(x, y)), hex(jdk(x, y))) }
    // draft-irtf-cfrg-xchacha A.3.1
    val aad = hex("50515253c0c1c2c3c4c5c6c7"); val xk = hex("808182838485868788898a8b8c8d8e8f909192939495969798999a9b9c9d9e9f"); val xn = hex("404142434445464748494a4b4c4d4e4f5051525354555657")
    val ct = hex("bd6d179d3e83d43b9576579493c0e939572a1700252bfaccbed2902c21396cbb731c7f1b0b4aa6440bf3a82f4eda7e39ae64c6708c54c216cb96b72e1213b4522f8c9ba40db5d945b11b69b982c1bb9e3f3fac2bc369488f76b2383565d3fff921f9664c97637da9768812f615c68b13b52ec0875924c1c7987947deafd8780acf49")
    eq("xchacha", WgCrypto.openX(xk, xn, ct, aad)?.let { String(it) }, "Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, sunscreen would be it.")
    eq("xchacha forged", WgCrypto.openX(xk, xn, ct.also { it[3] = 1 }, aad), null)
    // the file
    val k = Base64.getEncoder().encodeToString(ByteArray(32) { 7 })
    val good = "[Interface]\nPrivateKey = $k\nAddress = 10.2.0.2/32, fd00::2/128\nDNS = 10.2.0.1, evil.example\n# not\n[Peer]\nPublicKey=$k\nAllowedIPs = 0.0.0.0/0, ::/0\nEndpoint = 1.2.3.4:51820\n"
    WgConfig.parse(good).let { eq("conf", listOf(it.addresses.size, it.dns, it.host, it.port, it.full, it.mtu), listOf(2, listOf("10.2.0.1"), "1.2.3.4", 51820, true, 1280)) }
    eq("conf v6", WgConfig.parse(good.replace("1.2.3.4:51820", "[2001:db8::1]:99")).host, "2001:db8::1")
    for ((n, t) in mapOf("empty" to "", "html" to "<html>=</html>", "no key" to good.replace("PrivateKey", "X"), "short key" to good.replace(k, "AAAA"), "port" to good.replace("51820", "99999"), "host" to good.replace("1.2.3.4", "a b;c"), "range" to good.replace("/0", "/99"), "name as range" to good.replace("0.0.0.0/0", "evil.example/0")))
        eq("conf $n", try { WgConfig.parse(t); "taken" } catch (e: WgConfig.Wrong) { "refused" }, "refused")
    eq("cidr", listOf(Cidr.of("10.1.0.0/16")!!.has(byteArrayOf(10, 1, 9, 9)), Cidr.of("10.1.0.0/16")!!.has(byteArrayOf(10, 2, 9, 9)), Cidr.of("10.1.2.3/20")!!.start().text), listOf(true, false, "10.1.0.0/20"))

    if (a.size == 3) {
        val j = java.io.File(a[2]).readText(); fun g(x: String) = Regex("\"$x\": *\"([^\"]+)").find(j)!!.groupValues[1]
        val conf = WgConfig.parse("[Interface]\nPrivateKey=${g("cpriv")}\nAddress=10.66.0.2/32\n[Peer]\nPublicKey=${g("spub")}\nPresharedKey=${g("psk")}\nAllowedIPs=0.0.0.0/0\nEndpoint=${a[0]}:${a[1]}\n")
        val sock = DatagramSocket().apply { soTimeout = 1500 }
        val to = InetSocketAddress(a[0], a[1].toInt())
        var got = 0; var skew = 0L; val wire = ArrayList<ByteArray>()
        val t = WgTunnel(conf, { b, n -> sock.send(DatagramPacket(b, n, to)) }, { b, o, n -> if (b[o + 20].toInt() == 0 && sum(b, o + 20, n - 20) == 0) got++ }, { System.nanoTime() / 1000000 + skew })
        fun drain() { val b = ByteArray(2000); try { while (true) { val p = DatagramPacket(b, b.size); sock.receive(p); wire.add(b.copyOf(p.length)); t.fromWire(b, p.length) } } catch (e: SocketTimeoutException) {} }
        repeat(20) { i -> ping(i, 40 + i * 50).let { t.fromPhone(it, it.size) }; if (i == 0) { val b = ByteArray(2000); val p = DatagramPacket(b, 2000); sock.receive(p); t.fromWire(b, p.length) } }
        drain()
        eq("20 pings through the real server", got, 20); eq("alive", t.alive, true)
        got = 0; wire.filter { it[0].toInt() == 4 }.forEach { t.fromWire(it, it.size) }
        eq("replayed packets", got, 0)
        wire.filter { it[0].toInt() == 4 }.forEach { w -> w[20] = (w[20].toInt() xor 1).toByte(); t.fromWire(w, w.size) }
        eq("changed packets", got, 0)
        for (n in 0..200) t.fromWire(ByteArray(n).also { r.nextBytes(it); if (n > 3) { it[0] = (n % 5).toByte(); it[1] = 0; it[2] = 0; it[3] = 0 } }, n)
        skew = 125000; ping(50, 100).let { t.fromPhone(it, it.size) }; val was = t.agreed; Thread.sleep(20); drain()
        eq("new keys after two minutes", t.agreed > was, true); ping(51, 100).let { t.fromPhone(it, it.size) }; drain(); eq("pings with old and new keys", got, 2)
        skew = 500000; eq("old connection isn't used", t.alive, false); ping(52, 100).let { t.fromPhone(it, it.size) }; drain(); eq("comes back by itself", got, 3)
        val wrong = WgTunnel(WgConfig.parse("[Interface]\nPrivateKey=${g("cpriv")}\nAddress=10.66.0.2/32\n[Peer]\nPublicKey=${g("cpub")}\nPresharedKey=${g("psk")}\nAllowedIPs=0.0.0.0/0\nEndpoint=${a[0]}:${a[1]}\n"), { b, n -> sock.send(DatagramPacket(b, n, to)) }, { _, _, _ -> got++ })
        wrong.start(); val b = ByteArray(2000); try { val p = DatagramPacket(b, 2000); sock.receive(p); wrong.fromWire(b, p.length) } catch (e: SocketTimeoutException) {}
        eq("wrong server key", wrong.alive, false)
        println("real server: rx ${t.rx} tx ${t.tx}")
    }
    println("wireguard: " + if (bad == 0) "all ok" else "$bad FAILED")
    if (bad > 0) System.exit(1)
}
