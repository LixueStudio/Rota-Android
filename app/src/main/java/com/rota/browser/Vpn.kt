package com.rota.browser

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.util.UUID

/** A server the person has added: the text of its WireGuard file, encrypted on disk (it holds a private key). */
class VpnServer(val id: String, val name: String, val text: String)

object VpnServers {
    private val locker by lazy { Locker("vpn.bin", "rota-vpn", "ROTAVPN1") }

    fun all(): List<VpnServer> {
        val a = JSONArray(String(locker.read() ?: return emptyList()))
        return (0 until a.length()).map { i -> a.getJSONObject(i).let { VpnServer(it.getString("id"), it.getString("n"), it.getString("t")) } }
    }

    private fun write(l: List<VpnServer>) {
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("id", it.id).put("n", it.name).put("t", it.text)) }
        locker.write(a.toString().toByteArray())
    }

    fun add(name: String, text: String): VpnServer {
        val s = VpnServer(UUID.randomUUID().toString(), name.trim().take(60).ifEmpty { "VPN" }, text)
        write(all() + s)
        return s
    }

    fun rename(id: String, name: String) = write(all().map { if (it.id == id) VpnServer(id, name.trim().take(60).ifEmpty { it.name }, it.text) else it })
    fun remove(id: String) = write(all().filter { it.id != id })
    fun restart() = locker.restart()
    fun chosen(): VpnServer? = all().let { l -> l.firstOrNull { it.id == Prefs.vpnServer } ?: l.firstOrNull() }
}

/**
 * Rota's own VPN: a WireGuard client. Everything the phone (or only Rota) sends goes into the tunnel; while the
 * server doesn't answer it waits there and is never sent the open way.
 */
@SuppressLint("VpnServicePolicy")
class Vpn : VpnService() {
    @Volatile private var run: Run? = null
    /** Every start and stop counts one up: a start that was overtaken while it read its file does nothing any more. */
    private var turn = 0
    private val order = Any()

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == STOP) {
            off()
            return START_NOT_STICKY
        }
        // Started by us, by Android's own "always-on VPN" setting, or again after the system had closed us.
        front(t("Bağlanıyor…"))
        val mine = ++turn
        val old = run
        run = null
        io {
            old?.stop()
            val s = try { VpnServers.chosen() } catch (e: Exception) { null }
            val c = try { s?.let { WgConfig.parse(it.text) } } catch (e: WgConfig.Wrong) { null }
            ui { if (mine != turn) Unit else if (c == null) fail("Sunucu bilgisi okunamadı") else begin(s!!, c) }
        }
        return START_STICKY
    }

    private fun begin(s: VpnServer, c: WgConfig) {
        if (!WgCrypto.available) return fail(TOO_OLD)
        val b = Builder().setSession("Rota · ${s.name}").setMtu(c.mtu)
        var tunnel: ParcelFileDescriptor? = null
        try {
            c.addresses.forEach { b.addAddress(it.ip.address(), it.bits) }
            c.allowed.forEach { r -> r.start().let { b.addRoute(it.ip.address(), it.bits) } }
            // A file for everything but without its own name server would ask the home modem, which can't be reached from inside.
            (if (c.dns.isEmpty() && c.full) listOf("1.1.1.1", "9.9.9.9") else c.dns).forEach { b.addDnsServer(it) }
            if (Prefs.vpnScope == "rota") for (p in listOf(packageName, "com.android.providers.downloads")) try { b.addAllowedApplication(p) } catch (e: PackageManager.NameNotFoundException) { if (p == packageName) throw e }
            if (Build.VERSION.SDK_INT >= 29) b.setMetered(false)
            b.setConfigureIntent(open(this))
            val tun = b.establish() ?: return fail("Telefon VPN izni vermedi")
            tunnel = tun
            run?.stop()
            Run(tun, c, s.name).let { r -> run = r; r.start() }
            Prefs.vpnOn = true
            tell(this)
        } catch (e: Exception) {
            android.util.Log.w("Rota", "vpn: ${e.javaClass.simpleName}")
            // An open tunnel nobody reads from would swallow everything and look like a working VPN.
            if (run == null) try { tunnel?.close() } catch (x: java.io.IOException) { }
            fail("VPN kurulamadı")
        }
    }

    private fun fail(why: String) {
        off()
        set(State.OFF, why)
    }

    private fun off() {
        Prefs.vpnOn = false
        turn++
        synchronized(order) {
            run?.let { r -> io { r.stop() } }
            run = null
            set(State.OFF, "")
        }
        tell(this)
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Another VPN app took over, or the permission was taken back in the phone's settings. */
    override fun onRevoke() = ui { fail("Başka bir VPN açıldı ya da izin geri alındı") }

    override fun onDestroy() {
        turn++
        synchronized(order) {
            run?.let { r -> Thread { r.stop() }.start() }
            run = null
            if (state != State.OFF) set(State.OFF, "")
        }
        super.onDestroy()
    }

    private fun ByteArray.address() = java.net.InetAddress.getByAddress(this)

    // ---------------------------------------------------------------- the running connection
    private inner class Run(private val tun: ParcelFileDescriptor, private val c: WgConfig, private val name: String) {
        @Volatile private var on = true
        @Volatile private var sock: DatagramSocket? = null
        @Volatile private var to: InetSocketAddress? = null
        @Volatile private var under: Network? = null
        @Volatile private var lost = false
        private val nets = LinkedHashMap<Network, NetworkCapabilities>()
        private val cm = getSystemService(ConnectivityManager::class.java)
        private val out = FileOutputStream(tun.fileDescriptor)
        private val pipe = Os.pipe()
        private val wake = Object()
        private val began = System.nanoTime()
        private val wg = WgTunnel(c, ::send, { b, o, n -> try { out.write(b, o, n) } catch (e: java.io.IOException) { } })

        private val watcher = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: Network, k: NetworkCapabilities) { synchronized(nets) { nets[n] = k }; pick() }
            override fun onLost(n: Network) { synchronized(nets) { nets.remove(n) }; pick() }
        }

        /** Only the connection that counts may say how things are: one that is over must never say "protected". */
        private fun set(s: State, text: String) = synchronized(order) { if (on && run === this) this@Vpn.set(s, text) }

        fun start() {
            set(State.CONNECTING, name)
            val r = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
            cm.registerNetworkCallback(r, watcher)
            thread("rota-vpn-tun") { fromPhone() }
            thread("rota-vpn-net") { fromNet() }
            thread("rota-vpn-saat") { clock() }
        }

        private fun thread(n: String, f: () -> Unit) = Thread({ try { f() } catch (e: Exception) { if (on) android.util.Log.w("Rota", "vpn $n: ${e.javaClass.simpleName}") } }, n).start()

        /** The real way out: a working network before a not yet working one, cable and Wi-Fi before mobile. */
        private fun pick() {
            val best = synchronized(nets) {
                nets.entries.maxByOrNull { (_, k) ->
                    (if (k.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) 4 else 0) + (if (k.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) 2 else if (k.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) 1 else 0)
                }?.key
            }
            if (best == under) return
            under = best
            lost = best == null
            synchronized(wake) { fresh = true; wake.notifyAll() }
        }

        private var fresh = false

        /** A new socket on the network of now, and the server's address asked there. */
        private fun connect() {
            val n = under ?: return
            sock?.close()
            sock = null
            val ip = try { n.getAllByName(c.host) } catch (e: java.io.IOException) { set(State.PROBLEM, "Sunucunun adresi bulunamadı"); return }
            to = InetSocketAddress(ip.firstOrNull { it.address.size == 4 } ?: ip[0], c.port)
            val s = DatagramSocket()
            // Its own packets must not go into the tunnel again.
            if (!protect(s)) { s.close(); return set(State.PROBLEM, "VPN kurulamadı") }
            try { n.bindSocket(s) } catch (e: java.io.IOException) { s.close(); return }
            try { s.receiveBufferSize = 1 shl 20; s.sendBufferSize = 1 shl 20 } catch (e: java.net.SocketException) { }
            sock = s
            setUnderlyingNetworks(arrayOf(n))
            synchronized(wake) { wake.notifyAll() }
            if (wg.agreed > 0) wg.moved() else wg.start()
        }

        private fun send(b: ByteArray, n: Int) {
            val s = sock ?: return
            try { s.send(DatagramPacket(b, n, to ?: return)) } catch (e: java.io.IOException) { /* no way out right now: the next hello finds one */ }
        }

        private fun fromPhone() {
            val b = ByteArray(65536)
            val a = StructPollfd().apply { fd = tun.fileDescriptor; events = OsConstants.POLLIN.toShort() }
            val p = StructPollfd().apply { fd = pipe[0]; events = OsConstants.POLLIN.toShort() }
            val both = arrayOf(a, p)
            while (on) {
                try {
                    Os.poll(both, -1)
                    if (p.revents.toInt() != 0) break
                    val n = Os.read(tun.fileDescriptor, b, 0, b.size)
                    if (n > 0) wg.fromPhone(b, n)
                } catch (e: ErrnoException) {
                    if (e.errno != OsConstants.EAGAIN && e.errno != OsConstants.EINTR) break
                }
            }
        }

        private fun fromNet() {
            val b = ByteArray(65536)
            val p = DatagramPacket(b, b.size)
            while (on) {
                val s = sock
                if (s == null) { synchronized(wake) { if (sock == null && on) wake.wait(1000) }; continue }
                try {
                    p.length = b.size
                    s.receive(p)
                    if (p.port == to?.port && p.address == to?.address) wg.fromWire(b, p.length)
                } catch (e: java.io.IOException) {
                    if (on && s === sock && !s.isClosed) Thread.sleep(200)
                }
            }
        }

        private fun clock() {
            var next = 1000L
            while (on) {
                val new = synchronized(wake) {
                    if (!fresh) wake.wait(next)
                    fresh.also { fresh = false }
                }
                if (!on) return
                if (new || (sock == null && under != null)) connect()
                next = if (wg.tick() || wg.agreed == 0L) 1000 else 3000
                rx = wg.rx
                tx = wg.tx
                val waited = (System.nanoTime() - began) / 1000000
                when {
                    lost || under == null && waited > 3000 -> set(State.PROBLEM, "İnternet yok; bağlantı bekleniyor")
                    sock == null -> Unit
                    wg.quiet(9000) || wg.agreed == 0L && waited > 12000 -> set(State.PROBLEM, "Sunucu yanıt vermiyor")
                    wg.agreed > 0 -> set(State.ON, name)
                    else -> set(State.CONNECTING, name)
                }
            }
        }

        fun stop() {
            if (!on) return
            on = false
            try { cm.unregisterNetworkCallback(watcher) } catch (e: IllegalArgumentException) { }
            synchronized(wake) { wake.notifyAll() }
            try { Os.write(pipe[1], byteArrayOf(1), 0, 1) } catch (e: ErrnoException) { }
            sock?.close()
            try { tun.close() } catch (e: java.io.IOException) { }
            ui(1500) { pipe.forEach { try { Os.close(it) } catch (e: ErrnoException) { } } }
        }
    }

    // ---------------------------------------------------------------- the notification
    private fun front(text: String) {
        val n = note(this, text)
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED) else startForeground(NOTE, n)
    }

    private fun set(s: State, text: String) {
        if (s == state && text == detail) return
        if (s == State.ON && state != State.ON) since = System.currentTimeMillis()
        state = s
        detail = text
        if (s != State.OFF) getSystemService(NotificationManager::class.java).notify(NOTE, note(this, words()))
        ui { listeners.toList().forEach { it() } }
    }

    enum class State { OFF, CONNECTING, ON, PROBLEM }

    companion object {
        private const val STOP = "com.rota.browser.VPN_STOP"
        const val CHANGED = "com.rota.browser.VPN_CHANGED"
        private const val NOTE = 72
        /** Android 8 lacks the cipher WireGuard needs. */
        const val TOO_OLD = "Rota’nın VPN’i Android 9 ve üstünde çalışır"

        @Volatile var state = State.OFF
            private set

        /** The server's name, or what is wrong. */
        @Volatile var detail = ""
            private set
        @Volatile var rx = 0L
            private set
        @Volatile var tx = 0L
            private set
        @Volatile var since = 0L
            private set
        val listeners = LinkedHashSet<() -> Unit>()

        fun words() = when (state) {
            State.OFF -> t(detail.ifEmpty { "Kapalı" })
            State.CONNECTING -> t("Bağlanıyor…")
            State.ON -> t("Bağlı: %s", detail)
            State.PROBLEM -> t(detail)
        }

        private fun open(c: Context) = PendingIntent.getActivity(c, 5, Intent(c, BrowserActivity::class.java).setAction(BrowserActivity.SHOW_VPN), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        private fun note(c: Context, text: String): Notification {
            c.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("vpn", "VPN", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
            return Notification.Builder(c, "vpn").setSmallIcon(R.drawable.ic_vpn).setContentTitle("Rota VPN").setContentText(text).setOngoing(true).setShowWhen(false)
                .setContentIntent(open(c)).setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(Notification.Action.Builder(null, t("VPN’i kapat"), PendingIntent.getService(c, 6, Intent(c, Vpn::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)).build()).build()
        }

        /** The private window is a program of its own: it is told when the VPN was switched. */
        private fun tell(c: Context) {
            c.sendBroadcast(Intent(CHANGED).setPackage(c.packageName).putExtra("on", Prefs.vpnOn))
            ui { Route.update() }
        }

        /** Asks for Android's permission the first time, then connects. */
        fun on(act: BrowserActivity) {
            if (!WgCrypto.available) return act.toast(t(TOO_OLD))
            val go: () -> Unit = {
                Prefs.vpnOn = true
                Route.update()
                act.startForegroundService(Intent(act, Vpn::class.java))
                // So that the notification with its "off" button can be seen; the VPN works without it too.
                if (Build.VERSION.SDK_INT >= 33 && Prefs.number("n:vpnNote") == 0L) { Prefs.setNumber("n:vpnNote", 1); act.withPermissions(android.Manifest.permission.POST_NOTIFICATIONS) { ok -> if (ok) act.startForegroundService(Intent(act, Vpn::class.java)) } }
            }
            val ask = prepare(act) ?: return go()
            act.forResult(ask) { r, _ -> if (r == android.app.Activity.RESULT_OK) go() else act.toast(t("İzin verilmeden VPN açılamaz")) }
        }

        fun off(c: Context) {
            Prefs.vpnOn = false
            // A service that isn't running has nothing to stop; then only the state is put right.
            if (state != State.OFF) c.startService(Intent(c, Vpn::class.java).setAction(STOP))
            tell(c)
        }

        /** Rota was closed by the system while the VPN was on, or you want it on from the start. */
        fun resume(act: BrowserActivity) {
            if (App.isPrivateProcess || state != State.OFF || !(Prefs.vpnOn || Prefs.vpnAuto)) return
            if (prepare(act) != null) { if (Prefs.vpnOn) { Prefs.vpnOn = false; tell(act) }; return }
            io { if (try { VpnServers.chosen() } catch (e: Exception) { null } != null) ui { on(act) } else if (Prefs.vpnOn) { Prefs.vpnOn = false; tell(act) } }
        }
    }
}

/**
 * Which way Rota's own traffic takes: straight, through Rota's VPN, or through a proxy server.
 * With the "stop the internet" switch nothing leaves Rota while the VPN should be on but isn't.
 */
object Route {
    private val cm get() = App.it.getSystemService(ConnectivityManager::class.java)
    private val vpns = LinkedHashMap<Network, NetworkCapabilities>()
    private var wanted = false
    private var applied: String? = null

    /** Nothing may leave Rota right now. */
    @Volatile var held = false
        private set
    @Volatile private var proxy: java.net.Proxy? = null
    val listeners = LinkedHashSet<() -> Unit>()

    fun init(c: Context) {
        wanted = Prefs.vpnOn
        val r = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_VPN).removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
        try {
            cm.registerNetworkCallback(r, object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(n: Network, k: NetworkCapabilities) = ui { vpns[n] = k; update() }
                override fun onLinkPropertiesChanged(n: Network, l: LinkProperties) = ui { inside[n] = l.linkAddresses.map { it.address }.toSet(); cut() }
                override fun onLost(n: Network) = ui { vpns.remove(n); update(); cut(); inside.remove(n) }
            })
        } catch (e: RuntimeException) {
            android.util.Log.w("Rota", "vpn watch", e)
        }
        if (App.isPrivateProcess) {
            val got = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { wanted = i.getBooleanExtra("on", false); update() } }
            if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(got, IntentFilter(Vpn.CHANGED), Context.RECEIVER_NOT_EXPORTED)
            else c.registerReceiver(got, IntentFilter(Vpn.CHANGED), c.packageName + ".ICERI", null)
        }
        update()
    }

    private fun ours(k: NetworkCapabilities) = if (Build.VERSION.SDK_INT >= 30) k.ownerUid == Process.myUid() else wanted && (App.isPrivateProcess || Vpn.state != Vpn.State.OFF)

    /** Another app's VPN (Cloudflare's 1.1.1.1 for example) carries Rota's traffic. */
    val other: Boolean get() = vpns.values.none { ours(it) } && cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    val vpn: Boolean get() = vpns.values.any { ours(it) } || other

    fun update() {
        if (!App.isPrivateProcess) wanted = Prefs.vpnOn
        val net = vpns.entries.firstOrNull { ours(it.value) }?.key
        val strict = wanted && Prefs.vpnKill
        // Tied to the VPN: if it goes away, every connection of Rota breaks instead of moving to the open network.
        if (strict && net != null) cm.bindProcessToNetwork(net) else if (!wanted) cm.bindProcessToNetwork(null)
        held = strict && net == null
        proxy = try { ProxyRule.java(Prefs.proxy) } catch (e: IllegalArgumentException) { null }
        apply {}
        listeners.toList().forEach { it() }
    }

    /** The addresses Rota has inside each VPN. */
    private val inside = HashMap<Network, Set<java.net.InetAddress>>()

    /**
     * The way has changed: every connection still open on the old one is ended. WebView would go on using them, which
     * would mean dead pages after switching on, and a connection from before the VPN must not live beside it.
     */
    private fun cut() {
        val now = vpns.keys.flatMap { inside[it] ?: emptySet() }.toSet()
        val gone = inside.filterKeys { it !in vpns }.values.flatten().toSet()
        if (now.isEmpty() && gone.isEmpty()) return
        io {
            for (name in java.io.File("/proc/self/fd").list() ?: return@io) try {
                ParcelFileDescriptor.fromFd(name.toInt()).use { p ->
                    val me = Os.getsockname(p.fileDescriptor) as? InetSocketAddress ?: return@use
                    Os.getpeername(p.fileDescriptor) // only connections; the tunnel's own socket is none
                    val old = me.address in gone || now.isNotEmpty() && me.address !in now && !me.address.isLoopbackAddress
                    if (old) Os.shutdown(p.fileDescriptor, OsConstants.SHUT_RDWR)
                }
            } catch (e: Exception) { // a file, or closed meanwhile
            }
        }
    }

    private const val DEAD = "http://127.0.0.1:1"

    // ---------------------------------------------------------------- the devices at home
    // Android doesn't tell Rota where a request is redirected to, so a site could reach the modem by way of its own
    // server. While no page from home is open, addresses at home lead nowhere inside WebView itself.
    private const val HOME = "home"
    private val AT_HOME = arrayOf("10.0.0.0/8", "127.0.0.0/8", "0.0.0.0/8", "192.168.0.0/16", "172.16.0.0/12", "169.254.0.0/16", "100.64.0.0/10",
        "::1/128", "fc00::/7", "fe80::/10", "::ffff:0:0/96", "64:ff9b::/96", "localhost", "*.localhost", "*.local", "*.lan", "*.internal", "*.home.arpa", "fritz.box", "<local>")
    private var pages = false
    private var house = false
    private var busy = 0
    private val waiting = ArrayList<() -> Unit>()

    private fun rule() = when {
        held -> DEAD
        Prefs.proxy.isNotEmpty() -> Prefs.proxy
        // A Wi-Fi with a proxy of its own (school, office) keeps it.
        pages && !house && Prefs.lanGuard && cm.defaultProxy == null && Bridge.canSplit -> HOME
        else -> ""
    }

    /** Before a page opens: is it one from home, opened by you? [then] runs when the way is set. */
    fun house(on: Boolean, then: () -> Unit) {
        pages = true
        house = on
        apply(then)
    }

    private fun apply(then: () -> Unit) {
        val r = rule()
        if (r != (applied ?: "")) {
            busy++
            waiting += then
            val done = { ui { if (--busy == 0) { val l = waiting.toList(); waiting.clear(); l.forEach { it() } } } }
            if (Bridge.proxy(if (r == HOME) DEAD else r, if (r == HOME) AT_HOME else null, done)) applied = r else done()
        } else if (busy > 0) waiting += then
        else then()
    }

    /** For everything Rota itself asks the internet; web pages take the same way inside WebView. */
    fun open(url: String): HttpURLConnection {
        if (held) throw java.io.IOException("waiting for the VPN")
        val p = proxy
        return (if (p != null) URL(url).openConnection(p) else URL(url).openConnection()) as HttpURLConnection
    }

    val proxied get() = Prefs.proxy.isNotEmpty()

    /** The phone's own setting for encrypted name lookups ("Private DNS"). */
    fun privateDns(): Boolean {
        val l: LinkProperties = cm.getLinkProperties(cm.activeNetwork ?: return false) ?: return false
        return Build.VERSION.SDK_INT >= 28 && l.isPrivateDnsActive
    }
}

/** What may be written into the proxy box: "socks5://host:port", "http://host:port" or only "host:port". */
object ProxyRule {
    fun clean(s: String): String? {
        val m = Regex("^(?:(https?|socks5|socks)://)?(\\[[0-9a-fA-F:.]+]|[A-Za-z0-9._-]+):(\\d{1,5})/?$").find(s.trim()) ?: return null
        if (m.groupValues[3].toInt() !in 1..65535) return null
        return m.groupValues[1].ifEmpty { "http" }.let { if (it == "socks") "socks5" else it } + "://" + m.groupValues[2] + ":" + m.groupValues[3]
    }

    fun java(s: String): java.net.Proxy? {
        val c = clean(s) ?: return null
        val host = c.substringAfter("://").substringBeforeLast(':').trim('[', ']')
        // Not resolved here: the name goes to the proxy, not to the local name server.
        return java.net.Proxy(if (c.startsWith("socks")) java.net.Proxy.Type.SOCKS else java.net.Proxy.Type.HTTP, InetSocketAddress.createUnresolved(host, c.substringAfterLast(':').toInt()))
    }
}
