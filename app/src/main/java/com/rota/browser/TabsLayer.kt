package com.rota.browser

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import kotlin.math.abs

/** All open tabs as cards. Tap to open, swipe a card aside to close it. */
class TabsLayer(act: BrowserActivity) : Layer(act) {
    override val view: LinearLayout = column(act)
    private val title = act.label("", 19, bold = true)
    private val cols = if (act.resources.displayMetrics.widthPixels > act.dp(600)) 4 else 2
    private val grid = GridView(act).apply {
        numColumns = cols
        horizontalSpacing = dp(12)
        verticalSpacing = dp(12)
        setPadding(dp(14), dp(4), dp(14), dp(14))
        clipToPadding = false
        selector = android.graphics.drawable.ColorDrawable(0)
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
    }
    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(i: Int) = shown[i]
        override fun getItemId(i: Int) = shown[i].id.hashCode().toLong()
        override fun getView(i: Int, old: View?, p: ViewGroup): View = (old as? Card)?.takeIf { it.same(shown[i]) } ?: Card(shown[i])
    }
    private var shown: List<Tab> = emptyList()
    private var only: Group? = null // the group being looked at; null = all tabs
    private val chips = row(act)
    private val chipBar = android.widget.HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; setPadding(dp(14), 0, dp(14), dp(10)); clipToPadding = false; addView(chips) }
    private val find = act.input("Sekmelerde ara")

    init {
        view.setBackgroundColor(Theme.bg)
        view.addView(row(act) {
            setPadding(dp(18), dp(8), dp(8), dp(8))
            addView(title, lp(0, WRAP, 1f))
            addView(act.iconButton("search", "Sekmelerde ara") { search() }, lp(dp(46), dp(46)))
            if (!act.isPrivate) addView(act.iconButton("desktop", "Bilgisayardaki sekmeler") { close(); SyncScreen(act).show() }, lp(dp(46), dp(46)))
            addView(act.iconButton("more", "Sekme seçenekleri") { options() }, lp(dp(46), dp(46)))
        })
        find.visibility = View.GONE
        find.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable) = refresh()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
        })
        view.addView(find, lp(MATCH, WRAP, l = act.dp(14), r = act.dp(14), b = act.dp(10)))
        view.addView(chipBar, lp(MATCH, WRAP))
        grid.adapter = adapter
        view.addView(grid, lp(MATCH, 0, 1f))
        view.addView(row(act) {
            setPadding(dp(16), dp(8), dp(16), dp(10))
            addView(act.button(if (act.isPrivate) "Hepsini kapat" else "Gizli", false) { if (act.isPrivate) act.closePrivate() else { close(); act.openPrivate() } }, lp(0, dp(48), 1f, r = dp(12)))
            addView(act.iconView("plus", Theme.onAccent, 13).apply {
                background = act.pressable(Theme.accent, 26)
                contentDescription = t("Yeni sekme")
                setOnClickListener { close(); act.newTab(null, true).let { n -> only?.let { g -> act.setGroup(n, g) } } }
            }, lp(dp(64), dp(52)))
            addView(act.button("Bitti", false) { close() }, lp(0, dp(48), 1f, l = dp(12)))
        })
        refresh()
        grid.setSelection(act.tabs.indexOf(act.current).coerceAtLeast(0))
    }

    override fun enter() {
        view.alpha = 0f
        grid.scaleX = 1.06f
        grid.scaleY = 1.06f
        view.animate().alpha(1f).setDuration(150).start()
        grid.animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(EASE).start()
    }

    override fun leave(end: () -> Unit) {
        view.animate().alpha(0f).setDuration(130).withEndAction(end).start()
    }

    fun refresh() {
        val q = find.text.toString().trim()
        val groups = act.groups()
        if (only !in groups) only = null
        paintChips(groups)
        shown = act.tabs.filter { only == null || it.group === only }.filter { q.isEmpty() || it.name.contains(q, true) || it.url.contains(q, true) }
        title.text = t(if (act.isPrivate) "%s gizli sekme" else "%s sekme", act.tabs.size)
        adapter.notifyDataSetChanged()
    }

    private fun paintChips(groups: List<Group>) {
        chipBar.visibility = if (groups.isEmpty()) View.GONE else View.VISIBLE
        chips.removeAllViews()
        fun chip(g: Group?, name: String, n: Int) = chips.addView(row(act) {
            setPadding(dp(14), 0, dp(14), 0)
            background = act.pressable(if (only === g) Theme.fade(g?.color ?: Theme.accent, .32f) else Theme.card, 99)
            if (g != null) addView(View(act).apply { background = rounded(g.color, 99f) }, lp(dp(10), dp(10), r = dp(8)))
            addView(act.label("$name  $n", 14, lines = 1), lp(WRAP, WRAP))
            contentDescription = name
            isSelected = only === g
            // A second tap on the open group: its name, colour and the rest.
            setOnClickListener { if (g != null && only === g) edit(g) else { only = g; refresh() } }
            if (g != null) onHold { edit(g) }
        }, lp(WRAP, act.dp(40), r = act.dp(8)))
        if (groups.isNotEmpty()) chip(null, t("Tümü"), act.tabs.size)
        groups.forEach { g -> chip(g, g.name, act.tabs.count { it.group === g }) }
    }

    private fun changed() { if (!act.isPrivate) act.session.soon(); refresh() }

    private fun edit(g: Group) {
        val name = act.input("Grubun adı", g.name)
        val keep = { name.text.toString().trim().take(30).let { if (it.isNotEmpty()) g.name = it }; changed() }
        Sheet(act, t("Sekme grubu"), onDismiss = keep) {
            add(name, t = 4, b = 12)
            val dots = row(act)
            fun paint() = dots.run {
                removeAllViews()
                Group.COLORS.forEach { c ->
                    addView(View(act).apply {
                        background = rounded(c, 99f, if (g.color == c) Theme.text else 0, if (g.color == c) act.dp(3) else 0)
                        contentDescription = t("Renk")
                        setOnClickListener { g.color = c; (dots.tag as? () -> Unit)?.invoke() }
                    }, lp(act.dp(32), act.dp(32), r = act.dp(8)))
                }
            }
            dots.tag = { paint() }
            paint()
            add(dots, b = 8)
            item("layers", t("Grubu dağıt"), t("Sekmeler açık kalır")) { act.tabs.forEach { if (it.group === g) it.group = null }; changed() }
            item("trash", t("Grubu kapat"), t("%s sekme kapanır", act.tabs.count { it.group === g }), Theme.danger) { act.tabs.filter { it.group === g }.forEach { act.closeTab(it, undo = false) }; if (!act.isDestroyed) changed() }
            buttons("Kaydet") { keep() }
        }.show()
    }

    private fun menu(x: Tab) = Sheet(act, x.name) {
        fun into(g: Group) { act.setGroup(x, g); changed() }
        item("plus", t("Yeni grup")) {
            val used = act.groups().map { it.color }
            val g = Group(java.util.UUID.randomUUID().toString().take(8), Urls.shortHost(x.url).substringBefore('.').replaceFirstChar { it.uppercase() }.ifEmpty { t("Grup") }, Group.COLORS.firstOrNull { it !in used } ?: Group.COLORS[used.size % 8])
            into(g)
            edit(g)
        }
        act.groups().filter { it !== x.group }.forEach { g -> item("folder", t("%s grubuna ekle", g.name), color = Theme.readable(g.color, Theme.bar)) { into(g) } }
        if (x.group != null) item("close", t("Gruptan çıkar")) { act.setGroup(x, null); changed() }
        if (act.tabs.size > 1) item("trash", t("Ötekileri kapat"), color = Theme.danger) {
            val n = act.tabs.size - 1
            act.confirm(t("Öteki sekmeler kapatılsın mı?"), t("%s sekme kapanır", n), "Kapat") { act.select(x); act.tabs.filter { it != x }.forEach { act.closeTab(it, undo = false) }; refresh() }
        }
    }.show()

    private fun search() {
        if (find.visibility == View.VISIBLE) { find.setText(""); find.visibility = View.GONE; find.hideKeyboard() }
        else { find.visibility = View.VISIBLE; find.showKeyboard() }
    }

    private fun options() = Sheet(act) {
        val gone = act.closedList()
        if (gone.isNotEmpty()) item("history", t("Son kapatılanlar"), gone.take(3).joinToString(" · ")) {
            Sheet(act, t("Son kapatılanlar")) { gone.forEachIndexed { i, n -> item("globe", n) { this@TabsLayer.close(); act.undoClose(i) } } }.show()
        }
        if (!act.isPrivate) {
            item("layers", t("Açık sekmeleri kaydet"), t("Bir adla sakla, sonra hepsini geri aç")) { SessionsScreen.save(act) }
            item("folder", t("Kayıtlı oturumlar")) { this@TabsLayer.close(); SessionsScreen(act).show() }
        }
        item("trash", t("Bütün sekmeleri kapat")) {
            val n = act.tabs.count { !it.home }
            act.confirm(t("Bütün sekmeler kapatılsın mı?"), if (n > 0 && !act.isPrivate) t("%s sekme kapanacak. Son 15 tanesini geri açabilirsin.", n) else null, "Hepsini kapat") { this@TabsLayer.close(); act.closeAll() }
        }
    }.show()

    @SuppressLint("ViewConstructor")
    private inner class Card(private val t: Tab) : FrameLayout(act) {
        private val slop = ViewConfiguration.get(act).scaledTouchSlop
        private var x0 = 0f
        private var y0 = 0f
        private val face = face(t)

        /** Nothing visible has changed: the card can stay as it is. */
        fun same(x: Tab) = x == t && translationX == 0f && alpha == 1f && face == face(x)
        private fun face(x: Tab) = "${x.name}|${x.url}|${x == act.current}|${x.icon != null}|${x.group?.name}${x.group?.color}"

        init {
            val on = t == act.current
            val r = dp(16).toFloat()
            background = rounded(Theme.card, r, if (on) Theme.accent else Theme.line, if (on) dp(2) else 1)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, r)
            }
            clipToOutline = true
            layoutParams = android.widget.AbsListView.LayoutParams(MATCH, dp(226))
            val pic = ImageView(act).apply { scaleType = ImageView.ScaleType.MATRIX }
            if (t.home) {
                pic.background = if (act.isPrivate) rounded(Theme.bg, 0f) else Wallpaper.of(act)
                pic.setImageResource(R.drawable.logo_fg)
                pic.scaleType = ImageView.ScaleType.CENTER
            } else {
                pic.setBackgroundColor(Theme.field)
                act.session.thumb(t) { b ->
                    pic.setImageBitmap(b)
                    pic.post { if (b.width > 0) pic.imageMatrix = Matrix().apply { val k = pic.width / b.width.toFloat(); setScale(k, k) } }
                }
            }
            addView(column(act) {
                t.group?.let { g -> addView(View(act).apply { setBackgroundColor(g.color) }, lp(MATCH, dp(4))) }
                addView(row(act) {
                    setPadding(dp(10), 0, 0, 0)
                    val ic = ImageView(act).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
                    if (t.home) ic.icon("home", Theme.muted) else {
                        ic.icon("globe", Theme.muted)
                        val set = { b: android.graphics.Bitmap -> ic.site(b) }
                        t.icon?.let(set) ?: Icons.get(t.url, false, set)
                    }
                    addView(ic, lp(dp(17), dp(17), r = dp(8)))
                    addView(act.label(t.name, 13, lines = 1), lp(0, WRAP, 1f))
                    addView(act.iconButton("close", "Sekmeyi kapat", Theme.muted, 12) { shut() }, lp(dp(40), dp(40)))
                }, lp(MATCH, dp(40)))
                addView(pic, lp(MATCH, 0, 1f, l = if (on) dp(2) else 1, r = if (on) dp(2) else 1, b = if (on) dp(2) else 1))
            }, flp(MATCH, MATCH))
            contentDescription = t.name
            setOnClickListener { close(); act.select(t) }
            onHold { menu(t) }
        }

        private fun shut() {
            act.closeTab(t)
            if (!act.isDestroyed) this@TabsLayer.refresh()
        }

        override fun onInterceptTouchEvent(e: MotionEvent) = track(e)
        private fun track(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) { x0 = e.rawX; y0 = e.rawY }
            else if (e.actionMasked == MotionEvent.ACTION_MOVE && abs(e.rawX - x0) > slop * 1.5f && abs(e.rawX - x0) > abs(e.rawY - y0) * 1.5f) {
                parent.requestDisallowInterceptTouchEvent(true)
                return true
            }
            return false
        }

        private var swiping = false

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (!swiping && track(e)) {
                swiping = true
                isPressed = false
                cancelLongPress()
            }
            if (!swiping) return super.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> { translationX = e.rawX - x0; alpha = 1f - abs(translationX) / (width * 1.6f) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    swiping = false
                    if (e.actionMasked == MotionEvent.ACTION_UP && abs(translationX) > width * .4f)
                        animate().translationX(if (translationX > 0) width * 1.5f else -width * 1.5f).alpha(0f).setDuration(140).withEndAction { shut() }.start()
                    else animate().translationX(0f).alpha(1f).setDuration(160).start()
                }
            }
            return true
        }
    }
}
