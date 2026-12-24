package com.rota.browser

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Rect
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max

/** Something shown above the page: a bottom sheet, the tab grid, a full screen list… Back closes the top one. */
abstract class Layer(val act: BrowserActivity) {
    abstract val view: View
    var open = false

    /** Shows something no screenshot, screen recording or recents picture may contain. */
    open val secret = false

    /** System bars and keyboard, so nothing hides under them. */
    open fun insets(r: Rect) = view.setPadding(r.left, r.top, r.right, r.bottom)
    open fun back() = close()
    open fun shown() = Unit
    /** The layer that was on top of this one has closed. */
    open fun uncovered() = Unit
    open fun closed() = Unit
    open fun enter() {
        view.alpha = 0f
        view.translationY = view.dp(24).toFloat()
        view.animate().alpha(1f).translationY(0f).setDuration(200).setInterpolator(EASE).start()
    }

    open fun leave(end: () -> Unit) {
        view.animate().alpha(0f).translationY(view.dp(16).toFloat()).setDuration(140).withEndAction(end).start()
    }

    fun show() {
        if (open) return
        open = true
        view.isClickable = true // touches don't fall through to the page
        act.push(this)
        enter()
        shown()
    }

    fun close() {
        if (!open) return
        open = false
        act.pop(this)
        view.hideKeyboard()
        leave { act.layers.removeView(view) }
        closed()
    }
}

/** Rounded panel from the bottom edge; drag it down or tap outside to close. */
@SuppressLint("ClickableViewAccessibility")
open class Sheet(act: BrowserActivity, title: String? = null, private val onDismiss: (() -> Unit)? = null, build: Sheet.() -> Unit) : Layer(act) {
    private val scrim = View(act).apply { setBackgroundColor(0x99000000.toInt()) }
    val body = column(act)
    private val panel = SheetPanel(act) { close() }
    override val view = FrameLayout(act)

    init {
        panel.background = rounded(Theme.bar, act.dp(24).toFloat()).apply { cornerRadii = FloatArray(8) { if (it < 4) act.dp(24).toFloat() else 0f } }
        panel.orientation = LinearLayout.VERTICAL
        panel.isClickable = true
        panel.addView(View(act).apply { background = rounded(Theme.fade(Theme.muted, .5f), 99f) }, lp(act.dp(36), act.dp(4), t = act.dp(10), b = act.dp(6)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        if (title != null) panel.addView(act.label(title, 18, bold = true, lines = 3), lp(MATCH, WRAP, l = act.dp(22), r = act.dp(22), t = act.dp(8), b = act.dp(6)))
        val scroll = ScrollView(act).apply {
            isVerticalScrollBarEnabled = false
            addView(body)
        }
        panel.scroll = scroll
        panel.addView(scroll, lp(MATCH, WRAP, 1f))
        body.setPadding(act.dp(12), act.dp(6), act.dp(12), act.dp(14))
        view.addView(scrim, flp(MATCH, MATCH))
        val wide = act.resources.displayMetrics.widthPixels > act.dp(600)
        view.addView(panel, flp(if (wide) act.dp(520) else MATCH, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        scrim.setOnClickListener { close() }
        scrim.contentDescription = t("Kapat")
        build()
    }

    override fun insets(r: Rect) {
        (panel.layoutParams as FrameLayout.LayoutParams).setMargins(r.left, r.top + act.dp(24), r.right, 0)
        panel.setPadding(0, 0, 0, r.bottom)
        panel.requestLayout()
    }

    override fun enter() {
        scrim.alpha = 0f
        scrim.animate().alpha(1f).setDuration(200).start()
        panel.translationY = act.dp(420).toFloat()
        panel.animate().translationY(0f).setDuration(280).setInterpolator(EASE).start()
    }

    override fun leave(end: () -> Unit) {
        scrim.animate().alpha(0f).setDuration(160).start()
        panel.animate().translationY(max(panel.height, 1).toFloat()).setDuration(170).withEndAction(end).start()
    }

    private var answered = false

    /** Close after a choice (the "dismissed" callback is not called). */
    fun done(f: () -> Unit = {}) {
        answered = true
        close()
        f()
    }

    override fun closed() {
        if (!answered) onDismiss?.invoke()
    }

    fun add(v: View, h: Int = WRAP, l: Int = 10, t: Int = 0, r: Int = 10, b: Int = 0) = body.addView(v, lp(MATCH, h, l = act.dp(l), t = act.dp(t), r = act.dp(r), b = act.dp(b)))

    fun note(s: String) = add(act.label(s, 14.5, Theme.muted).apply { setLineSpacing(0f, 1.15f) }, t = 2, b = 10)

    /** Coloured plates behind the icons of the rows that follow. */
    var plates = false

    fun heading(s: String) = add(act.label(t(s), 13.5, Theme.ink, true), t = 12, b = 4)

    fun item(icon: String, title: String, sub: String? = null, color: Int = Theme.text, keep: Boolean = false, onTap: () -> Unit): View {
        val v = act.listRow(icon, title, sub, color, plate = plates)
        v.setOnClickListener { if (keep) onTap() else done(onTap) }
        body.addView(v, lp(MATCH, WRAP))
        return v
    }

    fun switch(icon: String, title: String, sub: String?, on: Boolean, change: (Boolean) -> Unit) = body.addView(act.switchRow(icon, title, sub, on, change = change), lp(MATCH, WRAP))

    /** [danger]: the "no" button is the risky one, so a keyboard's Enter must not press it. */
    fun buttons(yes: String, no: String? = null, onNo: (() -> Unit)? = null, danger: Boolean = false, onYes: () -> Unit) {
        val r = row(act)
        if (no != null) r.addView(act.button(no, false) { done { onNo?.invoke() } }.apply { isFocusedByDefault = !danger }, lp(0, act.dp(48), 1f, r = act.dp(10)))
        r.addView(act.button(yes) { done(onYes) }.apply { isFocusedByDefault = danger }, lp(0, act.dp(48), 1f))
        add(r, t = 12, b = 4)
    }
}

/** Follows the finger when dragged down from the top of its content. */
@SuppressLint("ViewConstructor")
class SheetPanel(act: BrowserActivity, private val dismiss: () -> Unit) : LinearLayout(act) {
    lateinit var scroll: ScrollView
    private var y0 = 0f
    private var x0 = 0f
    private var drag = false
    private val slop = ViewConfiguration.get(act).scaledTouchSlop

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { y0 = e.rawY; x0 = e.rawX; drag = false }
            MotionEvent.ACTION_MOVE -> if (e.rawY - y0 > slop && e.rawY - y0 > abs(e.rawX - x0) && scroll.scrollY == 0) { drag = true; return true }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!drag && e.rawY - y0 > slop) drag = true
                if (drag) translationY = max(0f, e.rawY - y0)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (drag) {
                if (translationY > height * .28f) dismiss() else animate().translationY(0f).setDuration(180).setInterpolator(EASE).start()
            }
        }
        return true
    }
}

fun BrowserActivity.listRow(icon: String?, title: String, sub: String? = null, color: Int = Theme.text, trailing: View? = null, plate: Boolean = false): LinearLayout = row(this) {
    minimumHeight = dp(54)
    setPadding(dp(12), dp(8), dp(12), dp(8))
    background = pressable(radius = 14)
    if (icon != null && plate) addView(plate(icon), lp(dp(36), dp(36), r = dp(14)))
    else if (icon != null) addView(iconView(icon, if (color == Theme.text) Theme.ink else color), lp(dp(22), dp(22), r = dp(16)))
    addView(column(context) {
        addView(label(title, 15.5, color, lines = 2))
        if (sub != null) addView(label(sub, 13, Theme.muted, lines = 4), lp(MATCH, WRAP, t = dp(1)))
    }, lp(0, WRAP, 1f))
    if (trailing != null) addView(trailing)
}

fun BrowserActivity.switchRow(icon: String?, title: String, sub: String?, on: Boolean, plate: Boolean = false, change: (Boolean) -> Unit): View {
    val sw = Toggle(this, on)
    val r = listRow(icon, title, sub, trailing = sw, plate = plate)
    (sw.layoutParams as LinearLayout.LayoutParams).leftMargin = dp(12)
    r.accessibilityDelegate = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = "android.widget.Switch"
            info.isCheckable = true
            @Suppress("DEPRECATION")
            info.isChecked = sw.on
        }
    }
    r.setOnClickListener {
        sw.flip()
        change(sw.on)
    }
    return r
}

/** Small switch in the theme's colour. */
@SuppressLint("ViewConstructor")
class Toggle(act: BrowserActivity, var on: Boolean) : FrameLayout(act) {
    private val knob = View(act)

    init {
        layoutParams = lp(dp(46), dp(27))
        addView(knob, flp(dp(21), dp(21), Gravity.CENTER_VERTICAL).apply { leftMargin = dp(3) })
        paint(false)
    }

    fun flip() {
        on = !on
        paint(true)
    }

    private fun paint(anim: Boolean) {
        background = rounded(if (on) Theme.accent else Theme.fade(Theme.muted, .35f), 99f)
        knob.background = rounded(if (on) Theme.onAccent else Color.WHITE, 99f)
        val x = if (on) dp(19).toFloat() else 0f
        if (anim) knob.animate().translationX(x).setDuration(160).setInterpolator(EASE).start() else knob.translationX = x
    }
}

/** Full-screen page with a title bar: history, bookmarks, downloads, settings. */
abstract class Screen(act: BrowserActivity, title: String) : Layer(act) {
    val header: LinearLayout
    val titleView: TextView
    val content = FrameLayout(act)
    final override val view: LinearLayout = column(act)

    init {
        view.setBackgroundColor(Theme.bg)
        titleView = act.label(t(title), 20, bold = true, lines = 1)
        header = row(act) {
            setPadding(dp(6), dp(6), dp(8), dp(6))
            addView(act.iconButton("back", "Geri") { back() }, lp(dp(46), dp(46)))
            addView(titleView, lp(0, WRAP, 1f, l = dp(6)))
        }
        view.addView(header, lp(MATCH, WRAP))
        view.addView(content, lp(MATCH, 0, 1f))
    }

    fun action(icon: String, label: String, f: () -> Unit): ImageView = act.iconButton(icon, label, onTap = f).also { header.addView(it, lp(act.dp(46), act.dp(46))) }

    fun empty(icon: String, s: String) = column(act) {
        gravity = Gravity.CENTER
        setPadding(dp(40), 0, dp(40), dp(60))
        addView(act.iconView(icon, Theme.fade(Theme.muted, .6f)), lp(dp(54), dp(54), b = dp(16)))
        addView(act.label(t(s), 15, Theme.muted).apply { gravity = Gravity.CENTER })
    }
}

/** A warning: staying safe is the bright button, and only a tap on [anyway] goes on. */
fun BrowserActivity.warn(title: String, text: String, anyway: String, go: () -> Unit) =
    Sheet(this, title) {
        note(text)
        buttons("Vazgeç", anyway, onNo = go, danger = true) {}
    }.show()

fun BrowserActivity.confirm(title: String, text: String?, yes: String, no: String = "Vazgeç", onNo: (() -> Unit)? = null, onYes: () -> Unit) =
    Sheet(this, title, onDismiss = onNo) {
        if (text != null) note(text)
        buttons(yes, no, onNo, onYes = onYes)
    }.show()
