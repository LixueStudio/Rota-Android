package com.rota.browser

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.PictureInPictureParams
import android.app.SearchManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.print.PrintManager
import android.provider.Settings
import android.util.Rational
import android.view.Gravity
import android.view.PixelCopy
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

/** Private window: same browser, separate process and cookie store, nothing written down. */
class PrivateActivity : BrowserActivity() {
    override val isPrivate = true
}

open class BrowserActivity : Activity() {
    open val isPrivate = false

    val tabs = ArrayList<Tab>()
    var current: Tab? = null
    val session by lazy { Session(this) }
    val downloads by lazy { Downloads(this) }
    val gemini by lazy { Gemini(this) }
    val logins by lazy { Logins(this) }
    val forms by lazy { Forms(this) }
    val usage by lazy { Usage(this) }

    private lateinit var root: FrameLayout
    lateinit var stage: FrameLayout // web pages
    private lateinit var statusBg: View
    private lateinit var home: HomeView
    private lateinit var errorBox: FrameLayout
    private lateinit var bar: BarView
    private lateinit var loadBar: LoadBar
    private lateinit var pullView: TextView
    private lateinit var snackBox: FrameLayout
    lateinit var layers: FrameLayout
    private lateinit var video: FrameLayout
    private var find: FindBar? = null
    private var loginBar: LoginBar? = null

    private val stack = ArrayList<Layer>()
    private val ins = Rect()
    private var keyboard = false
    private var barHidden = false
    private var lastTheme = ""
    private var intro: Intro? = null

    // ---------------------------------------------------------------- life cycle
    @SuppressLint("InlinedApi")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (!PageEngine.there) { startActivity(Intent(this, NoEngineActivity::class.java)); finish(); return }
        if (isPrivate && !BuildConfig.DEBUG) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.attributes = window.attributes.apply { if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        if (Prefs.clearOnExit && !isPrivate) clearData(history = true, cookies = true, cache = true)
        if (!isPrivate) Prefs.sites("forgetSites").forEach { h -> for (x in listOf(h, "www.$h", "m.$h")) wipeSite("https://$x/") }
        if (state == null && !isPrivate && intent?.action == Intent.ACTION_MAIN && Intro.due()) intro = Intro(this)
        buildUi()
        intro?.let { root.addView(it, flp(MATCH, MATCH)) }
        // Android would fade its start picture out first: the mark would go dark for a moment before the film goes on with it.
        if (Build.VERSION.SDK_INT >= 31 && !isPrivate) splashScreen.setOnExitAnimationListener { v ->
            if (intro != null) { v.remove(); layout() } else v.animate().alpha(0f).setDuration(160).withEndAction { v.remove(); layout() }.start()
        }
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }

        if (!isPrivate && Prefs.startup == "restore" && !Prefs.clearOnExit) session.restore()
        // Made again after the system closed it: the link it was once opened with is already among the tabs.
        val opened = state == null && handle(intent, fresh = true)
        if (!opened) {
            if (tabs.isEmpty()) newTab(null, true) else select(current ?: tabs.last())
        }
        watchNetwork()
        Route.listeners.add(routeChanged)
        Vpn.resume(this)
        if (!isPrivate) ui(5000) { Watch.plan(this); io { Snooze.due(this) }; Update.daily(this); PageEngine.warn(this) }
        if (!isPrivate && state == null) hello()
        Shields.onUpdated = { if (stack.lastOrNull() is SettingsScreen) (stack.last() as SettingsScreen).refresh() }
    }

    /** Runs [f] when the studio's name has left the screen, or at once. */
    fun afterIntro(f: () -> Unit) = intro?.then(f) ?: f()

    fun introOver(i: Intro) {
        if (intro === i) intro = null
        layout()
    }

    fun homeChips() { if (current?.home == true) home.routes() }

    /** Nothing open over the home page. */
    fun quiet() = !isDestroyed && stack.isEmpty() && layers.childCount == 0 && current?.home == true

    /** New people get a welcome, others see once what an update brought. */
    private fun hello() {
        val updated = packageManager.getPackageInfo(packageName, 0).let { it.lastUpdateTime != it.firstInstallTime }
        val fresh = !Prefs.welcomed && Prefs.seenVersion.isEmpty() && !updated && intent?.action == Intent.ACTION_MAIN && tabs.all { it.home }
        if (fresh) return Welcome(this).show()
        Prefs.welcomed = true
        if (Prefs.seenVersion == version) return
        Prefs.seenVersion = version
        afterIntro { ui(900) { if (!isDestroyed && stack.isEmpty() && current?.home == true) whatsNew(this) } }
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        handle(i, fresh = false)
    }

    private fun handle(i: Intent?, fresh: Boolean): Boolean {
        i ?: return false
        if (i.action != Intent.ACTION_MAIN) intro?.end(now = true)
        // Coming back from the recents list repeats the old intent: ignore it.
        if (fresh && i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return false
        val text = when (i.action) {
            Intent.ACTION_VIEW -> i.dataString?.takeIf { Urls.isWeb(it) }
            Intent.ACTION_WEB_SEARCH -> i.getStringExtra(SearchManager.QUERY)
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)?.let { Urls.findLink(it) ?: it }
            Intent.ACTION_PROCESS_TEXT -> i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            NEW_TAB -> {
                closeLayers()
                newTab(null, true)
                ui(150) { omnibox() }
                return true
            }
            SPEAK, OPEN_PRIVATE -> {
                closeLayers()
                if (tabs.isEmpty()) newTab(null, true)
                val speak = i.action == SPEAK
                ui(150) {
                    if (isDestroyed) return@ui
                    if (!speak) openPrivate()
                    else if (Voice.available(this)) Voice.ask(this) { newTab(null, true); go(it) }
                    else { newTab(null, true); omnibox() }
                }
                return true
            }
            SHOW_VPN -> {
                closeLayers()
                if (tabs.isEmpty()) newTab(null, true)
                ui(150) { VpnScreen(this).show() }
                return true
            }
            else -> null
        }
        val url = Urls.fromInput(text ?: return false) ?: return false
        closeLayers()
        val empty = current?.takeIf { it.home && !fresh }
        val t = empty ?: newTab(null, true)
        if (!isPrivate) t.parent = "app"
        t.load(url)
        select(t)
        return true
    }

    override fun onStart() {
        super.onStart()
        current?.web?.onResume()
        usage.start()
    }

    override fun onResume() {
        super.onResume()
        if (!isPrivate && lastTheme != themeKey()) rebuild()
        if (!isPrivate) ui(1500) { App.cleanAfterPrivate() }
        home.refresh()
    }

    override fun onStop() {
        super.onStop()
        intro?.end(now = true)
        current?.web?.onPause()
        CookieManager.getInstance().flush()
        usage.stop()
        if (!isPrivate) session.save()
        // Leaving Rota locks the passwords again (unless a window that Rota itself opened is in front).
        if (resultWait.isEmpty()) {
            Gate.close()
            Kid.lockAgain()
            while (stack.any { it.secret }) stack.last().close()
        }
        Vault.forget()
        Drafts.forget()
    }

    private val routeChanged = { refreshBar(); if (current?.home == true) home.routes() }

    override fun onDestroy() {
        Route.listeners.remove(routeChanged)
        network?.let { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) }
        network = null
        if (isPrivate && isFinishing && PageEngine.there) wipePrivate()
        tabs.forEach { it.destroyWeb() }
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Since Android 14 only "hidden" and "background" are still sent.
        if (level == TRIM_MEMORY_RUNNING_LOW || level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_BACKGROUND) tabs.forEach { if (it != current) it.sleep() }
        if (level >= TRIM_MEMORY_BACKGROUND) session.forgetPictures()
    }

    private fun wipePrivate() {
        tabs.forEach { it.destroyWeb() }
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
        Handler(Looper.getMainLooper()).postDelayed({
            App.wipePrivateFiles()
            Process.killProcess(Process.myPid())
        }, 400)
    }

    /** Child mode was switched on while a private window is open somewhere. */
    fun closePrivateWindow() {
        (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).appTasks.filter { it.taskInfo.baseIntent.component?.className == PrivateActivity::class.java.name }.forEach { it.finishAndRemoveTask() }
    }

    fun closePrivate() {
        finishAndRemoveTask()
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        if (Build.VERSION.SDK_INT >= 26 && isInPictureInPictureMode) return
        rebuild()
    }

    private fun themeKey() = "${Prefs.theme}|${Prefs.skin}|${Prefs.ownColour}|${Prefs.trueBlack}|${if (Prefs.skin == "sistem" && Build.VERSION.SDK_INT >= 31) getColor(android.R.color.system_accent1_500) else 0}|${Prefs.wallpaper}|${Prefs.barBottom}|${resources.configuration.uiMode}|${java.util.Locale.getDefault()}"

    // ---------------------------------------------------------------- layout
    private fun buildUi() {
        Tr.init(this) // the phone language may have changed
        Theme.load(this, isPrivate)
        lastTheme = themeKey()
        root = FrameLayout(this)
        root.setBackgroundColor(Theme.bg)
        stage = FrameLayout(this)
        home = HomeView(this)
        errorBox = FrameLayout(this)
        statusBg = View(this).apply { setBackgroundColor(Theme.bar) }
        bar = BarView(this)
        loadBar = LoadBar(this)
        pullView = TextView(this).apply {
            text = "↻"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Theme.onAccent)
            background = rounded(Theme.accent, 99f)
            elevation = dp(4).toFloat()
            alpha = 0f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        snackBox = FrameLayout(this)
        layers = FrameLayout(this)
        video = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); visibility = View.GONE }
        root.addView(home, flp(MATCH, MATCH))
        root.addView(stage, flp(MATCH, MATCH))
        root.addView(errorBox, flp(MATCH, MATCH))
        root.addView(pullView, flp(dp(44), dp(44), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        root.addView(statusBg, flp(MATCH, 0, Gravity.TOP))
        root.addView(bar, flp(MATCH, WRAP))
        root.addView(loadBar, flp(MATCH, dp(3)))
        root.addView(layers, flp(MATCH, MATCH))
        root.addView(snackBox, flp(MATCH, WRAP, Gravity.BOTTOM))
        root.addView(video, flp(MATCH, MATCH))
        root.setOnApplyWindowInsetsListener { _, w -> readInsets(w); w }
        setContentView(root)
        if (Build.VERSION.SDK_INT < 30) {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        }
        root.requestApplyInsets()
    }

    /** New colours or a turned phone: draw the frame again, the pages stay as they are. */
    fun rebuild() {
        if (videoCb != null) return
        intro?.end(now = true)
        val webs = tabs.mapNotNull { it.web }
        webs.forEach { detach(it) }
        find = null
        loginBar = null
        val settings = stack.filterIsInstance<SettingsScreen>().map { it.page to it.at }
        val open = stack.toList()
        stack.clear()
        open.forEach { it.open = false }
        buildUi()
        tabs.forEach { t -> if (t.web != null) attach(t); t.applySettings() }
        showTab()
        settings.forEach { (page, y) -> SettingsScreen(this, page).apply { show(); view.animate().cancel(); view.alpha = 1f; view.translationY = 0f; at = y } }
    }

    private fun readInsets(w: WindowInsets) {
        if (Build.VERSION.SDK_INT >= 30) {
            val b = w.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val k = w.getInsets(WindowInsets.Type.ime())
            keyboard = w.isVisible(WindowInsets.Type.ime()) && k.bottom > b.bottom
            ins.set(b.left, b.top, b.right, max(b.bottom, k.bottom))
        } else {
            @Suppress("DEPRECATION")
            ins.set(w.systemWindowInsetLeft, w.systemWindowInsetTop, w.systemWindowInsetRight, w.systemWindowInsetBottom)
            keyboard = ins.bottom > dp(120)
        }
        layout()
        stack.forEach { it.insets(ins) }
    }

    private val barH get() = dp(56)

    private fun layout() {
        val t = current
        val bottom = Prefs.barBottom
        val isHome = t?.home != false
        // While you type into a page the bottom bar gives its place to the page.
        val barOn = !(bottom && keyboard && stack.isEmpty())
        val barSpace = if (barOn && !barHidden) barH else 0
        val top = ins.top + if (bottom) 0 else barSpace
        val low = if (bottom) (if (barSpace > 0) barH + ins.bottom else if (keyboard) ins.bottom else 0) else ins.bottom
        val logins = if (loginBar != null) dp(50) else 0
        loginBar?.let { it.visibility = if (stack.isEmpty()) View.VISIBLE else View.GONE; (it.layoutParams as FrameLayout.LayoutParams).bottomMargin = if (keyboard) ins.bottom else low }
        for (v in listOf(stage, errorBox)) (v.layoutParams as FrameLayout.LayoutParams).let {
            val low = low + logins
            if (it.topMargin != top || it.bottomMargin != low || it.leftMargin != ins.left || it.rightMargin != ins.right) {
                it.setMargins(ins.left, top, ins.right, low)
                v.requestLayout()
            }
        }
        home.setPadding(ins.left, ins.top + if (bottom) 0 else barH, ins.right, ins.bottom + if (bottom) barH else 0)
        (statusBg.layoutParams as FrameLayout.LayoutParams).height = ins.top
        statusBg.requestLayout()
        statusBg.visibility = if (isHome) View.GONE else View.VISIBLE
        bar.visibility = if (barOn) View.VISIBLE else View.GONE
        (bar.layoutParams as FrameLayout.LayoutParams).gravity = if (bottom) Gravity.BOTTOM else Gravity.TOP
        if (bottom) bar.setPadding(ins.left, 0, ins.right, if (keyboard) 0 else ins.bottom) else bar.setPadding(ins.left, ins.top, ins.right, 0)
        (loadBar.layoutParams as FrameLayout.LayoutParams).let {
            it.gravity = if (bottom) Gravity.BOTTOM else Gravity.TOP
            it.setMargins(0, if (bottom) 0 else top - if (barHidden) 0 else dp(2), 0, if (bottom) low else 0)
        }
        loadBar.requestLayout()
        (snackBox.layoutParams as FrameLayout.LayoutParams).bottomMargin = ins.bottom + (if (bottom && stack.isEmpty()) barH else 0) + dp(10)
        snackBox.requestLayout()
        (pullView.layoutParams as FrameLayout.LayoutParams).topMargin = top - dp(50)
        find?.place(top, low)
        if (intro != null) return systemIcons(false, false)
        val lightIcons = Theme.dark || (isHome && stack.none { it is Screen || it is TabsLayer || it is OmniLayer })
        systemIcons(!lightIcons, !Theme.dark && (!lightIcons || stack.lastOrNull() is Sheet))
    }

    /** Dark symbols on light ground: [top] status bar, [low] the three buttons. */
    private fun systemIcons(top: Boolean, low: Boolean) {
        if (Build.VERSION.SDK_INT >= 30) {
            val m = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance((if (top) WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS else 0) or (if (low) WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS else 0), m)
        } else {
            @Suppress("DEPRECATION")
            val f = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = window.decorView.systemUiVisibility and f.inv() or (if (top) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR else 0) or (if (low) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
        }
    }

    // ---------------------------------------------------------------- layers
    fun push(l: Layer) {
        if (keyboard && stack.isEmpty()) current?.web?.hideKeyboard()
        stack.add(l)
        layers.addView(l.view, flp(MATCH, MATCH))
        l.insets(ins)
        layout()
        readable()
        secure()
    }

    /** Passwords stay out of screenshots, screen sharing and the recents list. */
    private fun secure() {
        // While passwords or cards are on the screen no other app may lay a window over Rota (fake keyboards, fake buttons).
        if (Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(stack.any { it.secret })
        if (BuildConfig.DEBUG) return
        if (isPrivate || stack.any { it.secret }) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    fun showLogins(b: LoginBar) {
        loginBar?.let { root.removeView(it) }
        loginBar = b
        root.addView(b, root.indexOfChild(layers), flp(MATCH, dp(50), Gravity.BOTTOM))
        layout()
    }

    fun hideLogins(b: LoginBar) {
        root.removeView(b)
        if (loginBar === b) loginBar = null
        layout()
    }

    fun pop(l: Layer) {
        val top = stack.lastOrNull() == l
        stack.remove(l)
        layout()
        readable()
        if (l.secret) ui(250) { if (!isDestroyed) secure() } // after it has slid away
        if (top) stack.lastOrNull()?.uncovered()
    }

    /** Screen readers see only what is on top. */
    private fun readable() {
        fun hide(v: View, h: Boolean) { v.importantForAccessibility = if (h) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO }
        listOf<View>(stage, home, errorBox, bar).forEach { hide(it, stack.isNotEmpty()) }
        stack.forEach { hide(it.view, it != stack.last()) }
    }

    fun closeLayers() = stack.toList().reversed().forEach { it.close() }

    fun back() {
        intro?.let { return it.end() }
        if (videoCb != null) return leaveVideo()
        stack.lastOrNull()?.let { return it.back() }
        find?.let { return it.close() }
        val t = current ?: return leave()
        val w = t.web
        if (w != null && t.error == null && w.canGoBack()) return t.step(-1)
        if (t.error != null && w != null && w.canGoBack()) {
            t.error = null
            t.step(-1)
            return showTab()
        }
        val from = t.parent
        if (from == "app") {
            closeTab(t, undo = false)
            return leave()
        }
        if (from != null && tabs.any { it.id == from }) return closeTab(t, undo = false, next = tabs.first { it.id == from })
        if (!t.home) return t.goHome()
        leave()
    }

    private fun leave() {
        if (isPrivate) closePrivate() else moveTaskToBack(true)
    }

    @Deprecated("Deprecated in Java")
    @SuppressLint("GestureBackNavigation")
    override fun onBackPressed() = back()

    // ---------------------------------------------------------------- tabs
    fun newTab(url: String?, select: Boolean, parent: String? = null): Tab {
        val t = Tab(this, UUID.randomUUID().toString().substring(0, 8))
        t.parent = parent
        t.group = tabs.firstOrNull { it.id == parent }?.group
        val at = tabs.indexOfFirst { it.id == parent }
        if (at >= 0) tabs.add(at + 1 + tabs.drop(at + 1).takeWhile { it.parent == parent }.size, t) else tabs.add(t)
        if (url != null) t.load(url)
        if (select) select(t) else refreshBar()
        if (!isPrivate) session.soon()
        return t
    }

    fun select(t: Tab) {
        if (current != t) {
            capture {} // the page being left, as it looks now
            find?.close()
            current?.web?.onPause()
        }
        current = t
        t.lastUsed = System.currentTimeMillis()
        if (t.web != null) Route.house(Urls.isPrivateHost(Urls.host(t.url))) {}
        t.wake()
        showTab()
        trim()
    }

    /** Only the last few tabs keep a live page; the others keep their history and come back when opened. */
    private fun trim() {
        val old = System.currentTimeMillis() - 15 * 60000
        tabs.filter { it.web != null && it != current && !it.opening }.sortedByDescending { it.lastUsed }
            .filterIndexed { i, t -> i >= keep || Prefs.memorySaver && t.lastUsed < old && i > 0 }.forEach { it.sleep() }
    }

    /** How many tabs besides the open one stay awake: by the phone's memory. */
    private val keep: Int by lazy {
        val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
        val gb = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem / 1e9
        val n = if (am.isLowRamDevice || gb < 3.2) 1 else if (gb < 4.6) 2 else if (gb < 8.5) 3 else 4
        if (Prefs.memorySaver) n else n * 2
    }

    fun attach(t: Tab) {
        val w = t.web ?: return
        w.visibility = if (t == current) View.VISIBLE else View.INVISIBLE
        stage.addView(w, flp(MATCH, MATCH))
    }

    fun detach(w: WebView) {
        (w.parent as? FrameLayout)?.removeView(w)
    }

    fun showTab() {
        val t = current ?: return
        tabs.forEach { x -> x.web?.visibility = if (x == t && !t.home) View.VISIBLE else View.INVISIBLE }
        t.web?.onResume()
        home.visibility = if (t.home) View.VISIBLE else View.GONE
        stage.visibility = if (t.home) View.GONE else View.VISIBLE
        if (t.home) home.refresh()
        errorBox.removeAllViews()
        t.error?.let { errorBox.addView(ErrorView(this, t, it), flp(MATCH, MATCH)) }
        barHidden = false
        bar.translationY = 0f
        loadBar.set(if (t.home) 100 else t.progress, instant = true)
        refreshBar()
        layout()
    }

    fun tabChanged(t: Tab) {
        if (t != current) {
            (stack.lastOrNull() as? TabsLayer)?.refresh()
            return
        }
        val homeNow = home.visibility == View.VISIBLE
        if (homeNow != t.home || (errorBox.childCount > 0) != (t.error != null)) showTab() else refreshBar()
        if (!isPrivate) session.soon()
    }

    fun progress(t: Tab) {
        if (t != current) return
        loadBar.set(t.progress)
        bar.loading(t.progress < 100)
    }

    fun refreshBar() {
        bar.update(current ?: return, tabs.size)
    }

    private var countQueued = false
    private var pendingBlocked = 0

    /** From WebView's threads: at most one screen update every 300 ms. */
    @Synchronized
    fun countBlocked() {
        pendingBlocked++
        if (countQueued) return
        countQueued = true
        ui(300) {
            val n = synchronized(this) { countQueued = false; pendingBlocked.also { pendingBlocked = 0 } }
            if (!isPrivate) Prefs.totalBlocked += n
            refreshBar()
        }
    }

    private class Closed(val url: String, val title: String, val state: ByteArray?, val at: Int, val group: Group?)

    private val closed = ArrayList<Closed>()

    fun closeTab(t: Tab, undo: Boolean = true, next: Tab? = null) {
        val i = tabs.indexOf(t)
        if (i < 0) return
        if (!t.home && t.url.isNotEmpty()) {
            closed.add(Closed(t.url, t.name, t.stateBytes() ?: session.readState(t), i, t.group))
            if (closed.size > 15) closed.removeAt(0)
        }
        tabs.removeAt(i)
        t.destroyWeb()
        session.forget(t)
        if (t == current) {
            current = null
            when {
                tabs.isEmpty() && isPrivate -> return closePrivate()
                tabs.isEmpty() -> newTab(null, true)
                else -> select(next ?: tabs.firstOrNull { it.id == t.parent } ?: tabs[min(i, tabs.size - 1)])
            }
        } else refreshBar()
        if (undo && !t.home) toast(t("Sekme kapatıldı"), t("Geri al")) { undoClose() }
        if (!isPrivate) {
            session.soon()
            val h = Urls.shortHost(t.url)
            if (h.isNotEmpty() && Prefs.siteIn("forgetSites", h) && tabs.none { Urls.shortHost(it.url) == h }) wipeSite(t.url)
        }
    }

    fun groups(): List<Group> = tabs.mapNotNull { it.group }.distinct()

    /** Puts a tab into a group (null = out of it) and next to the others in it. */
    fun setGroup(t: Tab, g: Group?) {
        t.group = null
        val last = if (g == null) -1 else tabs.indexOfLast { it.group === g }
        t.group = g
        if (last >= 0) {
            val before = tabs.indexOf(t) < last
            tabs.remove(t)
            tabs.add(if (before) last else last + 1, t)
        }
        if (!isPrivate) session.soon()
    }

    /** Names of the tabs closed last, newest first. */
    fun closedList() = closed.reversed().map { it.title }

    fun undoClose(nth: Int = 0) {
        if (nth !in closed.indices) return
        val c = closed.removeAt(closed.size - 1 - nth)
        val t = Tab(this, UUID.randomUUID().toString().substring(0, 8), c.url, c.title)
        t.saved = c.state
        t.group = c.group
        t.dirty = true
        tabs.add(min(c.at, tabs.size), t)
        select(t)
        (stack.lastOrNull() as? TabsLayer)?.refresh()
    }

    fun closeAll() {
        if (isPrivate) return closePrivate()
        val list = tabs.toList()
        current = null
        tabs.clear()
        list.forEach { t ->
            if (!t.home) closed.add(Closed(t.url, t.name, t.stateBytes(), 0, null))
            t.destroyWeb()
            session.forget(t)
        }
        while (closed.size > 15) closed.removeAt(0)
        newTab(null, true)
    }

    /** Next (+1) or previous (-1) tab, with a short slide. */
    fun step(d: Int) {
        val i = tabs.indexOf(current)
        val n = tabs.getOrNull(i + d) ?: return
        select(n)
        val v: View = if (n.home) home else stage
        v.translationX = d * v.width * .35f
        v.alpha = .4f
        v.animate().translationX(0f).alpha(1f).setDuration(200).setInterpolator(EASE).start()
    }

    // ---------------------------------------------------------------- going somewhere
    fun go(text: String) {
        val url = Urls.fromInput(text) ?: return
        if (!text.trim().contains("://")) Net.typed(url)
        val t = current ?: newTab(null, true)
        t.load(url)
        showTab()
    }

    fun open(url: String, background: Boolean = false) {
        if (background) {
            newTab(url, false, current?.id)
            toast(t("Arka planda açıldı"), t("Geç")) { tabs.lastOrNull { it.url == url || it.web?.originalUrl == url }?.let { select(it) } }
        } else {
            val t = current
            if (t != null && t.home) { t.load(url); showTab() } else newTab(url, true, t?.id)
        }
    }

    fun openAll(list: List<Pair<String, String>>) {
        for ((name, url) in list) {
            // Asleep until you look at them: thirty pages at once would fill the memory.
            tabs.add(Tab(this, UUID.randomUUID().toString().substring(0, 8), url, name))
        }
        if (list.isNotEmpty()) select(tabs[tabs.size - list.size])
        if (!isPrivate) session.soon()
    }

    /** One of Rota's own entries in the menu of selected text. */
    fun selected(t: Tab, what: Int, text: String) {
        when (what) {
            0 -> Marks.add(this, t, text)
            1 -> newTab("https://translate.google.com/?sl=auto&tl=${Tr.locale.language}&text=" + Urls.enc(text.take(3000)), true, t.id)
            else -> io { Db.it.saveNote(null, text, t.url); ui { toast(t("Notlara eklendi"), t("Göster")) { NotesScreen(this).show() } } }
        }
    }

    /** The day's time is used up: [host]'s, or all of it in child mode (null). */
    fun timeUp(host: String?) {
        if (stack.any { it is TimeUp }) return
        closeLayers()
        current?.web?.onPause()
        TimeUp(this, host).show()
    }

    fun openPrivate(url: String? = null) {
        if (Kid.on) return toast(t("Çocuk modunda gizli sekme açılmaz"))
        if (isPrivate) { newTab(url, true); return }
        if (!App.canPrivate) return toast(t("Gizli sekme Android 9 ve üstünde çalışır"))
        startActivity(Intent(this, PrivateActivity::class.java).apply {
            action = if (url != null) Intent.ACTION_VIEW else NEW_PRIVATE
            if (url != null) data = Uri.parse(url)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
        SweepJob.plan(this)
    }

    fun reload() {
        val t = current ?: return
        val e = t.error
        when {
            t.home -> Unit
            e != null -> t.load(e.url)
            t.web == null -> { t.wake(); showTab() }
            t.progress < 100 -> t.web?.stopLoading()
            else -> t.reload()
        }
    }

    fun omnibox(text: String? = null) = OmniLayer(this, text).show()
    fun showTabs() = capture { TabsLayer(this).show() }

    /** Small picture of the open page for the tab grid. */
    private fun capture(then: () -> Unit) {
        val t = current
        val w = t?.web
        if (t == null || w == null || t.home || t.error != null || w.width == 0 || layers.childCount > 0) return then() // childCount: a closed screen is still seen while it slides away
        val k = 360f / w.width
        val b = Bitmap.createBitmap(360, min((w.height * k).toInt(), 520).coerceAtLeast(1), Bitmap.Config.RGB_565)
        val at = IntArray(2)
        w.getLocationInWindow(at)
        var done = false
        val finish = { ok: Boolean ->
            if (!done) {
                done = true
                if (ok && layers.childCount == 0) { if (isPrivate) t.thumb = b else session.saveThumb(t, b) }
                then()
            }
        }
        try {
            PixelCopy.request(window, Rect(at[0], at[1], at[0] + w.width, at[1] + (b.height / k).toInt()), b, { r -> finish(r == PixelCopy.SUCCESS) }, mainHandler)
            ui(250) { finish(false) }
        } catch (e: IllegalArgumentException) {
            finish(false)
        }
    }

    // ---------------------------------------------------------------- bar hiding, pull to refresh
    private var scrolled = 0

    fun pageScrolled(t: Tab, y: Int, dy: Int) {
        if (t != current || !Prefs.hideBar || find != null || Shot.busy) return
        scrolled = if ((scrolled > 0) == (dy > 0)) scrolled + dy else dy
        if (scrolled > dp(40) && y > dp(80)) hideBar(true) else if (scrolled < -dp(30) || y < dp(10)) hideBar(false)
    }

    private fun hideBar(hide: Boolean) {
        if (hide == barHidden) return
        barHidden = hide
        val h = (barH + if (Prefs.barBottom) ins.bottom else ins.top).toFloat()
        val to = if (!hide) 0f else if (Prefs.barBottom) h else -barH.toFloat()
        if (hide) layout() // the page grows first, the bar slides away over it
        bar.animate().translationY(to).setDuration(180).setInterpolator(EASE).withEndAction { if (!barHidden) layout() }.start()
    }

    private var pulled = false

    fun pull(dy: Float, end: Boolean) {
        if (!Prefs.pullRefresh) return
        val k = (dy / dp(110)).coerceIn(0f, 1.25f)
        if (dy > 0 && !end) {
            pullView.animate().cancel()
            pullView.alpha = min(1f, k * 1.4f)
            pullView.translationY = k * dp(76)
            pullView.rotation = k * 260
            pullView.scaleX = if (k >= 1f) 1.1f else 1f
            pullView.scaleY = pullView.scaleX
            if (k >= 1f != pulled) {
                pulled = k >= 1f
                if (pulled) pullView.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            }
            return
        }
        if (pullView.alpha > 0f) pullView.animate().alpha(0f).translationY(0f).setDuration(200).start()
        if (end && k >= 1f) reload()
        pulled = false
    }

    // ---------------------------------------------------------------- messages at the bottom
    fun toast(text: String, action: String? = null, f: (() -> Unit)? = null) {
        val v = row(this) {
            background = rounded(if (Theme.dark) 0xfff3f2f8.toInt() else 0xff24212f.toInt(), dp(16).toFloat())
            elevation = dp(6).toFloat()
            setPadding(dp(18), 0, dp(6), 0)
            minimumHeight = dp(48)
            val ink = if (Theme.dark) 0xff1c1a26.toInt() else Color.WHITE
            addView(label(text, 14.5, ink, lines = 3).apply { setPadding(0, dp(10), dp(12), dp(10)) }, lp(WRAP, WRAP, 1f))
            if (action != null) addView(label(action, 14.5, Theme.readable(Theme.accent, if (Theme.dark) 0xfff3f2f8.toInt() else 0xff24212f.toInt()), true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(14), 0, dp(14), 0)
                background = pressable(radius = 12)
                setOnClickListener { snackBox.removeAllViews(); f?.invoke() }
            }, lp(WRAP, dp(48)))
        }
        snackBox.removeAllViews()
        snackBox.addView(v, flp(WRAP, WRAP, Gravity.CENTER_HORIZONTAL).apply { setMargins(dp(14), 0, dp(14), 0) })
        if (Build.VERSION.SDK_INT >= 28) v.accessibilityPaneTitle = text
        v.alpha = 0f
        v.translationY = dp(20).toFloat()
        v.animate().alpha(1f).translationY(0f).setDuration(200).setInterpolator(EASE).start()
        ui(if (action != null) 4500 else 2600) { if (v.parent != null) v.animate().alpha(0f).setDuration(180).withEndAction { snackBox.removeView(v) }.start() }
    }

    fun copy(text: String, msg: String = "Kopyalandı") {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Rota", text))
        // Android 13 and later show their own note.
        if (Build.VERSION.SDK_INT < 33) toast(t(msg))
    }

    fun share(url: String, title: String) = startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, url)
        putExtra(Intent.EXTRA_SUBJECT, title)
    }, null))

    // ---------------------------------------------------------------- page menu (long press)
    fun pageMenu(t: Tab): Boolean {
        val w = t.web ?: return false
        val hit = w.hitTestResult
        val image = hit.extra.takeIf { hit.type == WebView.HitTestResult.IMAGE_TYPE || hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE }
        if (hit.type != WebView.HitTestResult.SRC_ANCHOR_TYPE && image == null) return false
        w.requestFocusNodeHref(Handler(Looper.getMainLooper()) { m ->
            val link = (m.data.getString("url") ?: hit.extra.takeIf { image == null })?.takeIf { it.isNotEmpty() && it != image || hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE }
            linkMenu(t, link, m.data.getString("title")?.trim().orEmpty(), image)
            true
        }.obtainMessage())
        return true
    }

    private fun linkMenu(t: Tab, link: String?, text: String, image: String?) {
        if (link == null && image == null) return
        Sheet(this, text.ifEmpty { null }) {
            note(Urls.stripScheme(link ?: image!!).take(160))
            if (Urls.isWeb(link)) {
                item("plus", t("Yeni sekmede aç")) { newTab(link, true, t.id) }
                item("fill", t("Arka planda aç")) { open(link!!, background = true) }
                if (!isPrivate && App.canPrivate) item("incognito", t("Gizli sekmede aç")) { openPrivate(link) }
                item("copy", t("Bağlantıyı kopyala")) { copy(Urls.clean(link!!) ?: link) }
                item("share", t("Bağlantıyı paylaş")) { share(Urls.clean(link!!) ?: link, text) }
                item("download", t("Bağlantıyı indir")) { downloads.ask(t, link!!, null, null, null, -1) }
            } else if (link != null) item("external", t("Aç")) { external(link, t, true) }
            if (image != null) {
                if (Urls.isWeb(image)) item("plus", t("Resmi yeni sekmede aç")) { newTab(image, true, t.id) }
                item("download", t("Resmi indir")) { downloads.ask(t, image, null, null, "image/*", -1) }
                if (Urls.isWeb(image)) item("search", t("Resmi Google’da ara")) { newTab("https://lens.google.com/uploadbyurl?url=" + Urls.enc(image), true, t.id) }
            }
        }.show()
    }

    // ---------------------------------------------------------------- links for other apps
    fun external(url: String, from: Tab, gesture: Boolean) {
        val i: Intent
        try {
            i = Intent.parseUri(url, if (url.startsWith("intent:")) Intent.URI_INTENT_SCHEME else 0)
        } catch (e: Exception) {
            return
        }
        val fallback = i.getStringExtra("browser_fallback_url")?.takeIf { Urls.isWeb(it) }
        // A page may only ask for things other apps offer to browsers.
        i.addCategory(Intent.CATEGORY_BROWSABLE)
        i.component = null
        i.selector = null
        i.clipData = null
        i.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        i.removeExtra("browser_fallback_url")
        if (i.data?.scheme?.lowercase().let { it == "file" || it == "content" || it == "javascript" }) return
        if (from != current) return
        val blank = from.opening
        val target = i.`package`?.let { p -> try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(p, 0)).toString() } catch (e: Exception) { null } }
        val web = { if (fallback != null) from.load(fallback) else if (blank) closeTab(from, undo = false) }
        confirm(if (target != null) t("%s açılsın mı?", target) else t("Başka bir uygulama açılsın mı?"),
            t("%s seni Rota’nın dışına götürmek istiyor.", Urls.shortHost(from.url).ifEmpty { t("Bu sayfa") }) + "\n" + Urls.stripScheme(i.dataString ?: url).take(120), "Aç", onNo = web) {
            try {
                startActivity(i)
                if (blank) closeTab(from, undo = false)
            } catch (e: ActivityNotFoundException) {
                if (fallback != null) from.load(fallback) else toast(t("Bu bağlantıyı açacak bir uygulama yok"))
            } catch (e: SecurityException) {
                web()
            }
        }
    }

    // ---------------------------------------------------------------- permissions and results
    private var asked = 100
    private val permWait = HashMap<Int, (Boolean) -> Unit>()
    private val resultWait = HashMap<Int, (Int, Intent?) -> Unit>()

    fun withPermissions(vararg p: String, f: (Boolean) -> Unit) {
        val need = p.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (need.isEmpty()) return f(true)
        permWait[++asked] = f
        requestPermissions(need.toTypedArray(), asked)
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(code, p, r)
        permWait.remove(code)?.invoke(r.isNotEmpty() && r.any { it == PackageManager.PERMISSION_GRANTED })
    }

    fun forResult(i: Intent, f: (Int, Intent?) -> Unit): Boolean = try {
        resultWait[++asked] = f
        startActivityForResult(i, asked)
        true
    } catch (e: ActivityNotFoundException) {
        resultWait.remove(asked)
        false
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(code, result, data)
        resultWait.remove(code)?.invoke(result, data)
    }

    fun chooseFile(cb: ValueCallback<Array<Uri>>, p: WebChromeClient.FileChooserParams): Boolean {
        val i = p.createIntent().apply { if (p.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true) }
        val ok = forResult(i) { r, d ->
            val many = d?.clipData?.let { c -> Array(c.itemCount) { c.getItemAt(it).uri } }
            // Only documents picked in the system's window; never one of our own files.
            cb.onReceiveValue((if (r == RESULT_OK && many != null) many else WebChromeClient.FileChooserParams.parseResult(r, d))?.filter { it.scheme == "content" }?.toTypedArray())
        }
        if (!ok) {
            cb.onReceiveValue(null)
            toast(t("Dosya seçici açılamadı"))
        }
        return true
    }

    fun sitePermission(t: Tab, r: PermissionRequest) {
        val host = r.origin.host ?: return r.deny()
        val cam = PermissionRequest.RESOURCE_VIDEO_CAPTURE in r.resources
        val mic = PermissionRequest.RESOURCE_AUDIO_CAPTURE in r.resources
        val drm = PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID in r.resources
        if (drm && !cam && !mic) {
            // Netflix-style protected video needs this device id.
            return askSite(host, "drm", "play", t("%s korumalı video oynatmak istiyor", host), { r.deny() }) { r.grant(arrayOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID)) }
        }
        if ((!cam && !mic) || t != current) return r.deny()
        val what = if (cam && mic) t("kamerayı ve mikrofonu") else if (cam) t("kamerayı") else t("mikrofonu")
        askSite(host, if (cam && mic) "cam+mic" else if (cam) "cam" else "mic", if (cam) "camera" else "mic", t("%s %s kullanmak istiyor", host, what), { r.deny() }) {
            val need = listOfNotNull(Manifest.permission.CAMERA.takeIf { cam }, Manifest.permission.RECORD_AUDIO.takeIf { mic })
            withPermissions(*need.toTypedArray()) { ok ->
                if (ok) r.grant(r.resources.filter { it == PermissionRequest.RESOURCE_VIDEO_CAPTURE && cam || it == PermissionRequest.RESOURCE_AUDIO_CAPTURE && mic }.toTypedArray()) else r.deny()
            }
        }
    }

    fun siteLocation(origin: String, cb: GeolocationPermissions.Callback) {
        val host = Uri.parse(origin).host ?: origin
        askSite(host, "place", "place", t("%s konumunu görmek istiyor", host), { cb.invoke(origin, false, false) }) {
            withPermissions(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION) { cb.invoke(origin, it, false) }
        }
    }

    private fun askSite(host: String, what: String, icon: String, title: String, no: () -> Unit, yes: () -> Unit) {
        when (Prefs.permission(host, what)) {
            true -> return yes()
            false -> return no()
            null -> Unit
        }
        Sheet(this, title, onDismiss = no) {
            item("check", t("İzin ver ve hatırla")) { Prefs.setPermission(host, what, true); yes() }
            item(icon, t("Yalnız bu sefer")) { yes() }
            item("clock", t("1 saatliğine izin ver")) { Prefs.allowHour(host, what); yes() }
            item("close", t("İzin verme")) { Prefs.setPermission(host, what, false); no() }
        }.show()
    }

    // ---------------------------------------------------------------- full-screen video
    private var videoCb: WebChromeClient.CustomViewCallback? = null

    fun enterVideo(v: View, cb: WebChromeClient.CustomViewCallback) {
        if (videoCb != null) return cb.onCustomViewHidden()
        videoCb = cb
        video.addView(v, flp(MATCH, MATCH))
        // A page that fills the screen could draw its own fake address bar: say whose page it is.
        val note = label(t("%s tam ekranda · çıkmak için geri", Urls.shortHost(current?.url)), 14, Color.WHITE, true).apply { background = rounded(0xcc000000.toInt(), dp(20).toFloat()); setPadding(dp(18), dp(10), dp(18), dp(10)) }
        video.addView(note, flp(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(48) })
        ui(3500) { note.animate().alpha(0f).setDuration(300).withEndAction { video.removeView(note) }.start() }
        video.visibility = View.VISIBLE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = window.decorView.systemUiVisibility or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    fun leaveVideo() {
        val cb = videoCb ?: return
        videoCb = null
        video.removeAllViews()
        video.visibility = View.GONE
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.show(WindowInsets.Type.systemBars()) else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        }
        cb.onCustomViewHidden()
        ui(100) { rebuild() }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Leaving while a video fills the screen: it goes on in a small window.
        if (videoCb == null || !Prefs.autoPip || !packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        try {
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
        } catch (e: IllegalStateException) {
            android.util.Log.w("Rota", "pip", e)
        }
    }

    // ---------------------------------------------------------------- tools of the menu
    fun startFind() {
        if (current?.web == null) return
        find?.close()
        find = FindBar(this) { find = null; current?.web?.clearMatches(); layout() }.also {
            root.addView(it, root.indexOfChild(layers), flp(MATCH, dp(56)))
            it.start()
        }
        layout()
    }

    fun findResult(i: Int, n: Int) = find?.result(i, n) ?: Unit

    fun print() {
        val w = current?.web ?: return
        getSystemService(PrintManager::class.java).print(current!!.name, w.createPrintDocumentAdapter(current!!.name), null)
    }

    fun toggleDesktop() {
        val t = current ?: return
        t.desktop = !t.desktop
        t.applySettings()
        t.reload()
    }

    fun toggleNight() {
        Prefs.nightMode = !Prefs.nightMode
        tabs.forEach { it.applySettings() }
        toast(t(if (Prefs.nightMode) "Gece modu açık: sayfalar koyu" else "Gece modu kapalı"))
    }

    fun translate() {
        val u = current?.url ?: return
        current?.load("https://translate.google.com/translate?sl=auto&tl=${Tr.locale.language}&u=" + Urls.enc(u))
    }

    fun toHomeScreen() {
        val t = current ?: return
        val sm = getSystemService(ShortcutManager::class.java)
        if (!sm.isRequestPinShortcutSupported) return toast(t("Ana ekran uygulaman buna izin vermiyor"))
        val name = input("Ad", t.name)
        Sheet(this, t("Ana ekrana ekle")) {
            add(name, t = 6)
            buttons("Ekle", "Vazgeç") {
                val s = ShortcutInfo.Builder(this@BrowserActivity, "site-" + t.url.hashCode())
                    .setShortLabel(name.text.toString().ifBlank { t.name })
                    .setIcon(Icon.createWithAdaptiveBitmap(Icons.tile(this@BrowserActivity, t.icon, t.name)))
                    .setIntent(Intent(Intent.ACTION_VIEW, Uri.parse(t.url), this@BrowserActivity, BrowserActivity::class.java))
                    .build()
                sm.requestPinShortcut(s, null)
            }
        }.show()
    }

    fun toggleBookmark() {
        val t = current ?: return
        if (t.home) return
        val url = t.url
        io {
            val had = Db.it.isBookmarked(url)
            if (had) Db.it.removeBookmark(url) else Db.it.addBookmark(url, t.name)
            ui { toast(t(if (had) "Yer imi kaldırıldı" else "Yer imlerine eklendi")) }
        }
    }

    fun isDefaultBrowser(): Boolean {
        if (Build.VERSION.SDK_INT >= 29) return getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_BROWSER)
        val r = packageManager.resolveActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE), PackageManager.MATCH_DEFAULT_ONLY)
        return r?.activityInfo?.packageName == packageName
    }

    fun askDefaultBrowser() {
        Prefs.defaultAsked = true
        val open = { try { startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) } catch (e: ActivityNotFoundException) { toast(t("Telefonun ayarlarından varsayılan uygulamalara gir")) } }
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = getSystemService(RoleManager::class.java)
            if (rm.isRoleAvailable(RoleManager.ROLE_BROWSER)) {
                if (!forResult(rm.createRequestRoleIntent(RoleManager.ROLE_BROWSER)) { _, _ -> home.refresh() }) open()
                return
            }
        }
        open()
    }

    fun clearData(history: Boolean, cookies: Boolean, cache: Boolean, since: Long = 0) {
        if (history) {
            io { Db.it.clearHistory(since); Db.it.forgetTraces(); Drafts.remove(null) }
            closed.clear()
        }
        if (cookies) {
            CookieManager.getInstance().removeAllCookies(null)
            WebStorage.getInstance().deleteAllData()
        }
        if (cache) {
            val w = current?.web ?: WebView(this)
            w.clearCache(true)
            if (current?.web == null) w.destroy()
            Icons.clear()
        }
    }

    // ---------------------------------------------------------------- network
    private var network: ConnectivityManager.NetworkCallback? = null

    fun online(): Boolean = getSystemService(ConnectivityManager::class.java).activeNetwork != null

    private fun watchNetwork() {
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) = ui(800) {
                current?.error?.takeIf { it.network }?.let { current?.load(it.url) }
            }
        }
        try {
            getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(cb)
            network = cb
        } catch (e: RuntimeException) {
            android.util.Log.w("Rota", "network callback", e)
        }
    }

    companion object {
        const val SHOW_VPN = "com.rota.browser.SHOW_VPN"
        const val SPEAK = "com.rota.browser.SPEAK"
        const val OPEN_PRIVATE = "com.rota.browser.OPEN_PRIVATE"
        const val NEW_TAB = "com.rota.browser.NEW_TAB"
        const val NEW_PRIVATE = "com.rota.browser.NEW_PRIVATE"
    }
}
